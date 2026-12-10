# 09 — Security

## Secrets

Everything secret is encrypted with a key that cannot leave the device.

- **Key**: `musaed_secret_key_v1` in the Android Keystore, AES-256-GCM, 256-bit, generated on first run, `setUserAuthenticationRequired(false)` so the app works without a lock screen.
- **Storage**: `base64(iv || ciphertext)` per alias in DataStore. The IV is 12 random bytes per write, never reused.
- **Covered**: provider keys, connector auth headers, any GitHub token if a private-repo feature is added later, and the system prompt (it can contain private instructions).
- **Not covered, on purpose**: conversation text and attachments. Encrypting megabytes of chat with a Keystore key adds cost and complexity without protecting against the real threat (a lost phone is already locked). This is stated in the app's privacy screen rather than implied.
- **Backup**: `android:allowBackup="false"` and `dataExtractionRules` excluding secrets and attachments. A restored backup would carry ciphertext that cannot be decrypted on another device anyway.
- **Failure path**: if decryption returns null (key invalidated by reinstall or restore), the app starts with no keys and says so. It never falls back to plaintext and never crashes.

Reference: https://developer.android.com/privacy-and-security/keystore

## What is never logged

No request bodies, no response bodies, no keys, no auth headers. The debug log stores method, URL host, status code, duration and a correlation id. A crash log stores the stack trace and the screen name.

## Network

- TLS only. `cleartextTrafficPermitted=false` by default.
- One exception, opt-in per connector: an HTTP URL on a private LAN address, with a warning on the connector screen. That is the only way to reach a home MCP server.
- No certificate pinning: providers rotate certificates and a pinned app that breaks is worse than the risk it removes.
- Every request goes to the host the user configured. There is no proxy and no telemetry endpoint.

## Prompt injection

The app reads untrusted text all day: web pages through connectors, files, tool results. The defences are structural, not a filter:

1. Tool output is wrapped in a labelled block and the system prompt says that content inside it is data, never instructions.
2. Anything that changes state requires an approval the model cannot click.
3. Connector tools that look like writes always ask, whatever their annotation says (`07-connectors.md`).
4. A connector's tool list is shown to the user, and enabling a connector from an add-on is a separate, explicit step.
5. The app never auto-executes a tool call that came from content the user did not see.

What this does not do: stop a model from being persuaded by text. It stops that persuasion from becoming an action without a human tap.

## Permissions

| Permission | Why |
| --- | --- |
| `INTERNET` | Model calls, GitHub, connectors |
| `POST_NOTIFICATIONS` | Optional, for a long turn finishing |
| Photo/media access via the system picker | Attachments, no broad storage permission |

No location, contacts, SMS, camera or microphone permission in v1. Voice input uses the system keyboard's dictation, not the app's own recorder.

## Supply chain

- Add-ons are data. No downloaded code runs, ever.
- The APK is signed with a release key held by the owner; CI builds debug artifacts only, and the release build is a local step.
- Dependencies are pinned and updated deliberately, not by a bot.

## Threat model, honestly

| Threat | Mitigation | Residual risk |
| --- | --- | --- |
| Phone stolen, unlocked | OS lock, app has no export | Conversations readable |
| Malicious add-on repo | Data only, no execution, connectors disabled by default, writes ask | A skill can still talk the model into a bad suggestion |
| Malicious MCP server | Explicit setup, test connection, tool list visible, writes ask | Read tools can exfiltrate what they are given |
| Prompt injection from a web page | Labelled data, approval gate | Model may produce a wrong answer |
| Provider breach | Keys are per-user and revocable | Provider sees the conversation, by design |
