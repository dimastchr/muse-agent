#!/usr/bin/env bash
# Build manual Muse Agent v0.12.0 tanpa Gradle.
# Pipeline: aapt2 -> kotlinc -> d8 -> zip -> zipalign -> apksigner.
#
# Lingkungan yang wajib diisi (lihat README):
#   JAVA_HOME           JDK 17
#   ANDROID_SDK         Android SDK (platform 35, build-tools 35)
#   KOTLINC_HOME        folder kotlinc (bin/kotlinc, lib/kotlin-stdlib.jar)
#   WEBKIT_JAR          classes.jar dari AndroidX WebKit 1.12.1 AAR
#   KEYSTORE            keystore milikmu sendiri
#   KEY_ALIAS           alias kunci di keystore itu
#   KEYSTORE_PASSWORD   kata sandi keystore (dari lingkungan, bukan berkas)
set -euo pipefail

cd "$(dirname "$0")"
: "${JAVA_HOME:?isi JAVA_HOME}"
: "${ANDROID_SDK:?isi ANDROID_SDK}"
: "${KOTLINC_HOME:?isi KOTLINC_HOME}"
: "${WEBKIT_JAR:?isi WEBKIT_JAR}"
: "${KEYSTORE:?isi KEYSTORE}"
: "${KEY_ALIAS:?isi KEY_ALIAS}"
: "${KEYSTORE_PASSWORD:?isi KEYSTORE_PASSWORD}"
export PATH="$JAVA_HOME/bin:$PATH"

ANDROID_JAR="$ANDROID_SDK/platforms/android-35/android.jar"
BUILD_TOOLS="$ANDROID_SDK/build-tools/35.0.0"
KOTLIN_STDLIB="$KOTLINC_HOME/lib/kotlin-stdlib.jar"

OUT="${OUT:-$PWD/../dist}"
BUILD="$PWD/build"
APK_NAME="muse-agent-v0.12.0.apk"
rm -rf "$BUILD"
mkdir -p "$BUILD/res-compiled" "$BUILD/classes" "$OUT"

echo "== 1. Kompilasi sumber daya (aapt2) =="
"$BUILD_TOOLS/aapt2" compile --dir res -o "$BUILD/res-compiled"

echo "== 2. Tautkan sumber daya + manifest =="
"$BUILD_TOOLS/aapt2" link \
    -o "$BUILD/app-unsigned.apk" \
    -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml \
    "$BUILD"/res-compiled/*.flat

echo "== 3. Kompilasi Kotlin =="
JAVA_OPTS="-Xmx1g" "$KOTLINC_HOME/bin/kotlinc" \
    -classpath "$ANDROID_JAR:$WEBKIT_JAR" \
    -d "$BUILD/classes" \
    src/id/masdim/akunagen/MainActivity.kt

echo "== 4. Dex (d8) =="
(cd "$BUILD/classes" && "$JAVA_HOME/bin/jar" cf "$BUILD/app-classes.jar" .)
"$BUILD_TOOLS/d8" \
    --lib "$ANDROID_JAR" \
    --min-api 24 \
    --output "$BUILD" \
    "$BUILD/app-classes.jar" \
    "$WEBKIT_JAR" \
    "$KOTLIN_STDLIB" 2>&1 | grep -v "androidx/core" || true
test -f "$BUILD/classes.dex"

echo "== 5. Masukkan dex ke APK =="
cp "$BUILD/app-unsigned.apk" "$BUILD/app-with-dex.apk"
(cd "$BUILD" && zip -q app-with-dex.apk classes.dex)

echo "== 6. zipalign =="
"$BUILD_TOOLS/zipalign" -f 4 "$BUILD/app-with-dex.apk" "$BUILD/app-aligned.apk"

echo "== 7. Tandatangani dengan kunci milikmu =="
"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KEYSTORE_PASSWORD" \
    --key-pass "pass:$KEYSTORE_PASSWORD" \
    --out "$OUT/$APK_NAME" \
    "$BUILD/app-aligned.apk"

echo "== 8. Verifikasi tanda tangan =="
"$BUILD_TOOLS/apksigner" verify --verbose "$OUT/$APK_NAME"
echo "== 9. Izin APK jadi =="
"$BUILD_TOOLS/aapt2" dump permissions "$OUT/$APK_NAME" || true
echo "== 10. Checksum SHA-256 =="
(cd "$OUT" && sha256sum "$APK_NAME" | tee "$APK_NAME.sha256")
ls -la "$OUT/$APK_NAME"
echo "Selesai."
