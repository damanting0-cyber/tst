#!/usr/bin/env bash
# Rust 코어 + 자바 연결부 → 서명된 APK
#   ANDROID_HOME        build-tools;36.0.0 과 platforms;android-36 이 있는 SDK
#   ANDROID_NDK_HOME    r28 이상
#   KEYSTORE, KEY_PASS  서명 키(없으면 임시 디버그 키). 업데이트하려면 늘 같은 키를 써야 한다.
#   ABIS                기본 arm64-v8a. 에뮬레이터는 "arm64-v8a x86_64"
set -euo pipefail
cd "$(dirname "$0")"
VERSION=${VERSION:-1.3.0} CODE=${CODE:-4}
OUT=$PWD/build BT=$ANDROID_HOME/build-tools/36.0.0 JAR=$ANDROID_HOME/platforms/android-36/android.jar
CLANG=$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/gen" "$OUT/apk"

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$CLANG/aarch64-linux-android31-clang
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=$CLANG/x86_64-linux-android31-clang
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
for abi in ${ABIS:-arm64-v8a}; do
    case $abi in arm64-v8a) t=aarch64-linux-android ;; x86_64) t=x86_64-linux-android ;; esac
    cargo build --quiet --release --lib --manifest-path rust/Cargo.toml --target $t
    mkdir -p "$OUT/apk/lib/$abi"
    cp rust/target/$t/release/libtiltcore.so "$OUT/apk/lib/$abi/"
done

"$BT/aapt2" compile --dir android/res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$JAR" --manifest android/AndroidManifest.xml --java "$OUT/gen" \
    --min-sdk-version 31 --target-sdk-version 36 --version-code $CODE --version-name $VERSION "$OUT/res.zip"
javac -nowarn -source 17 -target 17 -classpath "$JAR" -d "$OUT/classes" $(find android/java "$OUT/gen" -name '*.java') 2>&1 | grep -v '^Picked up\|warning\|^Note' || true
"$BT/d8" --release --min-api 31 --lib "$JAR" --output "$OUT/apk" $(find "$OUT/classes" -name '*.class')
cp "$OUT/base.apk" "$OUT/raw.apk"
(cd "$OUT/apk" && zip -q ../raw.apk classes.dex && zip -q -0 -r ../raw.apk lib)
"$BT/zipalign" -f -P 16 4 "$OUT/raw.apk" "$OUT/aligned.apk"

if [ -z "${KEYSTORE:-}" ]; then
    KEYSTORE=$OUT/debug.jks KEY_PASS=android
    keytool -genkeypair -keystore "$KEYSTORE" -storepass $KEY_PASS -alias key -keyalg RSA -validity 10000 -dname CN=debug 2>/dev/null
fi
export KEY_PASS
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass env:KEY_PASS --out "$OUT/tilt-pointer.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --min-sdk-version 31 "$OUT/tilt-pointer.apk"
echo "$CODE $VERSION" > "$OUT/version.txt" # 앱이 새 버전인지 비교하는 파일
ls -la "$OUT/tilt-pointer.apk"
