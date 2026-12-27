#!/usr/bin/env python3
"""Usa la app en un emulador como lo haría una persona, contra el servidor de pc/Pruebas.

Uso: android.py <apk> <ClipPuente.Pruebas.dll> <carpeta de capturas>
LENTITUD=5 multiplica las esperas en emuladores sin aceleración.
"""
import os, re, secrets, subprocess, sys, threading, time
from pathlib import Path

APK, DLL, CAPTURAS = sys.argv[1], sys.argv[2], Path(sys.argv[3])
CAPTURAS.mkdir(parents=True, exist_ok=True)
LENTO = float(os.environ.get('LENTITUD', 1))
PUERTO, CLAVE = 48215, secrets.token_hex(32)
APP = 'ec.clippuente'
fallos = []


def adb(*a, **k):
    return subprocess.run(['adb', *a], capture_output=True, timeout=120 * LENTO, **k).stdout.decode(errors='replace')


def sh(orden): return adb('shell', orden)


class Servidor:
    def __init__(self):
        self.lineas = []
        self.p = subprocess.Popen(['dotnet', DLL, str(PUERTO), CLAVE], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        threading.Thread(target=self._leer, daemon=True).start()
        self.espera('CLIPPUENTE1', 10)

    def _leer(self):
        for l in self.p.stdout:
            self.lineas.append(l.decode().rstrip())

    def codigo(self):
        partes = next(l for l in self.lineas if l.startswith('CLIPPUENTE1')).split('|')
        partes[2] = '10.0.2.2'  # así ve el emulador a la máquina que lo ejecuta
        return '|'.join(partes)

    def copiar(self, texto):
        self.p.stdin.write((texto + '\n').encode())
        self.p.stdin.flush()

    def marca(self): return len(self.lineas)

    def espera(self, texto, segundos=15, desde=0):
        fin = time.time() + segundos * LENTO
        while time.time() < fin:
            if any(texto in l for l in self.lineas[desde:]): return True
            time.sleep(0.2)
        return False

    def apagar(self):
        self.p.kill()
        self.p.wait()


def nodos():
    for _ in range(5):
        x = sh('uiautomator dump /sdcard/u.xml >/dev/null 2>&1; cat /sdcard/u.xml')
        if '<node' in x: return re.findall(r'<node [^>]+>', x)
        time.sleep(LENTO)
    return []


def buscar(*pistas, segundos=12):
    """Primer elemento que contenga alguna pista; espera a que aparezca."""
    fin = time.time() + segundos * LENTO
    while True:
        for n in nodos():
            if any(p in n for p in pistas): return n
        if time.time() > fin: return None
        time.sleep(0.3)


def tocar(*pistas, **k):
    n = buscar(*pistas, **k)
    if not n: raise AssertionError(f'no aparece {pistas}')
    a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
    sh(f'input tap {(a + c) // 2} {(b + d) // 2}')
    time.sleep(0.7 * LENTO)


def foto(nombre):
    datos = subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout
    (CAPTURAS / f'{nombre}.png').write_bytes(datos)


def abrir():
    sh(f'am start -W -n {APP}/.Principal')
    time.sleep(1.5 * LENTO)


def paso(nombre):
    def deco(f):
        try:
            f()
            print('OK   ', nombre, flush=True)
        except Exception as e:
            fallos.append(nombre)
            print('FALLO', nombre, '->', e, flush=True)
            foto('fallo-' + re.sub(r'\W+', '-', nombre))
            print('      servidor:', servidor.lineas[-4:], flush=True)
            print(sh(f'logcat -d -s ClipPuente AndroidRuntime:E | tail -15'), flush=True)
    return deco


def exigir(condicion, mensaje):
    if not condicion: raise AssertionError(mensaje)


sdk = int(sh('getprop ro.build.version.sdk') or 0)
print('Android API', sdk, flush=True)
sh('settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0')
adb('uninstall', APP)
exigir('Success' in adb('install', APK), 'no se pudo instalar la APK')
servidor = Servidor()


@paso('abre y muestra cómo vincular')
def _():
    abrir()
    exigir(buscar('Vincula tu PC'), 'falta la pantalla inicial')
    foto('1-inicio')


@paso('el lector de QR pide la cámara y se abre')
def _():
    tocar('Escanear código del PC')
    if buscar('permission_allow', segundos=6): tocar('permission_allow_foreground_only_button', 'permission_allow_button')
    exigir('CaptureActivity' in sh('dumpsys activity activities | grep -i resumed'), 'no se abrió el lector')
    foto('2-lector')
    sh('input keyevent BACK')
    time.sleep(LENTO)


@paso('se vincula escribiendo el código')
def _():
    tocar('Escribir el código')
    tocar('android.widget.EditText')
    codigo = servidor.codigo()
    for i in range(0, len(codigo), 30): sh(f"input text '{codigo[i:i + 30]}'")
    time.sleep(LENTO)
    foto('3-codigo')
    tocar('text="Vincular"', 'text="VINCULAR"')
    if sdk >= 33: tocar('permission_allow_button')
    exigir(servidor.espera('conectados: '), 'el PC no vio llegar al teléfono')
    exigir(buscar('Conectado a PC de prueba'), 'la app no muestra la conexión')
    foto('4-conectado')


@paso('del PC al teléfono en segundo plano, y no lo devuelve al abrir la app')
def _():
    sh('input keyevent HOME')
    time.sleep(LENTO)
    servidor.copiar('Copiado en el PC: ñandú € 1')
    time.sleep(3 * LENTO)
    m = servidor.marca()
    abrir()
    time.sleep(2 * LENTO)
    exigir(not servidor.espera('->', 1, m), 'devolvió al PC lo que acababa de recibir')
    tocar('Enviar lo copiado al PC')
    exigir(servidor.espera('-> Texto', 10, m) and servidor.espera('Copiado en el PC: ñandú € 1', 1, m), 'el portapapeles del teléfono no tenía el texto')


@paso('compartir texto')
def _():
    m = servidor.marca()
    sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'enlace-compartido' -n {APP}/.Enviar")
    exigir(servidor.espera('enlace-compartido', 15, m), 'no llegó')


@paso('«Enviar al PC» sobre texto seleccionado')
def _():
    m = servidor.marca()
    sh(f"am start -a android.intent.action.PROCESS_TEXT -t text/plain --es android.intent.extra.PROCESS_TEXT 'texto-seleccionado' -n {APP}/.Enviar")
    exigir(servidor.espera('texto-seleccionado', 15, m), 'no llegó')
    exigir('Enviar' in sh(f'cmd package query-activities --brief -a android.intent.action.PROCESS_TEXT -t text/plain'), 'no aparece en el menú de selección')


@paso('compartir una foto y tenerla en el portapapeles')
def _():
    foto('foto')
    adb('push', str(CAPTURAS / 'foto.png'), '/sdcard/Pictures/prueba.png')
    sh('am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/prueba.png')
    time.sleep(4 * LENTO)
    fila = sh('content query --uri content://media/external/images/media --projection _id:_display_name')
    ids = re.findall(r'_id=(\d+), _display_name=prueba', fila)
    exigir(ids, 'la galería no registró la foto: ' + fila[:200])
    uri = f'content://media/external/images/media/{ids[-1]}'
    tam = (CAPTURAS / 'foto.png').stat().st_size
    m = servidor.marca()
    sh(f'am start -a android.intent.action.SEND -t image/png -d {uri} --eu android.intent.extra.STREAM {uri} --grant-read-uri-permission -n {APP}/.Enviar')
    exigir(servidor.espera(f'-> Imagen {tam}', 20, m), 'no llegó la foto completa')
    exigir(not servidor.espera('-> Texto', 3, m), 'reenvió el texto antiguo al volver a la app')
    time.sleep(LENTO)  # el servidor la devuelve y queda en el portapapeles del teléfono
    m = servidor.marca()
    abrir()
    tocar('Enviar lo copiado al PC')
    exigir(servidor.espera(f'-> Imagen {tam}', 20, m), 'la imagen no quedó en el portapapeles')


@paso('botón de ajustes rápidos')
def _():
    servidor.copiar('para el botón')
    time.sleep(2 * LENTO)
    sh('input keyevent HOME')
    sh(f'cmd statusbar add-tile {APP}/.Boton')
    time.sleep(3 * LENTO)
    m = servidor.marca()
    sh(f'cmd statusbar click-tile {APP}/.Boton')
    exigir(servidor.espera('para el botón', 15, m), 'no envió el portapapeles')


@paso('entrega al volver lo compartido con el PC apagado')
def _():
    global servidor
    servidor.apagar()
    time.sleep(2 * LENTO)
    sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'pendiente' -n {APP}/.Enviar")
    time.sleep(3 * LENTO)
    servidor = Servidor()
    sh('input keyevent SLEEP; sleep 1; input keyevent WAKEUP; wm dismiss-keyguard')
    exigir(servidor.espera('pendiente', 60), 'no llegó al reconectar')


@paso('se conecta sola al reiniciar el teléfono')
def _():
    if os.environ.get('SIN_REINICIO'): return
    m = servidor.marca()
    adb('reboot')
    time.sleep(15)
    adb('wait-for-device')
    # El desbloqueo no hace falta: el emulador no tiene PIN.
    exigir(servidor.espera('conectados: ', 240, m + 1), 'no volvió a conectarse')


@paso('desvincular')
def _():
    sh('input keyevent WAKEUP; wm dismiss-keyguard')
    abrir()
    for _ in range(2): sh('input swipe 300 900 300 200 200')
    tocar('Desvincular este PC')
    tocar('text="Desvincular"', 'text="DESVINCULAR"')
    exigir(buscar('Vincula tu PC'), 'sigue vinculada')
    fin = time.time() + 8 * LENTO
    while '/.Servicio' in sh(f'dumpsys activity services {APP} | grep ServiceRecord'):
        exigir(time.time() < fin, 'el servicio sigue activo')


@paso('sin cierres inesperados')
def _():
    exigir(APP not in sh('logcat -b crash -d'), 'hubo un cierre:\n' + sh('logcat -b crash -d')[-3000:])


servidor.apagar()
print(f'{len(fallos)} fallos', fallos)
sys.exit(bool(fallos))
