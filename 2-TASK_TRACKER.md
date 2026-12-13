# Task tracker

Every task carries exactly one status: **NOT STARTED**, **IN PROGRESS**, **BLOCKED**,
**IMPLEMENTED**, **TESTED**, **VERIFIED**. Priorities: **P0** stops the system or threatens data,
**P1** core features unfinished, **P2** stability, tests and performance, **P3** UX, **P4** new
features. Nothing moves to P4 with a P0 open.

**VERIFIED** needs evidence someone else can review: a run ID and the log line, a commit, a file.
A green build never stands for a working app, and one green test never stands for a whole system.

Branch: `palette-run`. Updated 2026-12-13 16:55 +03.

## Tasks

| ID | Task | Status | Priority | Depends on | Evidence |
| --- | --- | --- | --- | --- | --- |
| T1 | Capture harness: three-way matrix, base + `extra-4`…`extra-12` applied at run time, emulator record + stills + release, fail unless the recorder log says `OK (1 test)` | IMPLEMENTED | P1 | — | `.github/workflows/capture-runs.yml` on `palette-run`; runs `49114893674`, `49116912320` |
| T2 | Eight-screen walk completes end to end on the twelve-patch tree (chat home → plus menu → add-on list → add-on page → skill chosen → step panel → answer with table + file card → open-with sheet) | IN PROGRESS | P1 | T1 | run `49116912320` (commit `cb1669b6c2`), three jobs, step 24 at 16:51; no job has finished the walk on this tree yet |
| T3 | Screen 4 waits for and screen 5 taps the Arabic skill name the page shows, without editing the author's patch | IMPLEMENTED | P1 | T1 | workflow step "Wait for the Arabic names the add-on page shows", passed in job `151089161810` at step 13; not yet proven by a completed walk |
| T4 | Short mp4 of the plus menu through reconciliation selected, cut from a fresh run on the current tree | NOT STARTED | P1 | T2 | no artifact exists; the older cut (`design-run/run8/clip/design-capture-clip.mp4`) was dropped by the owner's instruction |
| T5 | Eight stills published from the current tree | NOT STARTED | P1 | T2 | the eight stills in hand come from run `49101910247` on the older palette tree and are not evidence about this tree |
| T6 | JVM unit suite green on the twelve-patch tree | BLOCKED | P1 | author's corrected patch 9 | run `49113418749`, job `151078174396`, step 18: `758 tests completed, 1 failed, 1 skipped`; failure `AddOnDetailScreensTest > theFinanceOverviewListsItsSkillsAndOpensReconciliation`, `Can't retrieve node at index '0' of 'Text + EditableText contains 'التمويل'` |
| T7 | Read the `instrument.log` of run `49114893674` to confirm the screen-4 diagnosis with the verbatim assertion message | IN PROGRESS | P1 | that run's jobs ending | jobs `151082812898`, `151082812805`, `151082812580` still inside step 24 at 16:51; GitHub 404s a step log until the job ends |
| T8 | Make the emulator gate print `Starting N tests`, so a red run and a run that never happened stop looking alike | NOT STARTED | P2 | — | `STATUS.md` open item 1; `GOVERNANCE.md` release condition |
| T9 | Keep `PROJECT_STATE.md` and `TASK_TRACKER.md` current at every significant stage | IN PROGRESS | P2 | — | this commit |
| T10 | Remaining queued checks: g1 and g2 as their own runs, g4 and g5 compile-only | NOT STARTED | P2 | T2 | queued by the owner's plan; definitions live in the parent's plan, not yet written down here |
| T11 | Scratch-branch cleanup: the design-capture scaffolding removed from `palette-run` once the deliverable is published | NOT STARTED | P3 | T4, T5 | — |

## Status definitions, applied

- **IMPLEMENTED** — the change exists in the tree or in the workflow and has been exercised at
  least once without an error in that step. It is not evidence the behaviour is right.
- **TESTED** — a named test or a completed run exercises the behaviour and the log says so.
- **VERIFIED** — a run or commit that someone else can open reproduces the result. For a capture
  that means the published asset, its byte size, and the report lines.

T1 is IMPLEMENTED and not TESTED: the harness has run six times this session and no run has yet
produced a green walk on the tree it was pointed at.

## Open questions the tracker cannot answer

1. Whether the screen-4 failure the owner photographed is the stale assertion or a real defect.
   Working answer: stale assertion (see `PROJECT_STATE.md` D2). It becomes settled only when T7
   produces the assertion text.
2. How many instrumentation tests exist for this app and how many pass. The walk is one test; the
   other 31 instrumentation files are not exercised by any run this session.
