# Usa ClipPuente.exe en un Windows de verdad: portapapeles, inicio automático y firewall.
# Uso: pwsh pruebas/windows.ps1 <ClipPuente.exe> <carpeta de capturas>
param([string]$Exe, [string]$Capturas)
$ErrorActionPreference = 'Stop'
Set-Location "$PSScriptRoot/.."
Add-Type -AssemblyName System.Windows.Forms, System.Drawing, System.Security, UIAutomationClient, UIAutomationTypes
Add-Type -Namespace W -Name Api -MemberDefinition '[DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);'
New-Item -ItemType Directory -Force $Capturas, tmp-prueba | Out-Null
$script:fallos = 0

function Comprobar($que, [bool]$bien) {
    Write-Host ($(if ($bien) { 'OK    ' } else { $script:fallos++; 'FALLO ' }) + $que)
}
function Esperar([scriptblock]$cond, $segundos = 15) {
    $fin = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $fin) { if (& $cond) { return $true }; Start-Sleep -Milliseconds 300 }
    return $false
}
function Foto($nombre) {
    $r = [Windows.Forms.Screen]::PrimaryScreen.Bounds
    $b = [Drawing.Bitmap]::new($r.Width, $r.Height)
    [Drawing.Graphics]::FromImage($b).CopyFromScreen($r.Location, [Drawing.Point]::Empty, $r.Size)
    $b.Save("$Capturas/$nombre.png")
}
function Ventana { # la del programa, incluidos sus avisos
    $c = [Windows.Automation.PropertyCondition]::new([Windows.Automation.AutomationElement]::ProcessIdProperty, $app.Id)
    [Windows.Automation.AutomationElement]::RootElement.FindAll('Children', $c)
}
function Pulsar($texto) {
    $c = [Windows.Automation.PropertyCondition]::new([Windows.Automation.AutomationElement]::NameProperty, $texto)
    foreach ($v in Ventana) {
        $e = $v.FindFirst('Descendants', $c)
        if ($e) { [W.Api]::PostMessage([IntPtr]$e.Current.NativeWindowHandle, 0xF5, 0, 0) | Out-Null; return $true }
    }
    return $false
}
function Cliente { java '-Dfile.encoding=UTF-8' -cp tmp-prueba/java ec.clippuente.PruebaCanal @args }
function Recibir([string]$archivo, [scriptblock]$copiar) {
    Remove-Item $archivo, tmp-prueba/oido.txt -ErrorAction Ignore
    $j = Start-Process java -ArgumentList '-cp', 'tmp-prueba/java', 'ec.clippuente.PruebaCanal', 'recibir', "`"$codigo`"", $archivo `
        -RedirectStandardOutput tmp-prueba/oido.txt -NoNewWindow -PassThru
    Esperar { (Get-Content tmp-prueba/oido.txt -ErrorAction Ignore) -match 'escuchando' } | Out-Null
    & $copiar
    $j.WaitForExit(20000) | Out-Null
    return Test-Path $archivo
}

$J = 'android/app/src/main/java/ec/clippuente'
javac -encoding UTF-8 -d tmp-prueba/java "$J/Canal.java" "$J/Vinculo.java" pruebas/PruebaCanal.java

$app = Start-Process $Exe -PassThru
$archivoClave = "$env:APPDATA/ClipPuente/clave.bin"
Comprobar 'arranca y muestra la ventana' (Esperar { (Test-Path $archivoClave) -and (Ventana).Count -gt 0 } 40)
$clave = [Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($archivoClave), $null, 'CurrentUser')
$codigo = 'CLIPPUENTE1|UEM|127.0.0.1|48215|' + [Convert]::ToBase64String($clave).TrimEnd('=').Replace('+', '-').Replace('/', '_')
Start-Sleep 2
Foto '1-ventana'

[IO.File]::WriteAllText("$PWD/tmp-prueba/t.txt", "Desde el teléfono: ñ € 😀`nsegunda línea")
Cliente enviar $codigo texto tmp-prueba/t.txt
Comprobar 'texto del teléfono al portapapeles de Windows' (Esperar { (Get-Clipboard -Raw) -ceq "Desde el teléfono: ñ € 😀`r`nsegunda línea" })

$b = [Drawing.Bitmap]::new(300, 200); [Drawing.Graphics]::FromImage($b).Clear([Drawing.Color]::FromArgb(37, 84, 214)); $b.Save("$PWD/tmp-prueba/i.png")
Cliente enviar $codigo imagen tmp-prueba/i.png
Comprobar 'imagen del teléfono al portapapeles de Windows' (Esperar {
    $i = [Windows.Forms.Clipboard]::GetImage(); $i -and $i.Width -eq 300 -and $i.Height -eq 200 -and $i.GetPixel(150, 100).ToArgb() -eq $b.GetPixel(150, 100).ToArgb() })
Foto '2-recibido'

$llego = Recibir 'tmp-prueba/r.txt' { Set-Clipboard "Copiado en Windows: ñ € 😀" }
Comprobar 'texto copiado en Windows al teléfono' ($llego -and [IO.File]::ReadAllText("$PWD/tmp-prueba/r.txt") -ceq "Copiado en Windows: ñ € 😀")

function EsLaImagen($ruta) { $i = [Drawing.Image]::FromFile("$PWD/$ruta"); $i.Width -eq 300 -and $i.Height -eq 200 -and $i.GetPixel(9, 9).ToArgb() -eq $b.GetPixel(9, 9).ToArgb() }
# Como la copia una captura de pantalla (solo mapa de bits)
Set-Clipboard 'nada'; Start-Sleep 1
$llego = Recibir 'tmp-prueba/r0.bin' { } # recoge «nada», que aún no se había entregado a este cliente
$llego = Recibir 'tmp-prueba/r1.png' { [Windows.Forms.Clipboard]::SetImage($b) }
Comprobar 'captura de pantalla al teléfono' ($llego -and (EsLaImagen 'tmp-prueba/r1.png'))
$llego = Recibir 'tmp-prueba/r2.png' {
    $verde = [Drawing.Bitmap]::new(300, 200); [Drawing.Graphics]::FromImage($verde).Clear([Drawing.Color]::Green); $verde.Save("$PWD/tmp-prueba/v.png")
    $lista = [Collections.Specialized.StringCollection]::new(); $null = $lista.Add("$PWD\tmp-prueba\v.png")
    [Windows.Forms.Clipboard]::SetFileDropList($lista) }
Comprobar 'archivo de imagen copiado en el Explorador al teléfono' ($llego -and (Get-FileHash tmp-prueba/r2.png).Hash -eq (Get-FileHash tmp-prueba/v.png).Hash)

$llego = Recibir 'tmp-prueba/r3.txt' {
    $d = [Windows.Forms.DataObject]::new([Windows.Forms.DataFormats]::UnicodeText, 'contraseña-secreta')
    $d.SetData('ExcludeClipboardContentFromMonitorProcessing', [IO.MemoryStream]::new([byte[]](0, 0, 0, 0)))
    [Windows.Forms.Clipboard]::SetDataObject($d, $true); Start-Sleep 2
    Set-Clipboard 'después' }
Comprobar 'lo copiado de un gestor de contraseñas no se envía' ($llego -and [IO.File]::ReadAllText("$PWD/tmp-prueba/r3.txt") -ceq 'después')

$run = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run'
$null = Pulsar 'Abrir al encender el PC'
Comprobar 'inicio automático: se activa' (Esperar { (Get-ItemProperty $run).ClipPuente -like '*ClipPuente.exe" --oculto' })
$null = Pulsar 'Abrir al encender el PC'
Comprobar 'inicio automático: se quita' (Esperar { -not (Get-ItemProperty $run).ClipPuente })

$null = Pulsar '¿No conecta? Permitir en el firewall'
Comprobar 'el botón crea la regla del firewall' (Esperar { (netsh advfirewall firewall show rule name=ClipPuente verbose) -match 'ClipPuente\.exe' } 25)
Start-Sleep 2; Foto '3-firewall'
$null = Pulsar 'Aceptar'; $null = Pulsar 'OK'

Start-Sleep 1
$otro = Start-Process $Exe -PassThru
Comprobar 'abrirlo dos veces no duplica el programa' ($otro.WaitForExit(20000) -and -not $app.HasExited)
$app.Kill(); $app.WaitForExit()
$app = Start-Process $Exe -ArgumentList '--oculto' -PassThru
Start-Sleep 6
Comprobar 'arranca oculto con la misma clave' (-not $app.HasExited -and $app.MainWindowHandle -eq 0)
[IO.File]::WriteAllText("$PWD/tmp-prueba/t.txt", 'oculto'); Cliente enviar $codigo texto tmp-prueba/t.txt
Comprobar 'oculto también recibe' (Esperar { (Get-Clipboard -Raw) -ceq 'oculto' })
$app.Kill()
Write-Host "$script:fallos fallos"
exit $script:fallos
