#!/usr/bin/env bash
# 编译对外版执行器。需要 aarch64 工具链（或把 CC 指向交叉编译器 / NDK clang）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CC="${CC:-gcc}"

"$CC" -static -O2 -o "$ROOT/app/assets/halo_hook_pub" "$ROOT/src/halo_hook_pub.c" -lpthread

echo "OK -> app/assets/halo_hook_pub"
ls -l "$ROOT/app/assets/halo_hook_pub"
