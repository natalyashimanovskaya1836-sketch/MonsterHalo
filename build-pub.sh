#!/usr/bin/env bash
set -euo pipefail
ROOT=/root/workspace/halo
APP="$ROOT/app-pub"
BT=/root/workspace/build/tools/android-14
PLAT=/root/workspace/build/platform/android-34
OUT="$ROOT/out-pub"
QEMU=/usr/bin/qemu-x86_64-static
SYSROOT=/root/workspace/build/amd64
KS=/root/workspace/build/keystore.jks
LDSO="$SYSROOT/usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2"

run_x86() { "$QEMU" "$LDSO" --library-path "$SYSROOT/usr/lib/x86_64-linux-gnu:$SYSROOT/lib/x86_64-linux-gnu" "$@"; }

rm -rf "$OUT"; mkdir -p "$OUT/compiled" "$OUT/classes" "$OUT/dex" "$OUT/gen"

echo "[1/7] 资源编译"
run_x86 "$BT/aapt2" compile --dir "$APP/res" -o "$OUT/compiled/"

echo "[2/7] 资源链接"
run_x86 "$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$PLAT/android.jar" \
  -A "$APP/assets" \
  --manifest "$APP/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 27 \
  --version-code 207 \
  --version-name "21.2" \
  $(find "$OUT/compiled" -name '*.flat' | sort)

echo "[3/7] javac"
javac -encoding UTF-8 -source 8 -target 8 -nowarn \
  -bootclasspath "$PLAT/android.jar:$BT/core-lambda-stubs.jar" \
  -d "$OUT/classes" \
  $(find "$APP/java" "$OUT/gen" -name '*.java')

echo "[4/7] d8"
java -cp /opt/android-sdk/build-tools/35.0.0/lib/d8.jar com.android.tools.r8.D8 \
  --lib "$PLAT/android.jar" --min-api 26 \
  --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "[5/7] 组装"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
( cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex )

echo "[6/7] 对齐"
run_x86 "$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[7/7] 签名"
java -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-pass pass:REDACTED --key-pass pass:REDACTED \
  --v1-signing-enabled true --v2-signing-enabled true \
  --out "$ROOT/HaloControlPub.apk" "$OUT/aligned.apk"

echo "OK -> $ROOT/HaloControl.apk"
ls -l "$ROOT/HaloControlPub.apk"
# 固定产物：只维护这一个文件，覆盖更新
DEST=/sdcard/Download/DSH-Go/MonsterHalo-对外版.apk
cp -f "$ROOT/HaloControlPub.apk" "$DEST" && echo "已更新 -> $DEST"
