package ec.clippuente;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Lado teléfono del canal cifrado. El protocolo está explicado en Canal.cs. */
final class Canal implements Closeable {
    static final byte HOLA = 1, TEXTO = 2, IMAGEN = 3, PING = 4, PONG = 5, RECIBIDO = 6;
    static final int MAXIMO = 32 * 1024 * 1024;
    private static final int ETIQUETA = 16;
    private static final byte[] MAGIA = "CPT1".getBytes(StandardCharsets.US_ASCII);

    static final class Mensaje {
        final byte tipo;
        final byte[] datos;
        Mensaje(byte tipo, byte[] datos) { this.tipo = tipo; this.datos = datos; }
    }

    private final Socket socket;
    private final DataInputStream entrada;
    private final OutputStream salida;
    private final SecretKeySpec claveEnvio, claveLlegada;
    private long enviados, recibidos;

    Canal(Socket socket, byte[] clave) throws IOException, GeneralSecurityException {
        this.socket = socket;
        entrada = new DataInputStream(socket.getInputStream());
        salida = socket.getOutputStream();
        byte[] mio = azar();
        salida.write(unir(MAGIA, mio));
        salida.flush();
        byte[] saludo = new byte[20];
        entrada.readFully(saludo);
        if (!Arrays.equals(Arrays.copyOf(saludo, 4), MAGIA)) throw new IOException("No es ClipPuente");
        byte[] suyo = Arrays.copyOfRange(saludo, 4, 20);
        claveEnvio = new SecretKeySpec(derivar(clave, "cliente>servidor", mio, suyo), "AES");
        claveLlegada = new SecretKeySpec(derivar(clave, "servidor>cliente", mio, suyo), "AES");
    }

    static byte[] azar() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return b;
    }

    static byte[] derivar(byte[] clave, String uso, byte[]... partes) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(clave, "HmacSHA256"));
        mac.update(uso.getBytes(StandardCharsets.UTF_8));
        for (byte[] p : partes) mac.update(p);
        return mac.doFinal();
    }

    static byte[] unir(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    synchronized void enviar(byte tipo, byte[] datos) throws IOException, GeneralSecurityException {
        byte[] cabecera = ByteBuffer.allocate(4).putInt(datos.length + 1 + ETIQUETA).array();
        Cipher c = cifrador(Cipher.ENCRYPT_MODE, claveEnvio, enviados++, cabecera);
        byte[] cifrado = c.doFinal(unir(new byte[] {tipo}, datos));
        salida.write(unir(cabecera, cifrado));
        salida.flush();
    }

    Mensaje recibir() throws IOException, GeneralSecurityException {
        byte[] cabecera = new byte[4];
        entrada.readFully(cabecera);
        int largo = ByteBuffer.wrap(cabecera).getInt();
        // Hasta que el primer mensaje demuestre que conoce la clave, no se reserva memoria para él.
        if (largo < 1 + ETIQUETA || largo > (recibidos == 0 ? 1024 : MAXIMO) + 1 + ETIQUETA) throw new IOException("Longitud inválida");
        byte[] cifrado = new byte[largo];
        entrada.readFully(cifrado);
        byte[] claro = cifrador(Cipher.DECRYPT_MODE, claveLlegada, recibidos, cabecera).doFinal(cifrado);
        recibidos++;
        return new Mensaje(claro[0], Arrays.copyOfRange(claro, 1, claro.length));
    }

    private static Cipher cifrador(int modo, SecretKeySpec clave, long numero, byte[] cabecera) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(modo, clave, new GCMParameterSpec(ETIQUETA * 8, ByteBuffer.allocate(12).putInt(0).putLong(numero).array()));
        c.updateAAD(cabecera);
        return c;
    }

    @Override public void close() {
        try { socket.close(); } catch (IOException ignorada) { }
    }
}
