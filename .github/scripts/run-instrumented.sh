#!/usr/bin/env bash
# One Gradle invocation for this shard of the instrumented suite. Selection is by package, so a
# class added tomorrow runs without anyone updating a list. ART's dex2oat stall on a cold AVD is
# what made unrelated tests sit until the per-test ceiling, so the app is compiled on the device
# before the suite starts.
set -uo pipefail

SHARD_INDEX=${SHARD_INDEX:-0}
NUM_SHARDS=${NUM_SHARDS:-1}

adb wait-for-device
# boot_completed is not readiness: on a restored snapshot it says 1 while the framework services
# are still coming up, and the next adb call dies on "No service published for: input". Wait for
# the services the suite actually uses, and say plainly if they never arrive.
READY=0
for _ in $(seq 1 120); do
  BOOTED="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')"
  INPUT="$(adb shell service check input 2>/dev/null | tr -d '\r')"
  PKG="$(adb shell service check package 2>/dev/null | tr -d '\r')"
  case "$INPUT$PKG" in
    *"not found"*) ;;
    *)
      if [ "$BOOTED" = "1" ]; then READY=1; break; fi
      ;;
  esac
  sleep 2
done
if [ "$READY" != "1" ]; then
  echo "::error::The emulator never became ready (boot_completed=$BOOTED, input=$INPUT, package=$PKG)"
  exit 1
fi
echo "emulator ready: $(adb shell service check input | tr -d '\r')"
adb devices

# A cold-booted AVD sometimes comes up with its network service down ("qemud:network: Invalid
# argument" in logcat), so bring the radios up and prove connectivity before the suite runs. ICMP
# is blocked for a non-rooted shell on this image, so ping is only half the answer: a TCP connect
# is what a test that reaches a real host actually needs.
adb shell svc wifi enable >/dev/null 2>&1 || true
adb shell svc data enable >/dev/null 2>&1 || true
PING=down; TCP=down
for _ in $(seq 1 15); do
  adb shell ping -c 1 -W 2 8.8.8.8 >/dev/null 2>&1 && PING=up
  adb shell 'toybox nc -w 3 github.com 443 </dev/null >/dev/null 2>&1' && TCP=up
  [ "$PING$TCP" = "upup" ] && break
  sleep 2
done
echo "network: ping=$PING tcp443=$TCP"
if [ "${TCP:-down}" != "up" ]; then
  echo "::warning::The emulator has no network; any test that reaches a real host will fail."
fi

# The soft keyboard is a separate process with its own window animations, and on this emulator it
# is what keeps Compose from ever reporting idle after a text field takes focus: the logcat of a
# hung test shows the IME starting input at the same second the test stopped making progress.
# Compose injects text straight into the field, so the keyboard is not needed by any test.
adb shell ime list -s 2>/dev/null | tr -d '\r' | while read -r ime; do
  [ -n "$ime" ] && adb shell ime disable "$ime" >/dev/null 2>&1 || true
done
echo "ime disabled: $(adb shell settings get secure default_input_method | tr -d '\r')"

# A ModalBottomSheet that never settles under Espresso's idle check is usually the system
# animation scales. Set all three and prove they took: a fresh AVD sometimes resets them.
adb shell settings put global window_animation_scale 0 || true
adb shell settings put global transition_animation_scale 0 || true
adb shell settings put global animator_animation_scale 0 || true
echo "animation scales: $(adb shell settings get global window_animation_scale | tr -d '\r') $(adb shell settings get global transition_animation_scale | tr -d '\r') $(adb shell settings get global animator_animation_scale | tr -d '\r')"

# The app is deliberately left installed after a run so its files can be pulled, and the AVD is
# cached, so a run can restore an emulator still carrying a build signed by a different runner's
# debug key. The install then dies with INSTALL_FAILED_UPDATE_INCOMPATIBLE and not one test runs,
# which reads like a suite failure and is not one. Remove the stale copy first, and say so.
#
# Retried, because one attempt is not enough: run 48969307444 logged "adb: device offline" twice
# during the single uninstall, the stale package survived, and the run died at the install with
# INSTALL_FAILED_UPDATE_INCOMPATIBLE before a test existed. And an offline device answers nothing,
# which the first version read as "not installed" - an empty answer is not an empty device.
remove_package() {
  local package="$1"
  local listing
  for attempt in $(seq 1 40); do
    adb wait-for-device >/dev/null 2>&1 || true
    listing="$(adb shell pm list packages 2>/dev/null | tr -d '\r')"
    # An offline device answers nothing, and an empty answer is not an empty device: the first
    # version of this took "no match" for "not installed", the package stayed, and the run died at
    # the install with INSTALL_FAILED_UPDATE_INCOMPATIBLE again. Wait for a real listing.
    if [ -z "$listing" ]; then
      echo "the device is not answering package manager yet (attempt $attempt)"
      sleep 3
      continue
    fi
    if ! printf '%s\n' "$listing" | grep -qx "package:$package"; then
      echo "$package is not installed (attempt $attempt)"
      return 0
    fi
    adb shell pm uninstall --user 0 "$package" >/dev/null 2>&1 || true
    adb uninstall "$package" >/dev/null 2>&1 || true
    sleep 2
  done
  echo "::error::$package could not be removed from the emulator; the install would fail on a signature mismatch"
  return 1
}
remove_package dev.musaed.app || exit 1
remove_package dev.musaed.app.test || true

# The build under test names itself the way the published one does, so a run's own record says
# which version was exercised instead of a CI run number. Only the version metadata is pinned: the
# code is the tree the workflow checked out, which on the release tag is what 1.52 shipped.
VERSION_ARGS=(-PversionCode=30716 -PversionName=1.59+6111630)
# Install once, compile the dex on the device, then run: the same APK, already ahead of ART.
./gradlew installDebug installDebugAndroidTest "${VERSION_ARGS[@]}" --no-daemon --offline >/dev/null 2>&1 || \
  ./gradlew installDebug installDebugAndroidTest "${VERSION_ARGS[@]}" --no-daemon
adb shell cmd package compile -m speed -f dev.musaed.app || true
adb shell cmd package compile -m speed -f dev.musaed.app.test || true

# A workbook in the device's Downloads, so the live test can attach a real file through the
# system picker instead of pretending one is already there.
# The live reconciliation path is on this branch again, and what it stages are the generated
# fixtures - never the account holder's own documents, which are what the earlier purge removed
# from this public repository.
# The names the files keep in the repository are descriptive, but the picker's rows are one line
# and this screen ellipsises a long name, so a test that looks for the name cannot find it. They are
# pushed under short names the picker always shows in full; the contents, and therefore what the
# app reads, are unchanged.
for pair in gl-september-2026.xlsx:gl.xlsx statement-september-2026.pdf:sep.pdf statement-august-september-2026.pdf:aug.pdf; do
  src="app/src/androidTest/assets/${pair%%:*}"
  dst="${pair##*:}"
  adb push "$src" "/sdcard/Download/$dst" >/dev/null 2>&1 || true
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
    -d "file:///sdcard/Download/$dst" >/dev/null 2>&1 || true
done
# The finance skill fixtures: one synthetic book per skill, generated from a fixed seed, never a
# real one. Short names for the same reason as above: the picker ellipsises a long row.
if [ -d app/src/androidTest/assets/finance ]; then
  for f in app/src/androidTest/assets/finance/*.xlsx; do
    [ -f "$f" ] || continue
    name=$(basename "$f")
    adb push "$f" "/sdcard/Download/$name" >/dev/null 2>&1 || true
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
      -d "file:///sdcard/Download/$name" >/dev/null 2>&1 || true
  done
  echo "finance fixtures staged: $(ls app/src/androidTest/assets/finance/*.xlsx | wc -l)"
fi
if [ -d app/src/androidTest/assets/bench ]; then
  BENCH=(bench-gl-2026.xlsx)
  case "${TEST_CLASS:-}" in
    *PdfStatement*) BENCH+=(bench-statement-sep-2026.pdf) ;;
    *) BENCH+=(bench-statement-sep-2026.xlsx) ;;
  esac
  for name in "${BENCH[@]}"; do
    adb push "app/src/androidTest/assets/bench/${name}" "/sdcard/Download/${name}" >/dev/null 2>&1 || true
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
      -d "file:///sdcard/Download/${name}" >/dev/null 2>&1 || true
  done
  echo "bench fixtures staged: ${BENCH[*]}"
fi
echo "staged in Downloads: $(adb shell ls /sdcard/Download | tr -d '\r' | tr '\n' ' ')"

# The system picker opens on its Recent tab, and Recents is empty for files pushed by adb, so the
# live test found «No items» while every file sat indexed in Downloads. DocumentsUI keeps the last
# place it was used; this opens it once, directly on the Downloads folder, and closes it, so the
# next launch starts where the files are instead of on an empty Recents. Harness only: the app's
# own intent is untouched.
adb shell am start -a android.intent.action.OPEN_DOCUMENT -c android.intent.category.OPENABLE \
  -t "*/*" --eu android.provider.extra.INITIAL_URI \
  "content://com.android.externalstorage.documents/document/primary%3ADownload" >/dev/null 2>&1 || true
sleep 3
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
adb shell am force-stop com.android.documentsui >/dev/null 2>&1 || true
sleep 1

# Private DNS off and the resolver asked directly, before anything else runs. The emulator has
# answered api.github.com with 127.0.0.2 on this runner twice, which fails the plugin import after
# twenty minutes and reads like a code failure. Ten seconds here names the runner instead.
adb shell settings put global private_dns_mode off >/dev/null 2>&1 || true
resolved=$(adb shell "ping -c1 -W3 api.github.com" 2>&1 | tr -d '\r' | head -1)
echo "preflight: api.github.com -> ${resolved}"
case "$resolved" in
  *"(127."*|*"(0.0.0.0"*)
    echo "::error::the emulator's resolver answered api.github.com with loopback (${resolved}); this is the runner's network, not the app"
    exit 1
    ;;
esac
if ! printf '%s' "$resolved" | grep -qE 'api\.github\.com \([0-9]+\.'; then
  echo "::warning::api.github.com did not resolve inside the emulator (${resolved}); the plugin import will fail and that is the runner's network"
fi

# A file on the filesystem is not a file the picker can see: the system picker's Downloads root is
# served from MediaStore, and a file pushed by adb is only there once it has been indexed. The scan
# broadcast below each push is a no-op on modern Android, so the index is asked directly and the
# answer is printed. This is the evidence that tells "the app hides a PDF" apart from "the device
# never indexed it".
# adb shell splits its own arguments, so the whole query goes in as one string; the first version
# passed it as several and adb answered with its own usage text.
indexed_before=$(adb shell "content query --uri content://media/external/file --projection _display_name --where \"_data LIKE '%/Download/%'\"" 2>&1 | tr -d '\r' | tr '\n' ' ' | head -c 1500 || true)
echo "indexed under Downloads: ${indexed_before}"
# And ask for a rescan of the folder, which is the documented way to make the index catch up.
adb shell cmd media_scanner scan /sdcard/Download >/dev/null 2>&1 || true
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download >/dev/null 2>&1 || true
sleep 2
indexed_after=$(adb shell "content query --uri content://media/external/file --projection _display_name --where \"_data LIKE '%/Download/%'\"" 2>&1 | tr -d '\r' | tr '\n' ' ' | head -c 1500 || true)
echo "indexed after rescan: ${indexed_after}"
# The emulator's own network, because a scan that cannot resolve github.com fails for a reason
# that is not the app: this morning's run reported "Failed to connect to api.github.com/127.0.0.2:443",
# which is the emulator's DNS answering loopback.
echo "emulator dns: $(adb shell getprop | grep -E 'net.dns|net.eth0.dns' | tr -d '\r' | tr '\n' ' ' | head -c 400)"
echo "resolves api.github.com: $(adb shell "ping -c1 -W2 api.github.com" 2>&1 | tr -d '\r' | tr '\n' ' ' | head -c 300)"

# The live test's arguments live in their own array: the class filter below replaces SELECTION
# wholesale, and the first version of this silently dropped the key whenever a class was chosen.
LIVE_ARGS=()
if [ -n "${MUSAED_API_KEY:-}" ]; then
  echo "a live key was supplied: the reconciliation test will run, not skip"
  LIVE_ARGS+=(-Pandroid.testInstrumentationRunnerArguments.musaedApiKey="${MUSAED_API_KEY}")
  if [ -n "${MUSAED_BASE_URL:-}" ]; then
    LIVE_ARGS+=(-Pandroid.testInstrumentationRunnerArguments.musaedBaseUrl="${MUSAED_BASE_URL}")
  fi
  if [ -n "${MUSAED_MODEL:-}" ]; then
    LIVE_ARGS+=(-Pandroid.testInstrumentationRunnerArguments.musaedModel="${MUSAED_MODEL}")
  fi
  # A finance run can be narrowed to the skills a fix touched. Absent, every skill runs.
  if [ -n "${MUSAED_FINANCE_SKILLS:-}" ]; then
    echo "only these finance skills: ${MUSAED_FINANCE_SKILLS}"
    LIVE_ARGS+=(-Pandroid.testInstrumentationRunnerArguments.musaedFinanceSkills="${MUSAED_FINANCE_SKILLS}")
  fi
else
  echo "no live key supplied: the reconciliation test will skip"
fi

# The approval card's timeout turn waits out the app's own ten minutes, so it is asked for
# explicitly on its own dispatch and skipped in the standing gate. It needs no key: the turn it
# drives is a mock provider, and the wait is the app's real timeout.
if [ "${MUSAED_APPROVAL_TIMEOUT:-false}" = "true" ]; then
  echo "the approval timeout turn was asked for: this run will wait ten minutes for one row"
  LIVE_ARGS+=(-Pandroid.testInstrumentationRunnerArguments.musaedApprovalTimeout="true")
fi

# The workflow's own token, not only on live runs: the two classes that read a real repository hit
# GitHub's 60-an-hour unauthenticated budget from a shared runner IP and were being skipped or
# failed for it. With the token the budget is 1,000 an hour for this repository. Absent on a fork,
# and then the tests skip with the reason named.
if [ -n "${MUSAED_GITHUB_TOKEN:-}" ]; then
  echo "a github token was supplied: the repository-reading tests will use it"
  LIVE_ARGS+=(-Pandroid.testInstrumentationRunnerArguments.musaedGithubToken="${MUSAED_GITHUB_TOKEN}")
fi

SELECTION=(-Pandroid.testInstrumentationRunnerArguments.package=dev.musaed.app)
if [ -n "${TEST_CLASS:-}" ]; then
  # A dispatched run can narrow to one class; the package selection stays the default so an
  # ordinary run still picks up every class.
  SELECTION=(-Pandroid.testInstrumentationRunnerArguments.class="${TEST_CLASS}")
fi

adb logcat -b main -G 16M || true
adb logcat -b main -c || true

ARGS=(connectedDebugAndroidTest --no-daemon --stacktrace
  "${VERSION_ARGS[@]}"
  "${SELECTION[@]}"
  "${LIVE_ARGS[@]}"
  # Leave the app installed after the run. Gradle uninstalls it when the tests finish, and
  # uninstalling deletes the app's external files: the tour's pictures and the live turn's
  # workbook were written to the device, then wiped a second later, so the pull below found an
  # empty directory every time and no failed run ever came with a picture.
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true
  -Pandroid.testInstrumentationRunnerArguments.timeout_msec=${TEST_TIMEOUT_MSEC:-300000}
  -Pandroid.testInstrumentationRunnerArguments.numShards=${NUM_SHARDS}
  -Pandroid.testInstrumentationRunnerArguments.shardIndex=${SHARD_INDEX})

LOG=$(mktemp)
./gradlew "${ARGS[@]}" --offline 2>&1 | tee "$LOG"
STATUS=${PIPESTATUS[0]}

if [ "$STATUS" -ne 0 ] && grep -qiE "offline mode|No cached version|could not resolve|was not found in any of the following sources" "$LOG"; then
  echo "::warning::The offline run needed something that was not cached; running online once"
  bash .github/scripts/gradle-retry.sh ./gradlew "${ARGS[@]}"
  STATUS=$?
fi

if [ "$STATUS" -ne 0 ] && grep -qE "429 Too Many Requests|Could not GET" "$LOG"; then
  echo "::error::The suite failed while downloading dependencies, not in a test."
fi

# Pictures of what the tests saw, when this shard ran the tour, and whatever the live turn wrote.
# Say what came back: a pull that quietly failed left a failed tour and a failed live run with no
# picture at all, and a picture is worth most exactly then.
# On API 30 the shell cannot read another app's external files directory ("Permission denied"),
# and the app writes its pictures and its workbook into its internal files directory anyway, so
# they are streamed out as the app's own uid with run-as and untarred here.
for dir in screenshots exports; do
  mkdir -p "./$dir"
  archive=$(mktemp)
  # One missing directory must not block the other. Keep adb/tar errors in the emulator log.
  if adb exec-out run-as dev.musaed.app tar -cf - -C files "$dir" > "$archive"; then
    tar -xf "$archive" || echo "::warning::Could not extract app-private $dir"
  else
    echo "::warning::Could not pull app-private $dir"
  fi
  rm -f "$archive"
done
# Recover the synthetic test's evidence even if Gradle already cleaned up app files.
# Reconstruct only whole files; a truncated log must not produce a plausible partial workbook.
adb logcat -b main -d -v raw -s MusaedExport:I > finance-evidence.log || true
python3 - finance-evidence.log <<'PYEOF'
import base64, collections, pathlib, re, sys

parts = collections.defaultdict(dict)
allowed = re.compile(r"(?:0[0-6][a-z]?-|picker-failure-|finance-combined-verified)[a-zA-Z0-9._-]*")
for line in pathlib.Path(sys.argv[1]).read_text().splitlines():
    fields = line.split()
    if len(fields) != 4 or not allowed.fullmatch(fields[1]) or not fields[2].isdigit():
        continue
    kind, name, index, value = fields
    part = int(index)
    if kind == "PART":
        try:
            parts[name][part] = base64.b64decode(value, validate=True)
        except ValueError:
            continue
    elif kind == "DONE" and value.isdigit():
        chunks = parts.pop(name, {})
        if len(chunks) == part and all(i in chunks for i in range(part)):
            data = b"".join(chunks[i] for i in range(part))
            if len(data) == int(value):
                pathlib.Path("exports", name).write_bytes(data)
                continue
        print(f"::warning::Incomplete evidence in log: {name}")
PYEOF
for dir in screenshots exports; do
  echo "$dir: $(find "./$dir" -type f | wc -l) file(s)"
done
adb logcat -d -v time -s MusaedShots:V MusaedUi:V MusaedScan:V | tail -300 || true
# Whatever the test framework itself photographed, on a failed test.
adb pull /sdcard/Android/media/dev.musaed.app/additional_test_output ./additional_test_output 2>&1 | tail -2 || true
echo "additional_test_output: $(find ./additional_test_output -type f 2>/dev/null | wc -l) file(s)"

exit "$STATUS"
