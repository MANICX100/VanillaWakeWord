#!/usr/bin/env bash
# Run after build.sh on an authorized ARM64 device.
set -euo pipefail
cd "$(dirname "$0")"
source env.sh
adb devices
device=(adb -s "${1:?Supply a device serial}")
cd .build
aarch64-linux-android26-clang++ -O3 -static-libstdc++ -DTEST ../detector.cpp -Ljni/arm64-v8a -lvosk -o testwake
espeak-ng --stdout 'hey google. ... the weather is nice today. ... hey google. ... open my calendar.' |
    ffmpeg -y -loglevel error -i - -af apad=pad_dur=2 -ar 16000 -f s16le wake.pcm
dir="/data/local/tmp/vanillawake-$$"
"${device[@]}" shell mkdir "$dir"
trap '"${device[@]}" shell rm -r "$dir"' EXIT
"${device[@]}" push testwake jni/arm64-v8a/libvosk.so assets/en wake.pcm "$dir/"
for pass in 1 2 3; do
    for phrase in 'hey google' 'hey vanilla'; do
        hits=$("${device[@]}" shell "cd $dir && LD_LIBRARY_PATH=. ./testwake en '$phrase' wake.pcm")
        echo "$pass $phrase $hits"
        expected='0 hits'
        if [[ $phrase == 'hey google' ]]; then expected='2 hits'; fi
        [[ $hits == "$expected" ]]
    done
done
if "${device[@]}" shell "cd $dir && LD_LIBRARY_PATH=. ./testwake en zxxyy wake.pcm"; then
    exit 1
else
    [[ $? == 2 ]]
fi
