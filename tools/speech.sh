#!/bin/bash
# Fetches the speech library the app is built with, and checks that it is the exact file.
set -euo pipefail
mkdir -p app/libs
curl -fsSL --retry 5 -o app/libs/sherpa-onnx.aar https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar
echo "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc  app/libs/sherpa-onnx.aar" | sha256sum -c
