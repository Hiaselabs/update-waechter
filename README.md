# Update-Wächter

Prüft alle installierten Android-Apps auf Updates, direkt auf dem Handy. Ohne Konto, ohne Tracking, ohne eigenen Server.

**Download:** [UpdateWaechter.apk](https://github.com/Hiaselabs/update-waechter/releases/latest/download/UpdateWaechter.apk) (ab Android 10)

## So wird geprüft

| Woher die App kommt | Was passiert |
|---|---|
| F-Droid, IzzyOnDroid | Die App lädt das ganze Verzeichnis und vergleicht auf dem Handy. Es zählen nur Versionen mit derselben Signatur, die auf das Gerät passen. Betas bleiben außen vor. |
| GitHub | Fragt nach dem neuesten Release. Die Hiaselabs-Apps, NewPipe und Obtainium sind schon eingetragen, für andere Apps fügst du einmal den Link ein. |
| Google Play und andere Stores | Lässt sich nicht vergleichen, weil es keine offene Schnittstelle gibt. Die App zeigt, wann es zuletzt ein Update gab, und öffnet die Update-Liste von Google Play. |
| Vorinstallierte System-Apps | Werden ausgelassen, sie kommen mit den Android-Updates. |

„Laden“ öffnet die APK im Browser. Der Update-Wächter installiert selbst nichts. Ob die Signatur passt, prüft Android beim Installieren.

## Datenschutz

Die App-Liste verlässt das Handy nicht. F-Droid und IzzyOnDroid sehen nur, dass jemand ihr Verzeichnis lädt. GitHub sieht, nach welchen Projekten gefragt wird. „Täglich prüfen“ ist ab Werk aus und läuft nur im WLAN.

## Aufbau

| Datei | Inhalt |
|---|---|
| `Kern.java` | Vergleich von Versionen, Lesen der Verzeichnisse. Tests: `sh tools/test.sh` |
| `Pruefer.java` | Installierte Apps lesen, Verzeichnisse laden, Ergebnis speichern |
| `TagesJob.java` | Tägliche Prüfung mit Benachrichtigung |
| `MainActivity.java`, `assets/index.html` | Oberfläche. Die HTML-Datei läuft im Browser als Vorführung. |

Jeder Push auf main baut eine signierte APK und legt ein Release an. Der Signaturschlüssel entsteht beim ersten Lauf und liegt verschlüsselt im Zweig `android-signing`, das Passwort nur im Secret `ANDROID_KEYSTORE_PASSWORD`.

## Lizenz

Der Code steht unter der [MIT-Lizenz](LICENSE). Die Schriften Inter und Space Grotesk stehen unter der SIL Open Font License (`android/app/src/main/assets/fonts/`).
