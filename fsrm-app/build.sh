#!/usr/bin/env bash
# Build APK ด้วย aapt2 + javac + d8 + apksigner (ไม่ใช้ Gradle)
set -euo pipefail
cd "$(dirname "$0")"

APP=FSRM

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
  for d in "${LOCALAPPDATA:-}/Android/Sdk" "$HOME/Android/Sdk" "$HOME/Library/Android/sdk"; do
    [ -d "$d" ] && SDK="$d" && break
  done
fi
[ -d "$SDK" ] || { echo "ไม่พบ Android SDK — ตั้งค่า ANDROID_HOME ก่อน"; exit 1; }

BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLATFORM="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
JAR="$PLATFORM/android.jar"
EXE=""; [ "${OS:-}" = "Windows_NT" ] && EXE=".exe"
echo "build-tools: $BT"; echo "platform:    $PLATFORM"

[ -f res/mipmap-xxhdpi/ic_launcher.png ] || { echo "ขาด res/mipmap-xxhdpi/ic_launcher.png"; exit 1; }

rm -rf build && mkdir -p build/gen build/obj build/dex

"$BT/aapt2$EXE" compile --dir res -o build/res.zip
"$BT/aapt2$EXE" link -o build/app.unsigned.apk \
  -I "$JAR" --manifest AndroidManifest.xml \
  --min-sdk-version 29 --target-sdk-version 34 \
  --version-code 1 --version-name 1.0 \
  --java build/gen build/res.zip

find src build/gen -name '*.java' > build/sources.txt
javac --release 8 -Xlint:-options -classpath "$JAR" -d build/obj @build/sources.txt

find build/obj -name '*.class' > build/classes.txt
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api 29 --lib "$JAR" --output build/dex @build/classes.txt

( cd build/dex && jar uMf ../app.unsigned.apk classes.dex )

"$BT/zipalign$EXE" -f 4 build/app.unsigned.apk build/app.aligned.apk

if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias key0 -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=FSRM"
fi
java -jar "$BT/lib/apksigner.jar" sign --ks debug.keystore \
  --ks-pass pass:android --key-pass pass:android \
  --out "$APP.apk" build/app.aligned.apk

echo "✅ สร้างเสร็จ: $(pwd)/$APP.apk"
