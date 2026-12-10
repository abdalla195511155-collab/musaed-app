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
name: android
on:
  push:
    branches: [main]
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
      - uses: gradle/actions/setup-gradle@v4
      - name: Unit tests
        run: ./gradlew testDebugUnitTest
      - name: Test report
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: test-report
          path: app/build/reports/tests/testDebugUnitTest
      - name: Debug APK
        run: ./gradlew assembleDebug
      - uses: actions/upload-artifact@v4
        with:
          name: app-debug
          path: app/build/outputs/apk/debug/app-debug.apk
```

Order matters: **tests run before the APK step**, so a failing test fails the job and no artifact is produced. The test report uploads even on failure, so a red run still says which test broke.

## Tests

JVM unit tests only in CI; no emulator, so a green run means "compiles and the logic holds", not "runs on a device".

| Suite | Covers |
| --- | --- |
| `SseParserTest` | OpenAI and Anthropic stream events, split chunks, malformed lines |
| `FailoverTest` | The decision table in `04-providers.md`, including mid-stream failure |
| `SkillRouterTest` | Explicit and implicit selection, collisions, disabled skills |
| `AddOnManifestTest` | Valid, missing and malformed manifests, size caps |
| `McpJsonRpcTest` | Request framing, pagination, error mapping |
| `ToolDecisionTest` | Read/write decision table, policies, write-name list |
| `ApprovalTest` | State machine: pending, allowed once, always, denied, timeout |
| `AttachmentSniffTest` | Type detection from bytes, extraction fixtures |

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
