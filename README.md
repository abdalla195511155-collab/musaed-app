# Cloud-Ai2 — Musaed (مساعد)

An Android AI agent that runs on your own API keys, keeps every conversation on the device, and can actually do things: skills it loads only when needed, add-ons installed straight from a GitHub repo, MCP connectors with a real tool-calling loop, and an approval step before anything is written.

Arabic-first interface (RTL), light theme, one accent colour. No account, no backend, no telemetry.

## What is in this repo

| Path | What it is |
| --- | --- |
| `docs/00-product.md` | What the app is, who it is for, what it deliberately is not |
| `docs/01-architecture.md` | Layers, packages, the agent loop, build setup |
| `docs/02-screens.md` | Every screen and what it does |
| `docs/03-data-model.md` | Room entities, settings, secret references |
| `docs/04-providers.md` | Provider adapters, key pool, failover rules |
| `docs/05-skills.md` | Skill format and the three levels of loading |
| `docs/06-add-ons.md` | Add-on manifest, install from GitHub, trust model |
| `docs/07-connectors.md` | MCP client, tool loop, approval gate, audit log |
| `docs/08-attachments.md` | Any file format: the ingest and extraction pipeline |
| `docs/09-security.md` | Where secrets live, what is never logged, threat notes |
| `docs/10-roadmap.md` | Five phases, what ships first, definition of done |
| `docs/11-decisions.md` | The decision log, with the reason each one was made |
| `docs/12-build-and-ci.md` | Gradle, GitHub Actions, how an APK gets built |
| `docs/13-extensions.md` | Importing skills, plugins and connectors from GitHub: the lifecycle, the manifest, capabilities, trust |

## Build

```bash
./gradlew testDebugUnitTest assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. CI runs the same two tasks on every push; a failing test fails the job and no APK artifact is produced. See `docs/12-build-and-ci.md`.

## Status

Design and plan only. No app code is in this repo yet; the screens in the design page are renders, not a running build.

التصميم والشاشات بالعربي هنا: https://files.instinct.com/ul90dm5yrlb2

## Source code

The Android app itself now lives in this repo, built and tested on every push and pull request by
`.github/workflows/android.yml`: JVM unit tests first, then a debug APK uploaded as a run artifact.

| Path | What it is |
| --- | --- |
| `app/` | The application module (Kotlin, Jetpack Compose, no backend) |
| `app/README.md` | What the app does today, and what it deliberately does not do |
| `gradle/`, `gradlew` | The Gradle wrapper CI uses |
| `.github/workflows/android.yml` | Unit tests, debug APK, artifact upload |

Local build: `./gradlew testDebugUnitTest assembleDebug` (JDK 17, Android SDK 35).
