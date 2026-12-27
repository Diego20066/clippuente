package ec.clippuente;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class Arranque extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (new Ajustes(c).vinculo() != null) Servicio.iniciar(c);
    }
}
