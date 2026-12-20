# KorvaTTS Android integration

## Decision

Replace the VieNeu HTTP TTS backend with KorvaTTS model weights running locally through ONNX Runtime Android. Keep Gemini as the subtitle translation provider. Do not call a TTS server.

## Verified compatibility

- KorvaTTS is Vietnamese-first, supports Vietnamese/English code-switching, and publishes source plus model weights under Apache-2.0.
- KorvaTTS phase-1 model artifacts preserve the Supertonic 3 ONNX graph signatures and voice-style JSON format.
- Required files under `onnx/`: `duration_predictor.onnx`, `text_encoder.onnx`, `vector_estimator.onnx`, `vocoder.onnx`, `tts.json`, `unicode_indexer.json`.
- Voice files are JSON under `voice_styles/`; current catalog has 10 voices: `bao_kim`, `khanh_vy`, `ngoc_huyen`, `phuong_linh`, `quynh_nhu`, `gia_bao`, `hoang_nam`, `huu_dat`, `quang_huy`, `thanh_phong`.
- The Android project currently targets minSdk 26. ONNX Runtime Android can be added without changing the app's package identity.

## Runtime pipeline to implement

1. Download model and voice assets once into app-private storage from the KorvaTTS Hugging Face repository. Support resumable downloads, integrity checks, and cancellation.
2. Load the four ONNX sessions once and retain them for repeated cue synthesis.
3. Port KorvaTTS NFKD text normalization, Unicode-index lookup, language-tag wrapping, and chunking exactly; Vietnamese is the primary language tag (`vi`).
4. Load `style_ttl` and `style_dp` tensors from the selected voice JSON.
5. Run duration predictor, text encoder, vector-estimator denoising loop, then vocoder. Emit mono float PCM at the model-configured sample rate (expected 44.1 kHz).
6. Convert the generated PCM to a cached WAV file for the existing MediaPlayer playback/synchronization path.
7. Preserve independent original-video and dubbed-audio volume controls. Keep Gemini translation unchanged.

## UI changes

- Remove VieNeu server URL and VieNeu API-key fields and their connection test.
- Replace free-form server Voice ID with a validated selector for the 10 KorvaTTS voices, including a preview/test action.
- Add model download progress, ready/error state, and a retry action.
- Keep Gemini API connection validation.

## Acceptance criteria

- A clean install can download all assets and report a verified ready state.
- Airplane-mode synthesis works after the first successful download.
- Vietnamese diacritics and mixed Vietnamese/English test sentences synthesize without ONNX shape/index errors.
- At least one female and one male preset voice are tested.
- Subtitle translation still uses Gemini; no TTS HTTP requests remain.
- Existing cue scheduling and two independent volume controls continue to work.
- CI APK build succeeds, and a real Android device test confirms audible output before the release is described as functional.

## Important limitation

The KorvaTTS Python package is not itself an Android runtime. Android integration must implement the compatible Supertonic-3 ONNX pipeline in Kotlin/ONNX Runtime and validate the exact published model files. Merely adding the ONNX dependency or compiling an APK does not satisfy the acceptance criteria.
