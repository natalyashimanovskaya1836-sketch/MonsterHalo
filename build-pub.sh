#!/usr/bin/env bash
# Monster Halo 对外版构建脚本
# 需要：JDK（javac/java）、Android SDK（platform 37 + build-tools 35）、zip
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP="$ROOT/app"
OUT="$ROOT/out-pub"

: "${ANDROID_HOME:=${ANDROID_SDK_ROOT:-}}"
if [ -z "${ANDROID_HOME:-}" ] && [ -z "${BT_DIR:-}" ]; then
  echo "错误：请先 export ANDROID_HOME 指向你的 Android SDK 目录（或单独设置 BT_DIR / ANDROID_JAR）"; exit 1
fi

BT="${BT_DIR:-$ANDROID_HOME/build-tools/35.0.0}"
if [ -z "${ANDROID_JAR:-}" ]; then
  if [ -f "$ANDROID_HOME/platforms/android-37.0/android.jar" ]; then
    ANDROID_JAR="$ANDROID_HOME/platforms/android-37.0/android.jar"
  else
    ANDROID_JAR="$ANDROID_HOME/platforms/android-37/android.jar"
  fi
fi
D8_JAR="${D8_JAR:-$BT/lib/d8.jar}"
KS="${KS:-$ROOT/keystore.jks}"
: "${KS_PASS:?错误：请 export KS_PASS=<keystore 密码>}"
KEY_ALIAS="${KEY_ALIAS:-}"
KEY_PASS="${KEY_PASS:-$KS_PASS}"

[ -x "$BT/aapt2" ] || { echo "找不到 aapt2：$BT/aapt2"; exit 1; }
[ -f "$ANDROID_JAR" ] || { echo "找不到 android.jar：$ANDROID_JAR"; exit 1; }
[ -f "$D8_JAR" ] || { echo "找不到 d8.jar：$D8_JAR（必须 build-tools 35）"; exit 1; }
if [ ! -f "$KS" ]; then
  echo "找不到 keystore：$KS"
  echo "可以用 keytool 生成一个："
  echo "  keytool -genkey -v -keystore keystore.jks -alias halo -keyalg RSA -keysize 2048 -validity 10000"
  exit 1
fi

if [ ! -s "$APP/assets/halo_hook_pub" ]; then
  echo "错误：缺少 app/assets/halo_hook_pub（先运行 ./build-hook.sh）"; exit 1
fi
if command -v readelf >/dev/null 2>&1; then
  if ! readelf -h "$APP/assets/halo_hook_pub" | grep -q 'Machine:.*AArch64'; then
    echo "错误：app/assets/halo_hook_pub 不是 AArch64，不能打进 APK"; exit 1
  fi
fi

rm -rf "$OUT"; mkdir -p "$OUT/compiled" "$OUT/classes" "$OUT/dex" "$OUT/gen"

echo "[1/7] 资源编译"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/compiled/"

echo "[2/7] 资源链接"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  -A "$APP/assets" \
  --manifest "$APP/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 37 \
  --version-code 221 \
  --version-name "21.16" \
  $(find "$OUT/compiled" -name '*.flat' | sort)

echo "[3/7] javac"
javac -encoding UTF-8 -source 8 -target 8 -nowarn \
  -bootclasspath "$ANDROID_JAR:$BT/core-lambda-stubs.jar" \
  -d "$OUT/classes" \
  $(find "$APP/java" "$OUT/gen" -name '*.java')

echo "[4/7] d8"
java -cp "$D8_JAR" com.android.tools.r8.D8 \
  --lib "$ANDROID_JAR" --min-api 26 \
  --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "[5/7] 组装"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
( cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex )

echo "[6/7] 对齐"
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[7/7] 签名"
SIGN_ARGS=(--ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$ROOT/HaloControlPub.apk")
[ -n "$KEY_ALIAS" ] && SIGN_ARGS+=(--ks-key-alias "$KEY_ALIAS")
SIGN_ARGS+=("$OUT/aligned.apk")
java -jar "$BT/lib/apksigner.jar" sign "${SIGN_ARGS[@]}"

echo "OK -> $ROOT/HaloControlPub.apk"
ls -l "$ROOT/HaloControlPub.apk"
