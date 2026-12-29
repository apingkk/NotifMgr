#!/bin/sh
# 下载 Shizuku API 13.1.5 的 4 个 aar（Maven Central），解出 classes.jar 放到 ./.shizuku（或 $1）
# 只在「从源码构建」时需要；直接装 APK 不需要。
set -e
DST=${1:-$(cd "$(dirname "$0")/.." && pwd)/.shizuku}
VER=13.1.5
BASE=https://repo1.maven.org/maven2/dev/rikka/shizuku
mkdir -p "$DST"
for a in api aidl shared provider; do
  [ -f "$DST/$a-classes.jar" ] && { echo "skip $a"; continue; }
  echo "download $a-$VER.aar"
  curl -fsSL --retry 3 -o "$DST/$a.aar" "$BASE/$a/$VER/$a-$VER.aar"
  unzip -p "$DST/$a.aar" classes.jar > "$DST/$a-classes.jar"
  rm -f "$DST/$a.aar"
done
ls -l "$DST"
