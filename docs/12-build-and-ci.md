# 12 — Build and CI

## Local

```bash
./gradlew testDebugUnitTest assembleDebug
```

- JDK 17, Android SDK with `compileSdk 35`.
- Output: `app/build/outputs/apk/debug/app-debug.apk`.
- Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`, or copy the APK to the phone and open it (allow install from unknown sources for the file manager).

## Gradle setup

```
android {
    namespace = "dev.musaed.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.musaed.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
    buildTypes {
        debug   { applicationIdSuffix = ".debug" }
        release { isMinifyEnabled = true; isShrinkResources = true }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
```

Versions live in `gradle/libs.versions.toml` (version catalog), not in build files.

## GitHub Actions

`.github/workflows/android.yml`:

```yaml
name: Android build and tests
on:
  push:
    branches: [ main, master ]
  pull_request:
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: android-actions/setup-android@v3
        with:
          packages: 'platform-tools platforms;android-35 build-tools;35.0.0'
      - uses: gradle/actions/setup-gradle@v4
      - name: Unit tests
        run: ./gradlew testDebugUnitTest --no-daemon --stacktrace
      - name: Upload test report
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: unit-test-report
          path: app/build/reports/tests/testDebugUnitTest
          if-no-files-found: ignore
      - name: Build debug APK
        run: ./gradlew assembleDebug --no-daemon --stacktrace
      - name: Upload debug APK
        uses: actions/upload-artifact@v4
        with:
          name: musaed-debug-apk
          path: app/build/outputs/apk/debug/*.apk
          if-no-files-found: error
```

Order matters: **tests run before the APK step**, so a failing test fails the job and no artifact is produced. The test report uploads even on failure, so a red run still says which test broke.

## Tests

JVM unit tests only in CI; no emulator, so a green run means "compiles and the logic holds", not "runs on a device".

| Suite | Covers |
| --- | --- |
| `StreamParseTest` | OpenAI and Anthropic stream events, stitched tool calls, request paths and headers, 401, in-stream provider errors (MockWebServer) |
| `WireBodyTest` | Both request shapes: messages, tool declarations, tool turns, labelled `<tool_output>` results, attachment blocks |
| `ErrorTextTest` / `FailoverTextTest` | The technical-to-Arabic mapping, and the one line a failed turn leaves when several keys were tried |
| `KeyOrderTest` | Active key first, cooled-down key skipped, expired cooldown eligible, all-cooled fallback |
| `ToolPolicyTest` / `ToolBridgeTest` | Read/write decision table, write-name list, policies, name namespacing |
| `ApprovalPreviewTest` | The dry-run preview on the approval card |
| `McpParsingTest` / `McpPaginationTest` | JSON-RPC framing, pagination, error mapping |
| `AddOnParsingTest` / `GitHubClientTest` / `GitHubTextTest` | Manifest parsing, GitHub contents and repo calls, base64 decode, Arabic error text |
| `SkillFolderTest` / `SkillFilesTest` / `SkillMentionTest` | Bundled skill discovery, reference-file reading with path escape refused, explicit mention |
| `AttachmentParsingTest` | Type detection from bytes and extraction |
| `SettingsSerializationTest` / `JsonFileTest` / `DiskCopyTest` | Encrypted settings round-trip, atomic writes with `.bak`, transcript copy without image bytes |
| `DiagnosticsTest` / `CrossCheckTest` / `NetSafetyTest` / `ArabicDateTest` / `UpdateCheckTest` | Report contents, cross-provider number diffing, public http warning, dates, add-on update comparison |

The Keystore path cannot be tested off-device. It is covered by a manual checklist on a real phone: save a key, force-stop, reopen, confirm the key still works, then wipe app data and confirm the app starts clean instead of crashing.

## Release

Release builds are local, signed with a key the owner keeps. CI never holds the release keystore. Version scheme: `versionCode` increments by 1 per release, `versionName` is `major.minor.patch`.

## Repository layout

```
.
├── README.md
├── docs/            (these files)
├── .github/workflows/android.yml
├── gradle/libs.versions.toml
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/java/dev/musaed/app/{ui,domain,data,core}
│       ├── main/assets/skills/          built-in SKILL.md files
│       └── test/java/dev/musaed/app/    JVM tests
└── settings.gradle.kts
```
