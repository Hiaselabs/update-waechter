package io.github.hiaselabs.updatewaechter;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;

/** Zeigt assets/index.html. Die Seite lädt nichts aus dem Internet, das macht nur der Pruefer. */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net"; // nie ändern
    private WebView web;
    private Pruefer pruefer;
    private static volatile boolean laeuft;
    private static volatile MainActivity sichtbar;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        pruefer = new Pruefer(this);
        sichtbar = this;
        boolean nacht = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(nacht ? 0xFF0B0F0D : 0xFFB8F5D0);
        web = new WebView(this);
        web.setBackgroundColor(0);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController bars = getWindow().getInsetsController();
            int hell = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (bars != null) bars.setSystemBarsAppearance(nacht ? 0 : hell, hell);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "UW");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                String pfad = u.getPath() == null ? "/" : u.getPath();
                if (HOST.equals(u.getHost())) {
                    try {
                        if (pfad.startsWith("/icon/")) return new WebResourceResponse("image/png", null, icon(pfad.substring(6)));
                        String typ = pfad.endsWith(".html") ? "text/html" : pfad.endsWith(".woff") ? "font/woff" : "text/plain";
                        return new WebResourceResponse(typ, "utf-8", getAssets().open(pfad.substring(1)));
                    } catch (Exception ignored) {
                    }
                }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Nicht da", new HashMap<>(), new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                if (!HOST.equals(req.getUrl().getHost())) oeffne(new Intent(Intent.ACTION_VIEW, req.getUrl()));
                return true;
            }
        });
        web.loadUrl("https://" + HOST + "/index.html");
        TagesJob.plane(this, pruefer.an("taeglich"));
    }

    @Override
    protected void onDestroy() {
        if (sichtbar == this) sichtbar = null;
        web.destroy();
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("(window.zurueck && window.zurueck()) ? 1 : 0", r -> { if (!"1".equals(r)) moveTaskToBack(true); });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        boolean ok = r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED;
        stelleTaeglich(ok);
        sende("einst", ok ? "" : "Ohne Benachrichtigungen kann ich dir täglich nichts melden.");
    }

    private void stelleTaeglich(boolean an) {
        pruefer.prefs.edit().putBoolean("taeglich", an).apply();
        TagesJob.plane(this, an);
    }

    private InputStream icon(String paket) throws Exception {
        Drawable d = getPackageManager().getApplicationIcon(paket);
        Bitmap b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, 128, 128);
        d.draw(c);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        return new ByteArrayInputStream(o.toByteArray());
    }

    private boolean oeffne(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** An die gerade sichtbare Seite, auch wenn die Activity während der Prüfung neu entstanden ist. */
    private static void sende(String was, String daten) {
        MainActivity m = sichtbar;
        if (m == null) return;
        m.runOnUiThread(() -> {
            if (!m.isDestroyed()) m.web.evaluateJavascript("window.uw&&window.uw(" + JSONObject.quote(was) + "," + JSONObject.quote(daten) + ")", null);
        });
    }

    private JSONObject app(String paket) {
        JSONObject e = pruefer.letztes();
        JSONArray l = e == null ? null : e.optJSONArray("apps");
        for (int i = 0; l != null && i < l.length(); i++) if (paket.equals(l.optJSONObject(i).optString("p"))) return l.optJSONObject(i);
        return null;
    }

    /** In der Seite als window.UW. Adressen kommen immer aus dem gespeicherten Ergebnis, nie aus der Seite. */
    private class Bridge {
        @JavascriptInterface
        public String stand() {
            try {
                JSONObject einst = new JSONObject();
                for (String k : new String[]{"taeglich", "fdroid", "izzy", "github"}) einst.put(k, pruefer.an(k));
                JSONObject e = pruefer.letztes();
                return new JSONObject().put("ergebnis", e == null ? JSONObject.NULL : e).put("einst", einst).put("laeuft", laeuft)
                        .put("version", getPackageManager().getPackageInfo(getPackageName(), 0).versionName).toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void pruefen() {
            synchronized (MainActivity.class) {
                if (laeuft) return;
                laeuft = true;
            }
            new Thread(() -> {
                String fehler = "";
                try {
                    pruefer.pruefe((p, t) -> sende("lauf", p + "|" + t));
                } catch (Throwable e) {
                    fehler = e instanceof Exception ? Pruefer.grund((Exception) e) : "Zu wenig Speicher";
                    android.util.Log.e("UpdateWaechter", "Prüfung", e);
                }
                laeuft = false;
                sende("fertig", fehler);
            }, "pruefen").start();
        }

        /** Leer: Quelle entfernen. Antwort: "" bei Erfolg, sonst der Grund. */
        @JavascriptInterface
        public String quelle(String paket, String eingabe) {
            if (eingabe == null || eingabe.trim().isEmpty()) {
                pruefer.quellen.edit().remove(paket).apply();
                return "";
            }
            String r = Kern.repo(eingabe);
            if (r == null) return "Das ist kein GitHub-Link. So sieht einer aus: https://github.com/name/projekt";
            pruefer.quellen.edit().putString(paket, r).apply();
            return "";
        }

        @JavascriptInterface
        public void setze(String was, boolean an) {
            if (!was.equals("taeglich")) {
                if (was.equals("fdroid") || was.equals("izzy") || was.equals("github")) pruefer.prefs.edit().putBoolean(was, an).apply();
                return;
            }
            runOnUiThread(() -> {
                if (an && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
                } else stelleTaeglich(an);
            });
        }

        @JavascriptInterface
        public void aktion(String was, String paket) {
            runOnUiThread(() -> {
                JSONObject a = app(paket);
                switch (was) {
                    case "laden": {
                        String u = a == null ? "" : a.optString("adresse");
                        if (u.startsWith("https://")) oeffne(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                        break;
                    }
                    case "seite": {
                        if (a == null) break;
                        String q = a.optString("quelle"), u = q.equals("github") ? "https://github.com/" + a.optString("repo") + "/releases/latest"
                                : q.equals("izzy") ? "https://apt.izzysoft.de/fdroid/index/apk/" + paket : "https://f-droid.org/packages/" + paket + "/";
                        oeffne(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                        break;
                    }
                    case "store":
                        oeffne(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + paket)));
                        break;
                    case "play": {
                        // Direkt zur Update-Liste von Google Play, sonst Google Play selbst
                        if (oeffne(new Intent("com.google.android.finsky.VIEW_MY_DOWNLOADS").setPackage("com.android.vending"))) break;
                        Intent i = getPackageManager().getLaunchIntentForPackage("com.android.vending");
                        if (i != null) oeffne(i);
                        break;
                    }
                    case "info":
                        oeffne(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + paket)));
                        break;
                    default:
                }
            });
        }
    }
}
