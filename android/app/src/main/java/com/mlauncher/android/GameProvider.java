package com.mlauncher.android;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;
import java.io.File;

/**
 * Proveedor solo del proceso :game. Android lo crea después de crear la Application y ANTES de su onCreate: aquí se
 * agregan los recursos de Fortnite a la app y se empieza a guardar el registro.
 */
public class GameProvider extends ContentProvider {
    static String dataDir;

    @Override
    public boolean onCreate() {
        if (!LoaderFactory.isGameProcess() || LoaderFactory.build == null) return true;
        dataDir = getContext().getApplicationInfo().dataDir;
        File ext = Builds.externalDir(getContext(), LoaderFactory.build);
        GameSupport.startLog(new File(ext, "registro-juego.txt"));
        Log.i(LoaderFactory.TAG, "proceso del juego listo, build " + LoaderFactory.build);
        GameSupport.addResources(getContext().getResources());
        return true;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
