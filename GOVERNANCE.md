# Governance

The rules this repository is run by. They are short on purpose, so they can be checked rather than
argued about.

## One gate

Nothing merges to `main` unless CI is green on both suites:

- `Android build and tests` (`.github/workflows/android.yml`): the JVM unit suite and a debug APK.
- `Android emulator UI tests` (`.github/workflows/emulator.yml`): the instrumented suite on a real
  emulator.

A green fast job is not a merge. A red emulator run is not "probably the runner" unless the log
proves it: no `Starting N tests` line means the suite never ran, and that is a gate failure to fix,
not a result to explain away.

## Order of work

1. A change that fixes a failure comes before a change that adds anything.
2. If the gate itself is unreliable, fixing the gate comes first. A gate that fails for its own
   reasons teaches everyone to ignore it.
3. One concern per pull request, one merge at a time, so `main` never goes red between merges.

## Evidence

Every change carries its evidence in the pull request and in `STATUS.md`:

- the CI run id that proves it,
- the test that proves it, named, and what that test asserts,
- for a change about speed or size, a before and after number from the same measurement.

No evidence, no merge.

## Failure must be visible

Every path that can fail reports to the user. The test that proves such a fix is the one that
asserts the user is told, not the one that asserts nothing crashed. A silent catch, an empty list
where an error belongs, or a fallback that hides a real failure is a defect, not a convenience.

If a silent path is found that cannot be fixed in the same pull request, it is written in
`STATUS.md` under known risks in that pull request, not left unsaid.

## Who signs off

The main agent owns the gate and the merge. The agent doing the work does not sign off its own
change: it reports the change, the flow it was verified through, and the run id, and the merge
decision is made above it.

## Verification

A fix is not done when its test passes. It is done when the path it touches has been traced from
the user's entry point to the visible result: what the user does, what the code does with it, what
appears on screen, and what happens on the failure branch. Anything wrong found on that trace goes
on the list and gets fixed in its turn.
