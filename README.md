# VoiceShift

Real-time microphone pitch and voice effect processor for Discord on Android, packaged as a rootless Xposed/LSPatch module (`com.voiceshift.mod`).

## Note on Discord Terms of Service

Modifying the Discord client violates Discord's Terms of Service. Use an alternate account when testing or running patched builds.

## What It Does

- Hooks Discord's microphone capture path (`AudioRecord.read(ByteBuffer, ...)`) after audio is read and before it is encoded and sent.
- Processes interleaved PCM16 audio in place via JNI (zero-copy for direct `ByteBuffer` instances).
- Uses SoundTouch (C++ via NDK/CMake) for low-latency real-time pitch shifting (`-12` to `+12` semitones).
- Includes presets: `Off`, `Deep`, `High`, `Chipmunk`, `Robot` (ring modulation + slight pitch), `Radio` (bandpass + soft-clip distortion), and `Whisper` (envelope-followed noise blend).
- Includes a lightweight formant tilt slider (`-6` to `+6`). This is implemented as a zero-latency biquad spectral-tilt and resonant peaking filter rather than a phase-vocoder formant engine, keeping CPU usage and latency low with zero allocations in the audio callback.
- Reads sample rate (`16k`/`24k`/`48k`, etc.) and channel count (`mono`/`stereo`) directly from the live `AudioRecord` instance.
- Uses a bypass check at the top of the native audio callback so `Off` adds near-zero CPU cost.
- Applies UI changes live during an active call (within ~500ms) without restarting Discord.

## How to Install

1. **Build via GitHub Actions**
   - Push to `main`, push a `v*` tag, or trigger **Build VoiceShift APK** manually from the Actions tab.
   - Download the `voiceshift-release-apk` artifact (or the release asset on tagged builds).
2. **Install the module APK** on your Android device.
3. **Patch Discord with LSPatch (embedded mode)**
   - Open LSPatch and go to **Manage -> Patch**.
   - Select **Discord** (`com.discord`).
   - Choose **Embedded** mode and enable **VoiceShift** in the embedded modules list.
   - Patch and install the generated Discord APK (you may need to uninstall the original Play Store Discord APK first).
4. **Use during a call**
   - Open VoiceShift, enable **Voice processing**, pick a preset or adjust the pitch/formant sliders.
   - When Discord is running with the module loaded, the status indicator switches from **Waiting for Discord** to **Hook active**.

## Building & Pushing from Termux

```bash
pkg install git gh
gh auth login

cd voiceshift
git init -b main
git config user.name "VoiceShift"
git config user.email "noreply@example.com"
git add .
git commit -m "Initial VoiceShift module"

gh repo create voiceshift --public --source=. --remote=origin --push
gh run watch
```

To publish a release APK automatically:

```bash
git tag v1.0.0
git push origin v1.0.0
```

## Cross-Process Settings Sharing

In LSPatch embedded mode, the module code executes inside Discord's process and UID while the module UI runs under `com.voiceshift.mod`. Legacy `MODE_WORLD_READABLE` `SharedPreferences` are blocked on modern Android versions and cannot reliably cross processes without root.

VoiceShift uses an exported `ContentProvider` (`content://com.voiceshift.mod.config/settings`) over Binder IPC:

- The UI writes settings locally and calls `notifyChange()`.
- Inside Discord, the hook listens with a `ContentObserver` and also performs a lightweight ~500ms poll so updates apply reliably even if an observer notification is missed.
- Inside Discord, the hook sends a periodic heartbeat back through the provider's `call()` method so the UI can display **Hook active** or **Waiting for Discord**.

## How the Hook Works & Updating When Discord Changes

1. `TargetScanner` enumerates loaded DEX files via `BaseDexClassLoader.pathList.dexElements` and looks for a class containing both an `android.media.AudioRecord` field and a `java.nio.ByteBuffer` field (without hardcoding obfuscated class or method names). The match is cached per Discord `versionCode`.
2. `VoiceShiftHook` installs `afterHookedMethod` hooks on `AudioRecord.read(ByteBuffer, int)` and `AudioRecord.read(ByteBuffer, int, int)`.
3. After each read completes (`bytesRead > 0`), the hook reads the active sample rate and channel count from the `AudioRecord` instance, ensures the native buffers are pre-allocated, and calls into `NativeAudioEngine` to process the PCM16 buffer in place.
4. All hook logic is wrapped in fail-safe `try/catch` blocks. If an error occurs or the engine is not ready, the original buffer is left untouched.

### Debug Logs

Filter logcat by the `VoiceShift` tag:

```bash
adb logcat -s VoiceShift
```

Logs include:
- Discovered class/method names and cache hits
- Configured sample rate, channel count, and buffer size
- Average per-buffer processing time reported every ~3 seconds

If a Discord update changes its capture path:
- Check `VoiceShift` logs for the active `AudioRecord.read` caller.
- Clear Discord's app cache or reinstall if a stale `versionCode` cache entry causes issues (entries are already keyed per `versionCode`).
- If Discord switches away from `AudioRecord.read(ByteBuffer, ...)`, add the new overload (e.g., `ShortArray` or AAudio native path) in `VoiceShiftHook.kt`.

## Known Limitations & Troubleshooting

- **Discord updates**: Major updates that change WebRTC's audio capture backend (e.g., switching from Java `AudioRecord` to native AAudio/OpenSL ES) can bypass the Java `AudioRecord.read` hook.
- **Bluetooth mics**: Bluetooth SCO/HFP headsets often switch to 8 kHz or 16 kHz mono with different buffer sizes and additional OS-level processing. The engine adapts dynamically, but voice quality and added delay may feel different than with the internal mic.
- **Audio latency**: SoundTouch is configured for low-latency WSOLA (`sequence=20ms`, `seekwindow=8ms`, `overlap=4ms`, quickseek enabled, AA filter disabled). On older CPUs, heavy presets plus high sample rates may slightly increase processing time.
- **Status stuck on "Waiting for Discord"**: Confirm VoiceShift is installed alongside the patched Discord APK (Android 11+ `<queries>` is declared for `com.discord`), that VoiceShift was enabled during LSPatch patching, and that Discord has been opened.
- **Settings changes not audible**: Make sure **Voice processing** is toggled on and the preset is not set to `Off`.

## Self-Checks Performed in CI

Each GitHub Actions run automatically:
1. Compiles and runs an offline native sine-wave test (`app/src/main/cpp/tests/pitch_test.cpp`) verifying bit-exact bypass and pitch shift accuracy at `+12`, `-12`, `+7` semitones (48 kHz) and `+5` semitones (16 kHz).
2. Builds and signs the release APK.
3. Verifies `assets/xposed_init`, `lib/arm64-v8a/libvoiceshift.so`, `lib/armeabi-v7a/libvoiceshift.so`, and required Xposed manifest `<meta-data>` entries.
