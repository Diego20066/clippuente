using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;

namespace ClipPuente.Nucleo;

public enum Tipo : byte { Hola = 1, Texto = 2, Imagen = 3, Ping = 4, Pong = 5, Recibido = 6 }

public sealed record Mensaje(Tipo Tipo, byte[] Datos);

/// <summary>
/// Canal cifrado sobre TCP. Protocolo (idéntico en Canal.java):
///   1. Cada lado envía "CPT1" + 16 bytes al azar.
///   2. De la clave compartida y ambos azares sale una clave AES-256 por sentido,
///      así que grabar una conexión no sirve para repetirla después.
///   3. Mensajes: longitud (4 bytes, big endian) + AES-GCM(tipo + datos). El número de
///      mensaje es el nonce y la longitud se autentica: nada se puede alterar ni reordenar.
/// </summary>
public sealed class Canal : IDisposable
{
    public const int MaximoDatos = 32 * 1024 * 1024;
    private const int MaximoSinAutenticar = 1024;
    private const int Etiqueta = 16;
    private static readonly byte[] Magia = "CPT1"u8.ToArray();

    private readonly Stream _flujo;
    private readonly AesGcm _cifrarEnvio;
    private readonly AesGcm _descifrarLlegada;
    private readonly SemaphoreSlim _turnoEnvio = new(1, 1);
    private ulong _enviados, _recibidos;

    private Canal(Stream flujo, byte[] claveEnvio, byte[] claveLlegada)
    {
        _flujo = flujo;
        _cifrarEnvio = new AesGcm(claveEnvio, Etiqueta);
        _descifrarLlegada = new AesGcm(claveLlegada, Etiqueta);
    }

    public static async Task<Canal> AbrirAsync(Stream flujo, byte[] clave, bool soyServidor, CancellationToken ct)
    {
        var mio = RandomNumberGenerator.GetBytes(16);
        await flujo.WriteAsync(Magia.Concat(mio).ToArray(), ct);
        await flujo.FlushAsync(ct);

        var saludo = new byte[20];
        await flujo.ReadExactlyAsync(saludo, ct);
        if (!saludo.AsSpan(0, 4).SequenceEqual(Magia)) throw new InvalidDataException("No es un cliente de ClipPuente.");
        var suyo = saludo[4..];

        var (cliente, servidor) = soyServidor ? (suyo, mio) : (mio, suyo);
        var haciaServidor = Derivar(clave, "cliente>servidor", cliente, servidor);
        var haciaCliente = Derivar(clave, "servidor>cliente", cliente, servidor);
        return soyServidor ? new Canal(flujo, haciaCliente, haciaServidor) : new Canal(flujo, haciaServidor, haciaCliente);
    }

    public static byte[] Derivar(byte[] clave, string uso, params byte[][] partes) =>
        HMACSHA256.HashData(clave, Encoding.UTF8.GetBytes(uso).Concat(partes.SelectMany(p => p)).ToArray());

    public async Task EnviarAsync(Tipo tipo, byte[] datos, CancellationToken ct = default)
    {
        if (datos.Length > MaximoDatos) throw new ArgumentException("Contenido demasiado grande.");
        await _turnoEnvio.WaitAsync(ct);
        try
        {
            var claro = new byte[datos.Length + 1];
            claro[0] = (byte)tipo;
            datos.CopyTo(claro, 1);
            var trama = new byte[4 + claro.Length + Etiqueta];
            BinaryPrimitives.WriteInt32BigEndian(trama, claro.Length + Etiqueta);
            _cifrarEnvio.Encrypt(Nonce(_enviados++), claro, trama.AsSpan(4, claro.Length), trama.AsSpan(4 + claro.Length), trama.AsSpan(0, 4));
            await _flujo.WriteAsync(trama, ct);
            await _flujo.FlushAsync(ct);
        }
        finally { _turnoEnvio.Release(); }
    }

    public async Task<Mensaje> RecibirAsync(CancellationToken ct = default)
    {
        var cabecera = new byte[4];
        await _flujo.ReadExactlyAsync(cabecera, ct);
        int largo = BinaryPrimitives.ReadInt32BigEndian(cabecera);
        // Hasta que el primer mensaje demuestre que conoce la clave, no se reserva memoria para él.
        int maximo = (_recibidos == 0 ? MaximoSinAutenticar : MaximoDatos) + 1 + Etiqueta;
        if (largo < 1 + Etiqueta || largo > maximo) throw new InvalidDataException("Longitud de mensaje inválida.");
        var cifrado = new byte[largo];
        await _flujo.ReadExactlyAsync(cifrado, ct);
        var claro = new byte[largo - Etiqueta];
        _descifrarLlegada.Decrypt(Nonce(_recibidos), cifrado.AsSpan(0, claro.Length), cifrado.AsSpan(claro.Length), claro, cabecera);
        _recibidos++;
        return new Mensaje((Tipo)claro[0], claro[1..]);
    }

    private static byte[] Nonce(ulong numero)
    {
        var n = new byte[12];
        BinaryPrimitives.WriteUInt64BigEndian(n.AsSpan(4), numero);
        return n;
    }

    public void Dispose()
    {
        _flujo.Dispose();
        _cifrarEnvio.Dispose();
        _descifrarLlegada.Dispose();
    }
}
