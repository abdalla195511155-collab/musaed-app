# مساعد (Musaed)

An Android AI agent that runs on the phone. You bring an API key, the app talks to that
provider directly, reads the files you give it, and can use tools from MCP connectors you
install — with your approval.

Package: `dev.musaed.app` · minSdk 26 · targetSdk 35 · Kotlin 2.0 · Jetpack Compose (Material 3)
· no Hilt, no analytics, no tracking, nothing phoned home.

## What it does today

- **Chat with streaming answers** over two wire protocols, chosen per key:
  OpenAI-compatible (`/v1/chat/completions`) and Anthropic Messages (`/v1/messages`).
- **Multiple keys with automatic failover.** Keys are ordered, the composer picks which one
  answers first, and a key that fails before producing text hands over to the next one with the
  switch written into the transcript. Each key keeps a health state (شغال / محدود / مرفوض).
- **Skills** from local `SKILL.md` folders, and add-ons installed from a GitHub repo. Two layers:
  a catalogue of names and one-liners always in the system prompt, full bodies only for skills
  that match the message or are invoked with `/`.
- **Add-ons** installed from a public GitHub repo: manifest + `SKILL.md` files read over the
  GitHub API, previewed before install, pinned to the commit they came from, stored on the phone.
  They are data files; no code from an add-on is ever executed.
- **Connectors over MCP** (Streamable HTTP, protocol 2025-06-18): add a server by URL with an
  optional bearer token, test the connection, see the tool list tagged read or write, and set a
  policy per tool: ask, allow, block.
- **Tool approval inline in the conversation**: allow once, always allow this tool, or deny. The
  turn is suspended until you answer, and a deny is reported back to the model as a tool error.
- **Tool audit log**: every call recorded with connector, tool, arguments, result, decision and
  duration, shown per connector.
- **Attachments of any type**: images go to vision models, text and code are read as text,
  PDF/DOCX/XLSX/PPTX are extracted on the device, anything else is named explicitly as "contents
  not read" rather than silently dropped.
- **Projects** that carry standing instructions into every chat inside them, and **artifacts**:
  any code block can be saved to the phone, filtered by kind, opened and copied.
- **Markdown** answers: headings, lists, quotes, fenced code with copy and save.
- **Arabic-first, right-to-left** interface with its own palette, and a light/dark/system setting.
- **Secrets** encrypted with Android Keystore AES-256-GCM, with migration from older plaintext
  storage and a fallback that never loses a key.
- **Crash handling**: an uncaught error writes a report and shows a readable screen with a copy
  button instead of the system dialog. The screen runs in its own process so it survives the
  crash, and the handler is installed before the app builds its own state, so a failure during
  startup is reported rather than closing on every launch.
- **Plain HTTP is allowed on purpose**, because a model server or connector on the LAN often has
  no TLS. When the URL is `http` on a host that is not the LAN or localhost, the key editor and
  the connector screens say so in one line, since anything sent over it, the API key included,
  can be read on the network.
- **Deleting is confirmed**: a chat, a project or a saved artifact asks first and names what is
  about to go.

## Screens

Onboarding (theme, language note, privacy) · chat home with the large composer · conversation with
inline tool approval, tool results, code blocks and the verify-with-another-provider action ·
drawer with search, new chat, projects, artifacts, explore, add-ons, recents and the account row ·
add-ons with All / Skills / Connectors tabs, search, install-from-GitHub preview · add-on detail
with pinned commit and enable/remove · local skills · connector setup with connection test and a
per-tool ask / allow / block list · projects list and project detail · artifacts list and viewer ·
explore · settings grouped as keys and model, appearance and language, data and privacy · account
sheet.

## Build

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk      # platform 35, build-tools 35.0.0
./gradlew testDebugUnitTest assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`. `lintVitalRelease` runs clean.
The unit tests include the streaming client against a local HTTP server (text deltas, tool calls
stitched from fragments, provider errors, both wire protocols), so the request and response path
is covered, not only the request bodies.
CI (`.github/workflows/android.yml`) runs the unit tests first and only uploads the APK artifact
if they pass.

## Honest limits

- Connectors that need OAuth do not work yet; URL + bearer token only.
- Token counts and costs are estimates from text length, not provider billing.
- Add-on installs are pinned to a commit but there is no update checker yet.
- No device or emulator was available while building this, so the app is verified by
  compilation, 105 unit tests, and a JVM render harness that draws the real screens at phone size
  for a visual check. It has not been run on hardware.
- A picture attached in an earlier session cannot be re-sent or re-saved after a restart: the
  saved transcript keeps its name and size but not the bytes, so a chat with photos stays small.
