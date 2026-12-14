package com.mlauncher.android;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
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
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Prueba 1 de MLauncher para Android: solo comprueba que Fortnite 10.30 arranque dentro de MLauncher.
 * (El diseño de verdad, Discord, amigos y crossplay van después.)
 */
public class MainActivity extends Activity {
    static final String VERSION = "10.30";
    static final int PICK_FOLDER = 1030;
    private TextView status;
    private android.widget.EditText host, code;

    // ---------- Cuenta: Discord -> backend del anfitrión (Mongo) ----------
    private File sessionFile() { return new File(getFilesDir(), "sesion.txt"); }   // "token nombre"

    private static String base(String ip) {
        String b = ip.startsWith("http") ? ip : "http://" + ip;
        return b.indexOf(':', 7) < 0 ? b + ":3551" : b;
    }

    /** Petición JSON al backend; lanza IOException con el "message" del backend si falla. */
    private static org.json.JSONObject http(String method, String url, String body, String bearer) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestMethod(method);
        if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (java.io.OutputStream o = c.getOutputStream()) { o.write(body.getBytes("UTF-8")); }
        }
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) try (BufferedReader r = new BufferedReader(new java.io.InputStreamReader(in, "UTF-8"))) {
            String l; while ((l = r.readLine()) != null) sb.append(l);
        }
        org.json.JSONObject j;
        try { j = new org.json.JSONObject(sb.length() == 0 ? "{}" : sb.toString()); } catch (Exception e) { j = new org.json.JSONObject(); }
        if (code >= 400) throw new java.io.IOException(j.optString("message", "HTTP " + code));
        return j;
    }

    private void loginDiscord() {
        String ip = host.getText().toString().trim();
        if (ip.isEmpty()) { say("Primero escribe la IP de ZeroTier de tu PC."); return; }
        String b = base(ip);
        new Thread(() -> {
            try {
                org.json.JSONObject start = http("POST", b + "/online/discord/start", "{}", null);
                String state = start.getString("state");
                String url = start.getString("url");
                runOnUiThread(() -> showDiscord(b, state, url));
            } catch (Exception e) {
                say("No se pudo iniciar Discord: " + e.getMessage());
            }
        }).start();
    }

    /** Discord en una ventana dentro de la app: su redirect apunta a 127.0.0.1 (la PC), así que se atrapa aquí. */
    private void showDiscord(String b, String state, String url) {
        android.webkit.WebView web = new android.webkit.WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        // La ventana del diálogo mide 0 de alto si el WebView no tiene tamaño fijo: se le da el 80 % de la pantalla.
        int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.8f);
        web.setLayoutParams(new android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, h));
        web.setMinimumHeight(h);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.addView(web, new android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, h));
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this).setView(box).setNegativeButton("Cancelar", null).create();
        web.setWebChromeClient(new android.webkit.WebChromeClient());
        final boolean[] done = { false };
        web.setWebViewClient(new android.webkit.WebViewClient() {
            private boolean check(String u) {
                if (done[0] || u == null || !u.contains("/online/discord/callback")) return false;
                done[0] = true;
                dlg.dismiss();
                finishDiscord(b, state, Uri.parse(u));
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest r) { return check(r.getUrl().toString()); }
            @Override public void onPageStarted(android.webkit.WebView v, String u, android.graphics.Bitmap f) { if (check(u)) v.stopLoading(); }
        });
        web.loadUrl(url);
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            // Sin esto el teclado no sale al escribir en la página de Discord.
            dlg.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        }
        web.requestFocus();
        say("Inicia sesión con Discord y pulsa Autorizar.");
    }

    private void finishDiscord(String b, String state, Uri back) {
        new Thread(() -> {
            try {
                String frag = back.getEncodedFragment();
                if (frag != null && frag.contains("access_token=")) {
                    Uri f = Uri.parse("x://y?" + frag);
                    org.json.JSONObject body = new org.json.JSONObject().put("state", state).put("access_token", f.getQueryParameter("access_token"));
                    http("POST", b + "/online/discord/token", body.toString(), null);
                } else if (back.getQueryParameter("code") != null) {
                    // Backend con Client Secret: el código se canjea en la PC.
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(b + "/online/discord/callback?code="
                            + Uri.encode(back.getQueryParameter("code")) + "&state=" + Uri.encode(state)).openConnection();
                    c.getResponseCode();
                    c.disconnect();
                } else {
                    say("Discord canceló el inicio de sesión.");
                    return;
                }
                for (int i = 0; i < 30; i++) {
                    org.json.JSONObject p = http("GET", b + "/online/discord/poll?state=" + Uri.encode(state), null, null);
                    String st = p.optString("status");
                    if ("waiting".equals(st)) { Thread.sleep(1000); continue; }
                    if ("ok".equals(st)) { saveSession(p); return; }
                    if ("needsName".equals(st)) { runOnUiThread(() -> askName(b, p.optString("ticket"), p.optString("suggested"))); return; }
                    say(p.optString("message", "No se pudo iniciar sesión."));
                    return;
                }
                say("Discord tardó demasiado. Inténtalo otra vez.");
            } catch (Exception e) {
                say("No se pudo iniciar sesión: " + e.getMessage());
            }
        }).start();
    }

    private void askName(String b, String ticket, String suggested) {
        android.widget.EditText name = field("Tu nombre en Fortnite (3 a 16)", suggested);
        new android.app.AlertDialog.Builder(this).setTitle("Elige tu nombre").setView(name)
                .setPositiveButton("CREAR CUENTA", (d, w) -> new Thread(() -> {
                    try {
                        org.json.JSONObject body = new org.json.JSONObject().put("ticket", ticket).put("name", name.getText().toString().trim());
                        saveSession(http("POST", b + "/online/claim-name", body.toString(), null));
                    } catch (Exception e) {
                        say("No se pudo crear la cuenta: " + e.getMessage());
                    }
                }).start()).show();
    }

    private void saveSession(org.json.JSONObject s) throws Exception {
        Builds.write(sessionFile(), s.getString("token") + " " + s.optString("username"));
        say("Sesión iniciada: " + s.optString("username") + ". Ya puedes pulsar ABRIR 10.30.");
    }

    /** null si el backend contesta; si no, un mensaje con la causa más probable. */
    private String probeBackend(String ip) {
        String base = ip.startsWith("http") ? ip : "http://" + ip;
        if (base.indexOf(':', 7) < 0) base += ":3551";
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(base + "/lightswitch/api/service/bulk/status?serviceId=Fortnite").openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            int code = c.getResponseCode();
            c.disconnect();
            if (code == 403) return "Tu PC rechazó al celular (403). Revisa que la IP sea la de ZeroTier.";
            return null;   // cualquier otra respuesta = el backend está ahí
        } catch (java.net.SocketTimeoutException e) {
            return "NO LLEGA A TU PC (" + base + "): tiempo agotado.\n"
                    + "- ¿ZeroTier está activado en el celular y en la PC?\n"
                    + "- En la PC abre MLauncher > Amigos > Hospedar una vez (abre el puerto 3551 en el firewall).";
        } catch (java.net.ConnectException e) {
            return "Tu PC respondió pero el backend no está corriendo en " + base + ". Abre MLauncher en la PC.";
        } catch (Exception e) {
            return "NO LLEGA A TU PC (" + base + "): " + e;
        }
    }

    private android.widget.EditText field(String hint, String value) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.rgb(120, 120, 120));
        e.setTextSize(15);
        return e;
    }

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
                + "1. Por USB, copia a cualquier carpeta del celular (por ejemplo Download/Fortnite " + VERSION + ")\n"
                + "   el APK de " + VERSION + " y la carpeta FortniteGame.\n"
                + "2. Pulsa ELEGIR CARPETA y escoge esa carpeta: MLauncher copia todo (unos minutos).\n"
                + "3. Pulsa ABRIR " + VERSION + ".\n"
                + "4. Pase lo que pase, regresa aquí y pulsa VER REGISTRO.");
        root.addView(help);

        // Servidor del anfitrión (tu PC por ZeroTier) y código de inicio de sesión (prueba).
        File data = new File(getApplicationInfo().dataDir);
        host = field("IP de ZeroTier de la PC anfitriona (ej. 172.30.12.34)", Builds.readText(Builds.backendFile(data)));
        root.addView(host);
        code = field("Código de inicio de sesión (opcional)", "");
        root.addView(code);

        Button discord = button("ENTRAR CON DISCORD");
        discord.setOnClickListener(v -> loginDiscord());
        root.addView(discord);
        String who = Builds.readText(sessionFile()).contains(" ") ? Builds.readText(sessionFile()).split(" ", 2)[1] : "";
        if (!who.isEmpty()) say("Sesión: " + who);

        Button pick = button("ELEGIR CARPETA");
        pick.setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER));
        root.addView(pick);

        Button open = button("ABRIR " + VERSION);
        open.setOnClickListener(v -> openGame());
        root.addView(open);

        Button log = button("VER REGISTRO");
        log.setOnClickListener(v -> showLog());
        root.addView(log);

        Button share = button("COMPARTIR REGISTRO");
        share.setOnClickListener(v -> {
            String text = collectLog();
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            // Lo de Android (largo, poco útil) va primero y recortado; lo importante (carpeta, Unreal, red) completo al final.
            int cut = text.indexOf("=== REGISTRO DE ANDROID");
            if (cut > 0) {
                String android = text.substring(cut);
                if (android.length() > 15000) android = android.substring(android.length() - 15000);
                String rest = text.substring(0, cut);
                if (rest.length() > 45000) rest = rest.substring(rest.length() - 45000);
                text = android + "\n\n" + rest;
            }
            send.putExtra(Intent.EXTRA_TEXT, text.length() > 60000 ? text.substring(text.length() - 60000) : text);
            startActivity(Intent.createChooser(send, "Compartir registro"));
        });
        root.addView(share);

        status = new TextView(this);
        status.setTextColor(Color.rgb(255, 213, 79));
        status.setTextSize(13);
        status.setTypeface(Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(status);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        status.setText(Builds.findSourceApk(this, VERSION) != null ? "APK encontrado." : "Todavía no hay APK en la carpeta.");
        // (Los datos FortniteGame se reparten en InstalledBundles/<paquete> al pulsar ABRIR.)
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

    private void say(String text) { runOnUiThread(() -> { if (status != null) status.setText(text); }); }

    private void openGame() {
        new Thread(() -> {
            try {
                File data = new File(getApplicationInfo().dataDir);
                Builds.write(Builds.backendFile(data), host.getText().toString().trim());
                String manual = code.getText().toString().trim();
                if (manual.isEmpty() && Builds.readText(sessionFile()).contains(" ")) {
                    // Código de un solo uso de tu cuenta (Mongo) para que Fortnite entre sin pedir Epic.
                    try {
                        org.json.JSONObject r = http("POST", base(host.getText().toString().trim()) + "/online/exchange", "{}",
                                Builds.readText(sessionFile()).split(" ", 2)[0]);
                        manual = r.optString("code", "");
                        say("Entrando como " + r.optString("username", "") + "...");
                    } catch (Exception e) {
                        say("Tu sesión de Discord expiró: pulsa ENTRAR CON DISCORD. (" + e.getMessage() + ")");
                        return;
                    }
                }
                Builds.write(Builds.codeFile(data), manual);
                if (host.getText().toString().trim().isEmpty()) { say("Escribe la IP de ZeroTier de tu PC."); return; }
                if (host.getText().toString().trim().matches("[0-9a-fA-F]{16}")) {
                    say("Eso es el ID de la RED de ZeroTier, no la IP de tu PC.\nEn la PC corre VER-IP-ZEROTIER.bat y escribe aquí el número que salga (ej. 172.30.12.34).");
                    return;
                }
                // Antes de abrir: ¿el celular llega al backend de la PC? (si no, el juego da ESP-DIST-001)
                String err = probeBackend(host.getText().toString().trim());
                if (err != null) { say(err); return; }
                say("Conexión con tu PC: OK.");
                Builds.prepare(this, VERSION, this::say);
                GameSupport.crashFile(getApplicationInfo().dataDir).delete();   // solo el error de este intento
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

    // ---- Copiar desde la carpeta que eligió el usuario (selector de Android, sin permisos especiales) ----
    private long copied, total;

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_FOLDER || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        new Thread(() -> {
            try {
                String rootId = DocumentsContract.getTreeDocumentId(tree);
                File dest = Builds.externalDir(this, VERSION);
                dest.mkdirs();
                copied = 0;
                total = size(tree, rootId);
                boolean apk = false, game = false;
                for (String[] c : children(tree, rootId)) {          // c = {id, nombre, tipo, tamaño}
                    boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(c[2]);
                    if (!isDir && c[1].toLowerCase().endsWith(".apk")) { copyFile(tree, c[0], new File(dest, c[1]), Long.parseLong(c[3])); apk = true; }
                    else if (isDir && c[1].equalsIgnoreCase("FortniteGame")) { copyDir(tree, c[0], new File(dest, "FortniteGame")); game = true; }
                }
                say((apk ? "APK copiado. " : "No encontré el .apk en esa carpeta. ")
                        + (game ? "FortniteGame copiada. " : "No encontré la carpeta FortniteGame. ")
                        + (apk ? "Ya puedes pulsar ABRIR " + VERSION + "." : ""));
            } catch (Throwable t) {
                say("Error al copiar: " + t);
            }
        }).start();
    }

    private java.util.List<String[]> children(Uri tree, String id) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        String[] cols = { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE };
        try (Cursor c = getContentResolver().query(uri, cols, null, null, null)) {
            while (c != null && c.moveToNext())
                out.add(new String[] { c.getString(0), c.getString(1), c.getString(2), String.valueOf(c.isNull(3) ? 0 : c.getLong(3)) });
        }
        return out;
    }

    private long size(Uri tree, String id) {
        long sum = 0;
        for (String[] c : children(tree, id))
            sum += DocumentsContract.Document.MIME_TYPE_DIR.equals(c[2]) ? size(tree, c[0]) : Long.parseLong(c[3]);
        return sum;
    }

    private void copyDir(Uri tree, String id, File dest) throws Exception {
        dest.mkdirs();
        for (String[] c : children(tree, id)) {
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(c[2])) copyDir(tree, c[0], new File(dest, c[1]));
            else copyFile(tree, c[0], new File(dest, c[1]), Long.parseLong(c[3]));
        }
    }

    private void copyFile(Uri tree, String id, File dest, long length) throws Exception {
        if (dest.exists() && dest.length() == length) { copied += length; return; }   // ya estaba: se salta (se puede reanudar)
        Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
        long last = 0;
        try (InputStream in = getContentResolver().openInputStream(doc); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                copied += n;
                if (copied - last > (32 << 20)) {
                    last = copied;
                    say("Copiando... " + (copied >> 20) + " / " + (total >> 20) + " MB\n" + dest.getName());
                }
            }
        }
    }

    /** Último error de Java del juego + registro de Android de esta app (los dos procesos son del mismo usuario). */
    private String collectLog() {
        StringBuilder sb = new StringBuilder();
        File crash = GameSupport.crashFile(getApplicationInfo().dataDir);
        if (crash.exists()) {
            sb.append("=== ULTIMO ERROR DE JAVA ===\n");
            try (BufferedReader r = new BufferedReader(new FileReader(crash))) {
                String line; int n = 0;
                while ((line = r.readLine()) != null && n++ < 60) sb.append(line).append('\n');
            } catch (Exception ignored) {}
            sb.append('\n');
        }
        // Lo importante del juego: redirección, HTTP, inicio de sesión (sin el spam de Crashlytics).
        sb.append("=== JUEGO: RED E INICIO DE SESION ===\n");
        File game = new File(Builds.externalDir(this, VERSION), "registro-juego.txt");
        try (BufferedReader r = new BufferedReader(new FileReader(game))) {
            java.util.ArrayDeque<String> net = new java.util.ArrayDeque<>();
            String line;
            while ((line = r.readLine()) != null) {
                if (line.contains("Crashlytics")) continue;
                String l = line.toLowerCase();
                if (l.contains("mlauncher") || l.contains("loghttp") || l.contains("logonline") || l.contains("http")
                        || l.contains("curl") || l.contains("auth") || l.contains("login") || l.contains("esp-dist")
                        || l.contains("logfort") || l.contains("mcp") || l.contains("error") || l.contains("fatal")
                        || l.contains("lightswitch") || l.contains("waitingroom") || l.contains("account")) {
                    net.add(line);
                    if (net.size() > 60) net.removeFirst();
                }
            }
            for (String l : net) sb.append(l).append('\n');
        } catch (Exception e) {
            sb.append("No hay registro del juego: ").append(e).append('\n');
        }
        sb.append('\n');
        // Qué hay en la carpeta del juego y qué dice el registro PROPIO de Unreal (instalador, errores, reinicios).
        File ue = new File(getExternalFilesDir(null), "UE4Game");
        sb.append("=== CARPETA UE4Game ===\n");
        listTree(ue, "", 0, sb, new int[] { 0 });
        sb.append("=== CARPETA InstalledBundles ===\n");
        listTree(new File(getExternalFilesDir(null), "InstalledBundles"), "", 0, sb, new int[] { 0 });
        sb.append('\n');
        File ulog = new File(ue, "FortniteGame/FortniteGame/Saved/Logs/FortniteGame.log");
        sb.append("=== REGISTRO DE UNREAL (" + ulog.length() / 1024 + " KB) ===\n");
        try (BufferedReader r = new BufferedReader(new FileReader(ulog))) {
            java.util.ArrayDeque<String> keep = new java.util.ArrayDeque<>();
            String line;
            while ((line = r.readLine()) != null) {
                String l = line.toLowerCase();
                if (l.contains("error") || l.contains("warning") || l.contains("install") || l.contains("patch") || l.contains("chunk")
                        || l.contains("manifest") || l.contains("restart") || l.contains("exit") || l.contains("pak") || l.contains("login")
                        || l.contains("http") || l.contains("fatal") || l.contains("delet")) {
                    keep.add(line);
                    if (keep.size() > 250) keep.removeFirst();
                }
            }
            for (String l : keep) sb.append(l).append('\n');
        } catch (Exception e) {
            sb.append("No hay: ").append(e).append('\n');
        }
        sb.append('\n');
        sb.append("=== REGISTRO DE ANDROID (ultimas lineas) ===\n");
        try {
            Process p = Runtime.getRuntime().exec(new String[] { "logcat", "-d", "-v", "threadtime", "-t", "20000" });
            java.util.ArrayDeque<String> keep = new java.util.ArrayDeque<>();
            try (BufferedReader r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    // Sin el ruido de la propia pantalla de MLauncher.
                    if (line.contains("Crashlytics") || line.contains("ViewRootImpl") || line.contains("InputMethod") || line.contains("InsetsController")
                            || line.contains("VRI[") || line.contains("ImeTracker") || line.contains("ImeFocus") || line.contains("InputTransport")) continue;
                    keep.add(line);
                    if (keep.size() > 400) keep.removeFirst();
                }
            }
            for (String l : keep) sb.append(l).append('\n');
        } catch (Exception e) {
            sb.append("No se pudo leer: ").append(e);
        }
        return sb.toString();
    }

    private static void listTree(File f, String pad, int depth, StringBuilder sb, int[] count) {
        if (count[0]++ > 150) return;
        if (!f.exists()) { sb.append(pad).append(f.getName()).append("  (NO EXISTE)\n"); return; }
        if (f.isFile()) { sb.append(pad).append(f.getName()).append("  ").append(f.length() >> 20).append(" MB\n"); return; }
        File[] kids = f.listFiles();
        long total = 0;
        if (kids != null) for (File k : kids) if (k.isFile()) total += k.length();
        sb.append(pad).append(f.getName()).append("/  (").append(kids == null ? 0 : kids.length).append(" cosas, ")
                .append(total >> 20).append(" MB aquí)\n");
        if (kids == null || depth >= 5) return;
        for (File k : kids) if (k.isDirectory() || kids.length <= 30) listTree(k, pad + "  ", depth + 1, sb, count);
    }

    private void showLog() {
        String text = collectLog();
        String[] lines = text.split("\n");
        StringBuilder tail = new StringBuilder();
        for (int i = Math.max(0, lines.length - 150); i < lines.length; i++) tail.append(lines[i]).append('\n');
        status.setText(tail.toString());
    }

    private void showOldLog() {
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
