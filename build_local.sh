#!/bin/bash
set -e
export JAVA_HOME=/opt/jdk
export ANDROID_HOME=/opt/android-sdk
export PATH=/opt/jdk/bin:/opt/gradle/bin:$PATH
export https_proxy=http://127.0.0.1:18080 http_proxy=http://127.0.0.1:18080
SRC=$(cd "$(dirname "$0")" && pwd)
BD=/tmp/bspace/build
mkdir -p "$BD"
rsync -a --delete --exclude _build --exclude deliver --exclude .git "$SRC/" "$BD/"
cd "$BD"
sed -i 's|google()|maven { url = uri("https://dl.google.com/android/maven2") }|g' settings.gradle.kts
printf 'sdk.dir=/opt/android-sdk\n' > local.properties
printf 'org.gradle.java.home=/opt/jdk\norg.gradle.jvmargs=-Xmx1400m -Dfile.encoding=UTF-8\nandroid.useAndroidX=true\nkotlin.code.style=official\n' > gradle.properties.tmp
grep -v "^org.gradle.java.home\|^org.gradle.jvmargs" gradle.properties >> gradle.properties.tmp 2>/dev/null || true
mv gradle.properties.tmp gradle.properties
gradle --no-daemon --console=plain --max-workers=1 "$@"
mkdir -p "$SRC/deliver"
cp -f "$BD/app/build/outputs/apk/release/app-release.apk" "$SRC/deliver/ESPhub-0.1.3-release.apk"
ls -la "$SRC/deliver"
