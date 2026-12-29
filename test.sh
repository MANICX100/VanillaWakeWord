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
espeak-ng --stdout 'what is the weather tomorrow' |
    ffmpeg -y -loglevel error -i - -af apad=pad_dur=3 -ar 16000 -f s16le prompt.pcm
ffmpeg -y -loglevel error -f lavfi -i 'anoisesrc=r=16000:a=0.0005:d=10:seed=42' -f s16le quiet.pcm
ffmpeg -y -loglevel error -f s16le -ar 16000 -i prompt.pcm -f s16le -ar 16000 -i quiet.pcm \
    -filter_complex amix=inputs=2:duration=first:normalize=0 -f s16le spoken.pcm
"${device[@]}" push testwake jni/arm64-v8a/libvosk.so assets/en wake.pcm "$dir/"
"${device[@]}" push quiet.pcm spoken.pcm prompt.pcm "$dir/"
for sample in quiet spoken prompt; do
    hits=$("${device[@]}" shell "cd $dir && LD_LIBRARY_PATH=. ./testwake en 'hey google' $sample.pcm endpoint")
    echo "$sample $hits"
    expected='0 hits'
    if [[ $sample == spoken ]]; then expected='1 hits'; fi
    [[ $hits == "$expected" ]]
done
apps=(YouTube 'YouTube Music' Google 'Google Maps' ChatGPT WhatsApp Kvaesitso Camera)
number=0
while IFS='|' read -r words expected; do
    number=$((number + 1))
    espeak-ng --stdout "$words" |
        ffmpeg -y -loglevel error -i - -af apad=pad_dur=3 -ar 16000 -f s16le name.pcm
    ffmpeg -y -loglevel error -f s16le -ar 16000 -i name.pcm -f s16le -ar 16000 -i quiet.pcm \
        -filter_complex amix=inputs=2:duration=first:normalize=0 -f s16le "app$number.pcm"
    "${device[@]}" push "app$number.pcm" "$dir/" </dev/null
    chosen=$("${device[@]}" shell "cd $dir && LD_LIBRARY_PATH=. ./testwake en 'hey google' app$number.pcm apps ${apps[*]@Q}" </dev/null)
    chosen=$(sed -n 's/^chose //p' <<<"$chosen")
    echo "$words -> ${chosen:-none}"
    [[ $chosen == "$expected" ]]
done <<'NAMES'
open youtube|YouTube
google maps|Google Maps
chat g p t|ChatGPT
whats app|WhatsApp
the weather is nice today|
NAMES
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
