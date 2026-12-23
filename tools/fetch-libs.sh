#!/bin/sh
# Скачивает в libs/ библиотеки для FLUX на устройстве: LiteRT (Apache-2.0) и kotlin-stdlib (Apache-2.0).
set -eu
cd "$(dirname "$0")/.."
LITERT=2.1.5
KOTLIN=2.1.0
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
curl -sSfL -o "$TMP/litert.aar" "https://dl.google.com/dl/android/maven2/com/google/ai/edge/litert/litert/$LITERT/litert-$LITERT.aar"
curl -sSfL -o "$TMP/kotlin.jar" "https://maven-central.storage-download.googleapis.com/maven2/org/jetbrains/kotlin/kotlin-stdlib/$KOTLIN/kotlin-stdlib-$KOTLIN.jar"
cat > "$TMP/sums" <<S
a162d1ddbdad87c002b7ec7eb31a703f2761335e693f292f94091b3569d8aa37  $TMP/litert.aar
d6f91b7b0f306cca299fec74fb7c34e4874d6f5ec5b925a0b4de21901e119c3f  $TMP/kotlin.jar
S
sha256sum -c "$TMP/sums"
rm -rf libs
mkdir -p libs/jni
unzip -q "$TMP/litert.aar" classes.jar 'jni/arm64-v8a/*' THIRD_PARTY_NOTICE.txt LICENSE -d "$TMP/aar"
cp "$TMP/aar/classes.jar" libs/litert.jar
cp "$TMP/kotlin.jar" libs/kotlin-stdlib.jar
cp -r "$TMP/aar/jni/arm64-v8a" libs/jni/
echo "libs/: LiteRT $LITERT, kotlin-stdlib $KOTLIN"
