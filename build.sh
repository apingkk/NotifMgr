#!/bin/sh
# NotifMgr 构建脚本（不使用 Gradle）：
#   aapt2 compile → aapt2 link → javac(R.java) → kotlinc → d8 → zipalign → apksigner
#
# 依赖（都可用环境变量指定）：
#   SDK     Android SDK 目录：需要 platforms/android-36/android.jar，
#           build-tools 里的 aapt2 / zipalign / lib/d8.jar / lib/apksigner.jar
#   KOTLIN  kotlinc 解压目录（含 bin/kotlinc 与 lib/kotlin-stdlib.jar；开发时用 2.5.0）
#   SHIZUKU 存放 Shizuku API classes.jar 的目录（先跑 tools/get-shizuku-jars.sh 下载）
#   KS        签名 keystore（默认自动探测 debug.keystore；自备签名时指定自己的 .jks）
#   KS_PASS   keystore 口令（默认 android，仅 debug keystore 用）
#   KS_KEY_PASS  私钥口令（默认与 KS_PASS 相同；PKCS12 的 .jks 两者相同）
#   KS_ALIAS  密钥别名（默认 androiddebugkey）
#   OUT       输出 APK 路径（默认 ./NotifMgr-debug.apk）
#
# 自备签名（推荐）：
#   keytool -genkeypair -keystore notifmgr.jks -alias notifmgr \
#     -keyalg RSA -keysize 4096 -validity 10000 -storepass 你的口令 -keypass 你的口令
#   KS=./notifmgr.jks KS_PASS=你的口令 KS_KEY_PASS=你的口令 KS_ALIAS=notifmgr sh build.sh
#
# 示例：
#   SDK=~/Android/Sdk KOTLIN=~/kotlinc SHIZUKU=./.shizuku sh build.sh
set -e
ROOT=$(cd "$(dirname "$0")" && pwd)
cd "$ROOT"

# ---------- 找依赖 ----------
if [ -z "$SDK" ]; then
  for d in /workspace/apkbuild/sdk "$HOME/Android/Sdk" "$HOME/android-sdk"; do
    [ -d "$d" ] && SDK="$d" && break
  done
fi
[ -n "$SDK" ] || { echo "找不到 Android SDK，请设置 SDK=..."; exit 1; }

# android.jar：支持 platforms/android-36/ 与 android-36/ 两种布局
AJ=${AJ:-}
if [ -z "$AJ" ]; then
  for c in "$SDK/platforms/android-36/android.jar" "$SDK/android-36/android.jar"; do
    [ -f "$c" ] && AJ="$c" && break
  done
fi
[ -n "$AJ" ] || { echo "找不到 android.jar（platform 36），请设置 AJ=..."; exit 1; }

# build-tools：$TOOLS 指定，或 $SDK/build-tools/<最新>，或老布局 armtools/build-tools
if [ -z "$TOOLS" ]; then
  for d in "$SDK"/build-tools/* /workspace/apkbuild/armtools/build-tools; do
    [ -x "$d/aapt2" ] && TOOLS="$d"
  done
fi
[ -n "$TOOLS" ] || { echo "找不到 build-tools（aapt2/zipalign），请设置 TOOLS=..."; exit 1; }
AAPT2=$TOOLS/aapt2
ZIPALIGN=$TOOLS/zipalign

D8=${D8:-}
[ -z "$D8" ] && for c in "$TOOLS/lib/d8.jar" "$SDK/d8.jar"; do [ -f "$c" ] && D8="$c" && break; done
SIGNER=${SIGNER:-}
[ -z "$SIGNER" ] && for c in "$TOOLS/lib/apksigner.jar" "$SDK/apksigner.jar"; do [ -f "$c" ] && SIGNER="$c" && break; done
[ -n "$D8" ] && [ -n "$SIGNER" ] || { echo "找不到 d8.jar / apksigner.jar"; exit 1; }

if [ -z "$KOTLIN" ]; then
  for d in /workspace/apkbuild/kotlin/kotlinc "$HOME/kotlinc" "$HOME/kotlin/kotlinc"; do
    [ -x "$d/bin/kotlinc" ] && KOTLIN="$d" && break
  done
fi
[ -x "$KOTLIN/bin/kotlinc" ] || { echo "找不到 kotlinc，请设置 KOTLIN=..."; exit 1; }
STDLIB=$KOTLIN/lib/kotlin-stdlib.jar

if [ -z "$SHIZUKU" ]; then
  for d in "$ROOT/.shizuku" /workspace/apkbuild/shizuku; do
    [ -f "$d/api-classes.jar" ] && SHIZUKU="$d" && break
  done
fi
[ -f "$SHIZUKU/api-classes.jar" ] || { echo "找不到 Shizuku API，先跑 tools/get-shizuku-jars.sh 并设置 SHIZUKU=..."; exit 1; }
SHJARS="$SHIZUKU/api-classes.jar:$SHIZUKU/aidl-classes.jar:$SHIZUKU/shared-classes.jar:$SHIZUKU/provider-classes.jar"

if [ -z "$KS" ]; then
  for c in /workspace/apkbuild/debug.keystore "$HOME/.android/debug.keystore"; do
    [ -f "$c" ] && KS="$c" && break
  done
fi
if [ -z "$KS" ] || [ ! -f "$KS" ]; then
  KS=${KS:-$ROOT/.debug.keystore}
  if [ ! -f "$KS" ]; then
    echo "[ks] 生成调试签名 $KS"
    keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
      -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
      -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
  fi
fi
KS_PASS=${KS_PASS:-android}
KS_KEY_PASS=${KS_KEY_PASS:-$KS_PASS}
KS_ALIAS=${KS_ALIAS:-androiddebugkey}

# ---------- 构建 ----------
rm -rf build && mkdir -p build/gen build/classes build/dex

echo "[1/8] aapt2 compile"
"$AAPT2" compile --dir res -o build/res.zip

echo "[2/8] aapt2 link"
"$AAPT2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml build/res.zip \
  --java build/gen --min-sdk-version 26 --target-sdk-version 36

echo "[3/8] javac (R.java)"
find build/gen -name '*.java' > build/r.txt
javac -nowarn --release 8 -classpath "$AJ" -d build/classes @build/r.txt

echo "[4/8] kotlinc"
"$KOTLIN/bin/kotlinc" -jvm-target 1.8 -nowarn -classpath "$AJ:build/classes:$SHJARS" -d build/classes \
  $(find src -name '*.kt')

echo "[5/8] d8"
find build/classes -name '*.class' > build/inputs.txt
printf '%s\n' "$STDLIB" >> build/inputs.txt
for j in "$SHIZUKU/api-classes.jar" "$SHIZUKU/aidl-classes.jar" "$SHIZUKU/shared-classes.jar" "$SHIZUKU/provider-classes.jar"; do
  [ -f "$j" ] && printf '%s\n' "$j" >> build/inputs.txt
done
java -Xmx1g -cp "$D8" com.android.tools.r8.D8 --min-api 26 --lib "$AJ" \
  --output build/dex @build/inputs.txt

echo "[6/8] package"
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -qj ../unsigned.apk *.dex)

echo "[7/8] zipalign"
"$ZIPALIGN" -f -p 4 build/unsigned.apk build/aligned.apk

echo "[8/8] apksigner"
OUT=${OUT:-$ROOT/NotifMgr-debug.apk}
java -jar "$SIGNER" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_KEY_PASS" \
  --ks-key-alias "$KS_ALIAS" --v1-signing-enabled true --v2-signing-enabled true \
  --v3-signing-enabled true --out "$OUT" build/aligned.apk
java -jar "$SIGNER" verify --verbose --print-certs "$OUT" | head -8
"$AAPT2" dump badging "$OUT" | head -4
ls -l "$OUT"
