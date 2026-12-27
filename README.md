# OpenAssist

Local-first Android phone assistant that talks to **any** host speaking the
OpenAI-compatible Chat Completions API or the Anthropic Messages API. Your own
base URL, API key, model, and system prompt; no vendor lock-in, analytics, or
telemetry.

See [plan.md](plan.md) for historical design notes. The project is phone-only
(Android 8.0+ / API 26+), so an older phone can be reused as a dedicated
assistant; the Wear OS module and watch relay were removed.

## What this includes

- **`:core`** — OpenAI-compatible + Anthropic provider clients with SSE streaming
  (including partial UTF-8 lines, `[DONE]`, Anthropic event framing, non-stream
  fallback), tool-calling loop, sandboxed shell executor, `/v1/models` listing
  with model picker, error taxonomy (`auth`, `not found`, `rate limit`, `server`,
  `timeout`, `TLS`, `malformed`, `network`), per-profile HTTP / self-signed TLS
  opt-in, `extraBody` passthrough, custom headers, URL normalization (with or
  without `/v1`).
- **MCP** — full Model Context Protocol client (protocol versions 2025-11-25,
  2025-06-18, 2025-03-26, 2024-11-05):
  - Transports: Streamable HTTP (JSON/SSE responses, session headers, session
    expiry re-init, SSE resume via `Last-Event-ID`, server-initiated requests
    and notifications) and backwards-compatible legacy HTTP+SSE fallback.
  - OAuth 2.1: Protected Resource Metadata discovery (WWW-Authenticate
    `resource_metadata` and well-known fallbacks), Authorization Server
    metadata via OAuth 2.0 / OpenID Connect discovery (including path-inserted
    issuers), PKCE S256, `resource` indicators, dynamic client registration
    (RFC 7591), pre-registered client ID/secret, Client ID Metadata Document
    URLs as client IDs, encrypted token storage, automatic refresh-token
    rotation/retry, and step-up scope handling for `403 insufficient_scope`.
  - Protocol features: tools (including pagination and text/image/audio/
    resource-link/embedded-resource results), resources, resource templates and
    reading, prompts and prompt retrieval, completion, logging, ping, roots,
    sampling (proxied through the active provider profile), elicitation and
    cancellation/timeouts.
  - Built-in in-process **Alarms & Timers** server (enabled by default in the
    MCP section): manages alarms and timers entirely inside OpenAssist, backed
    by `AlarmManager`, with looping alarm sound/vibration and full-screen alerts.
  - Built-in in-process **Math** server (enabled by default): evaluates `calculate`
    expressions with arithmetic, functions, constants, factorial, percent,
    modulo, and LaTeX-style notation such as `\frac{1}{2}`, `\sqrt{9}`, `\pi`,
    `\cdot`, and powers.
  - Enabled servers' tools are discovered each turn and offered to the model
    alongside the shell tool. MCP servers live in their own **MCP** section
    (extension icon in the chat top bar), separate from Settings.
- **Storage** — DataStore profile JSON, API keys sealed with an Android Keystore
  AES-GCM key, Room conversation history, no cloud backup.
- **Voice** — offline speech recognition using the optional **X-ASR**
  streaming Zipformer model (~169 MB one-time download, English + Chinese,
  Apache-2.0) through sherpa-onnx, with continuous command capture and **full
  barge-in** (enabled by default): speak while the assistant is streaming or
  talking and it stops immediately, keeps the whole interrupting utterance, and
  submits it as the next turn. Short backchannels such as “okay”/“mm-hmm” and
  echoes of the assistant's own TTS are ignored; “stop” and the wake phrase
  still interrupt. Alarm/timer alerts also listen for “stop” commands through
  the same offline engine (no system `SpeechRecognizer` dependency). Replies
  are spoken sentence-by-sentence by Android `TextToSpeech` or an optional
  on-device engine: **Piper** (~70 MB, fast on older phones), **KittenTTS Nano
  0.8** (~67 MB, 8 voices), or **Kokoro-82M** (~360 MB, 54 voices). Each model
  is a one-time download and works offline afterward. Onboarding lets you
  download the speech model and an on-device voice, or switch to Android system
  TextToSpeech immediately. Settings lets you pick the TTS engine and voice
  (quality and on-device/network are shown), preview it, toggle barge-in, and
  choose input/output audio devices. **Hands-free follow-ups** (on by default)
  can be turned off to require the wake word or a mic tap for every request;
  stray filler fragments and low-confidence auto follow-ups are filtered out.
  The recognizer and wake-word capture use the selected microphone directly via
  `AudioRecord.setPreferredDevice`; TTS uses Android 12+ communication-device
  routing best-effort. If the selected device disconnects, it falls back to the
  phone default.
- **Wake word** — on-device neural keyword spotting using **sherpa-onnx**:
  - Bundled English Zipformer KWS model (3.3M parameters, int8, Apache-2.0)
    with custom phrases entered as text (no voice enrollment recording).
  - Multiple wake phrases can be configured; a small on-device BPE tokenizer
    builds the sherpa-onnx keywords file for the current phrases.
  - A foreground microphone service (`WakeWordService`) listens while enabled.
    Detection opens a fresh conversation, and after each spoken reply the app
    listens again for follow-up questions without needing the wake word.
  - Say “stop”, “cancel”, “never mind”, etc., or stay silent, to end the voice
    session and return to wake-word listening.
- **`:app` (phone, Android 8.0+ / API 26+)** — speech-first assistant that opens
  directly into chat and listens when you tap the mic, use the wake word, or
  invoke `ACTION_ASSIST`. Gemini-style dark conversation UI with a
  rounded composer (text input + animated mic orb), welcome state, live
  transcript/status, stop-speaking control, and top-bar chat/voice/settings
  actions. All configuration (default-assistant role, provider profiles with
  model picker, TTS engine/voice picker/sample, voice toggle, barge-in toggle,
  wake-word enrollment/sensitivity/continuity window, history) lives under
  Settings.

## Repo layout

```
settings.gradle.kts / build.gradle.kts / gradle/libs.versions.toml
core/   provider clients, SSE, crypto/secrets, DataStore, Room, voice session/controller, wake-word engine
app/    phone app (assistant entry point, chat, setup, profile editor, wake-word service,
        offline X-ASR streaming recognizer, on-device TTS backends, bundled
        sherpa-onnx KWS + speaker model assets, local sherpa-onnx static AAR)
plan.md design + decisions
```

## Build

Requirements:

- Android SDK with platform 36 (`compileSdk = 36`) and matching build-tools.
  Set `ANDROID_HOME` or create an untracked `local.properties` with
  `sdk.dir=/path/to/Android/Sdk`.
- A JDK 17 or 21 for AGP 8.7.3 + Gradle 8.9. Set `JAVA_HOME` if the default
  system JDK is not compatible.

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
export JAVA_HOME=/path/to/jdk-21

./gradlew :core:testDebugUnitTest :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`.

## Architectures

The APK includes `arm64-v8a`, `armeabi-v7a`, and `x86_64`. `x86` and `riscv64`
are dropped. The bundled sherpa-onnx KWS model, bundled speaker-embedding model,
and native libraries bring the debug APK to roughly 128 MB; X-ASR speech and
on-device TTS models are downloaded on demand.

## Install / sideload

```bash
adb -s <phone-serial> install -r app/build/outputs/apk/debug/app-debug.apk
```

## Setup

1. Open **OpenAssist** — it opens straight into the assistant and starts
   listening (grant microphone permission on first use). Tap the gear icon for
   setup.
2. Tap **Choose assistant app** (or Settings → Apps → Default apps → Digital
   assistant app) and choose **OpenAssist**. `ROLE_ASSISTANT` is not
   self-requestable on Android, so this must be picked in system Settings.
3. Add a provider profile. Choose a **Preset** in the editor:
   - **OpenAI**, **Anthropic**, **DeepSeek**, **LM Studio**, **OpenAI (Generic)**,
     or **Anthropic (Generic)**. Presets fill the API type, base URL, default
     model, headers, and connection options; all fields remain editable.
   - **OpenAI-compatible**: base URL like `https://host/v1` or `https://host`
     (auto-appends `/v1`), model, optional API key.
   - **Anthropic**: base URL `https://api.anthropic.com`, model, API key
     (`anthropic-version` defaults to `2023-06-01`).
   - Tap **Fetch models** to call `/v1/models` and pick an advertised model
     from the dropdown, then **Save**. Use **Set active** to choose the chat
     profile.
   - Plain `http://` or self-signed TLS requires the explicit **Allow insecure
     connections** switch with a warning; HTTPS is the default.
4. Invoke the assistant with the phone's assistant gesture/button, the app
   icon, **Open chat**, the wake word, or tap the mic orb. After a reply it waits
   for TTS to finish, then listens again for a follow-up when hands-free
   follow-ups are enabled. Say a dismiss phrase or stay silent to end the voice
   session. Tap the mic orb to stop listening or a response; **Settings** has
   profiles, voice toggle, wake word, role setup, and history.

## MCP servers

1. Tap the extension icon in the chat top bar to open the **MCP** section (kept
   separate from Settings).
2. Tap **Add server**, enter the Streamable HTTP endpoint URL (for example
   `https://host/mcp`), optional custom headers (one `Key: Value` per line),
   and OAuth options.
3. For OAuth-protected HTTP servers, tap **Authorize**. OpenAssist discovers the
   authorization server, dynamically registers itself when no client ID is
   provided, opens the browser with PKCE S256 and the RFC 8707 `resource`
   parameter, and receives the callback on the loopback URI
   `http://127.0.0.1:53682/callback`. Tokens and client secrets are stored
   encrypted with the Android Keystore key; refresh tokens are used
   automatically and `403 insufficient_scope` prompts a step-up re-authorization.
   You can also pre-register a client in the server and enter its client ID /
   secret, or supply an HTTPS Client ID Metadata Document URL as the client ID.
   Use **Sign out** to discard stored OAuth state.
4. Use **Test** to run the initialize handshake and report tools/resources/prompts,
   and **Inspect** to view server capabilities and browse/read resources or
   prompts. Enabled servers are offered to the model on each chat turn.
5. Plain `http://` endpoints and self-signed TLS require the explicit **Allow
   insecure connections** switch with the same warning as provider profiles.
6. **Community templates** are starting points for popular external MCP
   servers. Tap **Add to Your servers** to pre-fill the server editor, adjust
   the endpoint, and save it as a normal server under **Your servers**.

### Home Assistant template

OpenAssist includes a **Home Assistant** community template configured for the
**Device control** tool set only. In Home Assistant, add the **Model Context
Protocol** integration and copy the Device control URL from **Settings → System
→ AI** (usually `http://homeassistant.local:8123/api/mcp/assist`). Add the
template, replace the hostname with your instance, save, and tap **Authorize**
to sign in with OAuth 2.0 / PKCE. For a remote instance use its HTTPS URL and
disable insecure connections.

### Built-in Alarms & Timers

OpenAssist includes a built-in, in-process MCP server for Android alarms and
timers, enabled from the **MCP** section:

- `set_alarm`, `show_alarms`, `dismiss_alarm` — in-app alarms with optional
  labels and repeating weekdays, scheduled with `AlarmManager` and restored
  after reboot.
- `set_timer`, `list_timers`, `cancel_timer` — in-app timers scheduled with
  `AlarmManager`, restored after reboot. Both alarms and timers fire with a
  looping alarm sound, vibration, full-screen alert, and Dismiss action. They
  can optionally be named; names appear in alerts, `show_alarms`/`list_timers`,
  and can be used with `dismiss_alarm`/`cancel_timer`.

### Built-in Math

The built-in **Math** server exposes `calculate`, which evaluates math
notation locally and returns a numeric answer without calling the LLM, e.g.
`2 + 3 * 4`, `sqrt(16)`, `50% * 200`, `5!`, `sin(pi/2)`, or
`\frac{1}{2} + \frac{1}{4}`.

## Wake word setup

1. In **Settings → Wake word**, enter a phrase label (default “Hey Assistant”)
   or add additional phrases. Phrases are converted on-device into sherpa-onnx
   keywords; no voice enrollment recording is required.
2. Toggle **Listen for wake word** on. Grant microphone and notification
   permissions. A low-priority foreground notification shows that the listener
   is active (with a **Stop** action).
3. Say your phrase. If the most recent conversation was active within the
   **Continue conversation window** (default **1 minute**, adjustable from
   15 seconds to 10 minutes with the slider in Settings), OpenAssist resumes
   that conversation; otherwise it starts a new chat. It listens for your
   question, streams and speaks the reply, then automatically listens for
   follow-up questions. During a conversation the wake listener is paused to
   avoid microphone contention. The assistant screen turns the display on and
   works over the lock screen, so the wake word and conversation can be used
   without unlocking the phone. The **Follow-up listening time** slider
   (default 3 seconds, 1–60 seconds) controls how long it keeps listening after
   a reply before ending the voice session.
4. Use **Wake sensitivity** if needed: higher is more permissive (more matches,
   more false triggers); lower is stricter. **Calibrate sensitivity by voice**
   walks through three recordings with a 3-2-1 countdown before each one, stops
   automatically when you finish speaking, checks each attempt before moving to
   the next, and lets you redo any single attempt without starting over.
5. Say “stop”/“cancel”/“never mind”, remain silent after a reply, or tap the mic
   to end the voice session. Leaving the assistant screen resumes wake-word
   listening in the background while the service is enabled.

The wake-word detector is fully on-device neural keyword spotting using the
bundled sherpa-onnx Zipformer KWS model. It does not use Google's hotword
service or any network audio.

## Security / privacy notes

- API keys, OAuth tokens/client secrets, and custom provider/MCP headers are
  encrypted with a non-exportable Android Keystore AES-GCM key; backups are
  disabled (`allowBackup=false`). Legacy plaintext headers are migrated into
  encrypted storage on startup.
- Wake-word phrases and calibration data are stored locally in app-private
  storage; wake-word audio is processed in memory. Speech recognition audio is
  also processed in memory unless you explicitly enable **Settings → Advanced →
  Save debug audio**, which writes capped WAV files under app-private
  `files/debug-audio` for troubleshooting; you can clear them there.
- Speech recognition for chat/barge-in/stop commands is fully offline after the
  one-time X-ASR model download (Hugging Face over HTTPS, verified with
  per-file CRC32C checksums). Wake-word detection uses the bundled sherpa-onnx
  English KWS model entirely on-device. No audio is sent to a speech service.
- **MCP** is controlled from the **MCP** section. Only enabled servers are
  contacted; tool calls run against the configured endpoint with the headers
  and OAuth tokens you provide. OAuth tokens/client secrets and custom headers
  are encrypted at rest. Custom headers are only sent to the configured server
  origin during OAuth metadata discovery. Remote MCP sampling is disabled and
  the app does not expose its filesystem roots to MCP servers. Disable a server
  to remove its tools from chat.
- **Shell tool** is controlled by **Settings → Advanced / Allow shell commands**
  and is **disabled by default**. When enabled the model can run
  `/system/bin/sh -c <command>` as the app's own UID — no root, no access
  outside the app sandbox. Tool calls and shell output are not currently shown
  in the chat transcript, so enable this only when you trust the configured
  model and tools. Each conversation gets its own working directory under
  `filesDir/conversation_workspaces/<threadId>` (with `HOME`, `TMPDIR`, and
  `OPENASSIST_WORKSPACE` inside it); deleting a conversation or clearing history
  deletes that workspace. This is a soft workspace jail — absolute paths can
  still reach the rest of the app sandbox because Android does not allow
  unprivileged chroot/namespaces.
- No analytics, crash upload, or remote logging.
- Network traffic is HTTPS by default and API/MCP/OAuth requests do not follow
  HTTP redirects, so credentials and POST bodies cannot be forwarded to another
  origin. Cleartext traffic is disabled globally in the manifest; plain HTTP is
  permitted only for hosts explicitly enabled in an insecure profile/server.
  Untrusted certificates are also opt-in per profile/server.
- History lives only in the local Room DB; use **Clear all** to delete it.

## Known limits / next steps

- The wake-word engine is fixed to the bundled sherpa-onnx English KWS model;
  phrase accuracy depends on the model and microphone. If detection is
  unreliable, calibrate sensitivity or move closer to the device.
- The wake-word foreground listener is sticky and tries to restart after app
  updates; after a reboot on Android 14+ the system restricts direct microphone
  foreground-service starts, so a **tap-to-resume notification** is posted
  instead. On Android 8–13 (API 26–33) the listener starts directly at boot.
  OEM battery optimization can still kill background capture: use
  **Settings → Wake word → Allow background running** to request unrestricted
  battery use. For lock-screen launching, allow **Full-screen notifications**
  (**Allow lock-screen launch** in Settings) so the wake-word trigger can open
  the assistant over the keyguard.
- Barge-in uses hardware echo cancellation when available, but echo cancellation
  on speakerphone and Bluetooth A2DP varies by device; verify on the target
  phone. The X-ASR model supports English and Chinese; TTS voices are
  English/local-language depending on the downloaded model.
- `AssistStructure`/screen context, images/video, and system actions are
  deferred.
- `plan.md` contains historical design and research notes.

## Licenses

OpenAssist is licensed under the Apache License 2.0; see [LICENSE](LICENSE).
The app's **Settings → About & licenses** section lists the licenses for all
shipped libraries, bundled models, optional downloaded models, and build/test
dependencies.
