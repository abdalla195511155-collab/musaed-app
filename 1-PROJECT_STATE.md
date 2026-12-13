# Project state

Musaed: a phone-first AI agent for Android. This file is the single picture of where the project
actually is. It is written from the tree and from run logs, not from memory. Every claim carries
the run, commit or file that proves it.

Describes: branch `palette-run` at `cb1669b6c2`, plus the author's patch set that the capture
workflow applies at run time. Written 2026-12-13 16:55 +03.

`STATUS.md` remains the merge board for `main`. Where the two disagree, `STATUS.md` is right about
`main` and this file is right about `palette-run`.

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

Source of truth: `ARCHITECTURE.md` (89 lines) and `docs/01-architecture.md`. Summary as it stands
in the tree:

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
- One turn is owned by `ChatRepository.send`: build the system prompt (base + project
  instructions + skill catalogue + matched skill bodies), pick the key order, stream, resolve tool
  calls against connectors, decide read vs write from the server's `readOnlyHint` and an app-side
  write-word list, ask when needed, run, append the result, loop up to 6 rounds, then record
  tokens, cost, key health and one audit row per call.
- A key that fails before producing text hands the turn to the next key. A key that fails mid
  answer keeps the partial answer and shows the error.
- Providers: `OpenAiClient` over plain OkHttp and SSE, no SDK. OpenAI `choices[0].delta.*` and
  Anthropic `content_block_delta` / `input_json_delta` both parsed in the same client.

## 3. Stack

- Kotlin, Jetpack Compose, single Gradle application module.
- `compileSdk 35`, `minSdk 26`, `targetSdk 35`, `applicationId dev.musaed.app`, `jvmTarget 17`.
- Version name is `1.49.<CI build number>` in CI, `1.49.0` locally.
- Chaquopy CPython 3.12 in the APK for `run_python`, with the document packages installed at
  build time (`python-dateutil`, `libffi`, `libcxx`, `libjpeg`, `freetype`, `openblas`,
  `libgfortran`).
- Tests: JVM unit suite (`:app:testDebugUnitTest`), Compose instrumentation suite under
  `app/src/androidTest`, 134 unit test files and 32 instrumentation files.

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

On `palette-run`, built by this session:

- **Design capture harness.** `.github/workflows/capture-runs.yml`, push-triggered on
  `palette-run`, three-way matrix (`copy: 1,2,3`). Each job applies the base patches and the
  author's `extra-4`…`extra-12` in numeric order, builds both APKs, boots an emulator at
  1080x2460/420dpi, records a clip driven by the walk's own logcat lines, uploads the recording
  and the stills, publishes a release, and fails the job unless `instrument.log` carries
  `OK (1 test)` and no `FAILURES!!!`. No unit tests run in it. Status: IMPLEMENTED.
- **Arabic label correction** as a run-time step, not an edit to the author's patch: adds
  `SKILL_LABEL = "مطابقة كشف البنك"`, uses it for the screen-4 wait and the screen-5 tap, leaves
  `Graph.chat.selectedSkill.value?.name == SKILL` on the wire name. Status: IMPLEMENTED, not yet
  proven by a completed walk.

## 5. In progress

- **Run `49116912320`** (commit `cb1669b6c2`, started 16:42): three capture jobs, all three at
  step 24 "Record the reconciliation flow" at 16:51. This is the first run carrying the Arabic
  label correction. It has not published anything yet.
- **Run `49114893674`** (commit `159d62dc32`, started 16:22): three capture jobs still inside the
  recorder step at 16:51, 29 minutes in, with no log readable yet. It carries the stale screen-4
  wait and cannot pass.
- **The author's corrected patch 9**, requested through the owner: make
  `AddOnDetailScreensTest.kt:179` pass. Not received.

## 6. Open defects

Ordered by the priority rule. No P0 is known: nothing currently stops the app or threatens data.

| # | Priority | Defect | Evidence |
| --- | --- | --- | --- |
| D1 | P1 | JVM unit suite red on the twelve-patch tree. `AddOnDetailScreensTest > theFinanceOverviewListsItsSkillsAndOpensReconciliation FAILED`, `java.lang.AssertionError: Failed: assertExists.` / `Can't retrieve node at index '0' of 'Text + EditableText contains 'التمويل' (ignoreCase: false)` | run `49113418749`, job `151078174396`, step 18 "Full unit suite", commit `6a0ea5b15f78`. Gradle: `758 tests completed, 1 failed, 1 skipped` |
| D2 | P1 | The capture walk waits for the wire name `reconciliation` on the add-on page, which patch 9 renders as «مطابقة كشف البنك» (`AddOnDetailScreen.kt:363` via `AddOnComponents.skillName`) and whose header is «التمويل» (`AddOnDetailScreen.kt:183` via `componentName`). Screen 5 taps the same missing text | `DesignCaptureTest.kt:143` and `:149`; the trace the owner photographed, innermost frame `awaitTrue(UiTest.kt:367)` ← `walkTheEightScreens$lambda$10(DesignCaptureTest.kt:143)` ← `screen(DesignCaptureTest.kt:222)`. Mitigated at run time, not fixed in the author's patch |
| D3 | P2 | The emulator gate has never printed `Starting N tests` this session, so a red emulator run cannot be told apart from a suite that never ran | `STATUS.md` open item 1; `GOVERNANCE.md` release condition |
| D4 | P2 | The capture job's pass condition is the recorder log alone (`OK (1 test)`, no `FAILURES!!!`). `am instrument` exits 0 on test failure, so the check is the only thing standing between a broken walk and a green badge | `.github/workflows/capture-runs.yml`, step "Record the reconciliation flow" |
| D5 | P3 | The add-ons list still shows the wire name `finance` while the add-on's own page shows «التمويل». Deliberate in patch 9, but it is an inconsistency a reader will notice | screen 3 passed `hasText("finance")` on the same run that screen 4 failed |

## 7. Engineering decisions

Each of these was made in this session and is in force on `palette-run`.

1. **The author's patch is never edited.** A correction goes in as a run-time workflow step that
   asserts its anchor text exists exactly once, so a patch change fails the run loudly instead of
   silently testing nothing.
2. **One push, one workflow file.** A workflow can only be dispatch-started from the default
   branch, so these are push-triggered on `palette-run`; the branch carries exactly one workflow
   file.
3. **A real frame or nothing.** A capture that fires before the screen is up is worse than no
   capture, because it looks like evidence. Pixels are checked by distinct-colour sampling, not by
   the semantics tree.
4. **A frame is evidence about the tree that produced it and nothing else.** Every frame is dated
   against the patch set it was built with before anything is concluded from it.
5. **`am instrument` exiting 0 proves nothing.** The job fails on `FAILURES!!!` or on a missing
   `OK (1 test)`.
6. **The walk fails closed.** `screen()` rethrows, so one unreachable screen costs the run its
   green badge instead of producing a folder that looks complete.
7. **No PAT.** Repository writes go through the authenticated web session; nothing is created with
   a token that could leak.
8. **Patch replay before push.** Patches are replayed on a fresh clone with `patch --fuzz` before
   they are pushed, because patches cut against the author's own tree reject on comment drift.
9. **No clip cut from an older recording.** The owner's instruction: the video must come from a
   fresh run on the current tree.

## 8. Tests: what passes, what fails

- **JVM unit suite on the twelve-patch tree: RED.** `758 tests completed, 1 failed, 1 skipped`
  (756 passed). The failure is D1. Evidence: run `49113418749`, job `151078174396`, step 18.
- **Instrumentation suite on the twelve-patch tree: NOT PROVEN.** The eight-screen walk
  (`DesignCaptureTest.walkTheEightScreens`) has never completed all eight screens on this tree.
  The last evidence is a screen-4 wait timeout (D2); the assertion text has not been read yet
  because the job that would carry it has not ended. Earlier this session the walk was green end
  to end on the older palette tree (run `49101910247`), which is where the eight existing stills
  and `recon-1.mp4` come from; those are not evidence about the current tree.
- **Emulator suite (`emulator.yml`) on `main`: NOT SEEN GREEN this session.** `STATUS.md` records
  the same, so nothing on `main` is releasable by `GOVERNANCE.md`'s release condition.
- **The capture harness's own gate** is D4.

## 9. Next priority

1. P1 — Get one job of run `49116912320` through all eight screens and publish the mp4 plus the
   eight stills. That closes D2's mitigation with evidence and produces the deliverable the owner
   asked for.
2. P1 — Read the `instrument.log` of run `49114893674` when its jobs end, to replace the inferred
   D2 diagnosis with the verbatim assertion text.
3. P1 — Get the unit suite green on the twelve-patch tree: either the author's corrected patch 9,
   or a run-time step that makes `AddOnDetailScreensTest` assert what the screen now shows (same
   rule as decision 1).
4. P2 — Make the emulator gate print `Starting N tests` (D3), so a red run and a run that never
   happened stop looking alike.
5. P3 — The remaining queued items (own runs for g1/g2, compile-only checks for g4/g5) and the
   scratch-branch cleanup, once the capture is delivered.
