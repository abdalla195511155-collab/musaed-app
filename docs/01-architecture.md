# 01 — Architecture

## Shape

One Android application module, Kotlin, Jetpack Compose, three layers inside it. No multi-module Gradle split: a solo build stays fast and readable, and package boundaries do the job that modules would.

```
app/
  src/main/java/dev/musaed/app/
    ui/          Compose screens, view models, UI state
    domain/      use cases and the agent loop
    data/        repositories, Room, DataStore, network adapters
    core/        secrets, files, text extraction, clock, ids
```

Dependency direction is one way: `ui → domain → data → core`. Nothing in `data` imports `ui`.

## Stack

| Concern | Choice | Why |
| --- | --- | --- |
| Language | Kotlin 2.0, coroutines + Flow | One concurrency model everywhere |
| UI | Jetpack Compose, Material 3, custom theme | RTL is native, no XML layouts |
| DI | Manual `AppGraph` (no Hilt) | No kapt/ksp, faster builds, fewer moving parts |
| Persistence | Room (conversations, messages, add-ons, connectors, tool calls) | Queries and migrations we control |
| Settings | DataStore Preferences | Async, no SharedPreferences plaintext habit |
| Secrets | Android Keystore AES-256-GCM | Key is non-exportable |
| HTTP | OkHttp + kotlinx.serialization | SSE support, small surface |
| Streaming | `okhttp-sse` on `text/event-stream` | Both providers stream the same way |
| Images/text extraction | PdfRenderer + PdfBox-Android, platform decoders | On-device, no upload |

`minSdk 26`, `compileSdk 35`, `targetSdk 35`. JDK 17 in CI.

## Layers

**ui** — one screen per route, each with a `ViewModel` exposing a single immutable `UiState` and a `Channel<Event>` for one-off effects (snackbars, approvals, navigation). Composables take state and callbacks; no business logic in a composable.

**domain** — use cases with no Android imports where possible:
`SendMessage`, `RunAgentTurn`, `InstallAddOn`, `ToggleAddOn`, `CallTool`, `ApproveToolCall`, `ExtractAttachment`, `FailoverKeys`. Unit-testable on the JVM.

**data** — repositories own the source of truth: `ChatRepository`, `SettingsRepository`, `AddOnRepository`, `ConnectorRepository`, `AttachmentRepository`, `KeyRepository`. Network adapters sit behind interfaces (`ChatProvider`, `GitHubSource`, `McpClient`) so tests use fakes.

**core** — `SecretBox` (Keystore), `FileStore` (app-private files), `TextExtractor`, `Mime`, `Ids`, `Clock`.

## The agent loop

`RunAgentTurn` is the only place that talks to a model. One turn:

1. Build the prompt: system text, skill metadata (names and one-line descriptions only), project instructions, the conversation, attachments as parts.
2. Pick the active key (see `04-providers.md`) and stream the completion.
3. If the model returns tool calls, for each one:
   - resolve the connector and tool,
   - decide `read` or `write` from the tool's annotations **and** the app's own stored policy,
   - if write: emit an approval request and suspend the turn until the user answers,
   - call `tools/call`, store the result, append it as a tool message.
4. Loop back to step 2 with the tool results, up to **8 iterations** or a **60-second** wall clock per turn, whichever comes first.
5. Persist the assistant message, token counts and the tool calls.

Cancelling the turn cancels the OkHttp call and the loop, and marks the message `STOPPED` rather than deleting it.

## Threading

- One `SupervisorJob` per view model; the agent loop runs in `viewModelScope` and survives rotation because the turn is owned by the repository, not the composable.
- Room writes happen off the main thread; UI reads are `Flow` collected with `collectAsStateWithLifecycle`.
- Streaming tokens are batched to ~30 ms before touching state, so recomposition does not fight the network.

## Error model

Every failure is a typed `AppError` with a user-facing Arabic message and a technical detail kept for the log screen:

`NoKey`, `KeyRejected`, `RateLimited(retryAfter)`, `QuotaExceeded`, `Network`, `ProviderFormat`, `ToolFailed`, `ToolDenied`, `ConnectorUnreachable`, `AttachmentTooLarge`, `AttachmentUnsupported`.

A turn never dies silently: it ends as `DONE`, `STOPPED` or `FAILED(error)`, and the message carries the reason.

## What is deliberately absent

No background services, no WorkManager jobs in v1, no push, no sync, no analytics SDK, no crash reporting to a third party. A crash stays on the phone; the log screen is the report.
