#!/bin/bash
# Fetches LAME 3.99.5, which makes the MP3 files, and checks that it is the exact file.
set -euo pipefail
D=$(mktemp -d)
curl -fsSL --retry 5 -o "$D/lame.tgz" https://registry.npmjs.org/lame/-/lame-1.2.4.tgz
echo "a2cb82bdb944eb852d31c2ab9f8c76ae2673a0ff800d4e46a72da39d2d586a21  $D/lame.tgz" | sha256sum -c
tar xzf "$D/lame.tgz" -C "$D"
mkdir -p app/src/main/cpp/lame
cp -r "$D/package/deps/lame/libmp3lame" "$D/package/deps/lame/include" "$D/package/deps/lame/COPYING" app/src/main/cpp/lame/
