#!/usr/bin/env bash
# Gradle/Android Studio 없이 APK를 만드는 스크립트 (Ubuntu/Debian 기준).
# 필요: sudo apt install openjdk-17-jdk android-sdk-build-tools dalvik-exchange apksigner zipalign
#       android.jar (API 32): ANDROID_JAR 로 경로 지정, 없으면 자동 다운로드
set -euo pipefail
cd "$(dirname "$0")"
OUT=build; SRC=app/src/main
ANDROID_JAR=${ANDROID_JAR:-$OUT/android-32.jar}
mkdir -p $OUT
if [ ! -f "$ANDROID_JAR" ]; then
  curl -fsSL -o "$ANDROID_JAR" https://raw.githubusercontent.com/Sable/android-platforms/master/android-32/android.jar
fi
rm -rf $OUT/classes $OUT/res.zip $OUT/*.apk $OUT/classes.dex
mkdir -p $OUT/classes

echo "[1/5] 리소스 컴파일"
aapt2 compile --dir $SRC/res -o $OUT/res.zip
aapt2 link -o $OUT/unsigned.apk -I "$ANDROID_JAR" --manifest $SRC/AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 34 -A $SRC/assets $OUT/res.zip

echo "[2/5] 자바 컴파일"
javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath "$ANDROID_JAR" \
  -d $OUT/classes $(find $SRC/java -name '*.java')

echo "[3/5] dex 변환"
dalvik-exchange --dex --min-sdk-version=26 --output=$OUT/classes.dex $OUT/classes
(cd $OUT && zip -q unsigned.apk classes.dex)

echo "[4/5] 정렬"
zipalign -f -p 4 $OUT/unsigned.apk $OUT/aligned.apk

echo "[5/5] 서명"
KS=${KEYSTORE:-keystore/release.jks}
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias app \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=hoong-s-fool" >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out $OUT/yonsei-courses.apk $OUT/aligned.apk
apksigner verify $OUT/yonsei-courses.apk
echo "완료: $OUT/yonsei-courses.apk"
