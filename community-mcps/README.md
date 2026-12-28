# Community MCP templates

This directory documents the community templates shown in the app under
**MCP & Skills → Community templates**. A template is only a starting point: it
pre-fills a regular server entry with a URL and setup instructions. Users then
edit the endpoint, add headers, and authorize it like any other MCP server.

**Just want to connect an MCP server?** You do not need to change code. Open
**MCP & Skills**, add the server URL, optionally add headers or OAuth settings,
then tap **Test**, **Inspect**, or **Authorize**.

## Where templates live

- Template definitions:
  `core/src/main/java/dev/openassist/core/mcp/McpTemplates.kt`
- Tests:
  `core/src/test/java/dev/openassist/core/mcp/McpTemplatesTest.kt`
- UI rendering:
  `app/src/main/java/dev/openassist/McpActivity.kt`

Built-in on-device tools (Alarms & Timers, Math, Context, Device Controls, App
Intents, Web Search, Location) are not community MCP templates; they live under
`core/src/main/java/dev/openassist/core/device/` and `core/.../math/`.

## Adding a template

Add an `McpCommunityTemplate` entry to `communityMcpTemplates`:

```kotlin
McpCommunityTemplate(
    id = "my-mcp-server",
    name = "My MCP Server",
    description = "What the server exposes and what actions it can perform.",
    setupInstructions = "How to enable the MCP server, where to find its URL, " +
        "which authentication it uses, and any local-network or HTTP caveats.",
    url = "https://mcp.example.com/mcp",
    allowInsecureTls = false
)
```

Use these guidelines:

- `id`: unique, stable, kebab-case. It is used as the UI key and in tests.
- `name`: the product/server name users will recognize.
- `description`: keep it factual and scoped. Mention important tool limits
  (for example, whether it only exposes device-control tools).
- `setupInstructions`: walk the user through enabling the server and finding
  its MCP endpoint. State whether OAuth 2.1/PKCE is supported or whether the
  user should add an `Authorization` header after adding the server.
- `url`: use a real `https://` endpoint. Prefer an MCP-specific endpoint over a
  generic web URL, and use a clearly replaceable hostname (such as
  `homeassistant.local`) when the server is typically self-hosted.
- `allowInsecureTls`: leave `false` by default. If the template targets a
  local plain-HTTP endpoint, explain in `setupInstructions` that the user must
  enable **Allow insecure connections** and replace the host/port.
- Never put API keys, tokens, or personal hostnames in a template. Credentials
  belong in the server's headers or OAuth authorization flow after the user
  clicks **Add to Your servers**.
- The current template model pre-fills only the URL, name, and insecure-TLS
  flag. It does not pre-fill headers, OAuth scopes, a client ID, or disabled
  tools; if a server needs those, document them in `setupInstructions` instead
  of extending the template format for one server.
- Templates are not connection types. They create an ordinary
  `McpServerConfig` via `newServer()`, supporting Streamable HTTP with legacy
  HTTP+SSE fallback and OAuth redirect URI
  `http://127.0.0.1:53682/callback`.

## Testing and verification

1. Update `McpTemplatesTest`:
   - Keep IDs unique and all fields non-blank.
   - Ensure the URL starts with `https://` or `http://`.
   - Add a focused assertion for a new template if it has important defaults
     (for example, fixed endpoint, name, or insecure-TLS setting).
2. Run the tests:

   ```bash
   ./gradlew :core:testDebugUnitTest \
     --tests dev.openassist.core.mcp.McpTemplatesTest
   ```

3. Manually verify the endpoint from the app or an MCP client: tap **Add to
   Your servers**, update any placeholder host, then use **Test** and
   **Inspect**. Mention the server's auth requirements and any tested tools in
   the change description.
