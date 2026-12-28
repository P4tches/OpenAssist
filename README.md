# OpenAssist

Local-first Android phone assistant that talks to **any** host speaking the
OpenAI-compatible Chat Completions API or the Anthropic Messages API. Bring your
own base URL, API key, model, and system prompt. No vendor lock-in, analytics,
or telemetry.

OpenAssist is an early-stage MVP (v0.1.0) for Android 8.0+ (API 26+). It works
as a normal phone assistant (place of Gemini/Google Assistant) or as a
stationary **Home Display** for an older phone.

## Features

- **Any provider** — presets for OpenAI, Anthropic, DeepSeek, LM Studio, and
  generic OpenAI-compatible/Anthropic endpoints. Fetch models from
  `/v1/models`, customize prompt/headers/extra body fields, opt in to plain
  HTTP or self-signed TLS per profile.
- **Voice-first** — optional offline **X-ASR** streaming speech recognition
  (~169 MB one-time download, English + Chinese), on-device **sherpa-onnx**
  wake-word detection with custom text phrases, full barge-in, hands-free
  follow-ups, and spoken replies via Android TextToSpeech or optional on-device
  **Piper**, **KittenTTS Nano**, or **Kokoro** models.
- **MCP & Skills** — connect external MCP servers over Streamable HTTP (plus
  legacy HTTP+SSE) with OAuth 2.1 / PKCE and encrypted token storage, or use
  built-in local tools:
  - Alarms & Timers, Math, Context, Device Controls, App Intents (all enabled
    by default)
  - Web Search (enabled by default; queries Bing RSS and fetches pages)
  - Location (off by default; requires location permission)
  - Home Assistant community template for device control
  - Skills: reusable instruction bundles managed alongside MCP servers
- **Home Display** — large-text reply screen that adapts to portrait/landscape,
  with optional OLED-optimized and kiosk modes, dimming to a clock when idle.
- **Local storage** — Room conversation history and DataStore profiles. API
  keys, OAuth tokens/secrets, and custom headers are encrypted with a
  non-exportable Android Keystore AES-GCM key; cloud backup is disabled.
- **Optional shell tool** — disabled by default. When enabled, the model can
  run `/system/bin/sh -c` as the app's own UID inside a per-conversation
  workspace directory. Tool calls and shell output are not shown in the chat
  transcript.

## Build

Requirements:

- Android SDK with platform 36 (`compileSdk = 36`) and matching build-tools.
  Set `ANDROID_HOME` or create an untracked `local.properties` with
  `sdk.dir=/path/to/Android/Sdk`.
- JDK 17 or 21 (`JAVA_HOME` if your default JDK is incompatible).

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export JAVA_HOME=/path/to/jdk-21

./gradlew :core:testDebugUnitTest :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. For distribution, build
`./gradlew :app:assembleRelease` and sign the APK yourself.

The APK includes `arm64-v8a`, `armeabi-v7a`, and `x86_64`. Bundled wake-word and
speaker models plus native libraries make the debug APK roughly 128 MB; speech
and TTS models download on demand.

## Install

```bash
adb -s <phone-serial> install -r app/build/outputs/apk/debug/app-debug.apk
```

## First-run setup

On first launch, OpenAssist runs a six-step onboarding walkthrough:

1. **Choose usage** — everyday phone assistant or stationary Home Display.
2. **Grant permissions** — microphone, notifications, and optional
   lock-screen/background permissions.
3. **Add a provider** — pick a preset, enter base URL/model/API key, optionally
   fetch models, and save. Plain HTTP or self-signed TLS requires the explicit
   **Allow insecure connections** switch.
4. **Set wake phrase** — default “Hey Assistant”; no voice enrollment needed.
   Adjust sensitivity or run voice calibration later in Settings.
5. **Voice & speech** — download the offline speech model and choose Android
   system TextToSpeech or an on-device voice model.
6. **Review and finish**.

All of this can be changed later in **Settings** (gear icon). To use the
assistant gesture/button, set OpenAssist as the default assistant app in system
Settings (`Settings → Apps → Default apps → Digital assistant app`; Android
does not allow apps to request this role themselves).

Invoke the assistant with the assistant gesture/button, the app icon, **Open
chat**, the wake word, or the mic orb. Wake word, barge-in, follow-up timing,
audio devices, display mode, history, and advanced options live in Settings.

## MCP & Skills

Tap the extension icon in the chat top bar to open **MCP & Skills**. Add an
external server URL with optional headers and OAuth settings, tap **Authorize**
for PKCE/OAuth 2.1 (redirect URI `http://127.0.0.1:53682/callback`), then
**Test** or **Inspect** it. Community templates are starting points (including
Home Assistant); **Add to Your servers** pre-fills the editor.

Enabled servers’ tools are discovered each turn and offered to the model.
Disable a server or individual built-in tools to remove them from chat.

## Privacy & security at a glance

- **No analytics, crash upload, or remote logging.**
- **What leaves the device:** prompts and tool results go to the provider and
  MCP servers you configure. Model downloads fetch from Hugging Face/GitHub
  over HTTPS with checksum verification. **Web Search** (on by default) sends
  search queries to Bing RSS and fetches public web pages; **Location** is
  off until you enable it and grant permission. **App Intents/Device Controls**
  act locally on your apps and volume.
- **Audio stays local** after the speech model download; wake-word detection
  uses the bundled on-device model. **Save debug audio** is off by default and
  writes capped WAV files under app-private storage when enabled.
- **Network defaults:** HTTPS and no redirect-following for API/MCP/OAuth
  requests. Cleartext HTTP and untrusted certificates are opt-in per profile or
  server; cleartext is disabled globally in the manifest.
- **Shell tool** is off by default and runs as the app UID. Its workspace
  directory is a soft jail — absolute paths can still reach the rest of the
  app sandbox. Enable it only when you trust the configured model and tools.
- **Storage:** API keys, OAuth tokens/client secrets, and custom headers are
  encrypted at rest; backups are disabled (`allowBackup=false`). Conversation
  history is local in Room DB; use **Clear all** to delete it.

## Known limits

- Wake-word accuracy depends on the bundled English model, microphone, and
  phrase. Calibrate sensitivity or move closer if detection is unreliable.
- On Android 14+, a reboot restricts direct microphone foreground-service
  starts; OpenAssist posts a tap-to-resume notification instead. OEM battery
  optimization can still kill background capture — use **Settings → Help &
  setup → Background running** to request unrestricted battery use.
- Barge-in uses hardware echo cancellation when available, but echo
  cancellation on speakerphone and Bluetooth varies by device.
- X-ASR recognizes English and Chinese; on-device TTS voices and languages
  depend on the downloaded model.
- Screen-content reading (`AssistStructure`), images/video, and broad system
  actions are not supported.
- Early MVP: expect rough edges, and verify voice/barge-in behavior on your
  specific phone.

## License

OpenAssist is licensed under the Apache License 2.0; see [LICENSE](LICENSE).
Third-party libraries, models, and their licenses are listed in the app under
**Settings → About & licenses**.

Historical design notes live in [plan.md](plan.md) and are not current
documentation.
