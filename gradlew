#!/bin/sh
# LilTorch Mobile Gradle wrapper launcher (POSIX sh).
# NOTE: If gradle/wrapper/gradle-wrapper.jar is absent (e.g. from a minimal source checkout),
# run `gradle wrapper --gradle-version 8.11.1` once or use CI (gradle/actions/setup-gradle).
set -eu

APP_HOME=$(cd "$(dirname "$0")" && pwd)
CLASSPATH="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"

if [ ! -f "$CLASSPATH" ]; then
    echo "ERROR: $CLASSPATH not found." >&2
    if command -v gradle >/dev/null 2>&1; then
        echo "Hint: run 'gradle wrapper --gradle-version 8.11.1' to generate gradle-wrapper.jar, or falling back to system gradle..." >&2
        exec gradle -p "$APP_HOME" "$@"
    fi
    echo "Please install Gradle 8.11.1+ or run 'gradle wrapper --gradle-version 8.11.1'." >&2
    exit 1
fi

if [ -n "${JAVA_HOME:-}" ]; then
    JAVACMD="$JAVA_HOME/bin/java"
else
    JAVACMD="java"
fi

exec "$JAVACMD" -Xmx64m -Xms64m -Dorg.gradle.appname=gradlew \
    -classpath "$CLASSPATH" org.gradle.wrapper.GradleWrapperMain "$@"
