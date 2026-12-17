#!/bin/sh
# Builds  JellyLokal-TV-v<version>.apk and JellyLokal-Android-v<version>.apk with plain SDK tools (no Gradle).
# Needs: an Android SDK (platform 34 + build-tools) and a JDK 17+.
# Env: ANDROID_HOME, VERSION_NAME, VERSION_CODE, TEST_EXPORT=1 (emulator test build), DEBUG_TV=1 (TV build with web inspection, for a real TV).
# TV: Android TV launcher + banner, remote navigation with the cursor on by default.  Android: phone/tablet launcher, touch.
set -e
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)   # newest build-tools installed
JAR=$SDK/platforms/android-34/android.jar
VERSION_CODE=${VERSION_CODE:-22721}
VERSION_NAME=${VERSION_NAME:-1.0.0-jellylokal.1}   # CI overrides both from the release tag
VERSION="--version-code $VERSION_CODE --version-name $VERSION_NAME"
cd "$(dirname "$0")"
# Refresh the security-patched Guava runtime before javac and D8.
sh ./scripts/update-android-deps.sh
LIBS=$(printf "%s:" libs/*.jar)
rm -rf build && mkdir -p build/classes
# Jelly Lokal only needs the Sinhala subtitle font from the shared asset set.
mkdir -p build/jelly-assets
cp assets/NotoSansSinhala-Regular.ttf build/jelly-assets/

# Release key, created once. Back up release.jks + release.pass: updates need the same key.
if [ ! -f release.jks ]; then
  (umask 077; openssl rand -hex 24 > release.pass)
  keytool -genkeypair -keystore release.jks -storetype PKCS12 -alias weblock -keyalg RSA -keysize 4096 \
    -validity 10000 -dname "CN=WebLock" -storepass "$(cat release.pass)" >/dev/null
  chmod 600 release.jks
fi

$BT/aapt2 compile --dir res -o build/res.zip
# Link once to generate R.java for the compiler, then once per flavor for the real packages
mkdir -p build/flavor-tv && echo tv > build/flavor-tv/flavor
$BT/aapt2 link -o build/r.apk -I "$JAR" --manifest AndroidManifest.xml --custom-package me.champdev.weblock build/res.zip -A build/jelly-assets -A build/flavor-tv --java build \
  --min-sdk-version 26 --target-sdk-version 34 $VERSION
javac -encoding UTF-8 -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -classpath "$LIBS" \
  -d build/classes $(find src build/me -name '*.java')
# Compile DEX in release mode: strip debug-only metadata while keeping the full
# class set until a reflection-safe R8 shrink pass has been validated separately.
$BT/d8 --release --lib "$JAR" --min-api 26 --output build $(find build/classes -name '*.class') $(ls libs/*.jar)
# Jelly Lokal uses Media3/Jellyfin only; no torrent JNI libraries are packaged.

pack() { # $1 = tv | android, $2 = manifest, $3 = output name
  mkdir -p build/flavor-$1 && echo $1 > build/flavor-$1/flavor
  $BT/aapt2 link -o build/$1.apk -I "$JAR" --manifest "$2" --custom-package me.champdev.weblock build/res.zip -A build/jelly-assets -A build/flavor-$1 \
    --min-sdk-version 26 --target-sdk-version 34 $VERSION
  (cd build && zip -q "$1.apk" classes*.dex
    # Native libraries are optional: Jelly Lokal no longer ships libtorrent JNI.
    if [ -d lib ]; then zip -qr "$1.apk" lib; fi
  )
  $BT/zipalign -f -p 4 build/$1.apk build/$1-aligned.apk
  $BT/apksigner sign --ks release.jks --ks-pass file:release.pass --v4-signing-enabled false --out "$3" build/$1-aligned.apk
  # Verify the Jellyfin launcher and the transplanted StreamHub player are registered.
  "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q 'me.champdev.weblock.JellyfinActivity' || { echo "ERROR: JellyfinActivity missing from APK manifest: $3"; exit 1; }
  "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q 'me.champdev.weblock.PlayerActivity' || { echo "ERROR: PlayerActivity missing from APK manifest: $3"; exit 1; }
  "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q 'me.champdev.weblock.DownloadsActivity' || { echo "ERROR: DownloadsActivity missing from APK manifest: $3"; exit 1; }
  for forbidden in SiteScanActivity WebActivity IptvActivity AuthActivity TitleActivity NuvioResolverActivity; do
    if "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q "me.champdev.weblock.$forbidden"; then
      echo "ERROR: StreamHub-only component $forbidden must not be registered in Jelly Lokal"; exit 1
    fi
  done
  echo "built $(pwd)/$3"
}
# The phone build has no TV launcher entry and no TV banner
sed -e '/LEANBACK_LAUNCHER/d' -e 's| android:banner="@drawable/banner"||' AndroidManifest.xml > build/AndroidManifest-android.xml
# The version is in the file name, so you can tell builds apart in Telegram, Downloads and on the TV
if [ -n "$TEST_EXPORT" ]; then # emulator testing: WebActivity + IptvActivity exported so `adb shell am start` can open a test page, and Home answers the HOME key (the emulator has no other launcher)
  sed -e 's|\(\.WebActivity" android:exported="\)false|\1true|' -e 's|<application |<application android:debuggable="true" |' -e 's|\(\.IptvActivity" android:exported="\)false|\1true|' -e 's|\(\.TitleActivity" android:exported="\)false|\1true|' -e 's|\(\.PlayerActivity" android:exported="\)false|\1true|' -e 's|\(\.DownloadsActivity" android:exported="\)false|\1true|' -e 's|\(\.AuthActivity" android:exported="\)false|\1true|' -e 's|\(\.Cast\$Keep" android:exported="\)false|\1true|' -e 's|<category android:name="android.intent.category.LEANBACK_LAUNCHER"/>|&<category android:name="android.intent.category.HOME"/><category android:name="android.intent.category.DEFAULT"/>|' AndroidManifest.xml > build/AndroidManifest-test.xml
  pack tv build/AndroidManifest-test.xml JellyLokal-TV-test.apk
  sed -e '/LEANBACK_LAUNCHER/d' -e 's| android:banner="@drawable/banner"||' build/AndroidManifest-test.xml > build/AndroidManifest-android-test.xml
  pack android build/AndroidManifest-android-test.xml JellyLokal-Android-test.apk
  exit 0
fi
if [ -n "$DEBUG_TV" ]; then # a real device: the normal TV build with web inspection on (chrome://inspect), nothing else changed
  sed -e 's|<application |<application android:debuggable="true" |' AndroidManifest.xml > build/AndroidManifest-debug.xml
  pack tv build/AndroidManifest-debug.xml JellyLokal-TV-debug.apk
  exit 0
fi
rm -f JellyLokal\**.apk Jelly-Lokal-v*.zip Jelly-Lokal-v*-SHA256SUMS.txt
pack tv AndroidManifest.xml  JellyLokal-TV-v$VERSION_NAME.apk
pack android build/AndroidManifest-android.xml JellyLokal-Android-v$VERSION_NAME.apk
# A single clearly named package contains both device variants and their SHA-256 manifest.
TV_APK="JellyLokal-TV-v$VERSION_NAME.apk"
ANDROID_APK="JellyLokal-Android-v$VERSION_NAME.apk"
ZIP_NAME="Jelly-Lokal-v$VERSION_NAME.zip"
SUM_NAME="Jelly-Lokal-v$VERSION_NAME-SHA256SUMS.txt"
sha256sum "$TV_APK" "$ANDROID_APK" > "$SUM_NAME"
zip -q "$ZIP_NAME" "$TV_APK" "$ANDROID_APK" "$SUM_NAME"
echo "packaged $(pwd)/$ZIP_NAME"
