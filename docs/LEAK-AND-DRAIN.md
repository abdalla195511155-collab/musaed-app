# Leak and drain map

What degrades, where, and what holds it. Written 2026-12-12, after the merges up to `ec37451`.

The rule for this file: a ceiling without a test is a wish. Where a ceiling exists with no test, it
says so. Where nothing holds it yet, it says that too, and the fix is on the list.

## Memory

| Where | What is held | Ceiling today | Held by | Verdict |
| --- | --- | --- | --- | --- |
| `ChatRepository._messages` | every message of the open conversation, including tool results | none | nothing | **open** - see drain below |
| `ChatRepository` tool loop | tool results appended as messages | 40 rounds, plus a turn deadline | `AgentLoopTest` | held |
| `ArtifactStore` | an entry per written file, forever | none | nothing | **open** - files are only removed when the user deletes one |
| `FileRecordStore` | an entry per file the user brought in | none | nothing | **open**, same shape |
| `AuditStore` | tool audit entries | newest 500 | code only, no test | **wish** - the cap exists, nothing asserts it |
| `ProjectStore` | an entry per project | none | nothing | low risk: a user makes few |
| `Graph` | one instance per store | built on first use | `GraphLaunchTest` | held |
| Compose screens | state collected with `collectAsState` in 13 files | scoped to the composition | Compose | fine for memory; not lifecycle-aware for work |

Nothing in the app holds an `Activity` or `Context` beyond `applicationContext`: `Graph.appContext`
is the application context, and every store takes the application context. No `GlobalScope`, no
static listener registries, no wake locks, no `WorkManager`, no polling loop. That is checked by
reading the tree, not by a test.

## Files, streams, connections

| Where | What is opened | Closed on the failure path | Held by |
| --- | --- | --- | --- |
| `ContentStore.put` | the input stream and the temp file | `use` on both | code; `AttachmentIntakeTest` covers the failure of a bad file |
| `FileIngestor.ingest` | the resolver cursor | `use` | code |
| `OpenAiClient.stream` | the HTTP response and its source | `response.use`, `activeCall` cleared after the loop | `StreamParseTest` |
| `McpClient` | a JSON-RPC POST per call | OkHttp response closed per call | `ConnectorScreenTest` |
| `PdfExtractor` / `XlsxExtractor` | `Inflater`, byte arrays | `inflater.end()` in `finally` | `TextExtractionTest` |
| `OpenAiClient` | a socket held open | 120 second read timeout, 30 second connect and write | code |

## Token and cost drain

| Where | What happens | Ceiling today | Held by |
| --- | --- | --- | --- |
| Any turn | the whole history is re-sent on every request | none | nothing - **open** |
| Tool results | a reconciliation answer of up to 200,000 characters is appended as a tool message and re-sent on every later request in that conversation | the tool's own cap | nothing - **open** |
| Tool loop | the same prompt cannot be re-sent in a loop: the loop only continues when the model asked for a tool | 40 rounds + deadline | `AgentLoopTest` |
| Key failover | a failing key is tried once per turn, then skipped until its cooldown | cooldown in `SettingsStore` | `KeyFailoverTest` |
| Output | a reply cut at the model's limit is reported and the half call does not run | `max_tokens` 8192 | `TruncatedReplyTest` |
| Spend | estimated per turn and accumulated per day | none | nothing |

## Battery and network

| Where | What happens | Ceiling today | Held by |
| --- | --- | --- | --- |
| Whole app | no background work: no service, no worker, no alarm, no polling loop, nothing runs with the screen off | by construction | code; `ARCHITECTURE.md` records it as a design rule |
| Connector tools | listed at most once per cache window, not per turn | `McpRuntime.CACHE_MS` | code |
| Streaming | one HTTP call per turn, streamed | 120 second read timeout | code |

## Unbounded growth

| Store | Grows with | Cleanup today | Verdict |
| --- | --- | --- | --- |
| Artifacts (assistant outputs) | every file the model writes | manual delete only | **open** - no cap, no eviction, and the bytes live until the user deletes them |
| File records (user files) | every file brought in | manual delete only | **open**, same shape |
| Conversations | every message of every conversation, in one JSON file | manual delete | **open** - and the whole file is re-encoded when a message settles (the per-token cost item in `STATUS.md`) |
| Audit | every tool call | newest 500 | capped, untested |
| Damaged-data copies | one per damaged store | none | bounded in practice: one per store |

## Expected failures: what breaks first

1. **Data growth.** The conversation file is rewritten whole on every settle, so the first thing to
   hurt as history grows is the pause after each answer. It is the known per-token cost item, and it
   is the top of the queue for a measured fix.
2. **A long conversation.** History is re-sent in full each turn, so the provider's context limit is
   reached before anything in the app complains. Today the provider's error is what the user sees.
3. **Disk.** Artifacts and file records have no cap, so a heavy user runs the phone out of space
   before the app has any opinion about it. Nothing currently says "you are out of room" in that
   case; a failed write surfaces as the store's own error, not as a cleanup offer.
4. **A bad network mid-answer.** The stream drops, the key is marked unhealthy, the turn moves on or
   fails with a named error. Covered by `StreamParseTest` and `KeyFailoverTest`.

## What this map does not claim

- The audit cap has no test. It is a ceiling and therefore a wish until one exists.
- Nothing measures memory in the app; the statements above are about what is held and for how long,
  read from the code, not from a profiler.
- The emulator suite, which is where a real device would show a leak, has not run green on `main`
  this session.
