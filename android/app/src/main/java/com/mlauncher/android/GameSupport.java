package com.mlauncher.android;

import android.app.Activity;
import android.app.Application;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.File;

/**
 * Proceso :game. Los recursos del APK de Fortnite (textos, imágenes, diseños y los "assets" como UE4CommandLine.txt)
 * se agregan a los de MLauncher con ResourcesLoader (API pública de Android 11). Además guarda el registro (logcat)
 * del juego en builds/<versión>/registro-juego.txt para ver hasta dónde llega.
 */
final class GameSupport {
    private GameSupport() {}
    private static ResourcesLoader loader;

    /**
     * Protección de Epic (13 dic 2026): parte del código viene cifrado en los assets del APK y GameApplication lo descifra
     * en attachBaseContext leyendo AssetManager y ApplicationInfo.sourceDir. Eso pasa ANTES de GameProvider, así que aquí
     * (justo antes de crear la app de Epic) el LoadedApk del proceso se apunta al APK de Fortnite: sourceDir/publicSourceDir
     * y los recursos de la app con sus assets. Usa APIs internas de Android (permitidas con targetSdk 28).
     */
    static void disguiseAsFortnite() {
        try {
            File apk = Builds.apk(new File(LoaderFactory.dataDir), LoaderFactory.build);
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Object at = atClass.getMethod("currentActivityThread").invoke(null);
            java.lang.reflect.Field bound = atClass.getDeclaredField("mBoundApplication");
            bound.setAccessible(true);
            Object data = bound.get(at);
            java.lang.reflect.Field infoField = data.getClass().getDeclaredField("info");
            infoField.setAccessible(true);
            Object loadedApk = infoField.get(data);
            java.lang.reflect.Field aiField = loadedApk.getClass().getDeclaredField("mApplicationInfo");
            aiField.setAccessible(true);
            android.content.pm.ApplicationInfo ai = (android.content.pm.ApplicationInfo) aiField.get(loadedApk);
            ai.sourceDir = apk.getPath();
            ai.publicSourceDir = apk.getPath();
            // getPackageResourcePath()/getPackageCodePath() (los usa el motor para abrir main.obb.png dentro del APK).
            for (String f : new String[] { "mResDir", "mAppDir" }) {
                try {
                    java.lang.reflect.Field field = loadedApk.getClass().getDeclaredField(f);
                    field.setAccessible(true);
                    field.set(loadedApk, apk.getPath());
                } catch (Throwable t) { Log.w(LoaderFactory.TAG, "LoadedApk." + f, t); }
            }
            Log.i(LoaderFactory.TAG, "sourceDir del juego -> " + apk);
            Resources res = (Resources) loadedApk.getClass().getMethod("getResources").invoke(loadedApk);
            addResources(res);
            loadRedirect();
            Log.i(LoaderFactory.TAG, "assets de Fortnite listos antes de GameApplication");
        } catch (Throwable t) {
            Log.e(LoaderFactory.TAG, "disguiseAsFortnite", t);
        }
    }

    /** Carga libmlauncher.so (redirige curl al servidor del anfitrión) antes de que el juego cargue libUE4.so. */
    static void loadRedirect() {
        try {
            File data = new File(LoaderFactory.dataDir);
            String backend = Builds.readText(Builds.backendFile(data));
            if (!backend.isEmpty() && !backend.startsWith("http")) backend = "http://" + backend;
            if (!backend.isEmpty() && backend.indexOf(':', 7) < 0) backend += ":3551";
            String[] hook = Builds.readText(Builds.hookFile(data, LoaderFactory.build)).split(" ");
            android.system.Os.setenv("MLAUNCHER_BACKEND", backend, true);
            if (hook.length == 2) {
                android.system.Os.setenv("MLAUNCHER_SLOT", hook[0], true);
                android.system.Os.setenv("MLAUNCHER_CONT", hook[1], true);
            }
            System.loadLibrary("mlauncher");
            Log.i(LoaderFactory.TAG, "redirección a " + backend + " (parche " + String.join(" ", hook) + ")");
        } catch (Throwable t) {
            Log.e(LoaderFactory.TAG, "libmlauncher", t);
        }
    }

    /** UE4CommandLine.txt lo da MLauncher (assets que tapan los del APK de Fortnite). */
    static final class CommandLineAssets implements android.content.res.loader.AssetsProvider {
        @Override
        public android.content.res.AssetFileDescriptor loadAssetFd(String path, int accessMode) {
            if (!path.endsWith("UE4CommandLine.txt")) return null;
            try {
                File f = Builds.commandLineFile(new File(LoaderFactory.dataDir), LoaderFactory.build);
                return new android.content.res.AssetFileDescriptor(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), 0, f.length());
            } catch (Throwable t) {
                return null;
            }
        }
    }
    private static ResourcesLoader commandLine;

    /** Archivo con el último error de Java del juego (lo lee MLauncher en VER REGISTRO). */
    static File crashFile(String dataDir) { return new File(dataDir, "files/ultimo-error.txt"); }

    static void onApplication(Application app) {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (java.io.PrintWriter w = new java.io.PrintWriter(new java.io.FileWriter(crashFile(LoaderFactory.dataDir)))) {
                w.println("Hilo: " + thread.getName());
                error.printStackTrace(w);
            } catch (Throwable ignored) {}
            if (previous != null) previous.uncaughtException(thread, error);
        });
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPreCreated(Activity a, Bundle b) { addResources(a.getResources()); }
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityResumed(Activity a) { LoginWebHook.watch(a); }
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
    }

    /** Llamado desde GameProvider (antes de Application.onCreate) y antes de crear cada actividad. */
    static synchronized void addResources(Resources res) {
        try {
            if (loader == null) {
                File apk = Builds.apk(new File(LoaderFactory.dataDir), LoaderFactory.build);
                ResourcesProvider p = ResourcesProvider.loadFromApk(ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY));
                loader = new ResourcesLoader();
                loader.addProvider(p);
            }
            res.addLoaders(loader);   // si ya estaba, Android no lo repite
            if (commandLine == null) {
                commandLine = new ResourcesLoader();
                // El juego lee UE4CommandLine.txt desde código nativo (AAssetManager), que no ve los AssetsProvider de Java.
                // Por eso se da como una carpeta real con assets/UE4CommandLine.txt, que Android sí monta en nativo.
                File src = Builds.commandLineFile(new File(LoaderFactory.dataDir), LoaderFactory.build);
                File dir = new File(src.getParentFile(), "cmdline");
                File assets = new File(dir, "assets");
                assets.mkdirs();
                File dst = new File(assets, "UE4CommandLine.txt");
                try (java.io.FileInputStream in = new java.io.FileInputStream(src); java.io.FileOutputStream out = new java.io.FileOutputStream(dst)) {
                    byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                Log.i(LoaderFactory.TAG, "linea de comandos: " + (src.length() > 0 ? "lista" : "vacia") + (new String(java.nio.file.Files.readAllBytes(src.toPath())).contains("AUTH_TYPE") ? " con codigo de cuenta" : " SIN codigo de cuenta"));
                commandLine.addProvider(ResourcesProvider.loadFromDirectory(dir.getAbsolutePath(), new CommandLineAssets()));
            }
            res.addLoaders(commandLine);   // después = tiene prioridad sobre el APK
        } catch (Throwable t) {
            Log.e(LoaderFactory.TAG, "recursos de Fortnite", t);
        }
    }

    static void startLog(File file) {
        try {
            file.getParentFile().mkdirs();
            file.delete();
            Runtime.getRuntime().exec(new String[] { "logcat", "-v", "threadtime", "-f", file.getPath(),
                    "--pid=" + android.os.Process.myPid() });
        } catch (Throwable t) {
            Log.e(LoaderFactory.TAG, "logcat", t);
        }
    }
}
