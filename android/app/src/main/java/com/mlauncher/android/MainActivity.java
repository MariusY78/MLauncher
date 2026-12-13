package com.mlauncher.android;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;

/**
 * Prueba 1 de MLauncher para Android: solo comprueba que Fortnite 10.30 arranque dentro de MLauncher.
 * (El diseño de verdad, Discord, amigos y crossplay van después.)
 */
public class MainActivity extends Activity {
    static final String VERSION = "10.30";
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 64, 48, 48);
        root.setBackgroundColor(Color.rgb(5, 5, 6));

        TextView title = new TextView(this);
        title.setText("MLauncher");
        title.setTextColor(Color.WHITE);
        title.setTextSize(32);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        File dir = Builds.externalDir(this, VERSION);
        dir.mkdirs();
        try (FileWriter w = new FileWriter(new File(dir, "LEEME.txt"))) {
            w.write("Copia aquí el APK de Fortnite " + VERSION + " y su carpeta FortniteGame.\n");
        } catch (Exception ignored) {}
        MediaScannerConnection.scanFile(this, new String[] { new File(dir, "LEEME.txt").getPath() }, null, null);

        TextView help = new TextView(this);
        help.setTextColor(Color.rgb(200, 200, 200));
        help.setTextSize(15);
        help.setText("Prueba 1: ¿arranca Fortnite " + VERSION + " dentro de MLauncher?\n\n"
                + "1. Conecta el celular a la PC por USB (Transferir archivos).\n"
                + "2. Copia el APK de " + VERSION + " y la carpeta FortniteGame a:\n   "
                + dir.getAbsolutePath().replace("/storage/emulated/0/", "Teléfono/") + "\n"
                + "3. Pulsa ABRIR " + VERSION + ".\n"
                + "4. Pase lo que pase, regresa aquí y pulsa VER REGISTRO.");
        root.addView(help);

        Button open = button("ABRIR " + VERSION);
        open.setOnClickListener(v -> openGame());
        root.addView(open);

        Button log = button("VER REGISTRO");
        log.setOnClickListener(v -> showLog());
        root.addView(log);

        status = new TextView(this);
        status.setTextColor(Color.rgb(255, 213, 79));
        status.setTextSize(13);
        status.setTypeface(Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(status);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        status.setText(Builds.findSourceApk(this, VERSION) != null ? "APK encontrado." : "Todavía no hay APK en la carpeta.");
    }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 24;
        b.setLayoutParams(lp);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private void say(String text) { runOnUiThread(() -> status.setText(text)); }

    private void openGame() {
        new Thread(() -> {
            try {
                Builds.prepare(this, VERSION, this::say);
                say("Abriendo Fortnite " + VERSION + "...");
                Intent i = new Intent();
                i.setClassName(getPackageName(), "com.epicgames.ue4.GameActivity");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Throwable t) {
                say("Error: " + t);
            }
        }).start();
    }

    private void showLog() {
        File f = new File(Builds.externalDir(this, VERSION), "registro-juego.txt");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line; int n = 0;
            java.util.ArrayDeque<String> last = new java.util.ArrayDeque<>();
            while ((line = r.readLine()) != null) { last.add(line); if (last.size() > 120) last.removeFirst(); n++; }
            sb.append(n).append(" líneas; las últimas:\n\n");
            for (String l : last) sb.append(l).append('\n');
        } catch (Exception e) {
            sb.append("Sin registro todavía (").append(f.getPath()).append(")");
        }
        status.setText(sb.toString());
    }
}
