# TA-LiveDub for Flow

TA-LiveDub is an Xposed/LSPatch module that captures Flow subtitle requests, parses JSON3 captions, translates cues to Vietnamese, and sends translated text to a VieNeu-compatible TTS server.

## Supported Flow package identifiers
- Stable: `io.github.aedev.flow`
- Nightly: `io.github.aedev.flow.nightly`
- Legacy: `com.flow.youtube`

Package names and internal player/network implementations can change between Flow releases. Hook compatibility must be verified against the installed build.

## Preserved processing pipeline
- `SubtitleParser`: fetches and parses timedtext JSON3 events.
- `TranslationClient`: translates subtitle cues using Gemini.
- `TtsAudioPlayer`: requests and plays VieNeu-TTS audio.

## Configuration
The module settings app stores values in `ta_livedub_prefs` and exposes them through:
`content://com.ta.livedub.config/settings`

Fields: `server_url`, `api_key`, `voice`, `source_lang`, `original_volume`, `dub_volume`, `overlay_enabled`.

## Build
Use JDK 17 and Android SDK 35:
```bash
gradle --no-daemon assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Diagnostics
Filter Logcat by `TA-LiveDub`. Expected messages include:
- `Injected into Flow package=...`
- `OkHttp hook installed=...`
- `Subtitle URL captured via ...`
- `Loaded N subtitle cues`

## Limitations
The Flow hook points are best-effort and depend on the Flow version's OkHttp and Media3 internals. Subtitle URL capture, playback-clock hooks, and real-device synchronization must be tested on the target Flow build. The original audio ducking uses ExoPlayer's `setVolume` when that method is exposed by the hooked player; it is not guaranteed for every player implementation. Keep API keys out of source control.
