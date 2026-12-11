# Papankunci

<p align="center">
  <img src="assets/keyboard.png" alt="Papankunci keyboard" width="838" />
</p>

An Android keyboard that types what you say, in Malaysian Malay/English code-switching,
entirely on the device. Speech goes through **Scicom Tiny Malaysian STT**
(Zipformer transducer, Apache-2.0) via `sherpa-onnx` — no cloud, no API key, no audio
leaving the phone.

An optional AI correction can polish the text after dictation: it sends only the
text (never audio) to OpenAI, and only when you add your own API key in Settings.

The name is *papan* (board) + *kunci* (key), after the Malay **papan kekunci** — a keyboard.
A board of keys for the words you speak.

Push-to-talk (the default) records while the Hold to talk button is held and transcribes
the whole clip with the accurate v6 weights (WER 9.6). A live-words mode is also available:
it shows streaming 320 ms partials while you speak (WER 13.8, ~425 ms word latency).

The typing surface follows Gboard's four-row layout with a `?123` symbols page, in a light
Gboard-style theme. Voice lives in the top bar, so the keyboard stays a familiar keyboard.
The voice bar can show a dot-matrix hill, a travelling sound wave, or a pulsing inner
glow, and each animation has its own foreground and background colour in Settings.

With an OpenAI key saved, a ✦ key on the voice bar polishes the line you are writing,
and auto-polish can clean up each dictation as soon as it lands. The polished sentence
is offered first: Apply replaces the original, × keeps it.

| | |
|---|---|
| Min Android | **11 (API 30)** |
| Target | **16 (API 36)** — the version Play now requires for new apps and updates |
| Compile SDK | 36, Build Tools 35.0.0 |
| Model | `Scicom-intl/Tiny-Malaysian-STT-Transducer`, v6 root or `streaming/320ms`, ~51 MB int8 |
| Runtime | `sherpa-onnx` Android AAR (JitPack), offline or streaming recognizer, 1 thread |

## Features

- **100% On-Device Malay/English Voice Typing** — Powered by **Scicom Tiny Malaysian STT** via `sherpa-onnx` for Malaysian Malay/English code-switching. Audio never leaves your phone, with no cloud dependency and no always-on background listening.
- **Push-to-Talk & Live Words Modes** — Hold to talk for high-accuracy whole-clip transcription (v6, WER 9.6, up to 30s), or switch to Live words for real-time 320 ms streaming partials as you speak.
- **Customizable Voice Visualizers** — Pick **Dot matrix**, **Wave**, or **Glow** in the voice bar, each with independent foreground/background colours (and a 4-colour border blend for Glow).
- **Dark Mode & System Theme** — Follow your system theme automatically or switch between Light and Dark mode at any time.
- **410 Emoji with Recents** — Built-in emoji picker across 9 categories with swipe-with-dots paging, bottom category tabs, and a Recents tab that remembers your latest picks.
- **Full Symbols & Long-Press Alternates** — `?123` symbols page with long-press popups on dotted keys for currencies (`€ £ ¥ ¢ ₹ ₩`), math & logic (`± × ÷ ≈ ≠ ≤ ≥ √ π ∞`), dashes (`– —`), brackets (`[ ] { } \ |`), curly quotes, `¡ ¿`, `… •`, and more.
- **Optional AI Polish (`✦`)** — Add your own OpenAI key to polish dictated sentences or the line you're writing in **Natural**, **Formal**, or **Casual** style—shown as a non-destructive **Apply / ×** suggestion.
- **Personal Words Dictionary** — Add `heard → written` pairs (e.g., `Omachi → Omarchy`) so names and custom terms are automatically corrected in both push-to-talk and live partials.
- **Fast, Familiar & Accessible** — Gboard-style 4-row layout, multi-touch key tracking, haptic tap, magnified key previews, repeating backspace, smart Enter actions (`Search` / `Send` / `Go` / `Next` / `Done`), context-aware spacing/capitalization, and full TalkBack support.

## Download

[![Download APK](https://img.shields.io/badge/Download-APK-111827?style=flat-square&logo=github)](https://github.com/nurfaizfoat/papankunci/raw/main/releases/papankunci-v0.1.0-debug.apk)
![Version](https://img.shields.io/badge/version-v0.1.0-0D9488?style=flat-square)
![Android](https://img.shields.io/badge/Android-11%2B%20(API%2030%E2%80%9336)-3DDC84?style=flat-square&logo=android&logoColor=white)
![Supports](https://img.shields.io/badge/supports-arm64--v8a%20%7C%20armeabi--v7a-3B82F6?style=flat-square)
![APK Size](https://img.shields.io/badge/APK-58%20MB-64748B?style=flat-square)

Download the prebuilt APK directly from this repository to sideload on your Android phone:

- **APK:** [papankunci-v0.1.0-debug.apk](https://github.com/nurfaizfoat/papankunci/raw/main/releases/papankunci-v0.1.0-debug.apk) (local path: [`releases/papankunci-v0.1.0-debug.apk`](releases/papankunci-v0.1.0-debug.apk))
- **Version:** `0.1.0` (`versionCode 1`)
- **Build:** Debug APK (signed with the debug key for direct sideloading; not from Google Play)
- **Compatibility:** Android 11 (API 30) and above · `arm64-v8a`, `armeabi-v7a`
- **Size:** ~58 MB (includes `sherpa-onnx` native libraries; the ~51 MB speech model is downloaded once inside the app)
- **SHA-256:** `2226f969d35ee230b51a0b464ce498ea7726f8d2a70aaa413c76c16a10f116c9`

To install:
1. Download `papankunci-v0.1.0-debug.apk` on your Android device.
2. Open the file and allow **Install unknown apps** for your browser or file manager if prompted (Android / Play Protect may also show a standard prompt for sideloaded APKs).
3. Install, then follow [Enable it](#enable-it) below.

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

Or boot an API 36 emulator (Play's target API) with its window visible on
screen while you develop, then build and install the keyboard on it:

```sh
scripts/emulator.sh            # windowed
HEADLESS=1 scripts/emulator.sh # no window (CI, remote shells)
```

The API 36 system image needs about 2 GB on first run.

If JitPack is unreachable, fetch the release AAR instead — `app/build.gradle.kts`
uses `app/libs/sherpa-onnx.aar` automatically when it exists:

```sh
scripts/fetch-sherpa-aar.sh
```

## Enable it

1. Settings → System → Languages → On-screen keyboard → Manage keyboards → **Papankunci**
2. Open the Papankunci app once: enable the keyboard, allow the microphone,
   choose a dictation mode, tap **Download model**
3. In any text field switch to Papankunci

Push-to-talk: hold the Hold to talk button, speak, release. Live words: tap the Hold to talk button
to start, tap again to insert. The mode is a setting; each mode downloads its own
weights and both can stay on the device.

## Layout

```
app/src/main/java/com/nurfaizfoat/papankunci/
  PapankunciImeService.kt  InputMethodService: keys, mic hold/tap, partial/final text
  KeyboardView.kt       hand-drawn Gboard-style keyboard + voice bar + virtual a11y keys
  Visualizer.kt         voice-bar animation style (dot matrix, wave, glow) and colours
  EmojiStore.kt         recently used emoji, newest first, in shared preferences
  PersonalWords.kt      rewrites names the model mishears (heard → written)
  AiCorrection.kt       optional OpenAI polish, its key/style preferences and errors
  EditorAction.kt       maps the editor's IME action to the Enter key label
  StreamingAsr.kt       sherpa-onnx streaming transducer wrapper
  OfflineAsr.kt         sherpa-onnx whole-clip (v6) transducer wrapper
  Models.kt             model variants and the push-to-talk/live setting
  ModelStore.kt         finds or downloads the ONNX files into filesDir
  SettingsActivity.kt   keyboard status/switch, mic permission, mode, model, punctuation, AI
  TextPolicy.kt         punctuation and insertion-context shaping for recognizer output
scripts/
  android-env.sh        JDK 21 + Android SDK environment
  install.sh            build + adb install + enable steps
  emulator.sh           headless API 36 emulator + x86_64 debug build
  fetch-sherpa-aar.sh   offline sherpa-onnx AAR fallback
```

## Notes

- Weights are downloaded once at runtime into
  `filesDir/models/tiny-ms-v6/` (push-to-talk) or
  `filesDir/models/tiny-ms-streaming-320ms/` (live), so the APK stays small.
  Each set is `encoder.int8.onnx`, `decoder.int8.onnx`, `joiner.int8.onnx`,
  `tokens.txt` from the matching folder of
  `Scicom-intl/Tiny-Malaysian-STT-Transducer`.
- Push-to-talk is capped at 30 seconds, the length v6 was trained on.
- Decoding runs only while the Hold to talk button is held — no always-on listening, no battery
  drain in the background.
- The IME window is full-screen with a transparent top and the keyboard anchored above
  the navigation bar, matching Gboard; this also keeps OEM Recents cards from floating
  a wrapped keyboard at the top of the app preview.
- Backspace repeats on hold, keys give a haptic tap and a magnified letter preview, and
  the Enter key shows Search/Send/Go/Next/Done when the field asks for one of them.
  Holding Enter types a line break even in those fields.
- Each finger is tracked separately, so fast, overlapping taps all register; a key acts
  as the finger lands instead of waiting for the lift.
- Every key and the Hold to talk button are exposed as virtual accessibility nodes, so TalkBack can
  operate the keyboard.
- Dictation output passes through a personal-words list (Settings → Personal words): a
  "heard → written" pair rewrites names the small model mishears, e.g. `Omachi → Omarchy`.
  Matching is whole-word and case-insensitive, and it applies to both push-to-talk results
  and live partials.
- The `?123` key opens the symbols page and the 😀 key opens an emoji page: 410 emoji in
  nine categories, with a **recents** tab first, category tabs along the bottom, and
  swipe-with-dots paging inside a category. Emoji you type are remembered (newest first)
  and appear on the recents tab without a swipe.
- Symbol keys with a small dot reveal more characters on a long press. Hold and release to
  type the first one, or slide to choose another: `-` → `_ – —`, `+` → `= < > ±`,
  `(`/`)` → `[ {` / `] }`, `/` → `\ |`, `#` → ``~ ^ ` ``, `$` → `€ £ ¥ ¢ ₹ ₩`,
  `%` → `‰ ° ≈ ≠ ≤ ≥`, `*` → `× ÷ √ π ∞`, `&` → `§ ¶ ∆ ✓`, `@` → `© ® ™`,
  `"`/`'` → curly quotes, `!`/`?` → `¡`/`¿`, and `.` → `… •`.
  TalkBack exposes each alternate as an action on the key.
- `TextPolicy` drops the model's punctuation when the setting is off, adapts the
  insertion to the text before the cursor (leading space, sentence case, quote
  and bracket awareness), and strips a lone trailing period in search/URL fields.
- AI correction is opt-in: Settings → AI correction holds the auto-polish switch,
  the OpenAI API key and the writing style (Natural/Formal/Casual). The key is
  kept in its own `papankunci_secrets` preferences file, excluded from backup and
  device transfer, and is only ever sent to `api.openai.com` in the HTTPS request
  the user asks for. Requests use `gpt-4o-mini`, cap the input at 2,000 characters
  and run off the main thread; a cancelled request's late answer is dropped.
- A polish result never overwrites your words by itself: it appears as a
  suggestion with Apply / × on the voice bar, and Apply only replaces the original
  span when it is still right before the cursor.

## Next steps

- [x] Push-to-talk mode using the non-streaming v6 weights (WER 9.6)
- [x] Optional AI correction with a suggested rewrite after dictation
- [ ] Endpoint detection so long live dictation commits sentence by sentence
- [x] Haptic feedback, key preview and key-repeat on backspace
- [x] Symbols page
- [ ] Key height setting and theme following the system keyboard
- [ ] Model download with resume and a checksum check
