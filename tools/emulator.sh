#!/bin/bash
# Läuft im Emulator: installiert die App und eine alte Ladebuch-Version, prüft wirklich gegen F-Droid, IzzyOnDroid und GitHub.
P=io.github.hiaselabs.updatewaechter; O=${OUT:-/tmp/emu}; mkdir -p "$O"; F=0
ok(){ if [ "$2" = 1 ]; then echo "OK      $1"; else echo "FEHLER  $1"; F=1; fi; }
curl -fsSL -o /tmp/alt.apk https://github.com/Hiaselabs/ladebuch/releases/download/v1.0.6/Ladebuch.apk
adb install -r /tmp/alt.apk; adb install -r "$1"
adb logcat -c; adb shell am start -W -n $P/.MainActivity; sleep 12
adb exec-out screencap -p > "$O/1-start.png"
ui(){ adb shell uiautomator dump /sdcard/u.xml 2>&1 | grep -v 'dumped to' >&2; adb exec-out cat /sdcard/u.xml; }
XY=""
for i in $(seq 1 15); do
  ui > "$O/ui.xml"
  XY=$(python3 - "$O/ui.xml" <<'PY'
import re,sys
s=open(sys.argv[1],encoding='utf-8',errors='replace').read()
for n in re.findall(r'<node[^>]*>',s):
    if 'Jetzt prüfen' in n:
        x=[int(v) for v in re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1))]
        print((x[0]+x[2])//2,(x[1]+x[3])//2); break
PY
)
  [ -n "$XY" ] && break; sleep 3
done
echo "Sichtbar: $(grep -o ' \(text\|content-desc\)="[^"]\+"' "$O/ui.xml" | head -30 | tr '\n' '|')"
adb exec-out screencap -p > "$O/1-start.png"
ok "Oberfläche da, Knopf gefunden ($XY)" "$([ -n "$XY" ] && echo 1)"
adb shell input tap $XY; sleep 2; adb exec-out screencap -p > "$O/1b-prueft.png"
for i in $(seq 1 60); do sleep 3; adb shell run-as $P ls files/ergebnis.json 2>/dev/null | grep -q ergebnis && break; done
sleep 4; adb exec-out screencap -p > "$O/2-ergebnis.png"
adb shell run-as $P cat files/ergebnis.json > "$O/ergebnis.json"
python3 - "$O/ergebnis.json" <<'PY'
import json,sys
e=json.load(open(sys.argv[1])); print('Fehler:',e['fehler'])
for a in e['apps']: print(a['st'],a['p'],a['v'],a.get('neu',''),a.get('quelleName',''),a.get('adresse',''),a.get('hinweis',''))
l=[a for a in e['apps'] if a['p']=='io.github.hiaselabs.ladebuch'][0]
assert l['st']=='update' and l['adresse'].endswith('/Ladebuch.apk'), l
assert not [f for f in e['fehler'] if 'Droid' in f], e['fehler']
PY
ok "altes Ladebuch als Update erkannt, Verzeichnisse gelesen" "$([ $? = 0 ] && echo 1)"
adb shell ls -la /data/data/$P/cache 2>/dev/null; adb shell run-as $P ls -la cache
adb logcat -d | grep -E "FATAL EXCEPTION|E AndroidRuntime|UpdateWaechter|chromium|Console" | head -40 | tee "$O/log.txt"
ok "kein Absturz" "$(grep -q 'FATAL EXCEPTION' "$O/log.txt" || echo 1)"
exit $F
