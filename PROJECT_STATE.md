# Project state

Musaed: a phone-first AI agent for Android. This file is the single picture of where the project
actually is, written from the tree, the run logs and the frames themselves. Every claim carries the
run, commit or file that proves it.

Branch: `palette-run`. Written 2026-12-13 17:00 +03.

`STATUS.md` remains the merge board for `main`. Where the two disagree, `STATUS.md` is right about
`main` and this file is right about `palette-run`.

## Status, in one place

| Item | Status |
| --- | --- |
| Screens 1-5 of the map (empty chat, plus menu, add-on list, add-on page, skill chosen) | **VERIFIED** |
| Screens 6, 7 and 8 (steps while working, answer with table and file card, open-with sheet) | **NOT STARTED** |
| The flow video | **IN PROGRESS** |
| Unit tests | **FAILING** |
| The capture path (the skill invoked by its new Arabic name) | **needs verification** |

Nothing moves to VERIFIED on the strength of code written, a successful build, a success message
from an agent, or an assumption that a fix works. VERIFIED means evidence someone else can open.

---

## 1. Vision

Musaed is an AI agent that runs on the owner's phone: bring your own model key, install skills and
add-ons from a repo, connect MCP servers, keep every conversation, key and file on the device.
Arabic is the first language of the interface, not a translation layer. No backend, no account, no
analytics.

The one-line version from `docs/00-product.md`: *Claude's app structure, but yours — your keys,
your skills, your connectors, your data, on Android.*

The gap that matters most: a tool loop on the phone. The model chooses a tool, the app shows the
call, waits for approval when it writes, runs it, and feeds the result back.

## 2. Architecture

Source of truth: `ARCHITECTURE.md` and `docs/01-architecture.md`. As it stands in the tree:

- One application module. Three layers: `ui`, `data`, and the service locator `Graph.kt`. No
  multi-module split, no Hilt, no kapt.
- Dependency direction is one way: `ui → data`. Nothing in `data` imports `ui`.
- 148 Kotlin files under `app/src/main/java/dev/musaed/app`.
- Data is local, in the app's private storage: `conversations.json`, `projects.json`,
  `addons.json`, `artifacts.json` + `files/artifacts/`, `tool-audit.json` (newest 500 calls),
  `last-crash.txt`. Settings and keys in SharedPreferences sealed with AES-256-GCM through the
  Android Keystore (`SecretBox`).
- Room and DataStore are the documented direction and deliberately not done: a storage migration
  is the one change that could turn a working build into a broken handover.
- One turn is owned by `ChatRepository.send`: build the system prompt (base + project instructions
  + skill catalogue + matched skill bodies), pick the key order, stream, resolve tool calls against
  connectors, decide read vs write from the server's `readOnlyHint` and an app-side write-word
  list, ask when needed, run, append the result, loop up to 6 rounds, then record tokens, cost,
  key health and one audit row per call.
- A key that fails before producing text hands the turn to the next key. A key that fails mid
  answer keeps the partial answer and shows the error.
- Providers: `OpenAiClient` over plain OkHttp and SSE, no SDK. OpenAI `choices[0].delta.*` and
  Anthropic `content_block_delta` / `input_json_delta` both parsed in the same client.

## 3. Stack

- Kotlin, Jetpack Compose, single Gradle application module.
- `compileSdk 35`, `minSdk 26`, `targetSdk 35`, `applicationId dev.musaed.app`, `jvmTarget 17`.
- Version name `1.49.<CI build number>` in CI, `1.49.0` locally.
- Chaquopy CPython 3.12 in the APK for `run_python`, with the document packages installed at build
  time (`python-dateutil`, `libffi`, `libcxx`, `libjpeg`, `freetype`, `openblas`, `libgfortran`).
- Tests: JVM unit suite (`:app:testDebugUnitTest`), Compose instrumentation suite under
  `app/src/androidTest`. 134 unit test files, 32 instrumentation files.

## 4. Completed units

On `main`, from the merge board in `STATUS.md` (each row is that file's evidence, not mine):

| Unit | Merge | Test that proves it |
| --- | --- | --- |
| An attachment is a file record a tool can find | `d6c3175` | `AttachmentIntakeTest` |
| A file the chat cannot use is not copied first | `d6c3175` | `AttachmentIntakeTest`, fourth case |
| A damaged index says so and keeps a copy | `6e11048` | `DamagedDataTest`, 8 cases |
| A connector that does not answer is said out loud | `e87351e` | `ToolLookupTimeoutTest`, 2 cases |
| The gate written down | `ecf956f` | docs only, fast gate green |
| Files and artifacts in one list; a workbook opens as its sheets | `069c343` | `ArtifactPreviewTest`, `FilesViewModelTest`, `FilesOpenTest` |
| A reply cut at the output limit is reported and the half-written call does not run | `ffb6272` | `StreamParseTest`, `TruncatedReplyTest` |
| `read_skill_file` reads a file inside an imported component | `2e0b8ee` | `PluginSkillFileTest` |

## 5. The design capture, screen by screen

The map is eight screens: chat home → plus menu → add-on list → add-on page → skill chosen →
step panel → answer with table and file card → open-with sheet.

**Screens 1-5: VERIFIED.** The five-panel image delivered at 15:49 was reviewed, and it was built
from the captures of those five screens: the empty chat, the plus menu, the add-on list, the add-on
page, and the skill chosen in the composer.

**Screens 6, 7 and 8: NOT STARTED.** No reviewed capture exists for the step panel, the answer with
its table and file card, or the open-with sheet.

**The flow video: IN PROGRESS.** It stays IN PROGRESS until a video file exists that can be
reviewed.

**The capture path: needs verification.** The add-on page now shows the skill under its Arabic
name «مطابقة كشف البنك» instead of the wire name `reconciliation`, and the walk waits for and taps
that Arabic name. Whether the skill is actually invoked under it end to end is not verified.

### What the last capture run actually produced

Run `49116912320` (commit `cb1669b6c2`, finished 16:52) was green on all three jobs, and each copy
published a release with a clip, the report and eight stills. The instrument line was `OK (1 test)`.
That green badge did not mean the pictures were right. Every still was opened at 1:1 against its
name, from release `-1` (md5 in the run log of this file's author's session), and:

| Still | What it actually shows | Verdict |
| --- | --- | --- |
| screen-1-empty-chat | the empty chat, «مساء الخير» and the composer | right |
| screen-2-add-menu | the plus sheet with «إضافة», «إرفاق ملف أو صورة», «المهارات والإضافات», «الذاكرة» | right |
| screen-3-addons-list | the empty chat again | **wrong screen** |
| screen-4-skill-list | the add-ons list, «الإضافات» and the finance row | **wrong screen** |
| screen-5-skill-and-file | the skill chip armed, the gl.xlsx row, the typed prompt, the counter «مهارة واحدة وملف واحد» | right |
| screen-6-steps-while-working | one running step row with a spinner, and «مفتاح تجريبي» under the bubble | subject too early, badge present |
| screen-7-answer-table-and-file | the answer, the file card with «فتح باستخدام», «مفتاح تجريبي» twice, and the table scrolled so its header row is above the top edge | header cut off, badge present |
| screen-8-open-with-sheet | the «فتح باستخدام» sheet with «فتح باستخدام تطبيق آخر», and «مفتاح تجريبي» under the card | right subject, badge present |

The clip from that run is 2.49 seconds and 13 frames, and its frame order runs add-ons list, skill
list, empty chat: a fragment, not a demonstration. It was never presented as the video.

## 6. Open defects

No P0 is known: nothing currently stops the app or threatens data.

| # | Priority | Defect | Evidence |
| --- | --- | --- | --- |
| D1 | P1 | JVM unit suite red on the twelve-patch tree: `AddOnDetailScreensTest > theFinanceOverviewListsItsSkillsAndOpensReconciliation FAILED`, `java.lang.AssertionError: Failed: assertExists.` / `Can't retrieve node at index '0' of 'Text + EditableText contains 'التمويل' (ignoreCase: false)` | run `49113418749`, job `151078174396`, step 18, commit `6a0ea5b15f78`; Gradle: `758 tests completed, 1 failed, 1 skipped` |
| D2 | P1 | The capture walk waited for the wire name `reconciliation` on the add-on page, which patch 9 renders as «مطابقة كشف البنك» (`AddOnDetailScreen.kt:363`), with the header «التمويل» (`AddOnDetailScreen.kt:183`) | `DesignCaptureTest.kt:143` and `:149`. Corrected at run time, not in the author's patch |
| D3 | P1 | A capture accepted a stale composited frame. `capture()` kept the first shot that had enough distinct colours, and both the empty chat and the add-ons list pass that test, so screens 3 and 4 of run `49116912320` are the screen before the one they are named for | the eight stills opened at 1:1; `DesignCaptureTest.kt` `capture()` before the fix |
| D4 | P1 | The design frames carried «مفتاح تجريبي» twice on screen 7 and once on 6 and 8. It is not an app badge: the walk seeds its provider key with that label, `UiTest.kt:176`, and the chat shows the label of the key that answered | `UiTest.kt:176`; the stills |
| D5 | P2 | Screen 7's frame cuts the table's header row above the top edge, because the walk scrolls to the file card and stops there | screen-7 still |
| D6 | P2 | Screen 6's frame shows one running step row rather than the step panel with its rows, because the capture fires as soon as one step title exists | screen-6 still |
| D7 | P2 | The emulator gate has never printed `Starting N tests` this session, so a red emulator run cannot be told apart from a suite that never ran | `STATUS.md` open item 1; `GOVERNANCE.md` release condition |
| D8 | P3 | The add-ons list shows the wire name `finance` while the add-on's own page shows «التمويل» | screen 3 of the run passed `hasText("finance")` |

## 7. Engineering decisions

In force on `palette-run`.

1. **The author's patch is never edited.** A correction goes in as a run-time workflow step that
   asserts its anchor text exists exactly once, so a patch change fails the run loudly instead of
   silently testing nothing.
2. **One push, one workflow file.** A workflow can only be dispatch-started from the default
   branch, so these are push-triggered on `palette-run`, and the branch carries exactly one
   workflow file.
3. **A frame is never trusted on its own.** Two shots a moment apart must agree, the frame must
   differ from the last capture taken, and the screen's own text must be on it before the picture
   is kept.
4. **A real frame or nothing.** A capture that fires before the screen is up is worse than no
   capture, because it looks like evidence.
5. **A frame is evidence about the tree that produced it and nothing else.** Every frame is dated
   against the patch set it was built with before anything is concluded from it.
6. **`am instrument` exiting 0 proves nothing.** The job fails on `FAILURES!!!` or on a missing
   `OK (1 test)`.
7. **The walk fails closed.** `screen()` rethrows, so one unreachable screen costs the run its
   green badge instead of producing a folder that looks complete.
8. **A recording is one continuous take with a fixed time limit,** never started or stopped by a
   log line, and trimmed afterwards by matching frames against the stills.
9. **No PAT.** Repository writes go through the authenticated web session.
10. **No clip cut from an older recording.** The owner's instruction: the video must come from a
    fresh run on the current tree.

## 8. Tests: what passes, what fails

- **JVM unit suite on the twelve-patch tree: FAILING.** `758 tests completed, 1 failed, 1 skipped`
  (756 passed). The failure is D1. It stays FAILING until the cause is identified, fixed and the
  suite re-run.
- **Instrumentation on the twelve-patch tree: one test, and it completes.** The walk finished all
  eight screens in run `49116912320` (`OK (1 test)`), and its pictures were wrong for screens 3 and
  4 (D3). Completing is not capturing.
- **The other 31 instrumentation files** are not exercised by any run this session.
- **Emulator suite (`emulator.yml`) on `main`: NOT SEEN GREEN this session.**

## 9. Next priority, in order

1. P1 — Run `49118454555` (commit `4989fabb20`, started 16:58): the capture fix, the capture
   points for 3, 4, 6 and 7, the key label, and one continuous 170-second recording. Nothing about
   it is proven until its stills and clip are opened at 1:1.
2. P1 — The unit suite's one failure (D1): the author's corrected patch 9, or a run-time step that
   makes `AddOnDetailScreensTest` assert what the screen now shows.
3. P1 — The video: trim the new recording by frame matching, re-encode at a constant frame rate
   under 16 MB, and open the start, middle and end frames before calling it ready.
4. P2 — Make the emulator gate print `Starting N tests` (D7).
5. P3 — The remaining queued checks (own runs for g1/g2, compile-only checks for g4/g5) and the
   scratch-branch cleanup.
