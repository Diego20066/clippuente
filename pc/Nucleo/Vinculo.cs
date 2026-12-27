using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

namespace ClipPuente.Nucleo;

/// <summary>Lo que el teléfono necesita para encontrar y hablar con este PC. Viaja en el código QR.</summary>
public sealed record Vinculo(string Nombre, IReadOnlyList<string> Direcciones, int Puerto, byte[] Clave)
{
    private const string Prefijo = "CLIPPUENTE1";

    public static byte[] NuevaClave() => RandomNumberGenerator.GetBytes(32);

    public string Codigo() => string.Join('|', Prefijo, B64(Encoding.UTF8.GetBytes(Nombre)), string.Join(',', Direcciones), Puerto, B64(Clave));

    private static string B64(byte[] b) => Convert.ToBase64String(b).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    /// <summary>Direcciones IPv4 de este equipo; primero las de redes con salida (el Wi-Fi o cable real).</summary>
    public static IReadOnlyList<string> DireccionesLocales()
    {
        try { return Enumerar(); }
        catch (NetworkInformationException)
        {
            // Sin lista de redes: se pregunta al sistema qué dirección usaría para salir (no envía nada).
            try
            {
                using var s = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp);
                s.Connect("192.0.2.1", 9);
                return [((IPEndPoint)s.LocalEndPoint!).Address.ToString()];
            }
            catch (SocketException) { return []; }
        }
    }

    private static IReadOnlyList<string> Enumerar() =>
        NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
            .Select(n => n.GetIPProperties())
            .OrderByDescending(p => p.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any)))
            .SelectMany(p => p.UnicastAddresses)
            .Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork && !a.Address.ToString().StartsWith("169.254."))
            .Select(a => a.Address.ToString())
            .Distinct().Take(4).ToList();
}
