#!/bin/sh
# Prüft die Vergleichslogik ohne Android. android.util.JsonReader entspricht dem JsonReader aus Gson.
set -e
cd "$(dirname "$0")/.."
T=$(mktemp -d)
G=${GSON:-/usr/share/java/gson.jar}
if [ ! -f "$G" ]; then G="$T/gson.jar"; curl -fsSL -o "$G" https://repo1.maven.org/maven2/com/google/code/gson/gson/2.11.0/gson-2.11.0.jar; fi
sed 's/android\.util\.Json/com.google.gson.stream.Json/' android/app/src/main/java/io/github/hiaselabs/updatewaechter/Kern.java > "$T/Kern.java"
javac -encoding UTF-8 -cp "$G" -d "$T/out" "$T/Kern.java" test/KernTest.java
java -cp "$G:$T/out" io.github.hiaselabs.updatewaechter.KernTest "$@"
rm -rf "$T"
