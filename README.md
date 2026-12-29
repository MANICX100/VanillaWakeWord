# Vanilla Wake Word

By Dan Kendall

[![Release](https://img.shields.io/github/v/release/MANICX100/VanillaWakeWord)](https://github.com/MANICX100/VanillaWakeWord/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![Downloads](https://img.shields.io/github/downloads/MANICX100/VanillaWakeWord/total)](https://github.com/MANICX100/VanillaWakeWord/releases)
[![Android 8+](https://img.shields.io/badge/Android-8%2B-green)](AndroidManifest.xml)
[![NDK r27d](https://img.shields.io/badge/NDK-r27d-blue)](env.sh)

Open an assistant or app with one spoken English phrase. Recognition runs on the phone. The APK has no internet permission and saves no microphone recordings. A launched assistant may record audio or use its own network connection.

## Install and use

[Download the signed APK](https://github.com/MANICX100/VanillaWakeWord/releases/latest/download/VanillaWakeWord.apk) for Android 8 or later on ARM, ARM64, x86 or x86-64. Allow installation from the app you use to open it. With USB debugging and one authorized device, you can also run `adb install -r VanillaWakeWord.apk`.

1. Enter a phrase such as **hey google**. Distinctive multiword phrases work best. The offline US English dictionary limits the words you can use.
2. Select an **Assistant** entry for voice interaction or a normal launcher entry to open the app. **Assistant · Amazon Alexa** starts Alexa's voice-command activity when available, falling back to its standard assistant screen. **Assistant · Google / Gemini** opens Gemini chat in the Google app. See below for automatic microphone setup. **Assistant · ChatGPT** and **Assistant · Claude** start voice mode after the setup below. Choose **Kvaesitso** to open apps by name. The app leaves your system assistant setting alone.
3. Allow display over other apps for automatic launch. Otherwise tap the detection notification. Grant microphone and notification access and tap **Start listening**. Allow a moment for the local model to load.
4. Speak the phrase, then wait for the assistant before speaking your request. The listener discards four seconds of input after each match on Android 10+. Android 8 and 9 release the mic for ten seconds. A tap notification is also available for 30 seconds if automatic launch fails.
5. Stop from the app or notification before changing the phrase or target. Appearance follows the system by default. Dark uses a pure black background.

## Open apps by name with Kvaesitso

Select either [Kvaesitso](https://github.com/MM2-0/Kvaesitso) entry. After the wake phrase, Kvaesitso opens and the offline detector listens for an app name for up to eight seconds. Say **YouTube** or **open YouTube** and pause. The longest matching name wins, so **Google Maps** does not open Google. If nothing matches, Kvaesitso stays open.

Names must use words from the US English dictionary or letters and digits. Names such as WhatsApp and ChatGPT are split into words. Names with other words or accented letters cannot be matched. This needs the same background launch access as the wake phrase.

## ChatGPT and Claude voice mode

Select **Assistant · ChatGPT** or **Assistant · Claude**, tap **Enable ChatGPT voice mode** or **Enable Claude voice mode** and enable **Vanilla Wake Word · Assistant microphone** in Android Accessibility settings. Return and tap the **Test** button. Allow microphone access for the assistant if prompted.

The service opens the assistant and presses its voice button once. It looks for the button by its label for up to ten seconds and saves no conversation text. The assistant must be displayed in English. App updates can change the button. Without the service, Claude opens at its home screen and ChatGPT starts voice mode only if it was not already running.

## Gemini microphone

Select **Assistant · Google / Gemini**, tap **Enable Gemini microphone** and enable **Vanilla Wake Word · Assistant microphone** in Android Accessibility settings. Return and tap **Test Gemini microphone**. You should see the Gemini waveform. Allow microphone access for the Google app if prompted.

After a wake phrase, wait for the waveform and speak your request. On Android 10+ with concurrent microphone access, the offline detector listens for speech followed by a pause of roughly one to two seconds. The service then presses Gemini’s dictation Send button once. Nearby speech can count as a request. Long pauses can end a turn early. The **Test Gemini microphone** button starts dictation without automatic submission.

When the answer appears, the service uses Gemini’s **Listen** control to read it aloud. Wait for playback to finish and the microphone waveform to return, then ask a follow-up without repeating the wake phrase. Each spoken follow-up uses the same automatic submission. Leave Gemini or stop listening to end the conversation. The app respects your media volume.

This optional service has window-content access. Android notifies it when a Google, ChatGPT or Claude window opens, which keeps its view of the current screen accurate. It checks for the microphone for up to five seconds, allows one minute per dictation, waits up to 90 seconds for a response and monitors playback for up to five minutes. It identifies controls in the same window without saving conversation text. If it cannot confirm playback has finished, it leaves the microphone closed. You may need to tap Send on phones that mute background recording. Disable the service in Accessibility settings to open chat without automatic dictation.

The Google app must handle https://gemini.google.com/app and expose the expected microphone control. App updates can change that control. The ordinary Google launcher entry still opens Google. The fallback notification opens chat for manual input.

## Background limits

A visible foreground service and CPU wake lock keep recognition running with the screen off. Continuous listening uses battery. Android can silence the microphone during calls or other recordings. Anyone or a nearby speaker can trigger a match. False positives and missed phrases are possible.

Allow background pop-ups and unrestricted battery use in the phone's app settings. On Xiaomi devices also check background autostart and lock-screen permissions if available. A secure lock may still require unlocking. The app does not bypass a lock, wake the display or replace a hardware hotword detector. Restart listening after reboot, force stop, package updates or an OEM shutdown.

For an authorized ADB connection, substitute the phone serial below. Overlay access is powerful. Vanilla Wake Word uses it for background launches and draws no overlay.

```sh
adb -s SERIAL shell pm grant me.vanillawake android.permission.RECORD_AUDIO
# Android 13 and later
adb -s SERIAL shell pm grant me.vanillawake android.permission.POST_NOTIFICATIONS
adb -s SERIAL shell appops set me.vanillawake SYSTEM_ALERT_WINDOW allow
adb -s SERIAL shell cmd deviceidle whitelist +me.vanillawake
```

The Xiaomi ROM tested here also denied background starts through MIUIOP(10021). Only on a ROM where that operation is confirmed to control background pop-ups, use `adb -s SERIAL shell appops set me.vanillawake 10021 allow`. Vendor operation numbers can vary.

## Build and test

For F-Droid packaging, run `./build.sh --unsigned` with the toolchain below. This produces `.build/aligned.apk` without a signing key. The script accepts an NDK installation through ANDROID_NDK_HOME.

On Linux set JAVA_HOME to a JDK 21 installation and ANDROID_HOME to the Android SDK. Install platform 37.0, build tools 37.0.0, NDK 27.3.13750724, Bash, curl, 7z, zip and sha256sum. Run `./build.sh` with an existing standard Android debug keystore, or set KEYSTORE to a signing keystore and KEY_PASS_FILE to its password file. Output is `.build/VanillaWakeWord.apk`. Use a clean checkout for release builds.

Run `./test.sh SERIAL` with espeak-ng, FFmpeg and an authorized ARM64 Android phone. It feeds synthetic samples to the same native detector, checks positive and negative matches, rejects unknown words and tests spoken app names, speech followed by quiet audio, silence alone and input loss. Test real speech and ROM launch restrictions separately.

## License and dependencies

Vanilla Wake Word is [MIT licensed](LICENSE). Keep the copyright and permission notice when distributing copies or substantial portions of the software.

The C++ detector uses [AAudio](https://developer.android.com/ndk/guides/audio/aaudio/aaudio) and [Vosk](https://github.com/alphacep/vosk-api) through its C ABI. Java connects it to Android lifecycle, notifications, settings, package selection and UI. The bundled [US English 0.15 model](https://alphacephei.com/vosk/models) and Vosk Android 0.3.75 are from Alpha Cephei under [Apache 2.0](Apache-2.0.txt). Model copyright 2020 Alpha Cephei Inc. The build checks both downloads by SHA-256.

See Android's [background activity rules](https://developer.android.com/guide/components/activities/secure-bal), [audio input sharing](https://developer.android.com/media/platform/sharing-audio-input) and [foreground service restrictions](https://developer.android.com/about/versions/15/changes/foreground-service-types).
