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
| 8. Run it | not in this slice: the component is stored, listed and manageable, and its tools are not yet exposed to the model |
| 9. Update, roll back, disable, uninstall | `ExtensionStore`, `ExtensionLibraryScreen` |

Steps 1 to 7 and 9 are done. Step 8 is the next slice, and the PR says so rather than pretending.

## What a repository can be

| Found | Result |
| --- | --- |
| `SKILL.md` | a skill, runtime `prompt`: the body is context, the resources are read on request |
| `musaed.extension.json` (or `addon.json`) | whatever the manifest declares, validated field by field |
| `mcp.json` with a remote `url` | a connector, runtime `mcp`: the app is a JSON-RPC client and the server runs at its provider |
| `openapi.json` | a plugin, runtime `http`: request templates executed by the app inside the declared hosts |
| Any code file (`.py`, `.js`, `.kt`, `.sh`, `.jar`, `package.json`, `build.gradle`, …) with no manifest | refused, with the closest supported alternative |
| A skill or manifest next to scripts | refused: the app will not install half a component and silently skip the part that needs an interpreter |
| A local MCP server (`command` instead of `url`) | refused: it needs a process, and Android is not running one from a repository |
| Nothing recognisable | refused, and says which files it looked for |
| A repository root holding many components | refused as a single component, but names the folders that can be imported, with a ready link to the first |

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

## What this slice does not do

- **The model cannot call a component's tools yet.** Step 8 is the next slice. The import, review,
  store, library and trust work stand on their own; the tool gateway is not half-wired.
- `openapi.yaml` is refused: the app has no YAML parser, so only `openapi.json` is read.
- `type: code` with `runtime: wasm` is refused. There is no wasm runtime in the app.
- No signature verification. Integrity is the SHA-256 the app computes itself, compared with the
  manifest when the manifest declares one.
- A repository tree GitHub marks as truncated is refused rather than imported half-read.
