package ec.clippuente;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

/**
 * Comprueba el código real del teléfono (Canal.java y Vinculo.java) contra el del PC.
 *   eco &lt;código&gt;                      contra pc/Pruebas, que devuelve todo lo que recibe
 *   enviar &lt;código&gt; texto|imagen &lt;archivo&gt;   envía a ClipPuente.exe y espera su confirmación
 *   recibir &lt;código&gt; &lt;archivo&gt;       guarda lo siguiente que reparta ClipPuente.exe
 */
public final class PruebaCanal {
    private static int fallos;

    public static void main(String[] a) throws Exception {
        Vinculo v = Vinculo.leer(a[1]);
        if (v == null) throw new IllegalArgumentException("código ilegible: " + a[1]);
        switch (a[0]) {
            case "eco": eco(v); break;
            case "enviar": {
                Canal c = conectar(v, v.clave, "prueba-envio");
                c.enviar(a[2].equals("texto") ? Canal.TEXTO : Canal.IMAGEN, Files.readAllBytes(Path.of(a[3])));
                while (c.recibir().tipo != Canal.RECIBIDO) { /* puede llegar antes lo último copiado en el PC */ }
                c.close();
                break;
            }
            case "recibir": {
                Canal c = conectar(v, v.clave, "prueba-recepcion");
                System.out.println("escuchando");
                Canal.Mensaje m = c.recibir();
                Files.write(Path.of(a[2]), m.datos);
                System.out.println("tipo " + m.tipo + ", " + m.datos.length + " bytes");
                c.close();
                break;
            }
            default: throw new IllegalArgumentException(a[0]);
        }
        if (fallos > 0) System.exit(1);
    }

    private static Canal conectar(Vinculo v, byte[] clave, String id) throws Exception {
        Socket s = new Socket("127.0.0.1", v.puerto);
        s.setSoTimeout(20_000);
        Canal c = new Canal(s, clave);
        c.enviar(Canal.HOLA, (id + "\nTeléfono de prueba").getBytes(StandardCharsets.UTF_8));
        if (c.recibir().tipo != Canal.HOLA) throw new IOException("saludo inesperado");
        return c;
    }

    private static void eco(Vinculo v) throws Exception {
        comprobar("los códigos ajenos se rechazan", Vinculo.leer("https://example.com") == null
            && Vinculo.leer("CLIPPUENTE1|eA|1.2.3.4|99999|" + "A".repeat(43)) == null && Vinculo.leer(null) == null);

        Canal c = conectar(v, v.clave, "eco");
        ida(c, "texto con tildes y emojis", Canal.TEXTO, "ñandú € 😀\nsegunda línea".getBytes(StandardCharsets.UTF_8));
        ida(c, "imagen de 5 MB", Canal.IMAGEN, azar(5 * 1024 * 1024));
        ida(c, "el máximo, 32 MB", Canal.IMAGEN, azar(Canal.MAXIMO));
        for (int i = 0; i < 200; i++) {
            byte[] t = ("mensaje " + i).getBytes(StandardCharsets.UTF_8);
            if (!vuelve(c, Canal.TEXTO, t)) { comprobar("200 mensajes seguidos", false); break; }
            if (i == 199) comprobar("200 mensajes seguidos", true);
        }
        c.enviar(Canal.PING, new byte[0]);
        comprobar("responde al latido", c.recibir().tipo == Canal.PONG);
        c.close();

        byte[] otra = v.clave.clone();
        otra[0] ^= 1;
        boolean entro = true;
        try { conectar(v, otra, "intruso"); } catch (Exception e) { entro = false; }
        comprobar("sin la clave no se entra", !entro);

        comprobar("la búsqueda contesta a quien tiene la clave", buscar(v, v.clave));
        comprobar("la búsqueda ignora a quien no la tiene", !buscar(v, otra));
        comprobar("sigue atendiendo después de los rechazos", vuelve(conectar(v, v.clave, "otro"), Canal.TEXTO, new byte[] {'x'}));
    }

    private static void ida(Canal c, String que, byte tipo, byte[] datos) throws Exception { comprobar(que, vuelve(c, tipo, datos)); }

    /** Envía y espera el eco idéntico y la confirmación, que pueden llegar en cualquier orden. */
    private static boolean vuelve(Canal c, byte tipo, byte[] datos) throws Exception {
        c.enviar(tipo, datos);
        boolean eco = false, recibido = false;
        while (!eco || !recibido) {
            Canal.Mensaje m = c.recibir();
            if (m.tipo == Canal.RECIBIDO) recibido = true;
            else if (m.tipo == tipo && Arrays.equals(m.datos, datos)) eco = true;
            else if (!recibido && !eco && m.tipo == Canal.TEXTO) continue; // lo último repartido antes de conectar
            else return false;
        }
        return true;
    }

    private static boolean buscar(Vinculo v, byte[] clave) throws Exception {
        try (DatagramSocket u = new DatagramSocket()) {
            u.setSoTimeout(1500);
            byte[] azar = Canal.azar();
            byte[] p = Canal.unir(azar, Canal.derivar(clave, "busco", azar));
            u.send(new DatagramPacket(p, p.length, InetAddress.getByName("127.0.0.1"), v.puerto));
            DatagramPacket r = new DatagramPacket(new byte[64], 64);
            u.receive(r);
            return Arrays.equals(Canal.derivar(v.clave, "aqui", azar), Arrays.copyOf(r.getData(), r.getLength()));
        } catch (java.net.SocketTimeoutException e) {
            return false;
        }
    }

    private static byte[] azar(int n) {
        byte[] b = new byte[n];
        new Random(7).nextBytes(b);
        return b;
    }

    private static void comprobar(String que, boolean bien) {
        System.out.println((bien ? "OK    " : "FALLO ") + que);
        if (!bien) fallos++;
    }
}
