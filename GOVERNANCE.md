# Governance

The rules this repository is run by. They are short on purpose, so they can be checked rather than
argued about.

## One gate, and one release condition

Two things are being decided, and they are not the same decision.

**The merge gate.** Nothing merges to `main` unless `Android build and tests`
(`.github/workflows/android.yml`) is green on that commit: the JVM unit suite and a debug APK. It
runs on every pull request, and it is mandatory. It is never relaxed to make a night go faster.

**The release condition.** Nothing is built for release, released, or handed to the owner unless
`Android emulator UI tests` (`.github/workflows/emulator.yml`) is green on that exact `main`
commit. That suite runs on `main` and on manual dispatch, not on every pull request, and this is a
deliberate trade: three shards of up to an hour per branch filled the queue and delayed the fast
gate that guards every merge. A UI break can therefore land on `main`. It then blocks the release,
which is the right order when nothing is shipping overnight.

This is a release condition and not a schedule choice. "The emulator does not gate PRs" must never
become "the emulator does not matter": a commit whose emulator run is red, missing, or never
produced a `Starting N tests` line is not released, however green its fast job was. A red emulator
run is not "probably the runner" unless the log proves it: no `Starting N tests` line means the
suite never ran, and that is a failure to fix, not a result to explain away.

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
