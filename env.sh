if [[ ! -x "${JAVA_HOME:-}/bin/javac" ]]; then export JAVA_HOME="$HOME/.gradle/jdks/eclipse_adoptium-21-amd64-linux.2"; fi
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/37.0.0:$sdk/ndk/27.3.13750724/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
jarfile="$sdk/platforms/android-37.0/android.jar"
