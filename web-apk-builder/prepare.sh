#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
: "${R8_JAR:=/tmp/poke-android-r8.jar}"
: "${ANDROID_JAR:=/tmp/poke-agent-port/android-27-alt.jar}"
: "${FRAMEWORK_APK:=/usr/share/android-framework-res/framework-res.apk}"
mkdir -p template .build/classes .build/dex
javac --release 8 -encoding UTF-8 -cp "$ANDROID_JAR" -d .build/classes src/example/offlineweb/*.java
java -cp "$R8_JAR" com.android.tools.r8.D8 --min-api 24 --lib "$ANDROID_JAR" --output .build/dex .build/classes/example/offlineweb/*.class
aapt package -f -M AndroidManifest.xml -I "$FRAMEWORK_APK" -F .build/base.apk
unzip -p .build/base.apk AndroidManifest.xml > template/AndroidManifest.xml
cp .build/dex/classes.dex template/classes.dex
${BUN:-bun} -e 'import {writeFile} from "node:fs/promises";import {readFile} from "node:fs/promises";import {zipTemplate} from "./build.mjs";await writeFile("template/unsigned-template.apk",zipTemplate(await readFile("template/AndroidManifest.xml"),await readFile("template/classes.dex")));'
