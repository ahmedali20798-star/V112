#!/usr/bin/env sh
set -eu
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
JAR="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"
EXPECTED=cb0da6751c2b753a16ac168bb354870ebb1e162e9083f116729cec9c781156b8
verify() {
  if command -v sha256sum >/dev/null 2>&1; then actual=$(sha256sum "$1" | cut -d ' ' -f 1)
  else actual=$(shasum -a 256 "$1" | cut -d ' ' -f 1); fi
  [ "$actual" = "$EXPECTED" ]
}
if [ ! -f "$JAR" ]; then
  mkdir -p "$(dirname "$JAR")"
  tmp=$(mktemp "$JAR.XXXXXX")
  trap 'rm -f "$tmp"' EXIT HUP INT TERM
  curl --fail --silent --show-error --location --retry 2 'https://raw.githubusercontent.com/gradle/gradle/v8.7.0/gradle/wrapper/gradle-wrapper.jar' -o "$tmp"
  verify "$tmp" || { echo 'Gradle wrapper checksum mismatch' >&2; exit 1; }
  mv "$tmp" "$JAR"
fi
verify "$JAR" || { echo 'Gradle wrapper checksum mismatch' >&2; exit 1; }
cd "$APP_HOME"
if [ -n "${JAVA_HOME:-}" ]; then JAVA="$JAVA_HOME/bin/java"; else JAVA=java; fi
exec "$JAVA" -classpath "$JAR" org.gradle.wrapper.GradleWrapperMain "$@"
