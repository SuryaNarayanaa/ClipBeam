#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
javac --release 17 -d "$scratch" app/src/main/java/app/xshare/clip/PostLink.java tests/PostLinkTest.java app/src/main/java/app/xshare/clip/PickerClip.java tests/PickerClipTest.java
java -cp "$scratch" app.xshare.clip.PostLinkTest
java -cp "$scratch" app.xshare.clip.PickerClipTest
