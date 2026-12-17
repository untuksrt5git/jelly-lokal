#!/bin/sh
# Builds  JellyLokal-TV-v<version>.apk and JellyLokal-Android-v<version>.apk with plain SDK tools (no Gradle).
# Needs: an Android SDK (platform 34 + build-tools) and a JDK 17+.
# Env: ANDROID_HOME, VERSION_NAME, VERSION_CODE, DEBUG_TV=1 (TV build with web inspection, for a real TV).
# TV: Android TV launcher and remote navigation. Android: phone/tablet launcher and touch.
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
# Never replace a lone keystore/password file: it may be the only surviving part
# of the signing identity and must be recovered instead of silently rotated.
if [ -e release.jks ] || [ -e release.pass ]; then
  if [ ! -s release.jks ] || [ ! -s release.pass ]; then
    echo "ERROR: incomplete signing key pair; restore both release.jks and release.pass before building." >&2
    exit 1
  fi
  # apksigner reads the store password and private-key password as two lines.
  # Upgrade legacy one-line password files by repeating the same password; never
  # replace the keystore or change its password/signing identity.
  PASS_LINES=$(awk 'END { print NR }' release.pass)
  if [ "$PASS_LINES" -eq 1 ]; then
    STORE_PASS=$(cat release.pass)
    (umask 077; printf '%s\n%s\n' "$STORE_PASS" "$STORE_PASS" > release.pass.tmp)
    mv release.pass.tmp release.pass
  elif [ "$PASS_LINES" -ne 2 ]; then
    echo "ERROR: release.pass must contain one legacy password line or two signing password lines." >&2
    exit 1
  fi
else
  STORE_PASS=$(openssl rand -hex 24)
  (umask 077; printf '%s\n%s\n' "$STORE_PASS" "$STORE_PASS" > release.pass)
  keytool -genkeypair -keystore release.jks -storetype PKCS12 -alias weblock -keyalg RSA -keysize 4096 \
    -validity 10000 -dname "CN=WebLock" -storepass "$STORE_PASS" >/dev/null
  chmod 600 release.jks
fi

$BT/aapt2 compile --dir res -o build/res.zip
# Link once to generate R.java for the compiler, then once per flavor for the real packages
mkdir -p build/flavor-tv && echo tv > build/flavor-tv/flavor
$BT/aapt2 link -o build/r.apk -I "$JAR" --manifest AndroidManifest.xml --custom-package me.champdev.weblock build/res.zip -A build/jelly-assets -A build/flavor-tv --java build \
  --min-sdk-version 26 --target-sdk-version 34 $VERSION
# Compile from the actual manifest entry points. javac follows source dependencies from
# src/ instead of compiling every inherited website/IPTV class in the repository.
APP_SOURCES="src/me/champdev/weblock/App.java \
src/me/champdev/weblock/JellyfinActivity.java \
src/me/champdev/weblock/PlayerActivity.java \
src/me/champdev/weblock/DownloadsActivity.java \
src/me/champdev/weblock/DownloadService.java \
build/me/champdev/weblock/R.java"
javac -encoding UTF-8 -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -classpath "$LIBS" \
  -sourcepath "src:build" -d build/classes $APP_SOURCES
COMPILED_CLASSES=$(find build/classes -type f -name '*.class' | wc -l | tr -d ' ')
echo "Compiled $COMPILED_CLASSES classes from Jelly Lokal manifest dependency closure."
echo "Top-level Jelly Lokal source closure:"
for source in src/me/champdev/weblock/*.java; do
  class=$(basename "$source" .java)
  if [ -f "build/classes/me/champdev/weblock/$class.class" ]; then
    echo "  included: $class"
  else
    echo "  excluded: $class"
  fi
done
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
  $BT/apksigner sign --ks release.jks --ks-type "${KEYSTORE_TYPE:-PKCS12}" --ks-key-alias weblock --ks-pass file:release.pass --key-pass file:release.pass --v4-signing-enabled false --out "$3" build/$1-aligned.apk
  # Verify the Jellyfin launcher, native player and download screen are registered.
  "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q 'me.champdev.weblock.JellyfinActivity' || { echo "ERROR: JellyfinActivity missing from APK manifest: $3"; exit 1; }
  "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q 'me.champdev.weblock.PlayerActivity' || { echo "ERROR: PlayerActivity missing from APK manifest: $3"; exit 1; }
  "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q 'me.champdev.weblock.DownloadsActivity' || { echo "ERROR: DownloadsActivity missing from APK manifest: $3"; exit 1; }
  for forbidden in SiteScanActivity WebActivity IptvActivity AuthActivity TitleActivity NuvioResolverActivity; do
    if "$BT/aapt" dump xmltree "$3" AndroidManifest.xml | grep -q "me.champdev.weblock.$forbidden"; then
      echo "ERROR: legacy site-streaming component $forbidden must not be registered in Jelly Lokal"; exit 1
    fi
  done
  echo "built $(pwd)/$3"
}
# The phone build has no TV launcher entry and no TV banner
sed -e '/LEANBACK_LAUNCHER/d' AndroidManifest.xml > build/AndroidManifest-android.xml
# The version is in the file name, so you can tell builds apart in Telegram, Downloads and on the TV
if [ -n "$DEBUG_TV" ]; then # a real device: the normal TV build with web inspection on (chrome://inspect), nothing else changed
  sed -e 's|<application |<application android:debuggable="true" |' AndroidManifest.xml > build/AndroidManifest-debug.xml
  pack tv build/AndroidManifest-debug.xml JellyLokal-TV-debug.apk
  exit 0
fi
rm -f JellyLokal-*.apk Jelly-Lokal-v*.zip Jelly-Lokal-v*-SHA256SUMS.txt
pack tv AndroidManifest.xml  JellyLokal-TV-v$VERSION_NAME.apk
pack android build/AndroidManifest-android.xml JellyLokal-Android-v$VERSION_NAME.apk
# The CI artifact itself is the versioned ZIP. Keep APKs at its root (no ZIP-inside-ZIP).
TV_APK="JellyLokal-TV-v$VERSION_NAME.apk"
ANDROID_APK="JellyLokal-Android-v$VERSION_NAME.apk"
SUM_NAME="Jelly-Lokal-v$VERSION_NAME-SHA256SUMS.txt"
sha256sum "$TV_APK" "$ANDROID_APK" > "$SUM_NAME"
echo "checksums written to $(pwd)/$SUM_NAME"
