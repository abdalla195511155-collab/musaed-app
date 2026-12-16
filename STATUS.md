# Status

The board, as it actually is. Updated in the same pull request as every merge. If something is red,
it says so here.

Last updated: 2026-12-12 00:00 UTC+3.

## Merged, with the run that proves it

| Change | Merge commit | Evidence |
| --- | --- | --- |
| An attachment is a file record, so a tool can find what the chat brought in | `d6c3175` | fast gate green; `AttachmentIntakeTest` |
| A file the chat cannot use is not copied first (review of the above) | `d6c3175` | fast gate green; `AttachmentIntakeTest`, fourth case |
| A damaged index says so, and keeps a copy, instead of looking like a fresh install | `6e11048` | fast gate green on `65dd7d8`; `DamagedDataTest`, 8 cases |
| A connector that does not answer is said out loud, not turned into no tools | `e87351e` | fast gate green on `de0f2f0`; `ToolLookupTimeoutTest`, 2 cases |
| The gate, written down: `GOVERNANCE.md` and this file | `ecf956f` | fast gate green, run `48870781580`; docs only |
| The user's files and the assistant's outputs in one list, and a workbook opens as its sheets | `069c343` | fast gate green, run `48872441740`; `ArtifactPreviewTest`, `FilesViewModelTest`, new `FilesOpenTest` |
| A reply the provider cut at its output limit is reported, and the half-written call does not run | `ffb6272` | fast gate green, run `48873620150`; `StreamParseTest`, new `TruncatedReplyTest` |
| `read_skill_file` reads a file that ships inside an imported component | `2e0b8ee` | fast gate green, run `48873615744`; new `PluginSkillFileTest` |

## Open, in order

1. **The emulator gate is not yet a gate.** Root cause found on 2026-12-12: the retry script
   matched its infrastructure patterns case-sensitively, and Gradle writes the plugin form in
   lower case (`could not resolve plugin artifact`), so a plugin that did not download was
   reported as a red gate with no test having run (job `150284850366`, step "Warm the Gradle
   cache"). The retry rule is now case-insensitive, covers plugin resolution, says plainly that no
   test result was produced, and carries a selftest that the fast gate runs. Still open: a run that
   shows `Starting N tests` with N greater than zero, which is the only thing that makes this item
   done.
2. **The per-token cost in the chat.** `updateMessage` maps the whole message list and recomputes
   the title on every streamed delta, and the whole conversation list is JSON-encoded on the caller
   thread when a message settles. Needs a before and after number from the gate log. Not started.
3. **Fix 5, second half**: the audit row's `decision` is guessed from the result text instead of the
   decision taken, so a blocked tool and a timed-out approval are recorded as `allow`. Not started.
4. **Banner not yet on two screens**: installed components and connectors expose the damaged-data
   flow but do not draw the banner yet. One line each. Not started.
5. **The sweep list** (dead code, duplicate helpers, stale text, launch-time store construction,
   release shrinking). Nothing cut yet, by instruction: the owner decides what gets cut.
6. **The path map**: every feature from its entry point to its result, marked working or removed,
   with the test that proves it. Not started.
7. **The leak and drain map**: retained contexts, unclosed streams, unbounded stores, retries
   without a ceiling, and what breaks first as data grows. Not started.

## In flight, not merged

- `file-workspace-search`: the File Workspace's index and search, off `66ed163`. A file's text is
  read once when it arrives, in the background, from a queue on disk, and kept; a search over the
  user's files and the assistant's outputs answers from it, folding the Arabic spellings of a word
  before comparing anything. The viewer draws the kept text instead of reading the file again.
  Tests: `ArabicSearchTextTest`, `StoredContentTest`, `ExtractionQueueTest`, `FileIndexTest`,
  `FileWorkspaceTest` (JVM), `FileSearchTest` (emulator). Known limit, written here rather than
  left unsaid: the reading runs while the app is alive and resumes on the next launch; it does not
  run while the app is closed, which needs Android's own job scheduler and has not been added.

- `fix-freeze-row`: a sheet with no title block froze its header plus the first data row, and its
  used range was one row too tall. Test added.
- `fix-connector-silence`: a lookup that came back empty because every connector refused was read
  as "no connectors", so the turn answered as if the user had none. New `ConnectorSilenceTest`.
- `fix-retry-infra`: the retry rule above, with its selftest wired into the fast gate.
- This file and the corrected test paragraph in `ARCHITECTURE.md`.

## The gate trade, on the record

The emulator suite runs on `main` and on dispatch, not on every pull request, because its queue was
delaying the fast gate that guards every merge. The trade is written into `GOVERNANCE.md` as a
release condition: nothing is built, released or handed over unless the emulator suite is green on
that exact `main` commit. A UI break can land on `main`; it then blocks the release instead of the
merge.

## Red right now

- Nothing is red in `main`: the fast gate is green on `2e0b8ee`.
- The emulator suite has not produced a green run this session. Its last failure was infrastructure
  (a plugin that did not download), which is item 1.

## Known risks

- The emulator suite has not been seen green since before the attachment change, so the UI paths it
  covers are unproven for the last seven merges. Named here rather than assumed.
- Until the emulator suite is green on a given `main` commit, that commit is not releasable. The
  suite has not been seen green this session, so nothing on `main` is releasable right now.
- The reconciliation tool's answer (up to 200,000 characters) is appended to the transcript as a
  tool message and re-sent on every later request in that conversation.
