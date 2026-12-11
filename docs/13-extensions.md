# 13 — Importing components from GitHub

A component is a folder in a GitHub repository that the app can read as data: a skill, a plugin
whose tools are HTTP request templates, or an MCP connector. Importing it means reading it over
the GitHub API, showing what it is and what it would write, and only then writing it.

Nothing from a repository is ever executed. The app has no interpreter, no shell and no
WebView for component code, so "the repo contains code" is a refusal, not a runtime.

This is section 5.2, 5.3 and 5.10 of the platform plan, implemented as far as P0 goes. Where the
plan and the code differ, the code is listed at the bottom.

## The lifecycle

| Step | Where it lives |
| --- | --- |
| 1. Paste a link, parse it locally, one call to check the repo | `data/extensions/ExtensionUrl.kt`, `ExtensionInstaller.analyse` |
| 2. Fetch the tree in one call, filter the files that matter | `GitHubClient.tree`, `ComponentClassifier` |
| 3. Decide the type, check compatibility, resolve dependencies | `ComponentClassifier`, `ManifestParser`, `InstallDiff` |
| 4. Check permissions and risks | `Capabilities`, the warnings and risks on `InstallPlan` |
| 5. Show exactly what would be installed | `ui/extensions/ExtensionImportScreen.kt` |
| 6. Explicit approval | the install button, and a switch per sensitive capability |
| 7. It appears in the library | `ExtensionStore`, `ui/extensions/ExtensionLibraryScreen.kt` |
| 8. Run it | `ExtensionGateway`, `HttpToolRunner`: a plugin's declared tools are callable from the chat |
| 9. Update, roll back, disable, uninstall | `ExtensionStore`, `ExtensionLibraryScreen` |

All nine steps are in place for the component types the app can run. What is not supported is
listed at the bottom rather than implied.

## What a repository can be

| Found | Result |
| --- | --- |
| `SKILL.md` | a skill, runtime `prompt`: the body is context, the resources are read on request |
| `musaed.extension.json` (or `addon.json`) | whatever the manifest declares, validated field by field |
| `mcp.json` with a remote `url` | a connector, runtime `mcp`: the app is a JSON-RPC client and the server runs at its provider |
| `.claude-plugin/plugin.json` | a Claude plugin: every SKILL.md under it, its references, and the MCP servers `.mcp.json` pre-configures |
| `openapi.json` | a plugin, runtime `http`: request templates executed by the app inside the declared hosts |
| Any code file (`.py`, `.js`, `.kt`, `.sh`, `.jar`, `package.json`, `build.gradle`, …) with no manifest | refused, with the closest supported alternative |
| A skill or manifest next to scripts | refused: the app will not install half a component and silently skip the part that needs an interpreter |
| A local MCP server (`command` instead of `url`) | refused: it needs a process, and Android is not running one from a repository |
| Nothing recognisable | refused, and says which files it looked for |
| A repository root holding many components | refused as a single component, but names the folders that can be imported, with a ready link to the first |

## Claude plugins

A Claude plugin is a folder with `.claude-plugin/plugin.json`, skills under `skills/`, and
optionally `.mcp.json` and `CONNECTORS.md`. It is imported as one component:

- **No root `SKILL.md` or `addon.json` is required.** The plugin manifest is enough, and it can
  sit at the repository root or in a subfolder (`.../tree/main/finance`).
- **Every `SKILL.md` is found, at any depth.** Each skill keeps its own folder, and the files in
  that folder (references, templates, assets) stay with it, so the structure on the device is the
  structure in the repository and a skill's references are not pooled with another's.
- **`.mcp.json` becomes the connector list.** A server with a `url` becomes a declared connector
  and a `net.host:` capability; a server with an empty `url` is shown as declared but not
  configured, and is never installed as a working connector. `CONNECTORS.md` is installed as
  documentation. Its table describes categories, not endpoints, so nothing is guessed from it.
- **A plugin that ships scripts is refused.** Same rule as a skill: the app will not install a
  bundle whose scripts it cannot run, and it says which file it found.
- **The counts on the review screen come from the tree.** Skills, files, total size and
  connectors are counted from what was fetched, never from what `plugin.json` claims.
- The installed skills reach the chat the same way an add-on's do: names and descriptions in the
  catalog, a body loaded when the message names that skill, read from the installed copy on disk.

A repository that holds many plugins (like `anthropics/knowledge-work-plugins`, which has 22)
answers at its root with a picker: every plugin, its name, how many skills and files it holds, and
whether it ships scripts (which makes it unsupported). Picking one analyses that folder, so the
review that follows is a single plugin's files, permissions and risks. Nothing is picked for the
user, and a skill folder inside a plugin is never offered as if it were its own component.

`https://github.com/owner/repo`, `https://github.com/owner/repo.git` and
`https://github.com/owner/repo/` are the same repository; the suffix and the trailing slash are
normalised away before anything is read.

## The manifest

`musaed.extension.json` at the component's folder root. Fields: `manifestVersion`, `id`
(reverse-DNS, lowercase), `name`, `description`, `version` (SemVer), `type`, `runtime`,
`source {repo, path, ref, commit, license}`, `entry {file | endpoint}`, `resources[]`,
`dependencies[]`, `permissions[{cap, reason, scope}]`, `config[]`, `compat {minApp}`,
`integrity {files[{path, sha256}]}`.

Refused with a named field and an Arabic sentence: a manifest version the app does not know, an
id that is not reverse-DNS, a version that is not SemVer, a runtime the type does not have, an
entry the type needs and does not have, a resource path with `..`, a capability that is not in
the app's list, a capability with no stated reason, and a `minApp` newer than the app.

Install state is deliberately not in the manifest. The manifest has to keep matching the
repository so it can be hashed and compared; what is installed, enabled and granted belongs to
the user and lives in the install record.

## Capabilities

The closed list the app understands, with the app's own meaning shown next to the author's
reason:

| Capability | What it reaches |
| --- | --- |
| `fs.read.project` | reads files in your projects |
| `fs.write.project` | writes or edits files in your projects |
| `fs.read.attachments` | reads attachments you sent in the conversation |
| `ai.call` | sends a model request, which spends your key's credit |
| `net.host:<host>` | calls that host |
| `secret.use:<name>` | uses the stored secret with that name |
| `tool.call:<id>` | calls another tool |

An unknown capability is a refusal, not a warning: a component cannot arrive asking for something
the app cannot explain. Writing, network, secrets and other tools are asked one by one, and a
capability the user turns off installs the component limited, which the record shows.

## Trust

`verified` is derived from a publisher list that ships inside the APK (`TrustPolicy`), on every
read, at install time, and at the badge itself. A manifest writing `"verified": true`, or a hand
edited `addons.json`, or an install record claiming it, all produce a component that is not
verified. The badge means "the publisher is in the app's list", and the screen says that in the
same breath, because a badge without that sentence overclaims.

Every other component is community: installable, labelled, data only. There is no signature
verification in this slice, and the review screen says so instead of implying one.

## Files on disk

```
files/extensions.json          install records (id, version, commit, granted capabilities)
files/install-audit.json       one line per install, update, enable, disable, rollback, uninstall
files/ext/<id>/<version>/…     the component's own files, exactly as reviewed
```

The component's files never go into `SharedPreferences`, so an uninstall deletes its folder and
its record and cannot take an app setting with it. The previous two versions are kept, which is
what a rollback without a network call needs.

## Running a component's tools

A plugin declares its tools in the manifest: name, description, sensitivity, and an HTTP request
template (`method`, `path` with `{arg}` placeholders, `headers`, `body`) plus the response fields
to keep. The app builds and sends that request itself. The component still never executes.

- **One way in.** The gateway exposes each tool as `<component>__<tool>`, the same namespaced
  shape a connector uses, so the approval sheet, the per-tool policy and the audit log are the
  existing ones. There is no second path to a tool call.
- **Enable/disable is the whole switch.** A disabled component's tools are not in the list the
  model is given, so it cannot call them.
- **Three checks before a request leaves the device:** the host is one the user granted
  (`net.host:`), every `${secret.name}` the tool needs exists, and every `{arg}` is present. A
  missing one is an error the model is told about, not a request with a blank in it.
- **A declared sensitivity is a claim.** `read` does not stop the question: a tool whose name
  looks like a write still asks, exactly as a connector's `readOnlyHint` does.
- **Secrets** live in the same Keystore-encrypted settings blob as the API keys, are entered once
  in the component's screen, and are never shown again or written to a log.

## What this slice does not do

- `openapi.yaml` is refused: the app has no YAML parser, so only `openapi.json` is read.
- `type: code` with `runtime: wasm` is refused. There is no wasm runtime in the app.
- No signature verification. Integrity is the SHA-256 the app computes itself, compared with the
  manifest when the manifest declares one.
- A repository tree GitHub marks as truncated is refused rather than imported half-read.
- A plugin tool runs only against the single endpoint its manifest declared; there is no
  multi-step workflow engine and no wasm runtime, so `type: workflow` and `type: code` are
  refused at import.
