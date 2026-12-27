package ec.clippuente;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.Switch;
import android.widget.TextView;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

public final class Principal extends Activity {
    private Ajustes ajustes;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.principal);
        ajustes = new Ajustes(this);
        al(R.id.escanear, () -> new IntentIntegrator(this)
            .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            .setPrompt("Apunta al código que muestra ClipPuente en el PC")
            .setOrientationLocked(false).setBeepEnabled(false).initiateScan());
        al(R.id.pegar, this::escribirCodigo);
        al(R.id.enviar, () -> enviarPortapapeles(false));
        al(R.id.anadirBoton, this::anadirBoton);
        al(R.id.bateria, () -> startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        al(R.id.desvincular, () -> new AlertDialog.Builder(this)
            .setMessage("Dejará de compartirse el portapapeles con este PC.")
            .setPositiveButton("Desvincular", (d, w) -> {
                ajustes.desvincular();
                stopService(new Intent(this, Servicio.class));
                mostrar();
            })
            .setNegativeButton("Cancelar", null).show());
        Switch s = findViewById(R.id.alAbrir);
        s.setChecked(ajustes.enviarAlAbrir());
        s.setOnCheckedChangeListener((v, si) -> ajustes.enviarAlAbrir(si));
    }

    private void al(int id, Runnable accion) { findViewById(id).setOnClickListener(v -> accion.run()); }

    @Override protected void onStart() {
        super.onStart();
        Servicio.alCambiar = this::mostrar;
        if (ajustes.vinculo() != null) Servicio.iniciar(this);
        mostrar();
    }

    @Override protected void onStop() {
        Servicio.alCambiar = null;
        super.onStop();
    }

    @Override public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        if (foco && ajustes.vinculo() != null && ajustes.enviarAlAbrir()) enviarPortapapeles(true);
    }

    private void enviarPortapapeles(boolean automatico) {
        ClipData clip = Portapapeles.actual(this);
        if (automatico && (clip == null || Portapapeles.esSensible(clip))) return;
        Context app = getApplicationContext();
        Enviar.enSegundoPlano(app, () -> {
            Canal.Mensaje m = Portapapeles.convertir(app, clip);
            boolean visto = m != null && new Ajustes(app).yaVisto(m.datos);
            return automatico && visto ? null : m;
        }, !automatico, null);
    }

    private void mostrar() {
        Vinculo v = ajustes.vinculo();
        String pc = Servicio.conectadoA();
        TextView estado = findViewById(R.id.estado), detalle = findViewById(R.id.detalle);
        findViewById(R.id.sinVinculo).setVisibility(v == null ? View.VISIBLE : View.GONE);
        findViewById(R.id.conVinculo).setVisibility(v == null ? View.GONE : View.VISIBLE);
        boolean limitada = !getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        findViewById(R.id.bateria).setVisibility(limitada ? View.VISIBLE : View.GONE);
        if (v == null) {
            estado.setText("Vincula tu PC");
            detalle.setText("Abre ClipPuente en el PC y escanea el código que aparece. Los dos deben estar en la misma red Wi-Fi.");
        } else if (pc == null) {
            estado.setText("Buscando " + v.nombre + "…");
            detalle.setText("Comprueba que ClipPuente esté abierto en el PC, que los dos usen la misma red Wi-Fi y que el firewall lo permita.");
        } else {
            estado.setText("Conectado a " + pc);
            detalle.setText("Lo que copies en el PC aparece aquí solo.");
        }
        estado.setTextColor(getColor(v == null ? R.color.tinta : pc == null ? R.color.enlace : R.color.bien));
    }

    private void vincular(String codigo) {
        if (Vinculo.leer(codigo) == null) {
            Servicio.avisar(this, "Ese código no es de ClipPuente");
            return;
        }
        stopService(new Intent(this, Servicio.class));
        ajustes.vincular(codigo);
        Servicio.iniciar(this);
        mostrar();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    private void escribirCodigo() {
        EditText e = new EditText(this);
        e.setHint("CLIPPUENTE1|…");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        FrameLayout marco = new FrameLayout(this);
        int lado = Math.round(20 * getResources().getDisplayMetrics().density);
        marco.setPadding(lado, 0, lado, 0);
        marco.addView(e);
        new AlertDialog.Builder(this).setTitle("Código del PC").setView(marco)
            .setPositiveButton("Vincular", (d, w) -> vincular(e.getText().toString()))
            .setNegativeButton("Cancelar", null).show();
    }

    private void anadirBoton() {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager.class).requestAddTileService(new ComponentName(this, Boton.class), "Enviar al PC",
                Icon.createWithResource(this, R.drawable.ic_puente), getMainExecutor(), r -> { });
        } else {
            new AlertDialog.Builder(this)
                .setMessage("Baja los ajustes rápidos, toca el lápiz para editarlos y arrastra «Enviar al PC» a la zona de arriba.")
                .setPositiveButton("Entendido", null).show();
        }
    }

    @Override protected void onActivityResult(int pedido, int resultado, Intent datos) {
        IntentResult r = IntentIntegrator.parseActivityResult(pedido, resultado, datos);
        if (r == null) super.onActivityResult(pedido, resultado, datos);
        else if (r.getContents() != null) vincular(r.getContents());
    }
}
