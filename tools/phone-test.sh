#!/bin/bash
# Runs on a test phone. The voice in voice.ogg is a computer's.
set -euo pipefail
A=app.myfoodhub
APK=app/build/outputs/apk/debug/app-debug.apk
mkdir -p screens
show() { adb logcat -d -b crash | tail -60; adb logcat -d | grep -E "MyFoodHub|sherpa|chromium.*(Uncaught|ERROR)" | grep -v "VadModelConfig\|config:" | tail -60 || true; pip install -q pillow >/dev/null 2>&1 || true; python3 tools/show.py || true; }
trap show EXIT
pip install -q websocket-client soundfile numpy pymupdf
python3 -c "import soundfile as s; x,r=s.read('tools/voice.ogg',dtype='int16'); import numpy as n; x=x if r==16000 else n.interp(n.arange(int(len(x)*16000/r))*r/16000,n.arange(len(x)),x).astype('int16'); s.write('test.wav',x,16000,subtype='PCM_16')"
# first the last release with things in it, updated to this one
adb install old.apk
adb logcat -c
python3 tools/update.py "$APK"
adb shell pm clear $A
adb shell am start -W -n $A/.MainActivity
python3 tools/drive.py
if adb logcat -d | grep -E "FATAL EXCEPTION|Uncaught " ; then echo "::error::The app logged an error"; exit 1; fi
