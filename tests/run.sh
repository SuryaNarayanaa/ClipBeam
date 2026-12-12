#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
javac --release 17 -d "$scratch" \
  app/src/main/java/app/xshare/clip/PostLink.java \
  app/src/main/java/app/xshare/clip/PickerClip.java \
  app/src/main/java/app/xshare/clip/MiniJson.java \
  app/src/main/java/app/xshare/clip/ClipSource.java \
  app/src/main/java/app/xshare/clip/FastExtractor.java \
  tests/PostLinkTest.java \
  tests/PickerClipTest.java \
  tests/FastExtractorTest.java
java -cp "$scratch" app.xshare.clip.PostLinkTest
java -cp "$scratch" app.xshare.clip.PickerClipTest
java -cp "$scratch" app.xshare.clip.FastExtractorTest
