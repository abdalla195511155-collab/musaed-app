# 04 — Providers and multi-key failover

## Adapters

Two wire formats behind one interface:

```kotlin
interface ChatProvider {
    fun stream(request: ChatRequest, key: ProviderKey, secret: String): Flow<StreamEvent>
}
```

- **OpenAI-compatible** (`/v1/chat/completions`): OpenAI, OpenRouter, Groq, Together, a local llama.cpp or Ollama server on the LAN. Base URL and model are per key, so one adapter covers all of them.
- **Anthropic native** (`/v1/messages`): its own body shape, `system` as a top-level field, `tool_use` / `tool_result` blocks, SSE event names.

`StreamEvent` is the normalised stream: `Text(delta)`, `ToolCallStarted(id, name)`, `ToolCallArgs(delta)`, `Usage(in, out)`, `Done(stopReason)`, `Failed(AppError)`.

A key carries: label, kind, base URL, model, secret alias, priority, enabled. Presets fill base URL and model list; the user can override both.

## Key pool

Keys are ordered by `priority`. Exactly one is **active**. The active key is what the composer's model chip shows.

**Failover happens inside a turn, and only before the first token.**

| Response | Action |
| --- | --- |
| 401 / 403 | Mark `REJECTED`, disable the key, move to the next, notify in the chat with one line. |
| 429 | Read `retry-after`, mark `RATE_LIMITED`, set `cooldownUntil`, move to the next. |
| 402 / quota text | Mark `QUOTA`, move to the next, keep the key enabled (quota resets). |
| 5xx | Retry once on the same key, then move to the next. |
| Network / timeout | Retry once, then move to the next. |
| Mid-stream failure | Do **not** silently switch. Stop the message as `FAILED`, and offer "retry with another key" as one tap. |

Why the asymmetry: a silent switch after tokens have been shown would either duplicate the answer or splice two models into one reply. Failing visibly is honest and one tap from fixed.

When every key fails, the turn fails with the reason of the *last* key, and the chat shows a single line: which keys were tried and why each failed, in Arabic, with the technical code small underneath.

A key that was cooled down becomes eligible again when `cooldownUntil` passes. A rejected key stays disabled until the user edits it.

## Defaults

- New install: no key, no default model. The first key becomes active and its model becomes the default.
- The model chip lists models per active key; switching models does not change the key.
- Token counts are stored per message so cost per conversation is visible later without extra requests.

## What we do not do

- No automatic model downgrade to save money. The user picks; the app reports.
- No key rotation per request. Failover is on failure, not round-robin, so behaviour stays predictable.
- No proxy through our own server. The phone talks to the provider directly.
