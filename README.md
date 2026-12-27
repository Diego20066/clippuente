# ClipPuente

Pasa el portapapeles (texto e imágenes) entre un teléfono Android y un PC con Windows por la red Wi-Fi, sin cuentas ni nube. La conexión va cifrada con AES-256-GCM y la clave solo viaja en el código QR.

- **PC → teléfono:** automático al copiar.
- **Teléfono → PC:** con un toque. Desde Android 10, ninguna app puede leer el portapapeles en segundo plano, así que se envía al abrir la app, con el botón de ajustes rápidos, desde «Compartir» o desde el menú de texto seleccionado.

## Uso

1. Abre `ClipPuente.exe` en el PC y permite el acceso a la red cuando Windows pregunte.
2. Instala la APK en el teléfono, toca «Escanear código del PC» y apunta al QR.

## Compilar

```bash
cd pc/Windows && dotnet publish -c Release -o ../../salida/pc
```

```bash
cd android && gradle assembleRelease
```

Hacen falta .NET 10, JDK 17 o superior, Gradle 8.14 y el SDK de Android 35. Para firmar la APK, pon `firma.jks` y `firma.properties` (`archivo`, `alias`, `clave`) en `android/`. Sin la misma firma, Android no deja actualizar una versión ya instalada.

## Estado

Versión 1.0.0, en pruebas. El avance está en [PENDIENTES.md](PENDIENTES.md).
