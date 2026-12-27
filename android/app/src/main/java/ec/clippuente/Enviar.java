package ec.clippuente;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** Ventana invisible que envía lo compartido, lo seleccionado o lo que hay en el portapapeles. */
public final class Enviar extends Activity {
    private boolean hecho;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (new Ajustes(this).vinculo() == null) {
            startActivity(new Intent(this, Principal.class));
            hecho = true;
            finish();
            return;
        }
        Intent i = getIntent();
        String accion = i.getAction();
        if (Intent.ACTION_PROCESS_TEXT.equals(accion)) {
            CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            procesar(() -> t == null ? null : Portapapeles.texto(t));
        } else if (Intent.ACTION_SEND.equals(accion)) {
            Uri uri = i.getParcelableExtra(Intent.EXTRA_STREAM);
            CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
            Context app = getApplicationContext();
            procesar(() -> {
                Canal.Mensaje m = uri == null ? null : Portapapeles.imagen(app, uri);
                return m != null || t == null ? m : Portapapeles.texto(t);
            });
        }
    }

    /** El portapapeles solo se puede leer cuando la ventana ya tiene el foco. */
    @Override public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        if (!foco || hecho) return;
        ClipData clip = Portapapeles.actual(this);
        Context app = getApplicationContext();
        procesar(() -> {
            Canal.Mensaje m = Portapapeles.convertir(app, clip);
            if (m != null) new Ajustes(app).yaVisto(m.datos);
            return m;
        });
    }

    interface Lectura { Canal.Mensaje leer() throws Exception; }

    private void procesar(Lectura l) {
        hecho = true;
        // La ventana se cierra al terminar de leer: el permiso sobre lo compartido dura lo que ella.
        enSegundoPlano(getApplicationContext(), l, true, () -> runOnUiThread(this::finish));
    }

    static void enSegundoPlano(Context app, Lectura l, boolean avisarFallo, Runnable leido) {
        new Thread(() -> {
            Canal.Mensaje m = null;
            String fallo = null;
            try {
                m = l.leer();
                if (m == null) fallo = "No hay texto ni imagen que enviar";
            } catch (Portapapeles.DemasiadoGrande e) {
                fallo = "Es demasiado grande (máximo 32 MB)";
            } catch (Exception | OutOfMemoryError e) {
                fallo = "No se pudo leer lo copiado";
            }
            if (m != null) Servicio.iniciar(app); // mientras la ventana sigue visible
            if (leido != null) leido.run();
            if (m != null) Servicio.enviar(app, m);
            else if (avisarFallo) Servicio.avisar(app, fallo);
        }, "enviar").start();
    }
}
