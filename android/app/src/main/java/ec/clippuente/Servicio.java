package ec.clippuente;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Mantiene la conexión con el PC mientras la app está vinculada. */
public final class Servicio extends Service {
    private static final String CANAL = "conexion";
    private static final long VIGENCIA = 10 * 60_000;
    private static final Handler pantalla = new Handler(Looper.getMainLooper());

    // Estado compartido con las pantallas. Se protege con «cerrojo».
    private static final Object cerrojo = new Object();
    private static Canal canal;
    private static String pc;                 // nombre del PC conectado, o null
    private static Canal.Mensaje pendiente;   // aún sin confirmar por el PC
    private static long horaPendiente;
    static Runnable alCambiar;                // lo usa Principal, en el hilo de la pantalla

    private volatile boolean activo = true;
    private volatile Network wifi;
    private Thread hilo;
    private ConnectivityManager redes;

    static String conectadoA() { synchronized (cerrojo) { return pc; } }

    static void iniciar(Context c) {
        try { c.startForegroundService(new Intent(c, Servicio.class)); }
        catch (IllegalStateException e) { Log.w("ClipPuente", "Android no permitió iniciar el servicio ahora", e); }
    }

    /**
     * Envía ahora o, si el PC no está, en cuanto vuelva (hasta 10 minutos).
     * No llamar desde el hilo de la pantalla.
     */
    static void enviar(Context c, Canal.Mensaje m) {
        Canal ahora;
        synchronized (cerrojo) {
            pendiente = m;
            horaPendiente = System.currentTimeMillis();
            ahora = canal;
        }
        iniciar(c);
        if (ahora == null) {
            avisar(c, "Se enviará cuando el PC esté conectado");
            return;
        }
        try { ahora.enviar(m.tipo, m.datos); }
        catch (Exception e) { ahora.close(); avisar(c, "Se cortó la conexión; se enviará al volver"); }
    }

    static void avisar(Context c, String texto) {
        Context app = c.getApplicationContext();
        pantalla.post(() -> Toast.makeText(app, texto, Toast.LENGTH_SHORT).show());
    }

    // ------------------------------------------------------------ ciclo de vida

    private final ConnectivityManager.NetworkCallback alCambiarRed = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network n) { wifi = n; reintentarYa(); }
        @Override public void onLost(Network n) {
            if (!n.equals(wifi)) return;
            wifi = null;
            synchronized (cerrojo) { if (canal != null) canal.close(); }
        }
    };
    private final BroadcastReceiver alEncender = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { reintentarYa(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        NotificationChannel ch = new NotificationChannel(CANAL, "Conexión con el PC", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notificacion(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        else startForeground(1, notificacion());

        redes = getSystemService(ConnectivityManager.class);
        redes.registerNetworkCallback(new NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), alCambiarRed);
        registerReceiver(alEncender, new IntentFilter(Intent.ACTION_SCREEN_ON));
        hilo = new Thread(this::mantener, "conexion");
        hilo.start();
    }

    @Override public int onStartCommand(Intent i, int banderas, int id) {
        if (new Ajustes(this).vinculo() == null) { stopSelf(); return START_NOT_STICKY; }
        reintentarYa();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        activo = false;
        redes.unregisterNetworkCallback(alCambiarRed);
        unregisterReceiver(alEncender);
        synchronized (cerrojo) { if (canal != null) canal.close(); }
        hilo.interrupt();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    // ------------------------------------------------------------ conexión

    private final Object espera = new Object();
    private boolean pedidoYa;

    private void reintentarYa() { synchronized (espera) { pedidoYa = true; espera.notifyAll(); } }

    private void mantener() {
        long pausa = 2000;
        while (activo) {
            synchronized (espera) { pedidoYa = false; }
            boolean hubo = false;
            try {
                Vinculo v = new Ajustes(this).vinculo();
                if (v == null) return;
                hubo = conectar(v);
            } catch (Exception | OutOfMemoryError e) {
                Log.i("ClipPuente", "Sin conexión: " + e);
            }
            pausa = hubo ? 1000 : Math.min(pausa * 2, 60_000);
            synchronized (espera) {
                try { if (activo && !pedidoYa) espera.wait(pausa); }
                catch (InterruptedException e) { return; }
            }
        }
    }

    /** Prueba las direcciones conocidas y, si ninguna responde, busca el PC en la red. */
    private boolean conectar(Vinculo v) throws Exception {
        Ajustes a = new Ajustes(this);
        Set<String> direcciones = new LinkedHashSet<>();
        if (a.ultimaDireccion() != null) direcciones.add(a.ultimaDireccion());
        direcciones.addAll(v.direcciones);
        for (String ip : direcciones) if (activo && intentar(v, ip)) return true;
        String hallada = activo ? buscar(v) : null;
        return hallada != null && intentar(v, hallada);
    }

    private boolean intentar(Vinculo v, String ip) {
        Network red = wifi;
        try (Socket s = red != null ? red.getSocketFactory().createSocket() : new Socket()) {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(ip, v.puerto), 2500);
            s.setSoTimeout(8000);
            Canal c = new Canal(s, v.clave);
            c.enviar(Canal.HOLA, (new Ajustes(this).id() + "\n" + Build.MODEL).getBytes(StandardCharsets.UTF_8));
            Canal.Mensaje hola = c.recibir(); // si se puede descifrar, es el PC vinculado
            if (hola.tipo != Canal.HOLA) return false;
            new Ajustes(this).ultimaDireccion(ip);
            atender(s, c, new String(hola.datos, StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            Log.i("ClipPuente", ip + ": " + e);
            return false;
        }
    }

    private void atender(Socket s, Canal c, String nombre) {
        Thread latido = new Thread(() -> {
            try { while (true) { Thread.sleep(25_000); c.enviar(Canal.PING, new byte[0]); } }
            catch (InterruptedException fin) { /* conexión terminada */ }
            catch (Exception e) { c.close(); }
        }, "latido");
        try {
            s.setSoTimeout(60_000);
            Canal.Mensaje falta;
            synchronized (cerrojo) {
                canal = c;
                pc = nombre;
                falta = System.currentTimeMillis() - horaPendiente < VIGENCIA ? pendiente : null;
            }
            anunciar();
            latido.start();
            if (falta != null) c.enviar(falta.tipo, falta.datos);
            while (activo) recibir(c.recibir(), nombre);
        } catch (Exception e) {
            Log.i("ClipPuente", "Conexión terminada: " + e);
        } finally {
            latido.interrupt();
            c.close();
            synchronized (cerrojo) { canal = null; pc = null; }
            anunciar();
        }
    }

    private void recibir(Canal.Mensaje m, String nombre) {
        if (m.tipo == Canal.RECIBIDO) {
            synchronized (cerrojo) { pendiente = null; }
            avisar(this, "Copiado en " + nombre);
        } else if (m.tipo == Canal.TEXTO || m.tipo == Canal.IMAGEN) {
            try {
                Portapapeles.escribir(this, m);
                // Se anota después de escribir: al revés, si la app se abre justo en medio, lo que
                // había antes en el portapapeles parecería nuevo y pisaría lo del PC.
                new Ajustes(this).yaVisto(enAndroid(m));
            } catch (Exception e) {
                Log.w("ClipPuente", "No se pudo copiar lo recibido", e);
            }
        }
    }

    /** Lo recibido tal como se leerá después del portapapeles. */
    private static byte[] enAndroid(Canal.Mensaje m) {
        return m.tipo == Canal.IMAGEN ? m.datos
            : new String(m.datos, StandardCharsets.UTF_8).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
    }

    /** Pregunta por la red dónde está el PC, por si cambió de dirección. Solo él puede contestar bien. */
    private String buscar(Vinculo v) {
        try (DatagramSocket u = new DatagramSocket()) {
            Network red = wifi;
            if (red != null) red.bindSocket(u);
            u.setBroadcast(true);
            byte[] azar = Canal.azar();
            byte[] pregunta = Canal.unir(azar, Canal.derivar(v.clave, "busco", azar));
            byte[] respuesta = Canal.derivar(v.clave, "aqui", azar);
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InterfaceAddress d : n.getInterfaceAddresses()) {
                    InetAddress todos = d.getBroadcast();
                    if (todos == null) continue;
                    try { u.send(new DatagramPacket(pregunta, pregunta.length, todos, v.puerto)); }
                    catch (IOException e) { Log.i("ClipPuente", "Búsqueda en " + n.getName() + ": " + e); }
                }
            }
            u.setSoTimeout(1500);
            for (int i = 0; i < 5; i++) {
                DatagramPacket p = new DatagramPacket(new byte[64], 64);
                u.receive(p);
                if (MessageDigest.isEqual(respuesta, Arrays.copyOf(p.getData(), p.getLength()))) return p.getAddress().getHostAddress();
            }
        } catch (Exception e) {
            Log.i("ClipPuente", "Búsqueda sin respuesta: " + e);
        }
        return null;
    }

    // ------------------------------------------------------------ aviso permanente

    private void anunciar() {
        if (activo) getSystemService(NotificationManager.class).notify(1, notificacion());
        pantalla.post(() -> { if (alCambiar != null) alCambiar.run(); });
    }

    private Notification notificacion() {
        String nombre = conectadoA();
        int f = PendingIntent.FLAG_IMMUTABLE;
        PendingIntent abrir = PendingIntent.getActivity(this, 0, new Intent(this, Principal.class), f);
        PendingIntent enviar = PendingIntent.getActivity(this, 1, new Intent(this, Enviar.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), f);
        return new Notification.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_puente)
            .setColor(getColor(R.color.marca))
            .setContentTitle(nombre == null ? "Buscando el PC…" : "Conectado a " + nombre)
            .setContentIntent(abrir)
            .setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Enviar lo copiado", enviar).build())
            .build();
    }
}
