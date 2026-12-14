package com.mlauncher.android;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Builds de Fortnite para Android dentro de MLauncher (prueba 1, 13 dic 2026).
 *
 * El usuario copia por USB a  Android/data/com.mlauncher.android/files/builds/<versión>/  el APK de esa versión
 * (cualquier nombre .apk) y su carpeta FortniteGame. MLauncher copia el APK a su almacenamiento interno (de solo
 * lectura, para que Android deje cargar su código), saca las librerías arm64 y deja anotada la build elegida en
 * files/current-build.txt; el proceso :game (LoaderFactory) la lee al arrancar.
 */
public final class Builds {
    private Builds() {}

    public static File externalRoot(Context c) { return new File(c.getExternalFilesDir(null), "builds"); }
    public static File externalDir(Context c, String v) { return new File(externalRoot(c), v); }
    public static File internalDir(File dataDir, String v) { return new File(new File(dataDir, "files/builds"), v); }
    public static File apk(File dataDir, String v) { return new File(internalDir(dataDir, v), "game.apk"); }
    public static File libDir(File dataDir, String v) { return new File(internalDir(dataDir, v), "lib"); }
    public static File currentFile(File dataDir) { return new File(dataDir, "files/current-build.txt"); }
    /** "0xRANURA 0xCONT" del parche de curl (ElfPatch) para libmlauncher.so. */
    public static File hookFile(File dataDir, String v) { return new File(internalDir(dataDir, v), "hook.txt"); }
    /** Línea de comandos que MLauncher le da al juego (en lugar del UE4CommandLine.txt del APK). */
    public static File commandLineFile(File dataDir, String v) { return new File(internalDir(dataDir, v), "UE4CommandLine.txt"); }
    /** Servidor del anfitrión (IP de ZeroTier:puerto) y código de inicio de sesión, que se escriben en MainActivity. */
    public static File backendFile(File dataDir) { return new File(dataDir, "files/backend.txt"); }
    public static File codeFile(File dataDir) { return new File(dataDir, "files/exchange-code.txt"); }
    public static String readText(File f) { String s = read(f); return s == null ? "" : s.trim(); }

    public static String current(File dataDir) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(currentFile(dataDir)), StandardCharsets.UTF_8))) {
            String v = r.readLine();
            return v == null || v.trim().isEmpty() ? null : v.trim();
        } catch (IOException e) { return null; }
    }

    public static File findSourceApk(Context c, String v) {
        File[] files = externalDir(c, v).listFiles();
        if (files == null) return null;
        for (File f : files) if (f.isFile() && f.getName().toLowerCase().endsWith(".apk")) return f;
        return null;
    }

    public interface Progress { void step(String text); }

    /** Copia el APK y saca las librerías si cambiaron. Lanza IOException con un mensaje legible. */
    public static void prepare(Context c, String v, Progress p) throws IOException {
        File source = findSourceApk(c, v);
        if (source == null) throw new IOException("No hay ningún .apk en " + externalDir(c, v));
        File dataDir = new File(c.getApplicationInfo().dataDir);
        File dir = internalDir(dataDir, v);
        File apk = apk(dataDir, v);
        File stamp = new File(dir, "source.txt");
        String want = source.length() + ":" + source.lastModified();
        boolean fresh = apk.exists() && want.equals(read(stamp));
        if (!fresh) {
            p.step("Copiando el APK de " + v + " (" + (source.length() >> 20) + " MB)...");
            deleteTree(dir);
            dir.mkdirs();
            apk.setWritable(true);
            copy(new FileInputStream(source), new FileOutputStream(apk));
            apk.setReadOnly();   // Android 14+: el código cargado dinámicamente debe ser de solo lectura
            p.step("Sacando librerías arm64...");
            File lib = libDir(dataDir, v);
            lib.mkdirs();
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> e = zip.entries();
                while (e.hasMoreElements()) {
                    ZipEntry entry = e.nextElement();
                    String n = entry.getName();
                    if (!n.startsWith("lib/arm64-v8a/") || !n.endsWith(".so")) continue;
                    File out = new File(lib, n.substring("lib/arm64-v8a/".length()));
                    copy(zip.getInputStream(entry), new FileOutputStream(out));
                    out.setReadOnly();
                }
            }
            write(stamp, want);
        }
        // Redirección: parche de curl_easy_setopt en NUESTRA copia de libUE4.so (una vez por build).
        File ue4 = new File(libDir(dataDir, v), "libUE4.so");
        File hook = hookFile(dataDir, v);
        if (!hook.exists()) {
            ue4.setWritable(true);
            try {
                long[] r = ElfPatch.patch(ue4);
                write(hook, "0x" + Long.toHexString(r[0]) + " 0x" + Long.toHexString(r[1]));
                p.step("libUE4.so lista para tu servidor.");
            } catch (IOException e) {
                p.step("Aviso: sin redirección (" + e.getMessage() + ")");
            } finally {
                ue4.setReadOnly();
            }
        }
        // Línea de comandos del juego.
        String code = readText(codeFile(dataDir));
        String cmd = "../../../FortniteGame/FortniteGame.uproject -epicapp=Fortnite -epicenv=Prod -epiclocale=es-419 -skippatchcheck";
        if (!code.isEmpty()) cmd += " -AUTH_LOGIN=unused -AUTH_PASSWORD=" + code + " -AUTH_TYPE=exchangecode";
        write(commandLineFile(dataDir, v), cmd);
        placeGameData(c, v, p);
        write(currentFile(dataDir), v);
    }

    /**
     * Fortnite de celular NO lee los .pak de FortniteGame/Content/Paks: su FortInstallBundleManager los monta desde
     * <externo>/InstalledBundles/<paquete>/FortniteGame/Content/Paks (paquetes del manifest de Epic: Startup,
     * KairosCapture, FortniteBR, FortniteCampaign y sus "Optional"). Aquí se MUEVE cada archivo de la build a su paquete
     * (mismo disco: instantáneo). La marca va fuera de las carpetas del juego, que el instalador de Epic limpia.
     */
    static void placeGameData(Context c, String v, Progress p) throws IOException {
        File root = new File(c.getExternalFilesDir(null), "InstalledBundles");
        File owner = new File(c.getFilesDir(), "datos-puestos.txt");
        File check = new File(root, "Startup/FortniteGame/Content/Paks/pakchunk0-Android_ASTCClient.pak");
        File mine = new File(externalDir(c, v), "FortniteGame");
        if (v.equals(read(owner)) && check.exists() && !mine.exists()) { markInstalled(c, v, root); return; }
        if (!mine.exists()) {
            if (check.exists()) { markInstalled(c, v, root); write(owner, v); return; }
            throw new IOException("Falta la carpeta FortniteGame de " + v + " (usa ELEGIR CARPETA).");
        }
        p.step("Acomodando los datos de " + v + " como los pide Fortnite...");
        int[] n = { 0 };
        placeTree(mine, mine, root, n);
        deleteTree(mine);
        deleteTree(new File(c.getExternalFilesDir(null), "ChunkDownload"));   // descargas a medias de Fortnite: ya no hacen falta
        markInstalled(c, v, root);
        write(owner, v);
        p.step("Datos de " + v + " listos (" + n[0] + " archivos).");
    }

    static final String[] BUNDLES = { "Startup", "StartupOptional", "KairosCapture", "KairosCaptureOptional",
            "FortniteCampaign", "FortniteCampaignOptional", "FortniteBROptional", "FortniteBR" };

    /** Escribe InstalledBundles/ManifestArchive.txt como lo hace Fortnite al terminar de instalar: así el juego
     *  da por instalados los datos copiados y no los borra ni vuelve a descargarlos. */
    static void markInstalled(Context c, String v, File root) {
        try {
            String manifest = null;
            try (ZipFile z = new ZipFile(apk(c.getFilesDir().getParentFile(), v))) {
                ZipEntry e = z.getEntry("assets/cloudcontent.json");
                if (e != null) {
                    String json = new String(readAll(z.getInputStream(e)), StandardCharsets.UTF_8);
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("([A-Za-z0-9_]+\\.manifest)").matcher(json);
                    if (m.find()) manifest = m.group(1);
                }
            }
            if (manifest == null) return;
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy.MM.dd-HH.mm.ss", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            String now = f.format(new java.util.Date());
            StringBuilder sb = new StringBuilder();
            for (String b : BUNDLES) sb.append(b).append(", ").append(manifest).append(", ").append(now).append(", \r\n");
            root.mkdirs();
            write(new File(root, "ManifestArchive.txt"), sb.toString());
        } catch (Exception ignored) {}
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = i.read(buf)) > 0) o.write(buf, 0, n);
            return o.toByteArray();
        }
    }

    private static void placeTree(File base, File f, File root, int[] n) throws IOException {
        File[] kids = f.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) { placeTree(base, k, root, n); continue; }
            String rel = base.toURI().relativize(k.toURI()).getPath();          // p. ej. Content/Paks/pakchunk0-....pak
            File dest = new File(root, bundleFor(k.getName()) + "/FortniteGame/" + rel);
            dest.getParentFile().mkdirs();
            if (dest.exists()) dest.delete();
            if (!k.renameTo(dest)) {
                copy(new FileInputStream(k), new FileOutputStream(dest));
                k.delete();
            }
            n[0]++;
        }
    }

    /** Paquete de Epic (InstallTags del manifest 10.30 Android) al que pertenece cada archivo de FortniteGame. */
    static String bundleFor(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^pakchunk(\\d+)(?:_s\\d+)?(optional)?-").matcher(name.toLowerCase());
        if (!m.find()) return "FortniteBR";                       // videos, repeticiones, textos legales
        int chunk = Integer.parseInt(m.group(1));
        String b = chunk == 0 ? "Startup"
                : (chunk == 1 || chunk == 2 || chunk == 5 || chunk == 7 || chunk == 8) ? "KairosCapture"
                : chunk == 11 ? "FortniteCampaign"
                : "FortniteBR";
        return m.group(2) != null ? b + "Optional" : b;
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        try (InputStream i = in; OutputStream o = out) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = i.read(buf)) > 0) o.write(buf, 0, n);
        }
    }

    static String read(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) { return r.readLine(); } catch (IOException e) { return null; }
    }

    static void write(File f, String text) throws IOException {
        f.getParentFile().mkdirs();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) { w.write(text); }
    }

    static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.setWritable(true);
        f.delete();
    }
}
