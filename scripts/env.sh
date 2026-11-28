# Android toolchain for building Open Launcher; source before ./gradlew. Adjust the paths to your machine.
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk/jdk-21.0.13.1+2}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
