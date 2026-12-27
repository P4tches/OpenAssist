# openassist — Plan

**Status:** Phone-only MVP implemented. Scope updated: the Wear OS module,
watch relay/Data Layer code, and watch probe were removed; the project now
focuses exclusively on Android phones. Added an on-device wake-word system
(custom enrolled phrase, MFCC/DTW detector, foreground microphone service) that
starts a conversation and supports follow-up questions. Minimum Android version
lowered to API 26 (Android 8.0) so older phones can be reused as dedicated
assistants, with compatibility fallbacks for pre-27 lock-screen flags, pre-29
assistant role detection, and pre-30 foreground-service types. Added full
offline barge-in with a continuous `VoiceSessionController`/`StreamingTranscriber`
pipeline powered by Moonshine Voice streaming models (bundled Tiny, optional
downloads for Small and Medium); wake-word detection switched to sherpa-onnx
Zipformer keyword spotting with text-only custom phrases;
backchannels and TTS echo are ignored, barge-in is on by default, and riscv64
support was dropped. The universal APK packages `arm64-v8a`, `armeabi-v7a`,
`x86`, and `x86_64`.
**Last updated:** 2026-12-20 (offline barge-in)

**MVP implementation:** Gradle multi-module scaffold (`:core`, `:app`) builds
with wrapper 8.9 + JDK 21 + AGP 8.7.3. Phone debug APK and `:core` unit tests
(provider SSE/error/extraBody/model listing, sentence splitting, wake-word
MFCC/DTW/detector/codec, dismiss phrases) pass. Wake phrases are enrolled in
Settings and matched fully on-device; a foreground service listens in the
background and hands off to `AssistActivity` for a command + follow-up loop.
Not yet verified: live provider calls on-device, physical phone role chooser,
and wake-word accuracy/battery on a physical phone.

## 1. Goal

Build **openassist**, an Android app that:

1. Can be selected as the device's default digital assistant on a phone
   (replacing Gemini/Google Assistant for the assistant gesture/action).
2. ~~Works on a Pixel Watch (Wear OS)~~ — **dropped; phone-only scope.**
3. Lets the user point the assistant at **any host** speaking either the
   **OpenAI-compatible** API or the **Anthropic Messages** API, with their own
   base URL, API key, model, and prompt.
4. Is basically "a config screen plus a chat/voice assistant UI" — thin,
   local-first, no vendor lock-in, no telemetry.

### Non-goals (initial, confirm)

- Not a general-purpose agent platform with tool execution, app control, or
  long-running background tasks (unless requested later).
- Not a Play Store product at first; personal sideloading is the assumed
  distribution.
- Not trying to replace Google's on-device hotword / Now Playing / Call Screen
  features.

## 2. Clarifying questions & decisions

**Status: all 16 questions answered (see [§8](#8-decision-log)).** The original
questions and recommended defaults are kept below for context; the answers are
recorded in the decision log. Draft clarifications that remain are marked
*confirm* in the log (`watch minSdk`, exact target phone/watch models).

### Platforms & scope

1. **Devices/OS to target first?** Which phone(s) / Android version(s), and which
   Pixel Watch generation + Wear OS version? **Answer: Android 15+ (API 35) on
   phones**; watch target to be confirmed at M0 (see §3.2 — Wear OS 5 is API 34,
   so `:wear` likely needs minSdk 34 rather than 35).
2. **How important is true "replace Gemini" on the watch?** Is a standalone
   watch app launched from a tile / complication / app list, with voice input,
   acceptable if replacing Gemini is not possible? **Answer: yes, fallback is
   acceptable.** Spiked and **confirmed on Pixel Watch 5 (Android 17 / API 37)**:
   the "Digital assistant app" chooser lists third-party apps, selecting one
   grants `ROLE_ASSISTANT`, and the assistant button launches it with
   `ACTION_ASSIST` (simulated key event; physical button pending). See §3.2.
3. **MVP feature set** — which of these are must-haves vs later? **Answer:
   voice in/out + chat.** Must-haves: streaming text chat, voice input
   (speech-to-text), spoken responses (TTS). Profiles/history are part of the
   config/chat core; hands-free loop, screen context, image input, and system
   actions are later/non-MVP.
   - [x] text chat with streaming responses
   - [x] voice input (speech-to-text) + spoken responses (TTS)
   - [ ] hands-free conversation (speak → reply → listen → follow-up) — later
   - [x] conversation history / multiple threads
   - [ ] screen context from the foreground app (AssistStructure) — later
   - [ ] image / screenshot input — later
   - [x] multiple saved provider profiles (e.g. local + cloud)
   - [ ] system actions (alarms, timers, opening apps, calls) — out of scope
   - [x] watch ↔ phone sync of config/history
4. **Watch connectivity:** should the watch call the LLM **directly** (needs
   Wi-Fi/LTE and an API key on the watch), or **relay through the phone** (phone
   holds key and makes the request; needs the phone nearby), or **both**?
   **Answer: both, configurable.** Start with direct calls; add phone relay.

### Tech stack & build

5. **Kotlin + Jetpack Compose** for both phone and Wear OS? **Answer: yes**,
   single Gradle multi-module project (`:core`, `:app`, `:wear`).
6. **Build environment:** AGP typically expects a supported JDK (17/21) and a
   matching Gradle wrapper. Are we OK with **Gradle wrapper + JDK toolchain**
   if needed? Any objection to the first build downloading dependencies from
   Maven/Google? **Answer: yes** — wrapper and a JDK 17/21 toolchain as needed;
   dependency downloads OK.
7. **Repo:** do you want a **fresh standalone git repo** for openassist, and an
   open-source license (Apache-2.0/MIT) or private?
   **Answer: fresh local git repo; Apache-2.0.**
8. **Distribution:** sideload a debug APK via `adb` while iterating, and
   optionally produce signed release APKs on GitHub Releases? Play Store?
   **Answer: sideload for now.** No Play Store.

### Providers & networking

9. **Which provider semantics are required?**
   **Answer: yes to the recommended scope:**
   - OpenAI: `/v1/chat/completions` with SSE streaming + optional `/v1/models`
     listing; skip `/v1/responses` in v1.
   - Anthropic: `/v1/messages` with `x-api-key` and `anthropic-version`
     (default `2023-06-01`), SSE streaming.
   - Auth: API key + optional custom headers.
10. **"Any host" security policy:** should the app allow plain **HTTP** on LAN
    and **self-signed / untrusted TLS certificates** (common for local
    llama.cpp/Ollama setups)? **Answer: yes, opt-in only.** HTTPS by default;
    per-profile "allow insecure" flag (HTTP and/or untrusted TLS) with a UI
    warning, never a global trust-all.
11. **Model parameters to expose:** system prompt, temperature, max tokens,
    top_p, reasoning/thinking toggle? **Answer: yes** — system prompt,
    temperature, max tokens, plus an advanced `extraBody` JSON field for
    provider-specific knobs.

### Voice & UX

12. **STT/TTS engine:** use Android's built-in `SpeechRecognizer` and
    `TextToSpeech` (free, simple, depends on system services), or call the
    provider's audio endpoints (OpenAI Whisper / TTS) when available?
    **Answer: Android system STT/TTS first; optional OpenAI-compatible STT/TTS
    later.** Anthropic has no audio API.
13. **Should the assistant use the phone's lock screen / work while locked?**
    **Answer: spike it out if possible; not in MVP.** Default: no lock-screen
    behavior; investigate later.
14. **Wake word / always-listening hotword?** This is deeply tied to Google's
    system integration and battery/always-on mic permissions. **Answer: spike
    it out if possible; not in MVP. Not promised.**
15. **UI language(s):** English only initially? **Answer: yes** — English only,
    strings externalized for later translation.
16. **Assistant presentation:** full-screen chat sheet over the current app,
    plus a normal launcher app for settings/history? Or a compact overlay?
    **Answer: yes** — translucent full-screen Compose activity over the current
    app; normal settings/history screens in the launcher app.
17. **Watch invocation:** tile, watch-face complication, hardware button (if
    assignable), and/or app icon? **Answer: yes** — tile + complication + app
    icon.

### Security & data

18. **API key storage:** Android Keystore-backed encryption (e.g. encrypted
    DataStore/SharedPreferences) and excluding secrets from Android Auto Backup.
    OK? Any need to export/import config (without keys)? **Answer: yes** —
    Keystore, no cloud backup of keys; config export without keys in v2.
19. **History retention:** where are conversations stored — on-device Room DB,
    with an option to clear/disable? **Answer: yes** — local Room DB, clear
    button, no automatic cloud sync (watch↔phone sync is local via Data Layer).

## 3. Proposed architecture

```
openassist/
  settings.gradle.kts
  build.gradle.kts
  gradle/libs.versions.toml
  core/        # provider clients, SSE parsing, config models, crypto, repositories, wake engine
  app/         # phone app: assistant entry point, chat UI, settings, voice, wake service
  plan.md
```

- **Language:** Kotlin. Coroutines + Flow.
- **UI:** Jetpack Compose (Material 3) on phone only.
- **Networking:** OkHttp + kotlinx.serialization (SSE streaming parsed
  manually/incrementally); configurable timeouts and cancellation.
- **DI:** simple manual DI or Hilt (decide at implementation; manual is fine for
  this size).
- **Storage:** DataStore (preferences/JSON) for profiles/settings; Room for
  conversation history; secrets sealed with an Android Keystore AES-GCM key.
- **Permissions:** `INTERNET`, `RECORD_AUDIO`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS` (wake-word listener).
  `QUERY_ALL_PACKAGES` not needed. No accessibility service unless screen
  context is requested.

### 3.1 Assistant integration on the phone

- `AssistActivity`: `exported=true`, handles:
  - `android.intent.action.ASSIST`
  - categories `android.intent.category.DEFAULT` and `VOICE`
  - launch mode suitable for over-app presentation (e.g. `singleTask`).
- **Role request caveat (verified):** `android.app.role.ASSISTANT` has
  `requestable="false"` in AOSP PermissionController `roles.xml` (both phone and
  Wear OS). `RoleManager.createRequestRoleIntent()` will fail in
  `RequestRoleActivity` ("Role is not requestable"). Do **not** rely on an
  in-app role request dialog.
  - Check status with `RoleManager.isRoleAvailable()` / `isRoleHeld()` (note:
    `getRoleHolders` is not in the public SDK stubs).
  - Deep-link the user to the system chooser:
    `android.settings.VOICE_INPUT_SETTINGS` (on Wear OS this opens
    `ClockworkSettings` → "Digital assistant app"; on phones it opens assist
    settings) and/or `android.settings.MANAGE_DEFAULT_APPS_SETTINGS` (Default
    apps list). Show step-by-step instructions and current holder state on the
    setup screen.
- **Eligibility:** `AssistantRoleBehavior` qualifies any package with an
  exported activity resolving `android.intent.action.ASSIST` (and on non-low-RAM
  devices, also a properly declared `VoiceInteractionService` with
  `BIND_VOICE_INTERACTION` and `android.voice_interaction` metadata). The
  minimal exported `ACTION_ASSIST` activity therefore makes openassist eligible;
  a `VoiceInteractionService`/session is optional and can be added later if we
  want overlay/hotword behavior. Start with the activity only.
- **Assist context:** receive `AssistStructure` / `AssistContent` extras from
  `ACTION_ASSIST`; expose a single "Share screen context" toggle (privacy
  first). Screenshot capture depends on API level/OEM support — research spike.
- **Access points to test:** long-press home / gesture, power-button hold
  (Pixel), assistant gesture, lock screen behavior. Some Pixel features
  (Now Playing, Call Screen, etc.) stay with Google and are documented as
  unsupported.

### 3.2 Wear OS: can we replace Gemini? (M0 spike result — scope dropped)

> **Update:** Wear OS support, the `:wear` module, phone relay, and the watch
> probe APK have been removed. This section is kept only as a historical record.

**Verdict (static analysis of Wear OS 5 / API 34 and Wear OS 6 / API 36 official
system images): yes, the platform supports selecting a third-party default
assistant.** On-device confirmation on the actual Pixel Watch is still required,
because we could not boot the Wear emulator on this host (QEMU 36.2.12 segfaults
during boot) and no physical watch was connected.

Evidence from the unpacked images
(`android-34;android-wear;x86_64`, `android-36;android-wear-signed;x86_64`):

- `framework-res.apk` sets `config_showDefaultAssistant=true` and
  `config_defaultAssistant=com.google.android.wearable.assistant` (Google's
  Assistant/Gemini package). The default is just a default holder.
- `PermissionController` contains `android.app.role.ASSISTANT` (exclusive,
  visible) and the `DefaultAppListActivity` / `DefaultAppActivity` UI
  (`android.settings.MANAGE_DEFAULT_APPS_SETTINGS`,
  `android.intent.action.MANAGE_DEFAULT_APP`). Its `AssistantRoleBehavior`
  qualifies packages with an exported `ACTION_ASSIST` activity or a qualified
  `VoiceInteractionService`. There is no watch-specific block for this role.
- Wear `ClockworkSettings` has `ManageAssistActivity` handling
  `android.settings.VOICE_INPUT_SETTINGS`, displaying a "Digital assistant app"
  preference that launches `MANAGE_DEFAULT_APP` for `ROLE_ASSISTANT`, plus
  "Assistant access → Press and hold power button for Assistant"
  (`clockwork_long_press_to_assistant_enabled`, default on).
- The assistant button is generic, not Google-package-specific:
  `PhoneWindowManager.stemPrimaryLongPress` (with Wear default
  `config_longPressOnStemPrimaryBehavior=1`) calls `launchAssistAction`, which
  goes through `SearchManager.launchAssist` to the default assistant. The power
  button path is gated by `clockwork_long_press_to_assistant_enabled`.
- `ROLE_ASSISTANT` is `requestable="false"` in `roles.xml` (AOSP phone and Wear),
  so openassist cannot self-request; the user must pick it in Settings. See
  §3.1 for the deep links.

Still unverified / caveats:

- Retail Pixel Watch builds may have OEM overlays or Google apps that hide the
  chooser, or hard-wire "Raise to talk"/hotword to Gemini. Static images can't
  prove the retail UX.
- Hotword/wake word and Pixel Watch 4/5 "Raise to talk" remain tied to
  Gemini/Google; a normal third-party app cannot replace those.
- Google Assistant/Gemini is delivered via Play Store on these images, so the
  default holder package may not be installed in the raw system image.
- `:wear` can stay minSdk 34 (Wear OS 5) while `:app` is minSdk 35; the role
  support exists on API 34.

**Probe APK:** `spikes/wear-role-probe/` (`dev.openassist.probe`, built with
`./build.sh`) declares an exported `ACTION_ASSIST` activity, shows
`RoleManager` availability/held state, the `assistant` secure setting, and
handlers; it has buttons to open the Digital assistant app / Default apps
screens. See the probe README for exact steps.

**On-watch verification (2026-12-19) — Pixel Watch 5, Android 17 / API 37:**

- Connected via wireless debugging (`adb pair` + mDNS `_adb-tls-connect`).
- Installed `openassist-wear-probe.apk`; initial state:
  `ROLE_ASSISTANT available: true`, holder
  `com.google.android.wearable.assistant` (Google Digital Assistant, VIA
  `...edoras.EdorasVoiceInteractionService`).
- `am start -a android.settings.VOICE_INPUT_SETTINGS` opened Wear Settings
  `ManageAssistActivity` titled **Digital assistant app**. Tapping the current
  assistant opened PermissionController `DefaultAppActivity` with three options:
  **None**, **Google Digital Assistant**, and **OpenAssist Probe** ← confirmed
  third-party eligibility in the retail chooser.
- Selecting **OpenAssist Probe** immediately granted the role:
  `cmd role get-role-holders android.app.role.ASSISTANT` →
  `dev.openassist.probe`; `settings get secure assistant` →
  `dev.openassist.probe/.ProbeActivity`; `voice_interaction_service` cleared.
  The probe reports `ROLE_ASSISTANT held by us: true`.
- Simulated long-press of `KEYCODE_STEM_PRIMARY` (264) launched the probe with
  `launch intent: android.intent.action.ASSIST` — the generic button path works.
  Physical side-button long-press still to be confirmed by hand.
- Speech stack present: `com.google.android.tts` exposes both
  `android.speech.RecognitionService` and `android.intent.action.TTS_SERVICE`;
  `com.google.android.wearable.assistant` is Google's assistant package.
- Role can be reverted by choosing **Google Digital Assistant** in the same
  chooser (or **None**).

**Watch plan regardless of outcome (fallback):** ship the Wear app with a
**tile**, **complication**, and app icon; dictate via system speech recognition;
stream and speak the reply; support direct provider calls and phone relay;
sync config via Data Layer with Keystore-protected keys on the watch when direct.

### 3.3 Provider layer (in `:core`)

Unified interface:

```kotlin
interface ChatProvider {
    fun stream(request: ChatRequest, config: ProviderConfig): Flow<ChatChunk>
    suspend fun listModels(config: ProviderConfig): List<String> // optional
}
```

- `OpenAiCompatibleProvider`
  - `POST {baseUrl}/chat/completions` (base URL normalized: allow base with or
    without `/v1`; optional path override in config).
  - Headers: `Authorization: Bearer <key>`, `Content-Type: application/json`,
    optional custom headers.
  - SSE: parse `data: {json}` lines, `choices[0].delta.content`, handle
    `data: [DONE]`, usage chunks, error payloads.
- `AnthropicProvider`
  - `POST {baseUrl}/messages` (default `/v1` normalization as above).
  - Headers: `x-api-key: <key>`, `anthropic-version: 2023-06-01` (configurable),
    `Content-Type: application/json`.
  - Request: `model`, `max_tokens` (required), `system`, `messages`,
    `stream: true`.
  - SSE: parse `content_block_delta` → `delta.text`, `message_stop`, error
    events.
- Error taxonomy surfaced in UI: auth (401/403), not found/model (404), rate
  limit (429 with retry-after), server (5xx), timeout, TLS/SSL, canceled,
  malformed response.
- Cancellation on user stop/navigation; no background retries that double-bill.
- Config schema sketch:

```json
{
  "id": "local-llama",
  "name": "Local llama.cpp",
  "type": "openai",
  "baseUrl": "https://llama.example.lan:8080/v1",
  "apiKeyRef": "key-...",
  "model": "local-model",
  "systemPrompt": "You are a concise assistant.",
  "temperature": 0.7,
  "maxTokens": 1024,
  "headers": {},
  "extraBody": {},
  "stream": true,
  "allowInsecureTls": false,
  "useForAssistant": true
}
```

For Anthropic, `maxTokens` is mandatory (default e.g. 1024). The key itself is
stored separately from the profile JSON, encrypted.

### 3.4 Voice pipeline

- **Input:** Android `SpeechRecognizer` via a Compose-aware wrapper. Fallback
  to keyboard if unavailable/permission denied. Handle partial results,
  silence, errors, and audio focus. (Hands-free multi-turn loop is post-MVP.)
- **Conversation loop:** optional hands-free mode: listen → send → stream text
  → TTS sentence-by-sentence → listen again. Stop/cancel everywhere.
- **Output:** Android `TextToSpeech`, queue sentences as stream completes; mute
  button; respect ringer/audio focus. Optional OpenAI-compatible TTS/STT
  profiles later (separate config section if wanted).
- **Permissions flow:** request `RECORD_AUDIO` on first voice use, rationale
  screen, graceful degradation to text.

### 3.5 Phone UX

- **Setup screen (launcher app):**
  - "Become default assistant" card with role status + button.
  - Provider profiles list (add/edit/delete, test connection, pick model).
  - Voice settings (auto-listen, TTS voice/rate, hands-free).
  - Conversation history with clear/delete.
- **Assistant screen:**
  - Opened from the assist gesture; translucent/full-screen over current app.
  - Current profile chip, conversation view (streaming), text input, mic button,
    stop button, "new chat".
  - Optional attachment of shared screen context (v2).
  - Back dismisses; session persists to history.
  - Lock-screen presentation and wake word are out of MVP (spike only).
- **Launcher icon** opens the same app in full chat mode.

### 3.6 Security & privacy

- API keys encrypted with Android Keystore (AES-GCM); never written to logs;
  excluded from Auto Backup (`android:allowBackup` rules / `dataExtractionRules`).
- Network: HTTPS by default. Plain HTTP / untrusted certs only via per-profile
  opt-in, visually flagged; no global "trust all" switch.
- No analytics, crash upload, or remote logging in v1.
- Screen context is opt-in and clearly indicated; history stored locally only.
- Release builds: minify/shrink with R8; no secrets in source or resources.

## 4. Milestones

| Milestone | Deliverable | Exit criteria |
|---|---|---|
| **M0 — Spikes & skeleton** | Phone Compose module builds; provider smoke test from a desktop/unit test; device checks on phone (role eligibility, ACTION_ASSIST invoke, speech recognizer, local HTTP/LAN reachability). | Builds with wrapper; phone shows openassist in assistant app picker and can be set default. |
| **M1 — Core + phone text assistant** | `:core` provider clients + SSE; profile storage/encryption; setup UI with Settings deep link + role status; `AssistActivity`; chat screen with streaming; `ACTION_ASSIST` works from assistant gesture. | Can select default assistant in Settings, invoke it, get streaming reply from both an OpenAI-compatible endpoint and Anthropic endpoint (test with local host and real/recorded responses). |
| **M2 — Voice + wake word on phone** | STT, TTS, wake-word enrollment + MFCC/DTW detector, foreground listener service, follow-up conversation loop, permissions. | Enrolled phrase starts a fresh conversation from the background; reply is spoken; follow-up questions work without repeating the wake word; dismiss/silence returns to wake listening. |
| **M3 — Polish & release** | History UI, error states, insecure-TLS opt-in, export/import, icons/theme, signed release build, README with setup instructions. | Sideloadable release APK; README covers phone role setup, provider config, wake-word setup, known platform limits. |

## 5. Risks & unknowns

1. **Wear OS assistant replacement** — out of scope; watch support removed.
2. **Pixel/OEM assistant gesture behavior** — some devices route power-hold or
   hotword through Google system components regardless of default assistant
   role; verify on the actual phone.
3. **Role request/eligibility** — `ROLE_ASSISTANT` is `requestable=false` on
   AOSP/Wear, so the app must deep-link to Settings rather than call
   `createRequestRoleIntent`. Exported `ACTION_ASSIST` activity is sufficient
   for eligibility; `VoiceInteractionService` is optional. Verify chooser UX on
   the actual phone/watch.
4. **JDK 27 vs AGP/Gradle** — may need JDK 17/21 toolchain or wrapper pinning;
   resolve at project setup.
5. **Background/lockscreen restrictions** — wake-word listening uses a
   microphone foreground service started from the app; Android still restricts
   background starts after reboot/force-stop. Lock-screen use remains out of
   scope.
6. **Self-signed TLS / HTTP** — OkHttp needs a custom trust manager for
   self-signed certs; keep behind explicit opt-in and test with a local
   llama.cpp/Ollama instance.
7. **Speech services availability** — AOSP/custom ROMs or watches may lack
   Google's speech recognizer/TTS; need clear fallback (keyboard / no voice).
8. **Streaming edge cases** — partial UTF-8 across SSE chunks, multi-byte
   emoji, `[DONE]` vs connection close, Anthropic event framing; covered by unit
   tests with MockWebServer fixtures.

## 6. Testing plan

- **Unit tests (`:core`):** request serialization per provider; SSE parsing
  (chunk boundaries splitting JSON lines/UTF-8); error mapping; URL
  normalization; encryption round-trip; config validation.
- **UI/manual matrix:** phone API 31/34/35 + Pixel or emulator; watch emulator
  + physical Pixel Watch; OpenAI-compatible server (llama.cpp/Ollama/LiteLLM),
  Anthropic API (or mock), auth failure, timeout, cancel mid-stream.
- **Instrumented checks (later):** Settings deep link resolves, AssistActivity
  handles ACTION_ASSIST, Data Layer sync.
- **Wear spike probe:** `spikes/wear-role-probe/openassist-wear-probe.apk` —
  verify `ROLE_ASSISTANT` availability/held state and hardware button on the
  physical watch.
- **Lint/CI (optional):** `./gradlew build test lint` locally; optional GitHub
  Actions producing debug APKs.

## 7. Build requirements

- JDK 17/21 and the Gradle wrapper (`gradle-8.9`).
- Android SDK with platform 36 and matching build-tools. Point
  `local.properties` (`sdk.dir=...`) at your SDK or set `ANDROID_HOME`.
- `local.properties`, `.gradle/`, `.idea/`, and `.continue/` are local-only and
  ignored by Git.

## 8. Decision log

| # | Question | Decision | Date |
|---|---|---|---|
| 1 | Target devices/OS | Phone Android 8.0+ (minSdk 26, target 36); originally Android 15+ (minSdk 35), lowered to let people reuse older phones as dedicated assistants. Watch: `:wear` minSdk 34 (removed). | 2026-12-19 |
| 2 | Watch fallback acceptable? | Yes — watch app + tile/complication + voice. **Verified on Pixel Watch 5 (Android 17 / API 37):** chooser lists OpenAssist Probe; selecting it grants `ROLE_ASSISTANT`; simulated assistant-button long-press launches it with `ACTION_ASSIST`. Physical button confirmation pending. Hotword/raise-to-talk stays Google. | 2026-12-19 |
| 3 | MVP feature set | Voice in/out + chat (streaming, profiles, history). Hands-free loop, screen context, images, system actions later/out of scope. | 2026-12-19 |
| 4 | Watch direct vs relay | Both, configurable (start direct; add phone relay). | 2026-12-19 |
| 5 | Kotlin + Compose | Yes — Kotlin, Jetpack Compose, single Gradle multi-module (`:core`, `:app`, `:wear`). | 2026-12-19 |
| 6 | Build env / JDK handling | Yes — Gradle wrapper + JDK 17/21 toolchain as needed; dependency downloads allowed. | 2026-12-19 |
| 7 | Git repo / license | Fresh local standalone git repo; Apache-2.0. No commits without explicit approval. | 2026-12-19 |
| 8 | Distribution | Sideload only for now. | 2026-12-19 |
| 9 | Provider API surface | OpenAI-compatible chat/completions + SSE + optional models list; Anthropic messages + SSE; API key + optional custom headers; skip OpenAI Responses API in v1. | 2026-12-19 |
| 10 | HTTP / self-signed policy | HTTPS default; per-profile opt-in for HTTP and untrusted/self-signed TLS with UI warning. | 2026-12-19 |
| 11 | Model parameters | System prompt, temperature, max tokens, advanced `extraBody` JSON. | 2026-12-19 |
| 12 | STT/TTS engine | Android system `SpeechRecognizer` + `TextToSpeech` first; optional OpenAI-compatible audio endpoints later. | 2026-12-19 |
| 13 | Lock screen behavior | Spike if easy; not in MVP. | 2026-12-19 |
| 14 | Wake word | Spike if easy; not in MVP; not promised. | 2026-12-19 |
| 15 | UI language | English only initially; strings externalized. | 2026-12-19 |
| 16 | Assistant presentation | Translucent full-screen Compose activity over current app; normal setup/history in launcher app. | 2026-12-19 |
| 17 | Watch invocation | Tile + complication + app icon (+ hardware button if assignable). | 2026-12-19 |
| 18 | Key storage / export | Keystore-encrypted keys, excluded from Auto Backup; no cloud backup; config export without keys in v2. | 2026-12-19 |
| 19 | History retention | Local Room DB, clear button, no cloud sync; watch↔phone sync via local Data Layer. | 2026-12-19 |

### Open items to confirm

- Exact phone model(s) and Pixel Watch generation / Wear OS version (affects
  on-device verification of the chooser and hardware button).
- Watch compatibility: plan is `:wear` minSdk 34 (Wear OS 5, Pixel Watch 2+)
  while phone is Android 15+ (API 35).

## 9. Immediate next step

1. **On watch:** sideload `spikes/wear-role-probe/openassist-wear-probe.apk`,
   open Settings via its button, select "OpenAssist Probe" as Digital assistant
   app, and long-press the assistant button. Record results in this plan.
2. Initialize a fresh local git repo in this directory (no commit yet) and add
   `LICENSE` (Apache-2.0), `.gitignore`, and a README stub.
3. Finish M0: phone `ACTION_ASSIST`/Settings deep-link check; watch speech
   recognizer check; provider smoke test; Gradle wrapper + JDK toolchain and
   `:core`/`:app`/`:wear` skeleton.

Per the global git policy, I will not create commits, branches, or push
anything without an explicit approval.

## 10. Remaining research / spikes

Priority-ordered backlog beyond the Wear OS role spike. **[device]** = needs the
physical phone or watch; the rest can be desk/emulator/static checks.

### P0 — needed before or during M1

- [x] **[watch] Verify the probe on the real Pixel Watch:** Pixel Watch 5,
      Android 17 / API 37. Chooser lists OpenAssist Probe;
      selecting it grants `ROLE_ASSISTANT`; simulated long-press of
      `KEYCODE_STEM_PRIMARY` launches it with `ACTION_ASSIST`. See §3.2.
- [ ] **[device] Confirm physical side-button long-press** on the Pixel Watch
      launches openassist (simulated key event works; physical button pending).
- [ ] **[phone] Assistant selection UX on Android 15+:** confirm
      `android.settings.VOICE_INPUT_SETTINGS` (and/or Default apps) reaches the
      assistant chooser on the target phone, whether the role change reroutes the
      home gesture and power-hold, and whether any OEM/Google component still
      intercepts (Pixel power-hold/Gemini wiring is the main risk). Record which
      intent extras (`AssistStructure`, `AssistContent`, screenshot) actually
      arrive with `ACTION_ASSIST`.
- [ ] **Build toolchain:** pick compatible AGP / Kotlin / Compose / Wear Compose
      versions for compileSdk 36, phone minSdk 35, wear minSdk 34, with Gradle
      wrapper and JDK 27 (or configure/install a JDK 17/21 toolchain if AGP needs
      it). Confirm the emulator-free `assembleDebug` path works.
- [ ] **Local TLS / HTTP matrix (no device):** confirm OkHttp custom trust
      manager + cleartext opt-in works on targetSdk 36, test against local
      llama.cpp/Ollama with self-signed TLS and plain HTTP on LAN.
- [ ] **Provider compatibility matrix (no device, MockWebServer + live smoke):**
      OpenAI-compatible hosts (llama.cpp, Ollama, LiteLLM, vLLM; reasoning
      deltas, usage chunks, non-`/v1` base paths, `/v1/models` variations) and
      Anthropic `/v1/messages` SSE events/error shapes. Finalize error taxonomy
      and `extraBody` passthrough.

### P1 — needed before/during M2–M3

- [ ] **[device] Watch speech stack:** package check done —
      `com.google.android.tts` exposes `RecognitionService` and `TTS_SERVICE` on
      the Pixel Watch 5. Still verify runtime `SpeechRecognizer`/TTS, speaker vs
      Bluetooth routing, audio focus, screen-off behavior, and the
      `RECORD_AUDIO` permission prompt on Wear.
- [ ] **[device] Watch connectivity:** direct provider calls over Wi-Fi/LTE vs
      phone relay. Confirm Wear Data Layer availability/behavior when the phone
      is connected over Bluetooth, and whether the watch loses direct networking
      in common states. Decide first-build default if one path is flaky.
- [ ] **[device] Phone voice details:** `SpeechRecognizer` availability/timeouts/
      partial results on Android 15+, streaming sentence TTS, cancellation and
      barge-in, audio focus with headphones/Bluetooth.
- [ ] **Wear UI spike (emulator/compile):** Compose for Wear OS setup
      (ScalingLazyColumn, round insets, rotary input), tile + complication
      templates, permission prompt UX, and keyboard fallback. Validate build
      against the selected Wear Compose version.
- [ ] **[device, optional] Lock screen behavior:** whether `ACTION_ASSIST`
      launches over keyguard on phone/watch, what is allowed while locked, and
      whether we need explicit privacy handling. Not in MVP.
- [ ] **Confirm unsupported Google surfaces:** "Raise to talk" (Pixel Watch 4/5),
      hotword, and the LE-audio "Voice assistant" package picker are not usable
      by third-party apps; document so users aren't surprised. Static check of
      Wear images can confirm the package allowlist is empty.

### P2 — later

- [ ] Screen context via `AssistStructure` / `AssistContent` and screenshot
      availability on Android 15+ / Wear OS 6; privacy UX.
- [ ] Config export/import and watch↔phone config sync details (Data Layer
      message sizes, key handling, conflict behavior).
- [ ] Document watch sideload workflow (wireless debugging pairing, `adb
      install`) and phone install/setup in README.
- [ ] Background/Doze behavior for long watch responses and screen-off audio.

### Decisions still needed (not research)

- `applicationId` / namespace (e.g. `dev.openassist` vs `com.openassist`).
- Exact phone model and Pixel Watch generation / Wear OS version.
- Default watch connectivity for the first build (direct calls vs phone relay).

## 11. Offline barge-in decisions (2026-12-20)

- **Offline-only mandatory:** speech recognition runs entirely on-device with
  Moonshine Voice streaming models; network is used only for explicit optional
  model downloads, never for speech recognition.
- **APK/model budget:** under 250 MB total.
- **Behavior:** same turn-taking as Gemini — speaking during streaming/TTS
  interrupts immediately and captures the full new utterance.
- **Backchannels:** ignored (short acknowledgements do not interrupt).
- **Default:** barge-in enabled by default; toggle in Settings.
- **ABIs:** drop riscv64 entirely (removed `app/src/main/jniLibs/riscv64/` and
  `tools/riscv64-stubs/`).
- **Stop commands:** alarm/timer stop detection uses the same offline Moonshine
  transcriber; the system `SpeechRecognizer`/`VoiceRecognizer` path was removed.
- **Wake word:** replaced the enrolled MFCC/DTW template matcher with sherpa-onnx
  Zipformer KWS (English 3.3M int8 model, bundled ~5 MB, Apache-2.0). Wake
  phrases are entered as text and tokenized locally into the keywords file; no
  voice enrollment recording is required.
- **Follow-up filtering:** auto follow-up listening ignores filler-only fragments
  and low-confidence short utterances; a **Hands-free follow-ups** setting
  (default on) can be turned off to require wake word/mic tap per request.
- **Speech model selector:** bundled Moonshine Tiny Streaming (~45 MB);
  optional CRC32C-verified downloads for Small Streaming (~142 MB) and Medium
  Streaming (~269 MB); recognition stays offline. The earlier 250 MB budget was
  arbitrary and no longer a hard cap.
