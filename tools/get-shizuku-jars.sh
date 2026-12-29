#!/bin/sh
# 下载 Shizuku API 13.1.5 的 4 个 aar（Maven Central），解出 classes.jar 放到 ./.shizuku（或 $1）
# 只在「从源码构建」时需要；直接装 APK 不需要。
# 每个 aar 都校验 SHA-256（2026-12 从 Maven Central 固定），不匹配就退出，避免用到来路不明的 jar。
set -e
DST=${1:-$(cd "$(dirname "$0")/.." && pwd)/.shizuku}
VER=13.1.5
BASE=https://repo1.maven.org/maven2/dev/rikka/shizuku
mkdir -p "$DST"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
  else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

check() {
  # $1 = 文件名，$2 = 期望 sha256
  got=$(sha256_of "$1")
  [ "$got" = "$2" ] && return 0
  echo "SHA-256 不匹配：$1\n  期望 $2\n  实际 $got" >&2
  rm -f "$1"
  exit 1
}

for a in api aidl shared provider; do
  case $a in
    api)      WANT=4def9bde498ef8626614c2fc5db9af4749c86f16f6c33e3f5658d35e70bab59b ;;
    aidl)     WANT=33fe7191cdd69fcb66d649264f3b0c47acb2f3d6343afc05b98dbbff6f221963 ;;
    shared)   WANT=4659642c9339be0a26e9c65bb8648f7ad6d8f4a465f557993ccbc78802381635 ;;
    provider) WANT=b0f18cd9812464ec171c53cac93a819fe411718a3965c311f01eb4de265381b3 ;;
  esac
  [ -f "$DST/$a-classes.jar" ] && { echo "skip $a"; continue; }
  echo "download $a-$VER.aar"
  curl -fsSL --retry 3 -o "$DST/$a.aar" "$BASE/$a/$VER/$a-$VER.aar"
  check "$DST/$a.aar" "$WANT"
  unzip -p "$DST/$a.aar" classes.jar > "$DST/$a-classes.jar"
  rm -f "$DST/$a.aar"
done
ls -l "$DST"
