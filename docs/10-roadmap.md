# 10 — Roadmap

Five phases. Each one ends with an APK that installs and works on its own, so nothing is half-shipped.

## Phase 1 — Chat (week 1) — the first APK he gets

- Project skeleton, theme, RTL, navigation.
- Provider adapters: OpenAI-compatible and Anthropic.
- Keys: add, edit, reorder, health, automatic failover, model chip.
- Conversations: list, create, rename, delete, streaming with stop.
- Markdown and code blocks with copy.
- First-run no-key state.
- Unit tests: SSE parsing, failover decision table, message store.

**Done when**: he installs the APK, adds two keys, gets a streamed Arabic answer, kills the first key and sees the app switch and say so.

## Phase 2 — Skills and add-ons (week 2)

- Skill store, three-level loading, `/` picker, local router.
- Add-on install from a GitHub URL, pinned commit, detail screen, enable/disable/remove.
- Built-in skills as assets.
- Tests: router, manifest parsing, install failure paths.

**Done when**: he installs an add-on from a repo and its skill changes an answer.

## Phase 3 — Connectors (week 3)

- MCP client: initialize, tools/list with pagination, tools/call, timeouts.
- Connector setup screen with test connection.
- Tool mapping into both provider formats, the agent loop with 8 iterations.
- Approval card, `ToolPolicy`, audit log.
- Tests: JSON-RPC framing, read/write decision table, approval state machine.

**Done when**: a real MCP server's read tool runs and a write tool waits for his tap.

## Phase 4 — Attachments (week 4)

- Picker, copy, sniff, extract for the formats in `08-attachments.md`.
- Chips in the composer, extraction notes in the prompt, token budget guard.
- Tests: type sniffing, PDF and docx extraction on fixtures.

**Done when**: he attaches a PDF, a docx and a photo in one message and all three are understood.

## Phase 5 — Hardening and release (week 5)

- Keystore migration from any earlier build, backup rules, network config.
- Log screen, error messages in Arabic for every `AppError`.
- Accessibility pass: content descriptions, 44dp targets, TalkBack walkthrough.
- Release signing, versionCode scheme, a signed APK he keeps.
- Crash-free run through every screen on a real device.

**Done when**: a signed APK passes a scripted walkthrough of all 14 screens with no crash and no plaintext secret on disk.

## Ordering rule

If a phase slips, the next one does not start. A chat that fails over cleanly is worth more than a connector that half-works.

## After v1 (not scheduled)

Dark theme, local transcription, private-repo add-ons with a fine-grained token, MCP resources and prompts, widget, share-target intake, cost dashboard, encrypted chat bodies.
