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
            @Override public void onActivityResumed(Activity a) {}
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
                File apk = Builds.apk(new File(GameProvider.dataDir), LoaderFactory.build);
                ResourcesProvider p = ResourcesProvider.loadFromApk(ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY));
                loader = new ResourcesLoader();
                loader.addProvider(p);
            }
            res.addLoaders(loader);   // si ya estaba, Android no lo repite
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
