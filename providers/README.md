# Provider presets

This directory documents OpenAssist's built-in provider presets. A preset only
fills in sensible connection defaults for a new profile; users can still edit
the URL, model, prompt, headers, and other settings afterwards.

**Just want to connect a provider?** You do not need to change code. In the app,
create a provider profile and choose **OpenAI API (Generic)** or **Anthropic API
(Generic)** if your host is not listed.

## Where presets live

- Preset definitions:
  `core/src/main/java/dev/openassist/core/provider/ProviderPresets.kt`
- Tests:
  `core/src/test/java/dev/openassist/core/provider/ProviderPresetsTest.kt`

## Adding a preset

1. Add a unique, stable, snake_case ID constant to `ProviderPresets`:

   ```kotlin
   const val MY_PROVIDER = "my_provider"
   ```

2. Add a `ProviderPreset` entry to `ProviderPresets.all`:

   ```kotlin
   ProviderPreset(
       id = MY_PROVIDER,
       label = "My Provider",
       description = "One-line summary of the service.",
       providerType = ProviderType.OPENAI,
       baseUrl = "https://api.example.com/v1",
       defaultModel = "",
       defaultHeaders = emptyMap(),
       defaultExtraBody = "{}",
       defaultStream = true,
       defaultAllowInsecureTls = false,
       notes = "Short setup hint shown in the profile editor."
   )
   ```

3. Choose the API dialect:
   - `ProviderType.OPENAI`: hosts compatible with Chat Completions. The client
     appends `/v1` when it is missing and uses `/models` and
     `/chat/completions`; API keys are sent as `Authorization: Bearer ...`.
   - `ProviderType.ANTHROPIC`: Anthropic Messages-compatible hosts. The client
     uses `/v1/messages` and `x-api-key`; include
     `defaultHeaders = mapOf("anthropic-version" to "2023-06-01")` unless the
     host expects a different version.

4. Follow these conventions:
   - Use a real, reachable HTTPS base URL. Set `defaultAllowInsecureTls = true`
     only for local/plain-HTTP presets, and explain the opt-in in `notes`.
   - Use `defaultHeaders` only for required protocol headers, never for API keys
     or secrets.
   - Use `defaultExtraBody` for required JSON body fields; it must be a JSON
     object.
   - Leave `defaultModel` empty and tell users to tap **Fetch models** unless
     there is a clear, stable default model.
   - Keep `description` short; use `notes` for endpoint, auth, and local-server
     hints. Perplexity-style hosts without a `/v1` prefix should be documented
     in `notes`.
   - If the host needs protocol behaviour beyond these options, update
     `ProviderClient` and add tests instead of adding UI/client special cases.

5. Update `ProviderPresetsTest`:
   - Add the ID and label to the expected lists in presentation order.
   - Add or extend defaults assertions (type, URL, model, headers, insecure flag).
   - Keep IDs unique and ensure `infer` still recognizes saved profiles.

6. Run the tests:

   ```bash
   ./gradlew :core:testDebugUnitTest \
     --tests dev.openassist.core.provider.ProviderPresetsTest
   ```

Before opening a change, verify the endpoint against a real account if
possible and include the model-listing/chat request paths you exercised. Never
commit API keys or account-specific credentials.
