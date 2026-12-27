namespace ClipPuente.Windows;

static class Program
{
    [STAThread]
    static void Main(string[] args)
    {
        using var unico = new Mutex(true, @"Local\ClipPuente", out bool primero);
        using var mostrar = new EventWaitHandle(false, EventResetMode.AutoReset, @"Local\ClipPuente.Mostrar");
        if (!primero)
        {
            mostrar.Set(); // ya está abierto: se muestra esa ventana
            return;
        }

        ApplicationConfiguration.Initialize();
        try
        {
            Application.Run(new Ventana(Ajustes.Cargar(), mostrar, oculta: args.Contains("--oculto")));
        }
        catch (System.Net.Sockets.SocketException e)
        {
            MessageBox.Show($"No se pudo abrir el puerto {Nucleo.Servidor.PuertoPredeterminado}: otro programa lo está usando.\n\n{e.Message}",
                "ClipPuente", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }
}
