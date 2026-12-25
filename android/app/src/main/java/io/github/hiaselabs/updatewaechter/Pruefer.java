package io.github.hiaselabs.updatewaechter;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Liest die installierten Apps und vergleicht sie mit F-Droid, IzzyOnDroid und GitHub.
 * Die App-Liste verlässt das Handy nie: F-Droid und IzzyOnDroid liefern ihr ganzes Verzeichnis, verglichen wird hier.
 * GitHub wird nur nach den Repos gefragt, die zu einer App gehören.
 */
final class Pruefer {
    interface Fortschritt { void zeige(int prozent, String text); }

    /** Eigene Apps von Hiaselabs und ein paar bekannte, die ihre APKs selbst auf GitHub veröffentlichen. */
    private static final Map<String, String> BEKANNT = new HashMap<>();
    static {
        BEKANNT.put("io.github.hiaselabs.updatewaechter", "Hiaselabs/update-waechter");
        BEKANNT.put("io.github.hiaselabs.ladebuch", "Hiaselabs/ladebuch");
        BEKANNT.put("io.github.hiaselabs.tastatur", "Hiaselabs/KlarTastatur");
        BEKANNT.put("io.github.hiaselabs.kizentrale", "Hiaselabs/ki-launcher");
        BEKANNT.put("io.github.hiaselabs.wetter", "Hiaselabs/wetter-widget");
        BEKANNT.put("de.laermwaechter", "Hiaselabs/Laermwaechter");
        BEKANNT.put("de.narrhalla.player", "Hiaselabs/Narrhalla-Player");
        BEKANNT.put("io.github.derschranner1.formularhelfer", "Hiaselabs/familien-formularhelfer");
        BEKANNT.put("dev.imranr.obtainium", "ImranR98/Obtainium");
        BEKANNT.put("org.schabi.newpipe", "TeamNewPipe/NewPipe");
    }

    static final String[][] VERZEICHNISSE = {
            {"fdroid", "F-Droid", "https://f-droid.org/repo"},
            {"izzy", "IzzyOnDroid", "https://apt.izzysoft.de/fdroid/repo"},
    };

    private static final Object SPERRE = new Object();
    private final Context ctx;
    final SharedPreferences prefs, quellen;

    Pruefer(Context c) {
        ctx = c.getApplicationContext();
        prefs = ctx.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
        quellen = ctx.getSharedPreferences("quellen", Context.MODE_PRIVATE);
    }

    boolean an(String was) { return prefs.getBoolean(was, !was.equals("taeglich")); }

    // ---------------------------------------------------------------- Installierte Apps

    private static final class App {
        PackageInfo info;
        String name, laden;
        Kern.Installiert kern;
        JSONObject json;
    }

    private List<App> installiert() throws Exception {
        PackageManager pm = ctx.getPackageManager();
        List<App> out = new ArrayList<>();
        for (PackageInfo p : pm.getInstalledPackages(PackageManager.GET_SIGNING_CERTIFICATES)) {
            ApplicationInfo ai = p.applicationInfo;
            if (ai == null) continue;
            boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
            if (system) continue; // kommt mit den Android-Updates
            App a = new App();
            a.info = p;
            a.name = String.valueOf(ai.loadLabel(pm));
            a.laden = laden(pm, p.packageName);
            // Vorinstallierte Google-Apps haben keinen Laden eingetragen, aktualisiert werden sie über Google Play
            if (a.laden.isEmpty() && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    && (p.packageName.startsWith("com.google.") || p.packageName.startsWith("com.android."))) a.laden = "com.android.vending";
            Set<String> sig = new HashSet<>();
            if (p.signingInfo != null) for (Signature s : p.signingInfo.getApkContentsSigners()) sig.add(sha256(s.toByteArray()));
            a.kern = new Kern.Installiert(p.packageName, p.getLongVersionCode(), sig);
            out.add(a);
        }
        return out;
    }

    @SuppressWarnings("deprecation")
    private static String laden(PackageManager pm, String paket) {
        try {
            String s = Build.VERSION.SDK_INT >= 30 ? pm.getInstallSourceInfo(paket).getInstallingPackageName() : pm.getInstallerPackageName(paket);
            return s == null ? "" : s;
        } catch (Exception e) {
            return "";
        }
    }

    private static String ladenName(String paket) {
        switch (paket) {
            case "com.android.vending": return "Google Play";
            case "com.sec.android.app.samsungapps": return "Galaxy Store";
            case "com.amazon.venezia": return "Amazon Appstore";
            case "com.huawei.appmarket": return "AppGallery";
            case "com.xiaomi.mipicks": return "GetApps";
            default: return "";
        }
    }

    private static String sha256(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x));
        return s.toString();
    }

    String repoVon(String paket) {
        String eigen = quellen.getString(paket, null);
        return eigen != null ? eigen : BEKANNT.get(paket);
    }

    // ---------------------------------------------------------------- Prüfen

    /** Dauert je nach Netz ein paar Sekunden bis eine Minute. Nie im UI-Thread aufrufen. */
    JSONObject pruefe(Fortschritt fort) throws Exception {
        synchronized (SPERRE) {
            fort.zeige(3, "Liest deine Apps …");
            List<App> apps = installiert();
            Map<String, Kern.Installiert> kern = new HashMap<>();
            for (App a : apps) {
                kern.put(a.kern.paket, a.kern);
                String l = ladenName(a.laden), repo = repoVon(a.kern.paket);
                a.json = new JSONObject().put("p", a.kern.paket).put("n", a.name)
                        .put("v", a.info.versionName == null ? String.valueOf(a.kern.code) : a.info.versionName)
                        .put("laden", l).put("zeit", a.info.lastUpdateTime)
                        .put("sdk", a.info.applicationInfo.targetSdkVersion)
                        .put("st", l.isEmpty() ? "offen" : "laden");
                if (repo != null) a.json.put("repo", repo).put("eigen", quellen.contains(a.kern.paket));
            }
            JSONArray fehler = new JSONArray();
            List<String> abis = Arrays.asList(Build.SUPPORTED_ABIS);

            int basis = 8;
            for (String[] v : VERZEICHNISSE) {
                if (an(v[0])) {
                    final int b = basis;
                    try {
                        fort.zeige(b, v[1] + ": lädt das Verzeichnis …");
                        File f = verzeichnis(v[0], v[2] + "/index-v2.json", (p, t) -> fort.zeige(b + p * 25 / 100, v[1] + ": " + t));
                        fort.zeige(b + 27, v[1] + ": vergleicht auf dem Handy …");
                        Map<String, Kern.Fund> funde;
                        try (InputStreamReader in = new InputStreamReader(new GZIPInputStream(new BufferedInputStream(new FileInputStream(f)), 65536), StandardCharsets.UTF_8)) {
                            funde = Kern.fdroid(in, kern, Build.VERSION.SDK_INT, abis);
                        } catch (Exception e) {
                            f.delete(); // beim nächsten Mal frisch laden
                            prefs.edit().remove("etag_" + v[0]).apply();
                            throw e;
                        }
                        for (App a : apps) {
                            Kern.Fund x = funde.get(a.kern.paket);
                            if (x != null) trage(a, x, v[0], v[1], x.code > a.kern.code, v[2] + x.datei);
                        }
                    } catch (Exception e) {
                        fehler.put(v[1] + ": " + grund(e));
                    }
                }
                basis += 32;
            }

            if (an("github")) {
                List<App> gh = new ArrayList<>();
                for (App a : apps) if (a.json.has("repo") && (a.json.getBoolean("eigen") || !a.json.getString("st").equals("aktuell") || ladenName(a.laden).isEmpty())) gh.add(a);
                int i = 0;
                for (App a : gh) {
                    fort.zeige(basis + (i++) * 26 / Math.max(1, gh.size()), "GitHub: " + a.name);
                    String repo = a.json.getString("repo");
                    try {
                        Kern.Fund x;
                        try (InputStream in = hole("https://api.github.com/repos/" + repo + "/releases/latest", null, null).getInputStream()) {
                            x = Kern.github(new InputStreamReader(in, StandardCharsets.UTF_8), repo, abis);
                        }
                        Integer cmp = Kern.vergleich(x.version, a.info.versionName);
                        if (cmp == null) {
                            a.json.put("hinweis", "Version „" + x.version + "“ lässt sich nicht vergleichen");
                            continue;
                        }
                        // Ein schon gefundenes Update nur ersetzen, wenn GitHub neuer ist
                        boolean besser = !a.json.getString("st").equals("update") || Integer.valueOf(1).equals(Kern.vergleich(x.version, a.json.optString("neu")));
                        if (besser && (cmp > 0 || !a.json.getString("st").equals("update"))) {
                            trage(a, x, "github", "GitHub", cmp > 0, x.datei.isEmpty() ? "https://github.com/" + repo + "/releases/latest" : x.datei);
                        }
                    } catch (Exception e) {
                        String g = e instanceof FileNotFoundException ? "kein Release gefunden" : grund(e);
                        a.json.put("hinweis", "GitHub: " + g);
                        fehler.put(a.name + ": " + g);
                    }
                }
            }

            fort.zeige(98, "Fertig");
            JSONArray liste = new JSONArray();
            for (App a : apps) liste.put(a.json);
            JSONObject erg = new JSONObject().put("zeit", System.currentTimeMillis()).put("apps", liste).put("fehler", fehler);
            schreibe(new File(ctx.getFilesDir(), "ergebnis.json"), erg.toString());
            return erg;
        }
    }

    private static void trage(App a, Kern.Fund x, String quelle, String name, boolean neuer, String adresse) throws JSONException {
        // F-Droid und IzzyOnDroid können dieselbe App haben: die neuere Version gewinnt
        if (!quelle.equals("github") && a.json.has("code") && a.json.getLong("code") >= x.code) return;
        a.json.put("st", neuer ? "update" : "aktuell").put("quelle", quelle).put("quelleName", name)
                .put("neu", x.version).put("groesse", x.groesse).put("adresse", adresse);
        if (!quelle.equals("github")) a.json.put("code", x.code);
        a.json.remove("hinweis");
        a.json.remove("warnung");
        if (neuer && !x.passt(a.kern.signaturen)) a.json.put("warnung", "Achtung, erst sichern: Neuer Schlüssel, darüber installieren geht nicht. Daten in der App sichern, App deinstallieren, dann neu installieren.");
    }

    JSONObject letztes() {
        try {
            return new JSONObject(lies(new File(ctx.getFilesDir(), "ergebnis.json")));
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- Netz

    static String grund(Exception e) {
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException) return "keine Verbindung";
        if (e instanceof java.net.SocketTimeoutException) return "antwortet nicht";
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    /** Folgt Weiterleitungen selbst und bleibt dabei immer bei https. 304 wird durchgereicht. */
    private static HttpURLConnection hole(String url, String etag, String kodierung) throws IOException {
        for (int i = 0; i < 6; i++) {
            if (!url.startsWith("https://")) throw new IOException("unverschlüsselte Adresse abgelehnt");
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "Update-Waechter");
            if (etag != null) c.setRequestProperty("If-None-Match", etag);
            if (kodierung != null) c.setRequestProperty("Accept-Encoding", kodierung);
            int code = c.getResponseCode();
            if (code == 200 || code == 304) return c;
            String ziel = c.getHeaderField("Location");
            c.disconnect();
            if (code >= 300 && code < 400 && ziel != null) { url = new URL(new URL(url), ziel).toString(); continue; }
            if (code == 404) throw new FileNotFoundException("nicht gefunden");
            if (code == 403 || code == 429) throw new IOException("zu viele Anfragen, in einer Stunde nochmal");
            throw new IOException("Antwort " + code);
        }
        throw new IOException("zu viele Weiterleitungen");
    }

    /** Verzeichnis als gzip-Datei. Hat sich nichts geändert, bleibt die gespeicherte (304). */
    private File verzeichnis(String id, String url, Fortschritt fort) throws IOException {
        File f = new File(ctx.getCacheDir(), id + ".json.gz"), neu = new File(ctx.getCacheDir(), id + ".neu");
        HttpURLConnection c = hole(url, f.exists() ? prefs.getString("etag_" + id, null) : null, "gzip");
        try {
            if (c.getResponseCode() == 304) return f;
            boolean gz = "gzip".equalsIgnoreCase(c.getContentEncoding());
            long total = c.getContentLengthLong(), got = 0;
            int letzte = -1;
            try (InputStream in = c.getInputStream(); OutputStream roh = new FileOutputStream(neu); OutputStream out = gz ? roh : new GZIPOutputStream(roh)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    got += n;
                    int mb = (int) (got >> 20);
                    if (mb != letzte) {
                        letzte = mb;
                        fort.zeige(total > 0 ? (int) (got * 100 / total) : Math.min(90, mb * 3), mb + (total > 0 ? " von " + ((total >> 20) + 1) : "") + " MB geladen");
                    }
                }
            }
            if (total > 0 && got != total) throw new IOException("Download abgebrochen");
            if (!neu.renameTo(f)) throw new IOException("Speichern ging nicht");
            prefs.edit().putString("etag_" + id, c.getHeaderField("ETag")).apply();
            return f;
        } finally {
            c.disconnect();
        }
    }

    static String lies(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16 * 1024];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void schreibe(File f, String s) throws IOException {
        File neu = new File(f.getPath() + ".neu");
        try (OutputStream o = new FileOutputStream(neu)) { o.write(s.getBytes(StandardCharsets.UTF_8)); }
        if (!neu.renameTo(f)) throw new IOException("Speichern ging nicht");
    }
}
