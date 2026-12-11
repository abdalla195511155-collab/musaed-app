# Architecture

One application module, three layers, manual dependency injection. No multi-module split and no
Hilt: the app is small enough that a service locator (`Graph.kt`) plus view-model factories does
the job without kapt.

```
app/src/main/java/dev/musaed/app/
  MainActivity.kt      navigation host, drawer, account sheet, theme + onboarding gate
  Graph.kt             service locator: stores, clients, repositories
  MusaedApp.kt         application + crash handler
  CrashActivity.kt     readable crash screen
  data/                storage, providers, MCP, add-ons, artifacts, diagnostics
  ui/                  Compose screens and view models
    chat/ addons/ connectors/ projects/ artifacts/ settings/ skills/ github/ explore/ onboarding/
```

Dependency direction is one way: `ui → data`. Nothing in `data` imports `ui`.

## Data

Everything is local, in the app's private storage.

| What | Where | Notes |
| --- | --- | --- |
| Settings, keys, policies | SharedPreferences, AES-256-GCM via Keystore | `SecretBox`; plaintext blob migrated on first run, never lost on failure |
| Conversations | `files/conversations.json` | whole transcript, including tool calls and results |
| Projects | `files/projects.json` | name + standing instructions |
| Add-ons | `files/addons.json` | skill bodies copied at install time, plus the pinned commit |
| Artifacts | `files/artifacts.json` + `files/artifacts/` | metadata index, one real file per artifact |
| Tool audit | `files/tool-audit.json` | newest 500 calls |
| Crash report | `files/last-crash.txt` | written before the process dies |

Room and DataStore are the documented direction, deliberately not done yet: a storage migration
is the one change that could make a working build fail at handover.

## The turn

`ChatRepository.send` owns one turn:

1. Build the system prompt: base prompt, project instructions when the chat belongs to a project,
   the skill catalogue, and full bodies for matched skills.
2. Pick the key order (active key first, then the configured order) and stream the answer.
3. If the model asks for tools, resolve each call to a connector tool, decide read or write from
   the server's `readOnlyHint` **and** an app-side write-word list, ask when needed, run it, and
   append the result as a tool turn.
4. Loop back with the results, up to 6 rounds.
5. Record tokens (estimated), cost (only when a price is set), key health, and an audit row per
   call.

A failed key that has produced no text hands the turn to the next key; a key that fails mid-answer
keeps the partial answer and shows the error.

## Providers

`OpenAiClient` speaks both protocols over plain OkHttp and SSE, with no SDK:

- OpenAI: `choices[0].delta.content`, `delta.tool_calls` fragments stitched by index.
- Anthropic: `content_block_delta` text, `tool_use` blocks whose JSON arrives as
  `input_json_delta` pieces.

`WireBody` builds each request body and is pure, so the tool-call and tool-result shapes are unit
tested without a network — including Anthropic's rule that tool results belong in a user turn.

## Connectors

`McpClient` implements initialize → notifications/initialized → tools/list → tools/call, over
Streamable HTTP, handling both JSON and SSE responses and the `Mcp-Session-Id` header.
`McpRuntime` owns the configured servers, caches tool lists for five minutes, and resolves a
namespaced call `connector__tool` back to its server.

`ToolBridge` maps tools to each provider's declaration, decides approval, and normalises names so
two connectors can both expose `search`.

## Tests

The JVM suite needs no Android framework for the ones that matter: MCP payload parsing, tool
policy, wire bodies for both providers, markdown parsing, attachment parsing, add-on manifests,
settings serialisation, error text, diagnostics, cross-provider number comparison.

The count is not written here on purpose. It said 70 for a long time while the suite grew past
four hundred, which made this the one paragraph in the repository that was simply wrong. The fast
gate prints the number it executed on every run, and the emulator verdict compares executed tests
against the tests the sources declare, so the number lives where it is measured.

## Deliberately absent

Background services, WorkManager, push, sync, analytics, third-party crash reporting, and any
network call that the user did not cause by sending a message or opening a screen.
