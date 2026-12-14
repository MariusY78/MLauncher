package com.mlauncher.android;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.util.Log;
import dalvik.system.DexClassLoader;
import java.io.File;

/**
 * Como Omen: Fortnite no se instala como otra app, corre DENTRO de MLauncher. En el proceso ":game" el cargador de
 * clases de la app pasa a ser uno que también lee el código (classes.dex) y las librerías del APK de la build elegida,
 * así Android puede crear com.epicgames.ue4.GameActivity / GameApplication como si fueran nuestras.
 */
public class LoaderFactory extends AppComponentFactory {
    static final String TAG = "MLauncher";
    static ClassLoader game;
    static String build;
    static String dataDir;

    static boolean isGameProcess() {
        String name = Application.getProcessName();
        return name != null && name.endsWith(":game");
    }

    @Override
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo ai) {
        if (!isGameProcess()) return cl;
        LoaderFactory.dataDir = ai.dataDir;
        File dataDir = new File(ai.dataDir);
        build = Builds.current(dataDir);
        if (build == null) { Log.e(TAG, "no hay build elegida"); return cl; }
        File apk = Builds.apk(dataDir, build);
        File lib = Builds.libDir(dataDir, build);
        Log.i(TAG, "cargando " + apk + " libs " + lib);
        game = new DexClassLoader(apk.getPath(), null, lib.getPath(), cl);
        return game;
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (game != null) {
            GameSupport.disguiseAsFortnite();   // antes de que Epic descifre sus clases (attachBaseContext)
            Application app = super.instantiateApplication(cl, "com.epicgames.ue4.GameApplication");
            GameSupport.onApplication(app);
            return app;
        }
        return super.instantiateApplication(cl, className);
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        Log.i(TAG, "actividad " + className);
        return super.instantiateActivity(cl, className, intent);
    }
}
