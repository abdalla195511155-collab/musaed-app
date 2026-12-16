# Task tracker

Branch: `palette-run`. Updated 2026-12-13 17:00 +03.

Status vocabulary, unchanged and unembellished: **VERIFIED**, **IN PROGRESS**, **NOT STARTED**,
**FAILING**, **needs verification**.

Nothing moves to VERIFIED on the strength of code written, a successful build, a success message
from an agent, or an assumption that a fix works. VERIFIED needs evidence someone else can open.

Priority: **P0** stops the system or threatens data, **P1** core features unfinished, **P2**
stability, tests and performance, **P3** UX, **P4** new features. Nothing moves to P4 with a P0
open.

## The five statuses

| Item | Status | Evidence |
| --- | --- | --- |
| Screens 1-5: empty chat, plus menu, add-on list, add-on page, skill chosen | **VERIFIED** | The five-panel image delivered at 15:49 was reviewed; it was built from the captures of those five screens. The same five screens were captured again in run `49116912320` and that set is not usable for screens 3 and 4 |
| Screens 6, 7, 8: steps while working, answer with table and file card, open-with sheet | **NOT STARTED** | No reviewed capture exists for any of the three. Run `49116912320` produced stills for all three and each has a defect: a single running row on 6, the table's header cut off and the badge twice on 7, the badge on 8 |
| The flow video | **IN PROGRESS** | No reviewable video exists. The clip from run `49116912320` is 2.49 seconds and 13 frames, in the wrong order; it is not a video of the flow. A fresh 170-second recording is in flight in run `49118454555` |
| Unit tests | **FAILING** | Run `49113418749`, job `151078174396`, step 18, commit `6a0ea5b15f78`: `758 tests completed, 1 failed, 1 skipped`; `AddOnDetailScreensTest > theFinanceOverviewListsItsSkillsAndOpensReconciliation FAILED`, `Can't retrieve node at index '0' of 'Text + EditableText contains 'التمويل''` |
| The capture path: the skill actually invoked by its new Arabic name | **needs verification** | The walk waits for and taps «مطابقة كشف البنك» and the walk completes, but nothing yet shows that the turn runs under that Arabic name rather than only displaying it |

## Tasks

| ID | Task | Status | Priority | Depends on | Evidence |
| --- | --- | --- | --- | --- | --- |
| T1 | Capture harness: three-way matrix, base + `extra-4`…`extra-12` applied at run time, emulator record + stills + release, fail unless the recorder log says `OK (1 test)` | IN PROGRESS | P1 | — | `.github/workflows/capture-runs.yml`; runs `49114893674`, `49116912320`, `49118454555` |
| T2 | Capture points: two identical frames required, the screen's text asserted before the shutter, a repeat of the last frame refused | IN PROGRESS | P1 | T1 | workflow step "Make each capture the screen it names"; in run `49118454555`, not yet proven |
| T3 | Screens 6, 7 and 8 captured correctly and reviewed | NOT STARTED | P1 | T1, T2 | — |
| T4 | Flow video: one continuous recording with a fixed time limit, trimmed by frame matching, re-encoded at a constant frame rate, under 16 MB, frames opened | IN PROGRESS | P1 | T1, T2 | raw recording in run `49118454555` |
| T5 | Capture path verified: the skill invoked by its Arabic name | needs verification | P1 | T1 | — |
| T6 | JVM unit suite green on the twelve-patch tree | FAILING | P1 | author's corrected patch 9 | run `49113418749`, job `151078174396`, step 18 |
| T7 | Design frames free of the «مفتاح تجريبي» label | IN PROGRESS | P1 | T1 | the walk seeds its key with that label at `UiTest.kt:176`; the run-time step now seeds `Musaed` instead. Not yet proven by a frame |
| T8 | Read the `instrument.log` of run `49114893674` to confirm the screen-4 diagnosis with the verbatim assertion message | IN PROGRESS | P2 | that run's jobs ending | jobs `151082812898`, `151082812805`, `151082812580` |
| T9 | Make the emulator gate print `Starting N tests` | NOT STARTED | P2 | — | `STATUS.md` open item 1 |
| T10 | Keep `PROJECT_STATE.md` and `TASK_TRACKER.md` current at every significant stage | IN PROGRESS | P2 | — | this commit |
| T11 | Remaining queued checks: g1 and g2 as their own runs, g4 and g5 compile-only | NOT STARTED | P2 | T1 | queued by the owner's plan |
| T12 | Scratch-branch cleanup once the capture is delivered and reviewed | NOT STARTED | P3 | T3, T4 | — |

## What is still uncertain

1. Whether run `49118454555` produces stills that are the screens they are named for. The fix is
   in the run, not proven until the frames are opened.
2. Whether the 170-second recording covers the whole walk from the plus menu to the skill armed,
   and whether the frames match the stills closely enough to trim by.
3. Whether the skill is invoked under «مطابقة كشف البنك» or only displayed under it.
4. Whether the unit suite's single failure is a stale expectation in the test or a real rendering
   bug. The assertion looks for «التمويل» and the message says the node was not found, which both
   causes produce.
