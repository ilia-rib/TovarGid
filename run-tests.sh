#!/bin/sh
# Тесты извлечения данных на обычной JVM: sh run-tests.sh
# ANDROID_JAR — путь к android.jar (по умолчанию самый новый в $HOME/android-sdk/platforms)
set -eu
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-$(ls -d "$HOME"/android-sdk/platforms/android-*/android.jar | sort | tail -n 1)}
[ -d libs ] || sh tools/fetch-libs.sh
CP="$ANDROID_JAR:libs/litert.jar:libs/kotlin-stdlib.jar"
rm -rf build/tests
mkdir -p build/tests
find src tests -name '*.java' > build/tests/sources.txt
javac -encoding UTF-8 -nowarn -cp "$CP" -d build/tests @build/tests/sources.txt
java -Dstdout.encoding=UTF-8 -cp "build/tests:$CP" com.androidharness.productlens.ExtractionTest
