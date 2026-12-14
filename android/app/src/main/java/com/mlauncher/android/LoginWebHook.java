package com.mlauncher.android;

import android.app.Activity;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.File;
import java.util.WeakHashMap;

/**
 * Fortnite para Android no usa el código de cuenta de la línea de comandos: intenta Google y luego muestra la
 * pantalla de Epic. Al pulsar "Sí" o "No" abre una página de Epic en su propio WebView (vive en este proceso).
 * Aquí se detecta ese WebView y, en vez de la página de Epic, se le entrega al juego el regreso con
 * exchangeCode=<código de tu cuenta de Discord/Mongo>, que el juego canjea con tu backend.
 */
final class LoginWebHook {
    private static final WeakHashMap<WebView, Boolean> done = new WeakHashMap<>();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static Activity current;

    static void watch(Activity a) {
        if (!a.getClass().getName().contains("GameActivity")) return;
        current = a;
        ui.removeCallbacksAndMessages(null);
        ui.post(new Runnable() {
            @Override public void run() {
                if (current == null || current.isFinishing()) return;
                try { scan(current.getWindow().getDecorView()); } catch (Throwable t) { Log.w(LoaderFactory.TAG, "webhook", t); }
                ui.postDelayed(this, 300);
            }
        });
    }

    private static void scan(View v) {
        if (v instanceof WebView) hook((WebView) v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) scan(g.getChildAt(i));
        }
    }

    private static String code() {
        return Builds.readText(Builds.codeFile(new File(LoaderFactory.dataDir)));
    }

    static boolean isEpicPage(String u) {
        if (u == null) return false;
        Uri p = Uri.parse(u);
        String h = p.getHost() == null ? "" : p.getHost();
        return (h.endsWith("epicgames.com") || h.endsWith("unrealengine.com")) && !u.contains("exchangeCode=");
    }

    /** A dónde manda Epic al terminar: el parámetro de regreso de la propia página, o el de Epic por defecto. */
    static String target(String u, String code) {
        Uri p = Uri.parse(u);
        String back = null;
        for (String k : new String[] { "redirectUrl", "redirect_uri", "redirectURL", "redirect" }) {
            if (p.getQueryParameter(k) != null) { back = p.getQueryParameter(k); break; }
        }
        if (back == null) back = "https://www.epicgames.com/id/api/redirect";
        return back + (back.contains("?") ? "&" : "?") + "exchangeCode=" + Uri.encode(code) + "&code=" + Uri.encode(code) + "&accountCreated=false";
    }

    private static void hook(WebView w) {
        if (done.containsKey(w)) return;
        final WebViewClient orig = w.getWebViewClient();
        done.put(w, true);
        final String code = code();
        Log.i(LoaderFactory.TAG, "webview del juego encontrado: " + w.getUrl() + (code.isEmpty() ? " (SIN codigo de cuenta)" : ""));
        if (code.isEmpty()) return;
        w.setWebViewClient(new WebViewClient() {
            private boolean swap(WebView v, String u) {
                Log.i(LoaderFactory.TAG, "webview -> " + u);
                if (!isEpicPage(u)) return false;
                String t = target(u, code);
                Log.i(LoaderFactory.TAG, "webview: se entrega la cuenta -> " + t);
                // El juego escucha estas llamadas: le avisamos del regreso como si Epic lo hubiera mandado.
                try { if (orig != null && orig.shouldOverrideUrlLoading(v, t)) return true; } catch (Throwable ignored) {}
                v.loadUrl(t);
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (swap(v, r.getUrl().toString())) return true;
                return orig != null && orig.shouldOverrideUrlLoading(v, r);
            }
            @SuppressWarnings("deprecation")
            @Override public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (swap(v, u)) return true;
                return orig != null && orig.shouldOverrideUrlLoading(v, u);
            }
            @Override public void onPageStarted(WebView v, String u, Bitmap f) {
                if (isEpicPage(u)) { v.stopLoading(); swap(v, u); return; }
                if (orig != null) orig.onPageStarted(v, u, f);
            }
            @Override public void onPageFinished(WebView v, String u) { if (orig != null) orig.onPageFinished(v, u); }
            /** Epic contesta /id/api/redirect con un JSON que el juego lee; aquí lo da MLauncher con tu código
             *  (antes iba a Epic de verdad y respondía "exchangeCode no es válido"). */
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String h = u.getHost() == null ? "" : u.getHost();
                if (h.endsWith("epicgames.com") && u.getPath() != null && u.getPath().startsWith("/id/api/")) {
                    String json = "{\"redirectUrl\":\"" + u.toString().replace("\"", "") + "\",\"authorizationCode\":\"" + code
                            + "\",\"exchangeCode\":\"" + code + "\",\"sid\":null}";
                    Log.i(LoaderFactory.TAG, "webview: respuesta de cuenta servida por MLauncher para " + u);
                    java.util.Map<String, String> hd = new java.util.HashMap<>();
                    hd.put("Access-Control-Allow-Origin", "*");
                    return new android.webkit.WebResourceResponse("application/json", "UTF-8", 200, "OK", hd,
                            new java.io.ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                }
                return orig != null ? orig.shouldInterceptRequest(v, r) : null;
            }
            @Override public void onReceivedError(WebView v, android.webkit.WebResourceRequest r, android.webkit.WebResourceError e) {
                if (orig != null) orig.onReceivedError(v, r, e);
            }
        });
        String now = w.getUrl();
        if (isEpicPage(now)) { w.stopLoading(); w.loadUrl(target(now, code)); }
    }
}
