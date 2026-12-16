# Status

The board, as it actually is. Updated in the same pull request as every merge. If something is red,
it says so here.

Last updated: 2026-12-16 15:25 UTC+3.

## Merged, with the run that proves it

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
| Files live in a project, and a set of files feeds a chat or a skill | `37e0aa7` | unit run `49789975003`, 743 tests; emulator run `49789978249`, 75 tests across 3 shards, 0 failures; `FileProjectTest`, `FilesViewModelTest`, `ProjectFilesTest` |
| The whole emulator suite is green again, and a repository test that needs GitHub says so when it cannot | `37e0aa7` | same emulator run: the three repository-reading tests ran on the workflow's own token instead of being skipped, and the job summary now prints every skipped test with its reason |

## The two numbers this merge was asked for

Printed by the tests into the gate log of run `48883749166`, on a 3,054 KiB history (40 chats, 150
messages each):

- **The conversation file.** Caller-thread cost of a settled message: **13.59 ms before, 0.64 ms
  after**, 21x less. The encode is on the writer thread now; what is left on the caller is the
  snapshot copy.
- **A streamed answer.** 5,000 fragments cost **99 list rebuilds, not 5,000**: one per 50 ms flush
  instead of one per token.

## Open, in order

1. **The emulator gate is not yet a gate.** The retry rule now matches the plugin form Gradle writes
   in lower case, covers plugin resolution, says plainly that no test result was produced, and
   carries a selftest the fast gate runs. Still open: a run that shows `Starting N tests` with N
   greater than zero. The emulator suite on `live-on-main` `9cb8850` failed tonight; that suite and
   the live three-file test belong to the device agent, and this board reports them rather than
   fixing them.
2. **Release shrinking**: the release build is unminified and carries the full icon set. Not
   started, and it changes what is shipped, so the owner decides.
3. **Duplicate helpers and stale strings**: nothing has been cut since the owner froze deletions.
   Anything unreferenced stays in the tree and is recorded in `docs/PATH-MAP.md` as "not called,
   kept".

## In flight, not merged

Two branches are built and held: `review-honest` (the review screen says, before the install, how
many commands, agents and hooks it will keep without running) and `fork-tool` (`context: fork` as a
tool call, with the isolation asserted in `ForkedSkillTest`). Both are waiting on GitHub Actions,
which is refusing to start jobs until the account's billing is settled; a run that never began is
not evidence, so nothing merges on one.

## The gate trade, on the record

The emulator suite runs on `main` and on dispatch, not on every pull request, because its queue was
delaying the fast gate that guards every merge. The trade is written into `GOVERNANCE.md` as a
release condition: nothing is built, released or handed over unless the emulator suite is green on
that exact `main` commit. A UI break can land on `main`; it then blocks the release instead of the
merge.
