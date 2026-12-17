#!/bin/sh
# Refresh Guava's Android runtime artifacts from Maven Central.
# Guava 33.8.0 contains the CVE-2026-102554 deserialization fix and
# upstream hash-flooding hardening for selected map implementations.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname "$0")/.." && pwd)
cd "$ROOT"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT HUP INT TERM

# Maven Central can rate-limit GitHub-hosted runners (HTTP 429). Try the
# canonical endpoint and independent Central mirrors without weakening TLS
# or accepting an unverified artifact.
MIRRORS="
https://repo.maven.apache.org/maven2
https://maven-central.storage-download.googleapis.com/maven2
https://repo1.maven.org/maven2
"

fetch() {
  path=$1
  out=$2
  for base in $MIRRORS; do
    url="$base/$path"
    echo "Downloading $url"
    if curl --fail --location --silent --show-error \
      --retry 2 --retry-all-errors --retry-delay 2 \
      --proto '=https' --tlsv1.2 "$url" -o "$out"; then
      if test -s "$out"; then
        return 0
      fi
    fi
    rm -f "$out"
    echo "Mirror unavailable; trying next Maven Central mirror." >&2
  done
  echo "ERROR: unable to download $path from any configured Maven Central mirror." >&2
  return 1
}

GUAVA=guava-33.8.0-android.jar
FAILURE=failureaccess-1.0.3.jar
GUAVA_PATH="com/google/guava/guava/33.8.0-android/$GUAVA"
FAILURE_PATH="com/google/guava/failureaccess/1.0.3/$FAILURE"
fetch "$GUAVA_PATH" "$TMP/$GUAVA"
fetch "$FAILURE_PATH" "$TMP/$FAILURE"
jar tf "$TMP/$GUAVA" >/dev/null
jar tf "$TMP/$FAILURE" >/dev/null

# OkHttp gives the download layer a custom DNS resolver so it connects only to
# the exact addresses validated by DownloadNetworkPolicy.
OKHTTP=okhttp-jvm-5.5.1.jar
OKIO=okio-jvm-3.18.1.jar
KOTLIN=kotlin-stdlib-2.1.21.jar
OKHTTP_PATH="com/squareup/okhttp3/okhttp-jvm/5.5.1/$OKHTTP"
OKIO_PATH="com/squareup/okio/okio-jvm/3.18.1/$OKIO"
KOTLIN_PATH="org/jetbrains/kotlin/kotlin-stdlib/2.1.21/$KOTLIN"
fetch "$OKHTTP_PATH" "$TMP/$OKHTTP"
fetch "$OKIO_PATH" "$TMP/$OKIO"
fetch "$KOTLIN_PATH" "$TMP/$KOTLIN"

verify_sha1_sidecar() {
  artifact=$1
  sidecar=$2
  label=$3
  digest=$(awk '{print $1}' "$sidecar")
  case "$digest" in *[!0-9a-fA-F]*|'') echo "Invalid $label SHA-1 metadata" >&2; exit 1 ;; esac
  test "${#digest}" -eq 40
  printf '%s  %s\n' "$digest" "$artifact" | sha1sum --check --status
}
fetch "$OKHTTP_PATH.sha1" "$TMP/okhttp.sha1"
fetch "$OKIO_PATH.sha1" "$TMP/okio.sha1"
verify_sha1_sidecar "$TMP/$OKHTTP" "$TMP/okhttp.sha1" "OkHttp"
verify_sha1_sidecar "$TMP/$OKIO" "$TMP/okio.sha1" "Okio"
echo "Resolved OkHttp SHA-256: $(sha256sum "$TMP/$OKHTTP" | awk '{print $1}')"
echo "Resolved Okio SHA-256: $(sha256sum "$TMP/$OKIO" | awk '{print $1}')"


# Pin Kotlin stdlib to the SHA-256 recorded in JetBrains' own Gradle
# dependency-verification metadata for version 2.1.21.
printf '%s  %s\n' \
  263bdc679e1f62012db7b091796279b6d71cf36f4797a98ff1ace05835f201c8 \
  "$TMP/$KOTLIN" | sha256sum --check --status

jar tf "$TMP/$OKHTTP" | grep -qx 'okhttp3/OkHttpClient.class'
jar tf "$TMP/$OKIO" | grep -qx 'okio/BufferedSource.class'
jar tf "$TMP/$KOTLIN" | grep -qx 'kotlin/KotlinVersion.class'

# Verify Guava against the checksum sidecar published alongside the Maven artifact.
# Maven Central reliably publishes SHA-1 sidecars; this is an integrity check over
# the HTTPS download, while failureaccess remains pinned with SHA-256 below.
fetch "$GUAVA_PATH.sha1" "$TMP/guava.sha1"
GUAVA_SHA=$(awk '{print $1}' "$TMP/guava.sha1")
case "$GUAVA_SHA" in
  *[!0-9a-fA-F]*|'') echo "Invalid Guava SHA-1 metadata" >&2; exit 1 ;;
esac
test "${#GUAVA_SHA}" -eq 40
printf '%s  %s\n' "$GUAVA_SHA" "$TMP/$GUAVA" | sha1sum --check --status

# Independently pin failureaccess to its published SHA-256.
printf '%s  %s\n' \
  cbfc3906b19b8f55dd7cfd6dfe0aa4532e834250d7f080bd8d211a3e246b59cb \
  "$TMP/$FAILURE" | sha256sum --check --status

jar tf "$TMP/$GUAVA" | grep -qx 'com/google/common/collect/CompactHashMap.class'
jar tf "$TMP/$GUAVA" | grep -qx 'com/google/common/collect/HashBiMap.class'

rm -f libs/guava-*.jar libs/failureaccess-*.jar libs/okhttp-jvm-*.jar libs/okio-jvm-*.jar libs/kotlin-stdlib-*.jar
mv "$TMP/$GUAVA" "libs/$GUAVA"
mv "$TMP/$FAILURE" "libs/$FAILURE"
mv "$TMP/$OKHTTP" "libs/$OKHTTP"
mv "$TMP/$OKIO" "libs/$OKIO"
mv "$TMP/$KOTLIN" "libs/$KOTLIN"
echo "Verified Android dependencies: Guava 33.8.0-android, failureaccess 1.0.3, OkHttp 5.5.1, Okio 3.18.1, Kotlin 2.1.21"
