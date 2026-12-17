#!/usr/bin/env bash
# 编译对外版执行器。需要 aarch64 工具链（或把 CC 指向交叉编译器 / NDK clang）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CC="${CC:-gcc}"
OUT="$ROOT/app/assets/halo_hook_pub"
TMP="${OUT}.tmp.$$"
trap 'rm -f "$TMP"' EXIT

"$CC" -static -O2 -o "$TMP" "$ROOT/src/halo_hook_pub.c" -lpthread

# 防止在 x86 开发机上误把执行器资产换成 x86 ELF；换资产前先校验。
if command -v readelf >/dev/null 2>&1; then
  if ! readelf -h "$TMP" | grep -q 'Machine:.*AArch64'; then
    echo "错误：编译结果不是 AArch64 ELF。请用 aarch64-linux-gnu-gcc / NDK clang 交叉编译。" >&2
    exit 1
  fi
else
  echo "警告：没有 readelf，跳过执行器目标架构校验" >&2
fi

chmod 755 "$TMP"
mv -f "$TMP" "$OUT"
echo "OK -> app/assets/halo_hook_pub"
ls -l "$OUT"
