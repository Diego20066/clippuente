package ec.clippuente;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** Contenido del código QR que muestra el PC. */
final class Vinculo {
    final String nombre;
    final List<String> direcciones;
    final int puerto;
    final byte[] clave;

    private Vinculo(String nombre, List<String> direcciones, int puerto, byte[] clave) {
        this.nombre = nombre;
        this.direcciones = direcciones;
        this.puerto = puerto;
        this.clave = clave;
    }

    /** Devuelve null si el texto no es un código de ClipPuente. */
    static Vinculo leer(String codigo) {
        if (codigo == null) return null;
        String[] p = codigo.trim().split("\\|", -1);
        if (p.length != 5 || !p[0].equals("CLIPPUENTE1")) return null;
        try {
            Base64.Decoder b64 = Base64.getUrlDecoder();
            byte[] clave = b64.decode(p[4]);
            int puerto = Integer.parseInt(p[3]);
            if (clave.length != 32 || puerto < 1 || puerto > 65535) return null;
            return new Vinculo(new String(b64.decode(p[1]), StandardCharsets.UTF_8), Arrays.asList(p[2].split(",")), puerto, clave);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
