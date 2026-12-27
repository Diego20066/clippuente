package ec.clippuente;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.Uri;
import androidx.core.content.FileProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

final class Portapapeles {
    static final class DemasiadoGrande extends IOException { }

    private Portapapeles() { }

    static ClipData actual(Context c) { return c.getSystemService(ClipboardManager.class).getPrimaryClip(); }

    /** Los gestores de contraseñas marcan así lo que no debe mostrarse ni compartirse solo. */
    static boolean esSensible(ClipData clip) {
        ClipDescription d = clip.getDescription();
        return d != null && d.getExtras() != null && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE");
    }

    /** Lee archivos: no llamar desde el hilo de la pantalla. Devuelve null si no hay texto ni imagen. */
    static Canal.Mensaje convertir(Context c, ClipData clip) throws IOException {
        if (clip == null || clip.getItemCount() == 0) return null;
        ClipData.Item item = clip.getItemAt(0);
        if (item.getUri() != null) {
            Canal.Mensaje imagen = imagen(c, item.getUri());
            if (imagen != null) return imagen;
        }
        CharSequence t = item.getText() != null ? item.getText() : item.getUri() != null ? null : item.coerceToText(c);
        return t == null ? null : texto(t);
    }

    static Canal.Mensaje texto(CharSequence t) throws IOException {
        if (t.length() == 0) return null;
        byte[] b = t.toString().getBytes(StandardCharsets.UTF_8);
        if (b.length > Canal.MAXIMO) throw new DemasiadoGrande();
        return new Canal.Mensaje(Canal.TEXTO, b);
    }

    static Canal.Mensaje imagen(Context c, Uri uri) throws IOException {
        // Otra app podría pasar una ruta interna de esta: solo se aceptan contenidos compartidos.
        if (!"content".equals(uri.getScheme())) return null;
        String tipo = c.getContentResolver().getType(uri);
        if (tipo == null || !tipo.startsWith("image/")) return null;
        try (InputStream e = c.getContentResolver().openInputStream(uri)) {
            if (e == null) return null;
            ByteArrayOutputStream s = new ByteArrayOutputStream();
            byte[] trozo = new byte[65536];
            for (int n; (n = e.read(trozo)) > 0; ) {
                if (s.size() + n > Canal.MAXIMO) throw new DemasiadoGrande();
                s.write(trozo, 0, n);
            }
            byte[] datos = s.toByteArray();
            // Windows abre PNG, JPEG, GIF y BMP; lo demás (WebP, HEIC) se convierte.
            if (tipo.equals("image/png") || tipo.equals("image/jpeg") || tipo.equals("image/gif") || tipo.equals("image/bmp"))
                return new Canal.Mensaje(Canal.IMAGEN, datos);
            android.graphics.Bitmap mapa = BitmapFactory.decodeByteArray(datos, 0, datos.length);
            if (mapa == null) return null;
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            mapa.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png);
            if (png.size() > Canal.MAXIMO) throw new DemasiadoGrande();
            return new Canal.Mensaje(Canal.IMAGEN, png.toByteArray());
        } catch (SecurityException sinPermiso) {
            return null;
        }
    }

    /** Escribir sí está permitido en segundo plano. */
    static void escribir(Context c, Canal.Mensaje m) throws IOException {
        ClipData clip;
        if (m.tipo == Canal.TEXTO) {
            clip = ClipData.newPlainText("ClipPuente", new String(m.datos, StandardCharsets.UTF_8).replace("\r\n", "\n"));
        } else {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(m.datos, 0, m.datos.length, o);
            if (o.outMimeType == null) throw new IOException("Imagen no reconocida");
            File carpeta = new File(c.getCacheDir(), "recibido");
            carpeta.mkdirs();
            File[] viejas = carpeta.listFiles();
            if (viejas != null) for (File f : viejas) f.delete();
            File f = new File(carpeta, System.currentTimeMillis() + "." + o.outMimeType.substring(o.outMimeType.indexOf('/') + 1));
            try (FileOutputStream s = new FileOutputStream(f)) { s.write(m.datos); }
            clip = ClipData.newUri(c.getContentResolver(), "ClipPuente", FileProvider.getUriForFile(c, "ec.clippuente.archivos", f));
        }
        c.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
    }
}
