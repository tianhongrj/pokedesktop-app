#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
: "${STAGE:?Stage with assets/runtime.zip and lib/arm64-v8a}"
: "${R8_JAR:?Path to D8 jar}"
: "${SIGNING_KEYSTORE:?APK signing keystore}"
: "${SIGNING_STOREPASS:?APK signing password}"
OUT=${OUTPUT_DIR:-$PWD/out}
SDK_JAR=${ANDROID_PLATFORM_JAR:-/tmp/poke-agent-port/android-27-alt.jar}
FRAMEWORK=${ANDROID_RESOURCE_FRAMEWORK:-/usr/share/android-framework-res/framework-res.apk}
JSON_JAR=${JSON_JAR:-/usr/share/java/com.android.json.jar}
B=$(mktemp -d)
mkdir -p "$OUT" "$B/classes" "$B/tests"
javac --release 8 -encoding UTF-8 -cp "$JSON_JAR" -d "$B/tests" src/com/pokedesktop/mobile/{PokeApi,CacheProbe}.java tests/ProtocolTest.java
java -cp "$B/tests:$JSON_JAR" com.pokedesktop.mobile.ProtocolTest
javac --release 8 -encoding UTF-8 -cp "$SDK_JAR" -d "$B/classes" src/com/pokedesktop/mobile/*.java
java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 26 --lib "$SDK_JAR" --output "$B" "$B"/classes/com/pokedesktop/mobile/*.class
aapt package -f -M AndroidManifest.xml -S res -I "$FRAMEWORK" -F "$B/base.apk"
python3 - "$B" "$STAGE" <<'PY'
from pathlib import Path
from zipfile import ZipFile,ZIP_DEFLATED,ZIP_STORED
import sys
b,p=map(Path,sys.argv[1:]);
with ZipFile(b/'base.apk','a') as z:
 z.write(b/'classes.dex','classes.dex',ZIP_DEFLATED)
 z.write(p/'assets/runtime.zip','assets/runtime.zip',ZIP_STORED)
 for f in sorted((p/'lib/arm64-v8a').glob('*.so')): z.write(f,'lib/arm64-v8a/'+f.name,ZIP_DEFLATED,compresslevel=4)
PY
zipalign -f 4 "$B/base.apk" "$B/aligned.apk"
export SIGNING_STOREPASS
apk="$OUT/Poke-Desktop-Agent-0.11.0-android.8-arm64.apk"
apksigner sign --v4-signing-enabled false --ks "$SIGNING_KEYSTORE" --ks-pass env:SIGNING_STOREPASS --out "$apk" "$B/aligned.apk"
apksigner verify --verbose "$apk"
zipalign -c 4 "$apk"
aapt dump badging "$apk" | sed -n '1,13p'
sha256sum "$apk"
