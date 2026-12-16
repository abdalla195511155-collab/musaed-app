# Status

The board, as it actually is. Updated in the same pull request as every merge. If something is red,
it says so here.

Last updated: 2026-12-16 21:20 UTC+3, when the build changed hands.

## Where `main` is

- `main` carries no app-code change since the 1.54 release. The commits after `3143b8f` are
  `c92d4a9` and `5e9a7e3`, which touch only `ScanSearchShotsTest.kt`, and this board's own docs
  commits on top of them. For the exact head, read `git log -1`; the code is the released code.
- Green on `5e9a7e3`, the last code-carrying commit: `Android build and tests` run `49835691864`,
  `Android emulator UI tests` run `49835691289`. Counts were not read back out of those two logs, so
  this line says green, not counted.

## The release that is published

| Release | Commit | Tag | Evidence on that exact commit |
| --- | --- | --- | --- |
| 1.54 | `3143b8f` | `release-1.54-3143b8f` | unit run `49822767956`: 840 tests, 0 failures, 1 skipped, 154 suites. Emulator run `49822709561`: 38 + 34 + 19 = 91 tests, 0 failures |

- Asset `musaed-1.54-arm64-3143b8f.apk`, 88,350,469 bytes, sha256
  `cc89165bb84c0ab6d7a7c82acd97ca8ce8a51d3d5a35e914b855c30386d780f5`, taken by re-downloading the
  asset and hashing it rather than trusting the upload. `lib/` holds 14 entries, all `arm64-v8a`;
  versionCode 30710 is in the APK's own manifest.
- The APK is arm64 only. There is no arm32 or x86 build of any release.

## What shipped today, release by release

From each release's own notes, one line each:

- **1.50** (2026-12-16 01:47 UTC): memory across chats, multi-step research with sources, HTML
  artifacts drawn as pages, a turn that keeps running with a stated 15-minute limit, skill scripts run
  from their own file, context windowing, thinking effort, the model picker, web search.
- **1.51** (03:30): a generated file opens inside the conversation; «افتح باستخدام» stays as its own
  button; exact token counts without the ≈ sign.
- **1.51.2** (06:27): one collapsed line above the reply carries the thinking and the steps, in
  Arabic; back from a file returns to the chat; «تحقّق بمزوّد تاني» removed from the chat.
- **1.52** (12:23): files can be filed in a project, and the Files screen has a pick mode to send
  exactly those files to the chat, or to the chat with the skill sheet open on them.
- **1.53** (13:17): typing in Files searches inside the files and the assistant's outputs, with Arabic
  normalisation, a snippet per result, and reading in the background that resumes after a kill.
- **1.54** (15:22): a spreadsheet statement is read from its cells and a tabular PDF by the columns
  its text sits in; a failed script says what to change in one line; the same failing call is noticed
  on the second failure and stopped on the third; the app writes the turn's last line itself when a
  turn stops; scanned statements are read on the phone by OCR and become searchable.

## What is proven, and what is only built

Proven on the device, named by the test that proves it:

- A scan with no text layer is ingested through the app's own path and becomes searchable:
  `ScanIngestTest` (ingest), `ScanSearchShotsTest` (a result row for the scanned file), and
  `OcrAccuracyTest`, which measures the figures and the dates on two real pages, not the prose.
- A turn that stops writes its own closing line: `TurnCloseoutTest`, and `CloseoutShotsTest` for the
  picture of the bubble.
- Search inside files and outputs, including a scan: `FileSearchTest`, `FileWorkspaceTest`.

Built but not proven:

- **The PDF column reader has only read PDFs the tests write.** On a real statement it is still
  untested, and the balance-chain check is what stands between a wrong column assignment and a wrong
  workbook. A reading whose balances do not chain is refused rather than handed on.
- **OCR text is not clean.** Words merge («رصيدافتتاحي») and Latin fragments survive inside Arabic
  («payبنده»). The figures and the dates are what the accuracy test measures; the prose is not.
- **File reading runs only while the app is alive.** It resumes on the next launch; it does not run
  while the app is closed, which needs Android's own job scheduler and has not been added.
- **The model cannot call file search as a tool.** Search is a screen the user types into.

## Shipped after 1.54, green on both gates

- **A plugin's commands and its agents** (`f8028fc`, 2026-12-16). The scan reads `commands/*.md` and
  `agents/*.md` and installs them; a command is typed as `/name` in the composer and its body becomes
  the turn, with `$ARGUMENTS` and `$1` to `$9` filled from what the user typed; an agent is offered
  to the model as one `run_agent` tool with the installed agents named in it, and it answers in its
  own context. The review screen lists both, and names the tools an agent asks for that this app
  cannot give it. Hooks are the one kind still named as not imported.
  Proven by `CommandsAndAgentsTest` (scan, front matter, the file budget keeping the skill, argument
  substitution, the agent list and its tool), `CommandsAndAgentsDeviceTest` (the request the app
  sends for a command, and the nested request for an agent), and `ExtensionReviewTest` (the review on
  a device), and the review card is drawn for a plugin that ships only commands.
  Both gates on `956ff56`: unit run `49884002291`, 847 tests, 0 failures, 1 skipped, 155 suites;
  emulator run `49884002537`, 91 tests across 3 shards, 0 failures, 3 skipped. The three new device
  tests are in that run's own report: both `CommandsAndAgentsDeviceTest` cases and
  `ExtensionReviewTest.theReviewNamesTheCommandsAndAgentsItWillInstall`.
  It moves into the release table when a release is cut from a commit that carries it.

## Open, in order (the queue the owner set)

1. **Charts inside the workbook.** Nothing writes a chart into a generated xlsx.
2. **Word and PDF with Arabic.** The app reads them; it does not write them.
3. **OAuth connectors.** Connectors are header or token based; a server that signs the user in is
   named on the review and not imported.

## In flight, not merged

Branches on `origin` that are not in `main`, newest first. Listed so the next agent does not think the
work is lost, and so nobody merges one by accident:

- `finance-skills-proof` (16 Dec 19:11), `bench/perf-vs-claude` (16 Dec 16:18),
  `fix/reasoning-workbook-addons` (16 Dec 15:24), `feat/ocr-scanned-statements` (16 Dec 12:03),
  `file-workspace-search` (16 Dec 11:27).
- Older: `gate-harness-fix`, `chaquopy-probe`, `live-data-addon`, `fixes-truncation-language`
  (14 Dec), and the `candidate-verify-r*` series (12 Dec).
- None of these is an ancestor of `main`. Whether a branch's content reached `main` by a squash
  merge under another name has not been checked branch by branch; the last two look like work that
  shipped as 1.53 and 1.54, and that is a guess, not a finding.
- Six pull requests are open from 12 and 13 Dec (#1, #2, #3, #4, #6, #25). They are the owner's
  history and are left alone until he decides.

## The gate, and where it stands

- **Merge gate:** `Android build and tests` (JVM unit suite plus a debug APK) on every pull request.
- **Release condition:** `Android emulator UI tests` green on the exact `main` commit that is built.
- The emulator suite is a real gate now, not an aspiration: 91 tests across three shards on
  `3143b8f`, 0 failures, run `49822709561`. The item that stood at the top of this board for four days
  is closed.
- A commit whose emulator run is red, missing, or never printed `Starting N tests` is not released,
  however green its fast job was.

## History: merges with the runs that proved them (up to 2026-12-12)

Every row is a fast gate that ran green on that commit. "Tests" is the number of JVM tests the run
executed, read off its own unit-test report, not an estimate. A row written in the pull request it
describes names the pull request instead of its own squash commit, which does not exist yet.

| Change | Merge commit | Evidence |
| --- | --- | --- |
| An attachment is a file record, so a tool can find what the chat brought in | `d6c3175` | run `48862986818`, 444 tests, `AttachmentIntakeTest` |
| A file the chat cannot use is not copied first (review of the above) | `d6c3175` | same run, `AttachmentIntakeTest`, fourth case |
| A damaged index says so, and keeps a copy, instead of looking like a fresh install | `6e11048` | run `48868029039`, 479 tests, `DamagedDataTest`, 8 cases |
| A connector that does not answer is said out loud, not turned into no tools | `e87351e` | run `48870670532`, 481 tests, `ToolLookupTimeoutTest`, 2 cases |
| The gate, written down: `GOVERNANCE.md` and this file | `ecf956f` | run `48870781580`, 481 tests, docs only |
| The user's files and the assistant's outputs in one list, and a workbook opens as its sheets | `069c343` | run `48873483807`, 490 tests, `ArtifactPreviewTest`, `FilesViewModelTest`, `FilesOpenTest` |
| A reply the provider cut at its output limit is reported, and the half-written call does not run | `ffb6272` | run `48873620150`, 494 tests, `StreamParseTest`, `TruncatedReplyTest` |
| `read_skill_file` reads a file that ships inside an imported component | `2e0b8ee` | run `48874409172`, 497 tests, `PluginSkillFileTest` |
| The emulator suite is a release condition, and an infrastructure failure is no longer reported as a red test gate | `d94f436` | run `48875861497`, 497 tests |
| A sheet with no title block freezes its header, its used range is right, and a connector that refused is not read as "no connectors" | `0eddbd3` | run `48876545156`, 492 tests, `ConnectorSilenceTest` |
| Nine functions nothing calls are cut, and the switch that was kept gets the test it was kept for | `9a3930e` | run `48877915505`, 500 tests, `ConfirmToolCallsSettingTest` |
| The damaged-data banner is drawn on the components library and the connectors | `ec37451` | run `48879129007`, 502 tests, `BannerOnEveryScreenTest` |
| The stores are built when a screen asks, not on the launch path | `be38e40` | run `48879621341`, 503 tests |
| The path map and the leak-and-drain map | `ce192d4` | run `48880627864`, 504 tests, docs only |
| A tool result is capped at 20,000 characters on the wire | `1c57431` | run `48882000637`, 506 tests, `ToolResultCeilingTest` |
| The Files screen says how much room the files take, and never deletes one to make room | `22179b3` | run `48883045289`, 509 tests, `StoragePressureTest`, 3 cases |
| The conversation file is written on the writer's thread, and a save that did not land says so | `5fd651a` | run `48883749166` on the pull request and run `48885741106` on `main`, 517 tests each, `TranscriptWriterTest`, `TranscriptSaveFailureTest`, `StreamBufferTest` |
| An audit row's verdict comes from the decision that was taken, and says `unknown` when nothing decided | PR `#40` | run `48887990836`, 522 tests, `AuditDecisionTest`, 5 cases |
| A connector that does not answer is named; an imported component's file is read back character for character; and the path map names only tests that start where their row starts | PR `#41` | run `48891476732`, 524 tests, `ToolLookupTimeoutTest`, `PluginSkillFileTest`, `ChatDamagedBannerTest`, `ComposerAttachTest` |
| The handover page for the morning, and the two path-map rows that were still generous marked honestly | PR `#43` | run `48894320460`, 524 tests, docs only |
| The handover page brought up to date: the flow proved end to end on the emulator, the four device defects and their fixes, the arm64 release, the emulator's first real verdict, and the two decisions the night added | PR `#45` | run `48927402675`, 525 tests, docs only |
| A skill is chosen by what it does: the catalog names each skill's file, the model reads it, and a name in the message no longer drags the body in | `74592b6` | run `48942639002`, 532 tests, `SkillChoiceByDescriptionTest`, proved on finance and product-management |
| A skill a plugin hid with `user-invocable: false` leaves the `/` menu and stays in the model's catalog | `9305f02` | run `48944777605`, 535 tests, `UserInvocableTest`, proved on zoom-plugin, apollo and finance |
| A plugin's `~~category` is answered with what the user has set up, and says plainly when nothing is | `66fe919` | run `48947758669`, 540 tests, `ConnectorPlaceholderTest`, proved on finance and product-management |
| A skill's relative links resolve where the file sits, and a link that leaves the component is marked, not followed | `e5f1478` | run `48948862747` attempt 3 on the pull request: `testDebugUnitTest` BUILD SUCCESSFUL in 2m 26s, red only at the artifact upload (quota); `RelativeLinkTest`, proved on finance and product-management |
| A skill's front matter is read as YAML: folded and literal blocks, quoted values, lists, nested keys, and the body's first line when no description is declared | `6dd6197` | run `48949874739` attempt 2: `testDebugUnitTest` BUILD SUCCESSFUL in 4m 18s, red only at the artifact upload (quota); `FrontMatterTest`, proved on brand-voice, zoom-plugin and apollo |
| A skill's name is qualified by its component when two plugins share it | `99e094c` | run `48949878412` attempt 2: `testDebugUnitTest` BUILD SUCCESSFUL in 4m 11s, red only at the artifact upload (quota); `SkillNamespaceTest`, proved with two components shipping `reconciliation` |
| No skill is dropped to fit the catalog budget, and a reference file that is cut says so | `87d0b74` | run `48952788085`, 554 tests, `SkillCatalogCapTest`, proved with sixty skills and a 30,000-character file |
| The rest of a skill's front matter: `when_to_use`, `argument-hint`, `disable-model-invocation`, `$ARGUMENTS` | `c9854f2` | run `48954355074`, 558 tests, `FrontMatterKeysTest` |
| A skill runs on the model it names, with the tools it allows | `a557630` | run `48955223769`, 561 tests, `SkillModelToolsTest`, read from the request body the app sent |

## The two numbers this merge was asked for

Printed by the tests into the gate log of run `48883749166`, on a 3,054 KiB history (40 chats, 150
messages each):

- **The conversation file.** Caller-thread cost of a settled message: **13.59 ms before, 0.64 ms
  after**, 21x less. The encode is on the writer thread now; what is left on the caller is the
  snapshot copy.
- **A streamed answer.** 5,000 fragments cost **99 list rebuilds, not 5,000**: one per 50 ms flush
  instead of one per token.

## Known risks

- The release APK is unminified, carries the full icon set, and is 88 MB with Chaquopy and tesseract
  inside it. Size work has not been started, and it changes what is shipped, so the owner decides.
- The reconciliation tool's answer (up to 200,000 characters) is appended to the transcript as a tool
  message and re-sent on every later request in that conversation.
- Dead code and duplicate helpers are kept in the tree by the owner's rule. `docs/PATH-MAP.md` lists
  what is kept and why.
- The emulator suite covers the paths its tests name, not every screen. A UI break outside them lands
  on `main` and is caught at the release condition, not at the merge.
