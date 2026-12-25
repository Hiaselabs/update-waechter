package io.github.hiaselabs.updatewaechter;

import android.util.JsonReader;
import android.util.JsonToken;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Die Prüflogik ohne Oberfläche und ohne Netz. Wird in test/KernTest.java geprüft. */
final class Kern {
    private Kern() { }

    /** Eine installierte App, soweit sie für den Vergleich gebraucht wird. */
    static final class Installiert {
        final String paket;
        final long code;
        final Set<String> signaturen; // SHA-256, klein geschrieben

        Installiert(String paket, long code, Set<String> signaturen) {
            this.paket = paket;
            this.code = code;
            this.signaturen = signaturen;
        }
    }

    /** Die beste Version, die eine Quelle für dieses Handy hat. */
    static final class Fund {
        String version = "";
        long code;
        long groesse;
        /** F-Droid: Pfad im Repo. GitHub: ganze Adresse der APK, "" wenn es keine eindeutige gibt. */
        String datei = "";
        /** GitHub: Schlüssel aus dem Release-Text, über deren Apps sich die APK installieren lässt. Leer = keine Angabe. */
        final Set<String> schluessel = new HashSet<>();

        boolean passt(Set<String> installiert) {
            if (schluessel.isEmpty() || installiert.isEmpty()) return true;
            for (String s : installiert) if (schluessel.contains(s)) return true;
            return false;
        }
    }

    private static final Pattern SCHLUESSEL = Pattern.compile("Schlüssel \\(SHA-256\\):([^\\n]*)"), FINGER = Pattern.compile("[0-9a-f]{64}");

    // ---------------------------------------------------------------- Versionen

    private static final Pattern ZAHLEN = Pattern.compile("\\d+(?:\\.\\d+)*");

    /** „v1.0.9“, „release-2.18.2+free“ → 1.0.9, 2.18.2. Ohne Zahl: null. */
    static String zahlen(String s) {
        if (s == null) return null;
        Matcher m = ZAHLEN.matcher(s);
        String best = null;
        while (m.find()) { // die Gruppe mit den meisten Punkten, bei Gleichstand die erste
            if (best == null || punkte(m.group()) > punkte(best)) best = m.group();
        }
        return best;
    }

    private static int punkte(String s) { return s.length() - s.replace(".", "").length(); }

    /** 1: neu ist neuer, 0: gleich, -1: älter, null: nicht vergleichbar. */
    static Integer vergleich(String neu, String alt) {
        String a = zahlen(neu), b = zahlen(alt);
        if (a == null || b == null) return null;
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            java.math.BigInteger p = i < x.length ? new java.math.BigInteger(x[i]) : java.math.BigInteger.ZERO;
            java.math.BigInteger q = i < y.length ? new java.math.BigInteger(y[i]) : java.math.BigInteger.ZERO;
            int d = p.compareTo(q);
            if (d != 0) return d > 0 ? 1 : -1;
        }
        return 0;
    }

    private static final Pattern REPO = Pattern.compile(
            "^(?:https?://)?(?:www\\.)?(?:github\\.com/)?([A-Za-z0-9][A-Za-z0-9-]{0,38})/([A-Za-z0-9._-]{1,100}?)(?:\\.git)?(?:[/?#].*)?$");

    /** GitHub-Link oder „name/repo“ → „name/repo“, sonst null. */
    static String repo(String eingabe) {
        if (eingabe == null) return null;
        Matcher m = REPO.matcher(eingabe.trim());
        if (!m.matches() || m.group(2).equals(".") || m.group(2).equals("..") || m.group(1).equalsIgnoreCase("github")
                && m.group(2).equalsIgnoreCase("com")) return null;
        return m.group(1) + "/" + m.group(2);
    }

    // ---------------------------------------------------------------- F-Droid-Verzeichnis (index-v2.json)

    /**
     * Liest das ganze Verzeichnis Stück für Stück und merkt sich nur, was installiert ist. Verglichen wird auf dem
     * Handy, der Server erfährt nicht, welche Apps das sind. Es zählen nur Versionen, die mit demselben Schlüssel
     * signiert sind (sonst lehnt Android das Update ab), auf dieses Android passen und keine Testversionen sind.
     */
    static Map<String, Fund> fdroid(Reader in, Map<String, Installiert> apps, int sdk, List<String> abis) throws IOException {
        Map<String, Fund> out = new HashMap<>();
        boolean gesehen = false;
        JsonReader r = new JsonReader(in);
        r.beginObject();
        while (r.hasNext()) {
            if (!r.nextName().equals("packages")) { r.skipValue(); continue; }
            gesehen = true;
            r.beginObject();
            while (r.hasNext()) {
                Installiert app = apps.get(r.nextName());
                if (app == null) { r.skipValue(); continue; }
                Fund f = paket(r, app, sdk, abis);
                if (f != null) out.put(app.paket, f);
            }
            r.endObject();
        }
        r.endObject();
        if (!gesehen) throw new IOException("Verzeichnis hat ein unbekanntes Format");
        return out;
    }

    private static Fund paket(JsonReader r, Installiert app, int sdk, List<String> abis) throws IOException {
        Fund best = null;
        r.beginObject();
        while (r.hasNext()) {
            if (!r.nextName().equals("versions")) { r.skipValue(); continue; }
            r.beginObject();
            while (r.hasNext()) {
                r.nextName();
                Fund f = version(r, app, sdk, abis);
                if (f != null && (best == null || f.code > best.code)) best = f;
            }
            r.endObject();
        }
        r.endObject();
        return best;
    }

    private static Fund version(JsonReader r, Installiert app, int sdk, List<String> abis) throws IOException {
        Fund f = new Fund();
        boolean passt = true, signatur = false;
        r.beginObject();
        while (r.hasNext()) {
            switch (r.nextName()) {
                case "file":
                    r.beginObject();
                    while (r.hasNext()) {
                        switch (r.nextName()) {
                            case "name": f.datei = text(r); break;
                            case "size": f.groesse = zahl(r); break;
                            default: r.skipValue();
                        }
                    }
                    r.endObject();
                    break;
                case "releaseChannels":
                    if (!liste(r).isEmpty()) passt = false; // Beta
                    break;
                case "manifest":
                    r.beginObject();
                    while (r.hasNext()) {
                        switch (r.nextName()) {
                            case "versionName": f.version = text(r); break;
                            case "versionCode": f.code = zahl(r); break;
                            case "nativecode": {
                                List<String> n = liste(r);
                                if (!n.isEmpty()) { n.retainAll(abis); if (n.isEmpty()) passt = false; }
                                break;
                            }
                            case "usesSdk":
                                r.beginObject();
                                while (r.hasNext()) {
                                    if (r.nextName().equals("minSdkVersion")) { if (zahl(r) > sdk) passt = false; }
                                    else r.skipValue();
                                }
                                r.endObject();
                                break;
                            case "signer":
                                r.beginObject();
                                while (r.hasNext()) {
                                    if (r.nextName().equals("sha256")) {
                                        for (String s : liste(r)) if (app.signaturen.contains(s.toLowerCase(Locale.ROOT))) signatur = true;
                                    } else r.skipValue();
                                }
                                r.endObject();
                                break;
                            default: r.skipValue();
                        }
                    }
                    r.endObject();
                    break;
                default: r.skipValue();
            }
        }
        r.endObject();
        return passt && signatur ? f : null;
    }

    // ---------------------------------------------------------------- GitHub (releases/latest)

    static Fund github(Reader in, String repo, List<String> abis) throws IOException {
        Fund f = new Fund();
        List<String[]> apks = new ArrayList<>();
        JsonReader r = new JsonReader(in);
        r.beginObject();
        while (r.hasNext()) {
            switch (r.nextName()) {
                case "tag_name": f.version = text(r); break;
                case "body":
                    Matcher z = SCHLUESSEL.matcher(text(r));
                    if (z.find()) for (Matcher h = FINGER.matcher(z.group(1)); h.find(); ) f.schluessel.add(h.group());
                    break;
                case "assets":
                    r.beginArray();
                    while (r.hasNext()) {
                        String[] a = {"", "", "0"};
                        r.beginObject();
                        while (r.hasNext()) {
                            switch (r.nextName()) {
                                case "name": a[0] = text(r); break;
                                case "browser_download_url": a[1] = text(r); break;
                                case "size": a[2] = String.valueOf(zahl(r)); break;
                                default: r.skipValue();
                            }
                        }
                        r.endObject();
                        if (a[0].toLowerCase(Locale.ROOT).endsWith(".apk")
                                && a[1].regionMatches(true, 0, "https://github.com/" + repo + "/", 0, 20 + repo.length())) apks.add(a);
                    }
                    r.endArray();
                    break;
                default: r.skipValue();
            }
        }
        r.endObject();
        String[] a = waehle(apks, abis);
        if (a != null) { f.datei = a[1]; f.groesse = Long.parseLong(a[2]); }
        return f;
    }

    private static final List<String> ABI_WORTE = Arrays.asList("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "arm64", "aarch64", "armv7", "universal");

    /** Die eine passende APK. Bei mehreren ohne klare Zuordnung lieber keine, dann öffnet sich die Release-Seite. */
    private static String[] waehle(List<String[]> apks, List<String> abis) {
        if (apks.size() == 1) return apks.get(0);
        for (String abi : abis) {
            List<String> worte = abi.equals("arm64-v8a") ? Arrays.asList("arm64-v8a", "arm64", "aarch64")
                    : abi.equals("armeabi-v7a") ? Arrays.asList("armeabi-v7a", "armv7") : Arrays.asList(abi);
            for (String w : worte) {
                String[] treffer = null;
                int n = 0;
                for (String[] a : apks) if (a[0].toLowerCase(Locale.ROOT).contains(w)) { treffer = a; n++; }
                if (n == 1) return treffer;
            }
        }
        String[] treffer = null;
        int n = 0;
        for (String[] a : apks) {
            String l = a[0].toLowerCase(Locale.ROOT);
            if (l.contains("universal")) return a;
            boolean frei = true;
            for (String w : ABI_WORTE) if (l.contains(w)) frei = false;
            if (frei) { treffer = a; n++; }
        }
        return n == 1 ? treffer : null;
    }

    // ---------------------------------------------------------------- JSON-Hilfen

    private static String text(JsonReader r) throws IOException {
        if (r.peek() == JsonToken.NULL) { r.nextNull(); return ""; }
        return r.nextString();
    }

    private static long zahl(JsonReader r) throws IOException {
        if (r.peek() == JsonToken.NULL) { r.nextNull(); return 0; }
        return r.nextLong();
    }

    private static List<String> liste(JsonReader r) throws IOException {
        List<String> l = new ArrayList<>();
        if (r.peek() == JsonToken.NULL) { r.nextNull(); return l; }
        r.beginArray();
        while (r.hasNext()) l.add(text(r));
        r.endArray();
        return l;
    }
}
