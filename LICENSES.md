# Licences

| Part | Used for | Licence |
|---|---|---|
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 2.0.4, with ONNX Runtime | Running the speech model | Apache 2.0, and MIT for ONNX Runtime |
| [Parakeet TDT 0.6B v2](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2) by NVIDIA, [converted](https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8) to a smaller format | Writing down speech. Downloaded by the app, not included here | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) |
| [Silero VAD](https://github.com/snakers4/silero-vad) | Finding where speech starts and stops | MIT |
| [SheetJS Community Edition](https://sheetjs.com) 0.18.5 | Importing Excel files | Apache 2.0 |
| [LAME](https://lame.sourceforge.io) 3.99.5, unchanged, as a library of its own (libmp3.so) | Making MP3 files | [LGPL 2.0](https://www.gnu.org/licenses/old-licenses/lgpl-2.0.html). `tools/mp3.sh` fetches its source, and `app/src/main/cpp` builds it |
| Google Play services, sign-in | Signing in to the owner's Google Drive | Android Software Development Kit License |
| AndroidX Core, Kotlin standard library | Sharing files, and needed by sherpa-onnx | Apache 2.0 |

The full Apache 2.0 licence is at https://www.apache.org/licenses/LICENSE-2.0

## Silero VAD

```
MIT License

Copyright (c) 2020-present Silero Team

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.```
