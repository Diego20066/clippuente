# Estado y pendientes

## Probado
Con el programa de Windows ejecutado en Wine y un emulador de Android 10:
- El QR se decodifica bien y el teléfono se vincula escribiendo el código.
- Imagen de ida y vuelta, idéntica píxel a píxel.
- Texto compartido desde el teléfono al PC, con tildes y emojis.
- Reconexión al reiniciar el PC y entrega de lo compartido mientras estaba apagado.
- Rechazo de conexiones sin la clave, mensajes falsos o de tamaño absurdo.

## Falta probar
- [ ] Texto del PC al teléfono: el envío no dio error, pero no se comprobó el contenido recibido.
- [ ] Windows real: firewall, inicio automático, icono junto al reloj, capturas de pantalla e imágenes del Explorador.
- [ ] Teléfono real: escanear con la cámara, ahorro de batería, arranque del teléfono.
- [ ] Android 13 o superior: permiso de avisos, botón de ajustes rápidos y servicio en segundo plano.
- [ ] Búsqueda del PC cuando cambia de dirección (el PC responde bien; falta el teléfono en una red real).
- [ ] Menú «Enviar al PC» sobre texto seleccionado y compartir fotos desde la galería.

## Ideas
- [ ] Pruebas automáticas del canal cifrado entre Java y C#.
- [ ] Historial de lo copiado.
