# AegisVoice

Offline biometric speaker verification, lock control, and customizable voice-command assistant for Android — powered by **sherpa-onnx**, **CAM++**, **Silero VAD**, and **Zipformer** streaming ASR.

## Download APK

- **[Download AegisVoice v1.0.0 (Debug APK, 172 MB)](https://github.com/pro-npc/AegisVoice/releases/latest/download/AegisVoice-v1.0.0-debug.apk)**
- Or browse all versions on the [Releases page](https://github.com/pro-npc/AegisVoice/releases).

## Features

- **100% On-Device & Offline:** All audio capture, VAD, wake-word spotting, speech-to-text, and speaker verification run locally on CPU with zero cloud calls.
- **Default Lock Screen Harmony:** Keeps your device's native PIN, Face, and Fingerprint locks intact. Safe commands (Lock, Flashlight, Media, Screenshot, Ringer, Status) run immediately; protected commands (`Unlock`, `Open <app>`, `Call <contact>`, `Timer`) wake the screen, verify Owner voice, and auto-execute on Keyguard unlock.
- **Customizable Wake Words & Shortcuts:** Define custom wake phrases (e.g., `Arise`, `Alpha`, `Arise Alpha`) and map custom spoken shortcuts to actions via Room DB.
- **User Hierarchy & Per-User Permissions:** Assign priority ranks (`#1`, `#2`, ...) and granular command permissions (`Unlock`, `Apps`, `Calls`, `Controls`) per enrolled user. Unknown voices are silently ignored.
- **Battery-Efficient Audio Pipeline:**
  - Silero VAD gates `KeywordSpotter` so wake-word inference stays asleep during silence.
  - `AudioRingBuffer` reuses wake-phrase audio for instant CAM++ verification.
  - TTS self-echo prevention + drift-guarded adaptive voiceprint updates.
- **Guided Voice Enrollment:** Duration-matched training scripts (`15s` / `30s` / `45s`) with distance, tone cues, and live pacing highlights.

## Tech Stack

- **UI:** Kotlin, Jetpack Compose, Material 3
- **ML / Audio:** `sherpa-onnx` (`2.0.3` AAR), CAM++ (`192`-dim speaker embeddings), Silero VAD, Zipformer KWS (`3.3M` int8), Zipformer Streaming EN ASR
- **Storage:** Room (SQLite)

## Build

```bash
./gradlew assembleDebug testDebugUnitTest
```
