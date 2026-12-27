using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using ClipPuente.Nucleo;
using QRCoder;

namespace ClipPuente.Windows;

sealed class Ventana : Form
{
    private const int WM_CLIPBOARDUPDATE = 0x031D;
    [DllImport("user32.dll")] private static extern bool AddClipboardFormatListener(IntPtr h);
    [DllImport("user32.dll")] private static extern bool RemoveClipboardFormatListener(IntPtr h);

    private static readonly Color Fondo = Color.FromArgb(246, 247, 250), Tinta = Color.FromArgb(24, 30, 42),
        Gris = Color.FromArgb(92, 101, 120), Verde = Color.FromArgb(21, 128, 61), Azul = Color.FromArgb(37, 84, 214);

    private readonly Ajustes _ajustes;
    private Servidor _servidor;
    private readonly NotifyIcon _bandeja;
    private readonly RegisteredWaitHandle _espera;
    private readonly PictureBox _qr = new() { SizeMode = PictureBoxSizeMode.Zoom, BackColor = Color.White };
    private readonly Label _estado = new() { AutoSize = true, MaximumSize = new Size(380, 0) };
    private readonly Label _ultimo = new() { AutoSize = false, AutoEllipsis = true, Size = new Size(380, 22), ForeColor = Gris };
    private readonly CheckBox _pausa = new() { Text = "Pausar el envío al teléfono", AutoSize = true };
    private readonly CheckBox _inicio = new() { Text = "Abrir al encender el PC", AutoSize = true };
    private readonly System.Windows.Forms.Timer _calma = new() { Interval = 150 };
    private readonly System.Windows.Forms.Timer _red = new() { Interval = 5000 };
    private bool _oculta, _salir, _avisoBandeja;
    private uint _propia;          // número de la escritura hecha por esta app, para no devolverla
    private byte[] _huella = [];   // lo último repartido o recibido
    private string _codigo = "";

    public Ventana(Ajustes ajustes, WaitHandle mostrar, bool oculta)
    {
        _ajustes = ajustes;
        _oculta = oculta;
        _servidor = Escuchar();

        Text = "ClipPuente";
        Icon = new Icon(typeof(Ventana).Assembly.GetManifestResourceStream("clippuente.ico")!);
        Font = new Font("Segoe UI", 10F);
        BackColor = Fondo;
        ForeColor = Tinta;
        AutoScaleMode = AutoScaleMode.Dpi;
        AutoScaleDimensions = new SizeF(96, 96);
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Construir();

        _bandeja = new NotifyIcon { Icon = Icon, Text = "ClipPuente", Visible = true, ContextMenuStrip = CrearMenu() };
        _bandeja.MouseClick += (_, e) => { if (e.Button == MouseButtons.Left) Mostrar(); };
        _espera = ThreadPool.RegisterWaitForSingleObject(mostrar, (_, _) => EnVentana(Mostrar), null, -1, false);
        _calma.Tick += (_, _) => { _calma.Stop(); LeerYRepartir(); };
        _red.Tick += (_, _) => DibujarCodigo(); // la dirección del PC puede cambiar
        _red.Start();

        _ = Handle; // crea la ventana aunque arranque oculta: hace falta para escuchar el portapapeles
        DibujarCodigo();
        MostrarEstado();
    }

    private void Construir()
    {
        var pila = new FlowLayoutPanel { FlowDirection = FlowDirection.TopDown, WrapContents = false, AutoSize = true, Padding = new Padding(24) };
        Label Texto(string t, float puntos = 10, FontStyle estilo = FontStyle.Regular, Color? color = null) => new()
        {
            Text = t, AutoSize = true, MaximumSize = new Size(380, 0), ForeColor = color ?? Tinta,
            Font = new Font("Segoe UI", puntos, estilo), Margin = new Padding(0, 0, 0, 6)
        };
        Button Boton(string t, Action accion)
        {
            var b = new Button { Text = t, AutoSize = true, FlatStyle = FlatStyle.System, Padding = new Padding(8, 3, 8, 3), Margin = new Padding(0, 0, 8, 8) };
            b.Click += (_, _) => accion();
            return b;
        }

        _estado.Font = new Font("Segoe UI Semibold", 12F);
        _estado.Margin = new Padding(0, 0, 0, 2);
        _qr.Size = new Size(250, 250);
        _qr.Margin = new Padding(0, 10, 0, 10);
        _ultimo.Margin = new Padding(0, 4, 0, 14);
        _pausa.Margin = _inicio.Margin = new Padding(0, 0, 0, 4);
        _inicio.Checked = Ajustes.IniciarConWindows;
        _inicio.CheckedChanged += (_, _) => Ajustes.IniciarConWindows = _inicio.Checked;

        var botones = new FlowLayoutPanel { AutoSize = true, MaximumSize = new Size(390, 0), Margin = new Padding(0, 10, 0, 0) };
        botones.Controls.Add(Boton("Copiar código", CopiarCodigo));
        botones.Controls.Add(Boton("Desvincular teléfonos", Desvincular));
        botones.Controls.Add(Boton("¿No conecta? Permitir en el firewall", PermitirFirewall));

        pila.Controls.AddRange([
            _estado, _ultimo,
            Texto("Vincular un teléfono", 11, FontStyle.Bold),
            Texto("En el teléfono, abre ClipPuente y toca «Escanear código». Los dos deben estar en la misma red Wi-Fi.", color: Gris),
            _qr, _pausa, _inicio, botones,
        ]);
        Controls.Add(pila);
    }

    private ContextMenuStrip CrearMenu()
    {
        var m = new ContextMenuStrip();
        m.Items.Add("Abrir ClipPuente", null, (_, _) => Mostrar());
        var pausa = new ToolStripMenuItem("Pausar el envío al teléfono") { CheckOnClick = true };
        pausa.CheckedChanged += (_, _) => _pausa.Checked = pausa.Checked;
        _pausa.CheckedChanged += (_, _) => { pausa.Checked = _pausa.Checked; MostrarEstado(); };
        m.Items.Add(pausa);
        m.Items.Add(new ToolStripSeparator());
        m.Items.Add("Salir", null, (_, _) => { _salir = true; Close(); });
        return m;
    }

    private Servidor Escuchar()
    {
        var s = new Servidor(_ajustes.Clave, Environment.MachineName);
        s.Llego += (quien, m) => EnVentana(() => Recibir(quien, m));
        s.CambiaronTelefonos += () => EnVentana(MostrarEstado);
        return s;
    }

    // ---------------------------------------------------------------- portapapeles

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        AddClipboardFormatListener(Handle);
    }

    protected override void OnHandleDestroyed(EventArgs e)
    {
        RemoveClipboardFormatListener(Handle);
        base.OnHandleDestroyed(e);
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == WM_CLIPBOARDUPDATE)
        {
            // Un solo «copiar» suele avisar varias veces: se espera a que termine.
            _calma.Stop();
            _calma.Start();
        }
        base.WndProc(ref m);
    }

    private void LeerYRepartir()
    {
        if (_pausa.Checked || Portapapeles.GetClipboardSequenceNumber() == _propia) return;
        Mensaje? m;
        try { m = Portapapeles.Leer(); }
        catch (Exception e) { Debug.WriteLine(e); return; }
        if (m is null) return;
        if (m.Tipo == Tipo.Texto && Encoding.UTF8.GetString(m.Datos) == _codigo) return; // la clave no se comparte

        var huella = SHA256.HashData(m.Datos);
        if (huella.AsSpan().SequenceEqual(_huella)) return;
        _huella = huella;
        _ = _servidor.RepartirAsync(m.Tipo, m.Datos);
        if (_servidor.Conectados.Count > 0) Anotar("enviado", m);
    }

    private void Recibir(string quien, Mensaje m)
    {
        try
        {
            Portapapeles.Escribir(m);
            _propia = Portapapeles.GetClipboardSequenceNumber();
            _huella = SHA256.HashData(m.Datos);
            Anotar($"recibido de {quien}", m);
        }
        catch (Exception e)
        {
            _ultimo.Text = $"No se pudo pegar lo que envió {quien}: {e.Message}";
        }
    }

    private void Anotar(string que, Mensaje m) =>
        _ultimo.Text = $"{DateTime.Now:HH:mm} · {(m.Tipo == Tipo.Imagen ? "Imagen" : "Texto")} {que}";

    // ---------------------------------------------------------------- ventana

    private void MostrarEstado()
    {
        var c = _servidor.Conectados;
        _estado.Text = _pausa.Checked ? "En pausa" : c.Count == 0 ? "Esperando al teléfono…" : "Conectado: " + string.Join(", ", c);
        _estado.ForeColor = _pausa.Checked ? Gris : c.Count == 0 ? Azul : Verde;
        var t = "ClipPuente: " + _estado.Text;
        _bandeja.Text = t.Length > 63 ? t[..63] : t;
        if (_ultimo.Text.Length == 0) _ultimo.Text = "Lo que copies aquí aparecerá en tu teléfono.";
    }

    private void DibujarCodigo()
    {
        var codigo = new Vinculo(Environment.MachineName, Vinculo.DireccionesLocales(), _servidor.Puerto, _ajustes.Clave).Codigo();
        if (codigo == _codigo) return;
        _codigo = codigo;
        using var datos = QRCodeGenerator.GenerateQrCode(codigo, QRCodeGenerator.ECCLevel.M);
        var png = new PngByteQRCode(datos).GetGraphic(10);
        _qr.Image?.Dispose();
        using var flujo = new MemoryStream(png);
        using var leida = Image.FromStream(flujo);
        _qr.Image = new Bitmap(leida);
    }

    private void CopiarCodigo()
    {
        var datos = new DataObject(DataFormats.UnicodeText, _codigo);
        datos.SetData("ExcludeClipboardContentFromMonitorProcessing", new MemoryStream(new byte[4]));
        try { Clipboard.SetDataObject(datos, true, 10, 80); }
        catch (ExternalException) { return; }
        MessageBox.Show(this, "Código copiado. Quien lo tenga puede leer lo que copias: pásalo solo a tu propio teléfono.", Text,
            MessageBoxButtons.OK, MessageBoxIcon.Information);
    }

    private void Desvincular()
    {
        if (MessageBox.Show(this, "Se cambiará la clave y tendrás que volver a escanear el código en tus teléfonos. ¿Continuar?", Text,
                MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
        _servidor.Dispose();
        _ajustes.RenovarClave();
        _servidor = Escuchar();
        DibujarCodigo();
        MostrarEstado();
    }

    private void PermitirFirewall()
    {
        var exe = Environment.ProcessPath!;
        // Solo este programa y solo desde la red local. Windows pide permiso de administrador.
        // Antes se quitan las reglas de este programa: si se pulsó «Cancelar» en el aviso de Windows, quedó una que lo bloquea.
        var orden = $"advfirewall firewall delete rule name=all program=\"{exe}\" & netsh advfirewall firewall add rule name=\"ClipPuente\" dir=in action=allow program=\"{exe}\" remoteip=localsubnet profile=any";
        try
        {
            using var p = Process.Start(new ProcessStartInfo("cmd.exe", $"/c \"netsh {orden}\"") { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden });
            p!.WaitForExit(15000);
            bool bien = p.HasExited && p.ExitCode == 0;
            MessageBox.Show(this, bien ? "Listo. Prueba otra vez desde el teléfono." : "Windows no aceptó el cambio.", Text,
                MessageBoxButtons.OK, bien ? MessageBoxIcon.Information : MessageBoxIcon.Warning);
        }
        catch (System.ComponentModel.Win32Exception) { /* canceló el permiso */ }
    }

    private void Mostrar()
    {
        _oculta = false;
        Show();
        WindowState = FormWindowState.Normal;
        Activate();
    }

    protected override void SetVisibleCore(bool visible) => base.SetVisibleCore(visible && !_oculta);

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!_salir && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            Hide();
            if (!_avisoBandeja)
                _bandeja.ShowBalloonTip(4000, "ClipPuente sigue activo", "Está junto al reloj. Para cerrarlo, clic derecho y «Salir».", ToolTipIcon.Info);
            _avisoBandeja = true;
            return;
        }
        base.OnFormClosing(e);
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        _espera.Unregister(null);
        _bandeja.Visible = false;
        _servidor.Dispose();
        base.OnFormClosed(e);
        Application.Exit();
    }

    private void EnVentana(Action accion)
    {
        try { if (IsHandleCreated && !IsDisposed) BeginInvoke(accion); }
        catch (InvalidOperationException) { }
    }
}
