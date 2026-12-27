using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using ClipPuente.Nucleo;

namespace ClipPuente.Windows;

/// <summary>Lee y escribe el portapapeles de Windows. Debe usarse desde el hilo de la ventana.</summary>
static class Portapapeles
{
    // Marcas con las que los gestores de contraseñas piden no copiar su contenido a otros sitios.
    private const string Excluir = "ExcludeClipboardContentFromMonitorProcessing";
    private const string PermitirNube = "CanUploadToCloudClipboard";
    private static readonly string[] Imagenes = [".png", ".jpg", ".jpeg"];

    public static Mensaje? Leer()
    {
        var datos = Reintentar(Clipboard.GetDataObject);
        if (datos is null || datos.GetDataPresent(Excluir) || MarcaEnCero(datos, PermitirNube)) return null;

        if (datos.GetData(DataFormats.UnicodeText) is string { Length: > 0 } texto)
            return Limitar(Tipo.Texto, Encoding.UTF8.GetBytes(texto));

        // Una sola imagen copiada desde el Explorador
        if (datos.GetData(DataFormats.FileDrop) is string[] { Length: 1 } archivos
            && Imagenes.Contains(Path.GetExtension(archivos[0]).ToLowerInvariant())
            && File.Exists(archivos[0]) && new FileInfo(archivos[0]).Length <= Canal.MaximoDatos)
            return Limitar(Tipo.Imagen, File.ReadAllBytes(archivos[0]));

        if (datos.GetData("PNG") is MemoryStream png) return Limitar(Tipo.Imagen, png.ToArray());

        if (datos.GetDataPresent(DataFormats.Bitmap) && Reintentar(Clipboard.GetImage) is { } imagen)
            using (imagen)
            {
                using var m = new MemoryStream();
                imagen.Save(m, ImageFormat.Png);
                return Limitar(Tipo.Imagen, m.ToArray());
            }
        return null;
    }

    public static void Escribir(Mensaje m)
    {
        var datos = new DataObject();
        if (m.Tipo == Tipo.Texto)
        {
            // Android separa las líneas con \n y Windows con \r\n
            var texto = Encoding.UTF8.GetString(m.Datos).ReplaceLineEndings("\r\n");
            if (texto.Length == 0) return;
            datos.SetData(DataFormats.UnicodeText, true, texto);
        }
        else
        {
            using var origen = new MemoryStream(m.Datos);
            using var imagen = Image.FromStream(origen);
            var png = new MemoryStream();
            imagen.Save(png, ImageFormat.Png);
            datos.SetData("PNG", false, png);
            datos.SetData(DataFormats.Bitmap, true, new Bitmap(imagen));
        }
        Clipboard.SetDataObject(datos, copy: true, retryTimes: 10, retryDelay: 80);
    }

    [DllImport("user32.dll")]
    public static extern uint GetClipboardSequenceNumber();

    private static Mensaje? Limitar(Tipo tipo, byte[] d) => d.Length <= Canal.MaximoDatos ? new Mensaje(tipo, d) : null;

    private static bool MarcaEnCero(IDataObject d, string formato) =>
        d.GetData(formato) is MemoryStream s && s.Length >= 4 && BitConverter.ToInt32(s.ToArray()) == 0;

    // Otro programa puede tener el portapapeles abierto unos milisegundos.
    private static T? Reintentar<T>(Func<T?> leer) where T : class
    {
        for (int i = 0; ; i++)
        {
            try { return leer(); }
            catch (ExternalException) when (i < 8) { Thread.Sleep(60); }
            catch (ExternalException) { return null; }
        }
    }
}
