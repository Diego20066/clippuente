using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

namespace ClipPuente.Nucleo;

/// <summary>Atiende a los teléfonos vinculados: recibe lo que envían y les reparte lo que se copia en el PC.</summary>
public sealed class Servidor : IDisposable
{
    public const int PuertoPredeterminado = 48215;
    private static readonly TimeSpan SinSenal = TimeSpan.FromSeconds(75);   // el teléfono hace ping cada 25 s
    private static readonly TimeSpan Vigencia = TimeSpan.FromMinutes(10);
    private const int MaximoConexiones = 16;

    private sealed record Telefono(string Id, string Nombre, Canal Canal);
    private sealed record Copia(long Numero, Tipo Tipo, byte[] Datos, DateTime Hora);

    private readonly byte[] _clave;
    private readonly string _nombrePc;
    private readonly CancellationTokenSource _fin = new();
    private readonly ConcurrentDictionary<string, Telefono> _telefonos = new();
    private readonly ConcurrentDictionary<string, long> _entregado = new();
    private readonly TcpListener _tcp;
    private UdpClient? _udp;
    private Copia? _ultima;
    private long _numero;
    private int _conexiones;

    /// <summary>Llegó algo de un teléfono (nombre del teléfono, mensaje).</summary>
    public event Action<string, Mensaje>? Llego;
    /// <summary>Cambió la lista de teléfonos conectados.</summary>
    public event Action? CambiaronTelefonos;

    public int Puerto { get; }
    public IReadOnlyList<string> Conectados => _telefonos.Values.Select(t => t.Nombre).Order().ToList();

    public Servidor(byte[] clave, string nombrePc, int puerto = PuertoPredeterminado)
    {
        _clave = clave;
        _nombrePc = nombrePc;
        _tcp = new TcpListener(IPAddress.Any, puerto);
        _tcp.Start();
        Puerto = ((IPEndPoint)_tcp.LocalEndpoint).Port;
        _ = Task.Run(AceptarAsync);
        try
        {
            _udp = new UdpClient(new IPEndPoint(IPAddress.Any, Puerto)) { EnableBroadcast = true };
            _ = Task.Run(ResponderBusquedasAsync);
        }
        catch (SocketException) { _udp = null; } // sin búsqueda automática, pero la conexión directa funciona
    }

    /// <summary>Reparte lo copiado en el PC. Quien no esté conectado lo recibe si vuelve antes de 10 minutos.</summary>
    public async Task RepartirAsync(Tipo tipo, byte[] datos)
    {
        var copia = new Copia(Interlocked.Increment(ref _numero), tipo, datos, DateTime.UtcNow);
        _ultima = copia;
        await Task.WhenAll(_telefonos.Values.Select(t => EntregarAsync(t, copia)));
    }

    private async Task EntregarAsync(Telefono t, Copia copia)
    {
        try
        {
            using var limite = CancellationTokenSource.CreateLinkedTokenSource(_fin.Token);
            limite.CancelAfter(TimeSpan.FromSeconds(30));
            await t.Canal.EnviarAsync(copia.Tipo, copia.Datos, limite.Token);
            _entregado[t.Id] = copia.Numero;
        }
        catch (Exception) { t.Canal.Dispose(); } // el bucle de lectura lo retira de la lista
    }

    private async Task AceptarAsync()
    {
        while (!_fin.IsCancellationRequested)
        {
            TcpClient cliente;
            try { cliente = await _tcp.AcceptTcpClientAsync(_fin.Token); }
            catch (SocketException) { await Task.Delay(500); continue; }
            catch (Exception) { return; }
            if (Interlocked.Increment(ref _conexiones) > MaximoConexiones)
            {
                Interlocked.Decrement(ref _conexiones);
                cliente.Dispose();
                continue;
            }
            _ = Task.Run(async () =>
            {
                try { await AtenderAsync(cliente); }
                catch (Exception) { /* conexión cortada o sin la clave correcta */ }
                finally { cliente.Dispose(); Interlocked.Decrement(ref _conexiones); }
            });
        }
    }

    private async Task AtenderAsync(TcpClient cliente)
    {
        cliente.NoDelay = true;
        using var limite = CancellationTokenSource.CreateLinkedTokenSource(_fin.Token);
        limite.CancelAfter(TimeSpan.FromSeconds(8));
        using var canal = await Canal.AbrirAsync(cliente.GetStream(), _clave, soyServidor: true, limite.Token);

        var hola = await canal.RecibirAsync(limite.Token);
        var partes = Encoding.UTF8.GetString(hola.Datos).Split('\n', 2);
        if (hola.Tipo != Tipo.Hola || partes.Length != 2) return;
        await canal.EnviarAsync(Tipo.Hola, Encoding.UTF8.GetBytes(_nombrePc), limite.Token);

        var telefono = new Telefono(partes[0], partes[1], canal);
        if (_telefonos.TryGetValue(telefono.Id, out var anterior)) anterior.Canal.Dispose();
        _telefonos[telefono.Id] = telefono;
        CambiaronTelefonos?.Invoke();
        try
        {
            if (_ultima is { } u && DateTime.UtcNow - u.Hora < Vigencia && _entregado.GetValueOrDefault(telefono.Id) < u.Numero)
                await EntregarAsync(telefono, u);

            while (true)
            {
                limite.CancelAfter(SinSenal);
                var m = await canal.RecibirAsync(limite.Token);
                switch (m.Tipo)
                {
                    case Tipo.Ping:
                        await canal.EnviarAsync(Tipo.Pong, [], limite.Token);
                        break;
                    case Tipo.Texto or Tipo.Imagen:
                        Llego?.Invoke(telefono.Nombre, m);
                        await canal.EnviarAsync(Tipo.Recibido, [], limite.Token);
                        break;
                }
            }
        }
        finally
        {
            _telefonos.TryRemove(new KeyValuePair<string, Telefono>(telefono.Id, telefono));
            CambiaronTelefonos?.Invoke();
        }
    }

    /// <summary>
    /// Si el PC cambia de dirección, el teléfono pregunta por la red. Solo se contesta a quien
    /// demuestra tener la clave, y la respuesta también la demuestra.
    /// </summary>
    private async Task ResponderBusquedasAsync()
    {
        while (!_fin.IsCancellationRequested)
        {
            try
            {
                var p = await _udp!.ReceiveAsync(_fin.Token);
                if (p.Buffer.Length != 48) continue;
                var azar = p.Buffer[..16];
                if (!CryptographicOperations.FixedTimeEquals(p.Buffer.AsSpan(16), Canal.Derivar(_clave, "busco", azar))) continue;
                await _udp.SendAsync(Canal.Derivar(_clave, "aqui", azar), p.RemoteEndPoint, _fin.Token);
            }
            catch (SocketException) { }
            catch (Exception) { return; }
        }
    }

    public void Dispose()
    {
        _fin.Cancel();
        _tcp.Stop();
        _udp?.Dispose();
        foreach (var t in _telefonos.Values) t.Canal.Dispose();
    }
}
