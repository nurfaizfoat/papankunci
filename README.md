# Scicom Keyboard

An Android keyboard that types what you say, in Malaysian Malay/English code-switching,
entirely on the device. Speech goes through **Scicom Tiny Malaysian STT** (streaming
Zipformer transducer, Apache-2.0) via `sherpa-onnx` — no cloud, no API key, no audio
leaving the phone.

| | |
|---|---|
| Min Android | **11 (API 30)** |
| Target | **13 (API 33)** — behaves correctly on Android 11, 12 and 13 |
| Compile SDK | 36, Build Tools 35.0.0 |
| Model | `Scicom-intl/Tiny-Malaysian-STT-Transducer`, `streaming/320ms`, ~49 MB int8 |
| Runtime | `sherpa-onnx` Android AAR (JitPack), streaming recognizer, 1 thread |

## Build

```sh
source scripts/android-env.sh   # JDK 21 + ANDROID_HOME
./gradlew :app:assembleDebug    # APK at app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest
```

Or do both and install on a connected device:

```sh
scripts/install.sh
```

If JitPack is unreachable, fetch the release AAR instead — `app/build.gradle.kts`
uses `app/libs/sherpa-onnx.aar` automatically when it exists:

```sh
scripts/fetch-sherpa-aar.sh
```

## Enable it

1. Settings → System → Languages → On-screen keyboard → Manage keyboards → **Scicom Keyboard**
2. Open the Scicom Keyboard app once: allow the microphone, tap **Download model**
3. In any text field switch to Scicom Keyboard, tap the microphone key, speak, tap again

Partial results appear as composing text while you speak; the final text is committed
when you tap the mic a second time.

## Layout

```
app/src/main/java/com/nurfaizfoat/scicomkeyboard/
  ScicomImeService.kt   InputMethodService: keys, mic toggle, partial/final text
  KeyboardView.kt       hand-drawn keyboard, rows read from res/xml/keyboard_layout.xml
  ScicomAsr.kt          sherpa-onnx streaming transducer wrapper
  ModelStore.kt         finds or downloads the ONNX files into filesDir
  SettingsActivity.kt   microphone permission, model download, punctuation option
  TextPolicy.kt         punctuation handling for recognizer output
scripts/
  android-env.sh        JDK 21 + Android SDK environment
  install.sh            build + adb install + enable steps
  fetch-sherpa-aar.sh   offline sherpa-onnx AAR fallback
```

## Notes

- The model is downloaded once at runtime into `filesDir/models/tiny-ms-streaming-320ms/`,
  so the APK stays small. Files: `encoder.int8.onnx`, `decoder.int8.onnx`,
  `joiner.int8.onnx`, `tokens.txt` from
  `Scicom-intl/Tiny-Malaysian-STT-Transducer/resolve/main/streaming/320ms/`.
- Decoding runs only while the mic key is active — no always-on listening, no battery
  drain in the background.
- `TextPolicy` drops the model's punctuation when the setting is off.
- Streaming 320 ms chunks trade a little accuracy (WER 13.8 vs 9.6 whole-clip) for
  ~425 ms median word latency. Push-to-talk over the whole utterance with the
  non-streaming v6 weights is the obvious quality upgrade.

## Next steps

- [ ] Push-to-talk mode using the non-streaming v6 weights (WER 9.6)
- [ ] Endpoint detection so long dictation commits sentence by sentence
- [ ] Haptic feedback and key-repeat on backspace
- [ ] Gesture/symbols page, key height setting, theme following the system keyboard
- [ ] Model download with resume and a checksum check
