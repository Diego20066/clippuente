// Servidor de prueba para comprobar el cliente Android contra el núcleo real del PC.
// Eco: cada texto o imagen que llega se reenvía al teléfono. Uso: dotnet run -- [puerto] [clave hex]
using System.Text;
using ClipPuente.Nucleo;

int puerto = args.Length > 0 ? int.Parse(args[0]) : Servidor.PuertoPredeterminado;
var clave = args.Length > 1 ? Convert.FromHexString(args[1]) : Vinculo.NuevaClave();
using var s = new Servidor(clave, "PC de prueba", puerto);
s.CambiaronTelefonos += () => Console.WriteLine("conectados: " + string.Join(", ", s.Conectados));
s.Llego += (quien, m) =>
{
    Console.WriteLine($"{quien} -> {m.Tipo} {m.Datos.Length} {(m.Tipo == Tipo.Texto ? Encoding.UTF8.GetString(m.Datos[..Math.Min(80, m.Datos.Length)]) : "")}");
    _ = s.RepartirAsync(m.Tipo, m.Datos);
};
Console.WriteLine(new Vinculo("PC de prueba", Vinculo.DireccionesLocales(), s.Puerto, clave).Codigo());
while (Console.ReadLine() is { } linea) await s.RepartirAsync(Tipo.Texto, Encoding.UTF8.GetBytes(linea));
await Task.Delay(-1);
