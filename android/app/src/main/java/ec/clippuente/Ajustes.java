package ec.clippuente;

import android.content.Context;
import android.content.SharedPreferences;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.UUID;

/** Preferencias, en el almacenamiento privado de la app y fuera de las copias de seguridad. */
final class Ajustes {
    private final SharedPreferences p;

    Ajustes(Context c) { p = c.getSharedPreferences("clippuente", Context.MODE_PRIVATE); }

    Vinculo vinculo() { return Vinculo.leer(p.getString("codigo", null)); }
    void vincular(String codigo) { p.edit().putString("codigo", codigo).remove("ultima").apply(); }
    void desvincular() { p.edit().remove("codigo").remove("ultima").apply(); }

    String ultimaDireccion() { return p.getString("ultima", null); }
    void ultimaDireccion(String ip) { p.edit().putString("ultima", ip).apply(); }

    boolean enviarAlAbrir() { return p.getBoolean("alAbrir", true); }
    void enviarAlAbrir(boolean si) { p.edit().putBoolean("alAbrir", si).apply(); }

    /**
     * Anota este contenido del portapapeles como tratado y dice si ya lo estaba. Se guarda en disco
     * para que, tras reiniciar, lo antiguo no pise lo que haya en el PC.
     */
    synchronized boolean yaVisto(byte[] datos) {
        try {
            String h = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(datos));
            boolean igual = h.equals(p.getString("visto", null));
            if (!igual) p.edit().putString("visto", h).apply();
            return igual;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    synchronized String id() {
        String id = p.getString("id", null);
        if (id == null) p.edit().putString("id", id = UUID.randomUUID().toString()).apply();
        return id;
    }
}
