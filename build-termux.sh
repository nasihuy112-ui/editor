#!/data/data/com.termux/files/usr/bin/bash
set -e
cd "$(dirname "$0")"
PROJ="$(pwd)"

pkg update -y
pkg install -y openjdk-17 aapt2 unzip wget

export JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk"
export ANDROID_HOME="$HOME/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"

# Gradle 8.7 (cocok dengan AGP 8.5.2)
if [ ! -x "$HOME/gradle-8.7/bin/gradle" ]; then
  wget -O "$HOME/gradle-8.7-bin.zip" https://services.gradle.org/distributions/gradle-8.7-bin.zip
  unzip -oq "$HOME/gradle-8.7-bin.zip" -d "$HOME"
  rm -f "$HOME/gradle-8.7-bin.zip"
fi

# Android SDK command line tools
if [ ! -d "$ANDROID_HOME/cmdline-tools/latest" ]; then
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  wget -O "$HOME/cmdtools.zip" https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  unzip -oq "$HOME/cmdtools.zip" -d "$HOME/cmdtools_tmp"
  mv "$HOME/cmdtools_tmp/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm -rf "$HOME/cmdtools_tmp" "$HOME/cmdtools.zip"
fi

yes | sdkmanager --sdk_root="$ANDROID_HOME" --licenses >/dev/null 2>&1 || true
sdkmanager --sdk_root="$ANDROID_HOME" "platforms;android-34" "build-tools;34.0.0"

echo "sdk.dir=$ANDROID_HOME" > "$PROJ/local.properties"

# pakai aapt2 milik Termux (aapt2 bawaan Gradle itu x86, tidak jalan di HP)
mkdir -p "$HOME/.gradle"
touch "$HOME/.gradle/gradle.properties"
sed -i '/android.aapt2FromMavenOverride/d' "$HOME/.gradle/gradle.properties"
echo "android.aapt2FromMavenOverride=$PREFIX/bin/aapt2" >> "$HOME/.gradle/gradle.properties"

"$HOME/gradle-8.7/bin/gradle" assembleDebug --no-daemon --console=plain

APK="$PROJ/app/build/outputs/apk/debug/app-debug.apk"
mkdir -p "$HOME/storage/downloads"
cp "$APK" "$HOME/storage/downloads/DeprauEditor.apk"
echo "SELESAI -> Download/DeprauEditor.apk"
termux-open "$HOME/storage/downloads/DeprauEditor.apk" || true
