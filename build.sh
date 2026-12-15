#!/usr/bin/env bash
set -euo pipefail
export TZ=UTC LC_ALL=C
cd "$(dirname "$0")"
source env.sh
mkdir -p .build
cd .build
fetch() {
    if [[ ! -f "$1" ]]; then
        curl -fLsS "$2" -o "$1.part"
        mv "$1.part" "$1"
    fi
    echo "$3  $1" | sha256sum -c -
}
fetch vosk.aar https://repo.maven.apache.org/maven2/com/alphacephei/vosk-android/0.3.75/vosk-android-0.3.75.aar ab2f8b91ac8051561aa325546b35fed9a68b36b8121bac5c6fb927525c4adfad
fetch model.zip https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip 30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498
if [[ ! -d assets/en ]]; then
    mkdir -p assets
    7z x -y model.zip >/dev/null
    mv vosk-model-small-en-us-0.15 assets/en
fi
7z x -y vosk.aar 'jni/*' >/dev/null
mkdir -p classes
for pair in arm64-v8a:aarch64 armeabi-v7a:armv7a x86:i686 x86_64:x86_64; do
    abi=${pair%:*}

    mkdir -p "lib/$abi"
    cp "jni/$abi/libvosk.so" "lib/$abi/"
    compiler="${pair#*:}-linux-android26-clang++"
    if [[ $abi == armeabi-v7a ]]; then compiler=armv7a-linux-androideabi26-clang++; fi
    "$compiler" -O3 -shared -fPIC -static-libstdc++ -fvisibility=hidden -Wl,-z,max-page-size=16384,-s,--no-undefined ../detector.cpp -L"lib/$abi" -lvosk -laaudio -o "lib/$abi/libwake.so"
done
cp ../LICENSE ../Apache-2.0.txt assets/
aapt2 compile --dir ../res -o resources.zip
aapt2 link -I "$jarfile" --manifest ../AndroidManifest.xml --java . -A assets -o raw.apk resources.zip
javac --release 11 -cp "$jarfile" -d classes ../*.java me/vanillawake/R.java
d8 --min-api 26 --lib "$jarfile" --output . classes/me/vanillawake/*.class
touch -t 200001010000 classes.dex lib/*/*.so
zip -Xq raw.apk classes.dex lib/*/*.so
zipalign -f -p 4 raw.apk aligned.apk
if [[ ${1:-} == --unsigned ]]; then
    exit 0
fi
key="${KEYSTORE:-$HOME/.android/debug.keystore}"
args=()
if [[ -n "${KEY_PASS_FILE:-}" ]]; then args=(--ks-pass "file:$KEY_PASS_FILE"); fi
if [[ -z "${KEYSTORE:-}" ]]; then args=(--ks-pass pass:android); fi
apksigner sign --alignment-preserved true --v1-signing-enabled false --ks "$key" "${args[@]}" --out VanillaWakeWord.apk aligned.apk
apksigner verify VanillaWakeWord.apk
