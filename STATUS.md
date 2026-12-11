# Status

The board, as it actually is. Updated in the same pull request as every merge. If something is red,
it says so here.

Last updated: 2026-12-11 23:37 UTC+3.

## Merged, with the run that proves it

| Change | Merge commit | Evidence |
| --- | --- | --- |
| An attachment is a file record, so a tool can find what the chat brought in | `d6c3175` | fast gate green; `AttachmentIntakeTest` |
| A file the chat cannot use is not copied first (review of the above) | `d6c3175` | fast gate green; `AttachmentIntakeTest`, fourth case |
| A damaged index says so, and keeps a copy, instead of looking like a fresh install | `6e11048` | fast gate green on `65dd7d8`; `DamagedDataTest`, 8 cases |
| A connector that does not answer is said out loud, not turned into no tools | `e87351e` | fast gate green on `de0f2f0`; `ToolLookupTimeoutTest`, 2 cases |

## Open, in order

1. **The emulator gate is not yet a gate.** It failed four runs in a row resolving its own test
   dependencies from a cold Gradle cache (`No cached version available for offline mode` for the
   UTP jars), so a red run has meant nothing. Fix: remove the offline/cold-cache dependency from
   the emulator job, then prove it with a run that shows `Starting N tests` with N greater than
   zero. Blocking: nothing. Not started.
2. **The per-token cost in the chat.** `updateMessage` maps the whole message list and recomputes
   the title on every streamed delta, and the whole conversation list is JSON-encoded on the caller
   thread when a message settles. Needs a before and after number from the gate log. Not started.
3. **Fix 2 from the wiring audit**: outputs in one place and a workbook that opens. A start is
   parked in a local branch `wip-fix2` (`d5034fa`), never pushed. Not started.
4. **Fix 3**: the Anthropic 4096 output ceiling truncates `write_file` before it carries the rows.
   Not started.
5. **Fix 4**: `read_skill_file` cannot read a file that ships inside an imported plugin. Not started.
6. **Fix 5**: the workbook writer freezes the header plus the first data row on a sheet with no
   title block, and the audit row's decision is guessed from result text instead of the decision
   taken. Not started.
7. **Banner not yet on two screens**: installed components and connectors expose the damaged-data
   flow but do not draw the banner yet. One line each.
8. **The sweep list** (dead code, duplicate helpers, stale text, launch-time store construction,
   release shrinking). Nothing cut yet, by instruction: the owner decides what gets cut.

## Red right now

- Nothing is red in `main`. The fast gate is green on `e87351e`.
- The emulator suite has not produced a green run for any commit this session: it either failed
  resolving its own dependencies or was still running when the change merged. That is item 1 above,
  and it is why item 1 is first.

## Known risks

- The emulator suite has not been seen green since before the attachment change, so the UI paths it
  covers are unproven for the last four merges. Named here rather than assumed.
- `ChatRepository` still carries a tool-call audit `decision` derived from the result text; a
  blocked tool and a timed-out approval are recorded as `allow` (item 6).
- The reconciliation tool's answer (up to 200,000 characters) is appended to the transcript as a
  tool message and re-sent on every later request in that conversation.
