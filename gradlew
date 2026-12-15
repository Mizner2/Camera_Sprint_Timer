#!/usr/bin/env sh
set -eu

DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && printf '%s' "$PWD")"
PROP_FILE="$DIR/gradle/wrapper/gradle-wrapper.properties"
DIST_URL="$(sed -n 's/^distributionUrl=//p' "$PROP_FILE" | sed 's/\\:/:/g')"
ZIP_NAME="$(basename "$DIST_URL")"
ZIP_DIR="$HOME/.gradle/wrapper/dists/${ZIP_NAME%.zip}/manual"
ZIP_PATH="$ZIP_DIR/$ZIP_NAME"
DIST_DIR="$ZIP_DIR/extracted"

mkdir -p "$DIST_DIR"
if [ ! -f "$ZIP_PATH" ]; then
  curl -fsSL "$DIST_URL" -o "$ZIP_PATH"
fi

GRADLE_HOME_CANDIDATE="$(find "$DIST_DIR" -mindepth 1 -maxdepth 1 -type d | head -n 1 || true)"
if [ -z "$GRADLE_HOME_CANDIDATE" ]; then
  unzip -q -o "$ZIP_PATH" -d "$DIST_DIR"
  GRADLE_HOME_CANDIDATE="$(find "$DIST_DIR" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
fi

exec "$GRADLE_HOME_CANDIDATE/bin/gradle" "$@"
