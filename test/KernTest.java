package io.github.hiaselabs.updatewaechter;

import java.io.StringReader;
import java.util.*;

/** Aufruf: sh tools/test.sh */
public class KernTest {
    static int n;
    static void gleich(Object soll, Object ist, String was) {
        n++;
        if (!Objects.equals(soll, ist)) throw new AssertionError(was + ": erwartet " + soll + ", bekommen " + ist);
    }

    static String v(long code, String name, String sig, int min, String abi, String extra) {
        return "\"h" + code + name + "\":{\"added\":1,\"file\":{\"name\":\"/a_" + code + ".apk\",\"sha256\":\"x\",\"size\":" + (code * 10) + ",\"ipfsCIDv1\":null},"
                + "\"manifest\":{\"versionName\":\"" + name + "\",\"versionCode\":" + code + ",\"usesSdk\":{\"minSdkVersion\":" + min + ",\"targetSdkVersion\":35},"
                + "\"signer\":{\"sha256\":[\"" + sig + "\"]},\"usesPermission\":[{\"name\":\"p\"}]" + (abi == null ? "" : ",\"nativecode\":[\"" + abi + "\"]") + "}" + extra + "}";
    }

    public static void main(String[] args) throws Exception {
        // Versionen
        gleich(1, Kern.vergleich("v1.0.10", "1.0.9"), "zehn nach neun");
        gleich(0, Kern.vergleich("v1.0", "1.0.0"), "Nullen");
        gleich(-1, Kern.vergleich("1.2", "1.10"), "älter");
        gleich(0, Kern.vergleich("2.18.2+free", "2.18.2"), "Zusatz");
        gleich(1, Kern.vergleich("app-v2-3.1.0", "3.0.9"), "Zahl im Namen");
        gleich(null, Kern.vergleich("latest", "1.0"), "ohne Zahl");
        gleich(1, Kern.vergleich("20261224093000999999", "20261224093000999998"), "sehr lange Zahl");
        // GitHub-Links
        gleich("Hiaselabs/ladebuch", Kern.repo(" https://github.com/Hiaselabs/ladebuch/releases/latest "), "Link");
        gleich("a/b.c", Kern.repo("a/b.c"), "kurz");
        gleich("a/b", Kern.repo("https://github.com/a/b.git"), ".git");
        gleich(null, Kern.repo("https://gitlab.com/a/b"), "anderer Dienst");
        gleich(null, Kern.repo("https://github.com/nur-name"), "ohne Repo");
        gleich(null, Kern.repo("../x"), "Pfad");
        gleich(null, Kern.repo("a/.."), "Pfad 2");
        // F-Droid
        Map<String, Kern.Installiert> apps = new HashMap<>();
        for (String p : new String[]{"org.a", "org.fremd", "org.gleich"}) apps.put(p, new Kern.Installiert(p, 5, new HashSet<>(List.of("aa"))));
        String j = "{\"repo\":{\"name\":{\"de\":\"x\"},\"packages\":1},\"packages\":{"
                + "\"org.a\":{\"metadata\":{\"name\":{\"de\":\"A\"},\"versions\":{}},\"versions\":{"
                + v(7, "1.7", "AA", 24, null, "") + "," + v(8, "1.8", "aa", 24, "arm64-v8a", "") + "," + v(9, "1.9", "aa", 24, "x86", "") + ","
                + v(10, "2.0", "aa", 99, null, "") + "," + v(11, "2.1-beta", "aa", 24, null, ",\"releaseChannels\":[\"Beta\"]") + "," + v(12, "9", "bb", 24, null, "") + "}},"
                + "\"nicht.installiert\":{\"versions\":{" + v(99, "99", "aa", 1, null, "") + "}},"
                + "\"org.fremd\":{\"versions\":{" + v(6, "6", "bb", 1, null, "") + "}},"
                + "\"org.gleich\":{\"versions\":{" + v(5, "5", "aa", 1, null, "") + "}}}}";
        Map<String, Kern.Fund> f = Kern.fdroid(new StringReader(j), apps, 34, List.of("arm64-v8a", "armeabi-v7a"));
        gleich(Set.of("org.a", "org.gleich"), f.keySet(), "gefundene Apps (fremde Signatur zählt nicht)");
        gleich("1.8", f.get("org.a").version, "neueste passende Version");
        gleich(80L, f.get("org.a").groesse, "Größe");
        gleich("/a_8.apk", f.get("org.a").datei, "Datei");
        try { Kern.fdroid(new StringReader("{\"error\":1}"), apps, 34, List.of()); throw new AssertionError("falsches Format angenommen"); }
        catch (java.io.IOException ok) { n++; }
        // GitHub
        String kopf = "{\"url\":\"u\",\"tag_name\":\"v1.2\",\"author\":{\"a\":[1]},\"body\":null,\"assets\":[";
        gleich("https://github.com/a/b/releases/download/v1.2/App.apk", Kern.github(new StringReader(kopf + a("App.apk") + "," + a("App.apk.sha256") + "]}"), "a/b", List.of("arm64-v8a")).datei, "eine APK");
        gleich("https://github.com/a/b/releases/download/v1.2/app-arm64-v8a.apk", Kern.github(new StringReader(kopf + a("app-x86_64.apk") + "," + a("app-arm64-v8a.apk") + "," + a("app-universal.apk") + "]}"), "a/b", List.of("arm64-v8a", "armeabi-v7a")).datei, "passende APK");
        gleich("", Kern.github(new StringReader(kopf + a("eins.apk") + "," + a("zwei.apk") + "]}"), "a/b", List.of("arm64-v8a")).datei, "unklar, also Release-Seite");
        String k1 = "a".repeat(64), k2 = "b".repeat(64);
        Kern.Fund g1 = Kern.github(new StringReader("{\"tag_name\":\"v2\",\"body\":\"Text\\n\\nPasst über installierte Apps mit Schlüssel (SHA-256): " + k1 + "\\nmehr " + k2 + "\",\"assets\":[]}"), "a/b", List.of());
        gleich(true, g1.passt(java.util.Set.of(k1)), "gleicher Schlüssel passt");
        gleich(false, g1.passt(java.util.Set.of(k2)), "anderer Schlüssel warnt");
        gleich(true, Kern.github(new StringReader("{\"tag_name\":\"v2\",\"body\":null,\"assets\":[]}"), "a/b", List.of()).passt(java.util.Set.of(k2)), "ohne Angabe keine Warnung");
        gleich("", Kern.github(new StringReader(kopf + "{\"name\":\"x.apk\",\"browser_download_url\":\"https://boese.example/x.apk\"}]}"), "a/b", List.of()).datei, "fremde Adresse");
        if (args.length > 0) for (String datei : args) { // echte Antwort von GitHub
            Kern.Fund g = Kern.github(new java.io.FileReader(datei), "Hiaselabs/" + new java.io.File(datei).getName().replace(".json", ""), List.of("arm64-v8a"));
            System.out.println(datei + " → " + Kern.zahlen(g.version) + " " + g.datei + " " + g.groesse);
        }
        System.out.println("KernTest: " + n + " Prüfungen ok");
    }

    static String a(String name) {
        return "{\"name\":\"" + name + "\",\"uploader\":{\"id\":1},\"size\":5,\"browser_download_url\":\"https://github.com/a/b/releases/download/v1.2/" + name + "\"}";
    }
}
