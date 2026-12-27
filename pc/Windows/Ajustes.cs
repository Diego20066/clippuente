using System.Security.Cryptography;
using ClipPuente.Nucleo;
using Microsoft.Win32;

namespace ClipPuente.Windows;

/// <summary>Clave de vinculación (cifrada por Windows para este usuario) e inicio automático.</summary>
sealed class Ajustes
{
    private const string Arranque = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private static readonly string Archivo = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "ClipPuente", "clave.bin");

    public byte[] Clave { get; private set; } = [];

    public static Ajustes Cargar()
    {
        var a = new Ajustes();
        try
        {
            a.Clave = ProtectedData.Unprotect(File.ReadAllBytes(Archivo), null, DataProtectionScope.CurrentUser);
        }
        catch (Exception e) when (e is IOException or CryptographicException or UnauthorizedAccessException) { }
        if (a.Clave.Length != 32) a.RenovarClave();
        return a;
    }

    public void RenovarClave()
    {
        Clave = Vinculo.NuevaClave();
        Directory.CreateDirectory(Path.GetDirectoryName(Archivo)!);
        File.WriteAllBytes(Archivo, ProtectedData.Protect(Clave, null, DataProtectionScope.CurrentUser));
    }

    public static bool IniciarConWindows
    {
        get
        {
            using var k = Registry.CurrentUser.OpenSubKey(Arranque);
            return k?.GetValue("ClipPuente") is not null;
        }
        set
        {
            using var k = Registry.CurrentUser.CreateSubKey(Arranque);
            if (value) k.SetValue("ClipPuente", $"\"{Environment.ProcessPath}\" --oculto");
            else k.DeleteValue("ClipPuente", throwOnMissingValue: false);
        }
    }
}
