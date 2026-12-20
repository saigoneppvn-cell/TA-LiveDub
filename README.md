# TA-LiveDub

First Android/Kotlin implementation baseline based on the supplied Master Specification.

## Build
Open in Android Studio with JDK 17 and Android SDK 35, or run `gradle assembleDebug`.
APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Current implementation boundaries (not acceptance-complete)
- Xposed entry point, Activity overlay, JSON3 parser, Gemini request, VieNeu `/v1/audio/speech` request, and debug APK workflow are included.
- The URL hook is best-effort. YouTube may use Cronet/OkHttp rather than `java.net.URL`; subtitle capture is not guaranteed.
- Subtitle cues are currently processed sequentially, not synchronized to the YouTube playback clock.
- Android does not expose per-app volume control to an ordinary app. The original-audio ducking control is not yet wired to YouTube's internal audio path.
- TTS gain is capped at 100% in this baseline. 150% requires PCM/AudioTrack gain processing.
- SettingsActivity currently saves settings in its own app process; loading those preferences in YouTube's process still needs integration.
- Test with a clean, recoverable YouTube APK. Never distribute API keys in source control.
