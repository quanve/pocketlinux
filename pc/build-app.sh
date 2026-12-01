#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
PL_STORAGE=${PL_STORAGE:-/storage/pocketlinux}
if [ ! -d "$PL_STORAGE" ] && [ -d "$HOME/Disk/pocketlinux" ]; then
    PL_STORAGE="$HOME/Disk/pocketlinux"
fi
# The project used to be called phone-lab; keep the existing toolchain usable.
if [ ! -d "$PL_STORAGE" ] && [ -d /storage/phone-lab ]; then
    PL_STORAGE=/storage/phone-lab
fi
if [ ! -d "$PL_STORAGE" ] && [ -d "$HOME/Disk/phone-lab" ]; then
    PL_STORAGE="$HOME/Disk/phone-lab"
fi

java_home_from_java() {
    local bin=$1
    "$bin" -XshowSettings:properties -version 2>&1 \
        | sed -n 's/^[[:space:]]*java.home = //p' | head -n1
}
valid_jdk() {
    [ -n "${1:-}" ] && [ -x "$1/bin/java" ] && [ -x "$1/bin/javac" ]
}
java_major() {
    "$1/bin/java" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n1
}
find_jdk21() {
    local c
    for c in \
        /usr/lib/jvm/openjdk-bin-21 \
        /usr/lib/jvm/temurin-21* \
        /usr/lib/jvm/java-21-openjdk* \
        /usr/lib/jvm/jdk-21* \
        "$PL_STORAGE"/toolchain/jdk-21* \
        "$PL_STORAGE"/toolchain/*jdk*21* \
        "$HOME"/.sdkman/candidates/java/21* \
        /opt/*jdk*21* \
        /opt/*-21*; do
        valid_jdk "$c" && { echo "$c"; return 0; }
    done
    return 1
}

JAVA_HOME=${JAVA_HOME:-}
if ! valid_jdk "$JAVA_HOME"; then
    JAVA_HOME=
fi
if [ -z "$JAVA_HOME" ]; then
    # `javac` is often an eselect/sdkman wrapper script, so read java.home from
    # the JVM itself instead of resolving the symlink.
    if command -v java >/dev/null 2>&1; then
        JAVA_HOME=$(java_home_from_java "$(command -v java)")
    fi
fi
if ! valid_jdk "$JAVA_HOME"; then
    JAVA_HOME=$(find_jdk21 || true)
fi
if ! valid_jdk "$JAVA_HOME"; then
    cat >&2 <<'EOF'
ERROR: no usable JDK 21 found.
Install one, for example:
  Gentoo:   emerge -av openjdk-bin:21
  Debian:   apt-get install openjdk-21-jdk
  Temurin:  https://adoptium.net/temurin/releases/?version=21
or set JAVA_HOME=/path/to/jdk-21.
EOF
    exit 2
fi

jv=$(java_major "$JAVA_HOME")
case "${jv:-0}" in
    2[4-9]|3[0-9])
        # Gradle 8.11.1 does not run on JDK 24+. Prefer a JDK 21 if present.
        if alt=$(find_jdk21); then
            echo ">> JAVA_HOME=$JAVA_HOME (Java $jv) is too new for Gradle; using $alt" >&2
            JAVA_HOME=$alt
        else
            echo "ERROR: Java $jv is too new for Gradle 8.11.1; install JDK 21" >&2
            exit 3
        fi
        ;;
esac

ANDROID_HOME=${ANDROID_HOME:-$PL_STORAGE/android-sdk}
GRADLE_USER_HOME=${GRADLE_USER_HOME:-$PL_STORAGE/gradle-home}
GRADLE=${GRADLE:-$PL_STORAGE/toolchain/gradle-8.11.1/bin/gradle}
if [ ! -x "$GRADLE" ] && command -v gradle >/dev/null 2>&1; then
    GRADLE=$(command -v gradle)
fi
if [ ! -x "$GRADLE" ]; then
    cat >&2 <<EOF
ERROR: Gradle not found.
Expected $PL_STORAGE/toolchain/gradle-8.11.1/bin/gradle
or a `gradle` in PATH. The project also has a wrapper: ./app/gradlew.
Set GRADLE=/path/to/gradle to override.
EOF
    exit 4
fi
if [ ! -d "$ANDROID_HOME" ]; then
    echo "ERROR: Android SDK not found at $ANDROID_HOME (set ANDROID_HOME)" >&2
    exit 5
fi
if [ ! -f "$ANDROID_HOME/platforms/android-35/android.jar" ]; then
    echo "ERROR: Android SDK platform 35 not found under $ANDROID_HOME" >&2
    exit 6
fi
export JAVA_HOME ANDROID_HOME ANDROID_SDK_ROOT="$ANDROID_HOME" GRADLE_USER_HOME
"$GRADLE" -p "$ROOT/app" :app:assembleDebug --no-daemon --max-workers=2 --console=plain
APK="$ROOT/app/app/build/outputs/apk/debug/app-debug.apk"
ls -lh "$APK"
echo "APK: $APK"
