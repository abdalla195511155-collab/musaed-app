# 06 — Add-ons installed from GitHub

An add-on is a GitHub repository with a manifest. Installing it means reading files over the GitHub API and storing them on the device. Nothing is executed.

## Manifest

`addon.json` at the repo root:

```json
{
  "name": "pdf-tools",
  "version": "1.4.0",
  "description": "Extract, split and summarise documents",
  "author": "musaed",
  "skills": ["skills/pdf-extract", "skills/split"],
  "connectors": ["mcp.json"]
}
```

- `skills` are folder paths that each contain a `SKILL.md`.
- `connectors` are paths to MCP server descriptors: `{"name": "...", "url": "...", "transport": "http"}`. A connector from an add-on arrives **disabled** and its tools default to `ASK`.

## Install flow

1. User pastes `owner/repo` or a GitHub URL.
2. Resolve the default branch and the head commit; **pin the commit SHA**.
3. Fetch `addon.json` through the contents API. Missing or malformed: stop with a readable error.
4. Fetch each skill's `SKILL.md` and the connector descriptors, with a size cap of 256 KB per file and 40 files per add-on.
5. Store the manifest, the files and the commit SHA; show the add-on as installed and enabled.
6. Write nothing back to GitHub. No token is required for public repos, and v1 does not support private ones.

## Update

An installed add-on shows its pinned commit. "Check for updates" compares the repo head to the pinned SHA and offers the diff of versions, not of files. Updating re-pins. There is no auto-update: a skill that changes silently is a behaviour change the user did not ask for.

## Trust

- **Verified** means the repo is in the app's own allowlist, shipped with the APK (`musaed/addons` and a short list of known publishers). It is a label about the publisher, not a security audit, and the UI says so on the detail screen.
- Everything else is community: installable, clearly labelled, with the read-only guarantee below.
- **No code execution.** No JS, no shell, no Gradle, no downloaded binaries. A repo that ships code installs only its markdown and JSON.
- Connectors from add-ons cannot be enabled without the user opening the connector screen and testing it once.

## Removal

Removing an add-on deletes its skills, its connectors, their secrets and their `ToolPolicy` rows. The confirmation names exactly what will be removed, because a connector carries credentials the user may want to keep.

## Explore (beta)

Explore lists a curated set of public repos with their stars and last commit, fetched live and cached for a day. Install from Explore is the same flow. The tab is labelled beta because the list is not a security review.

## Failure modes and what the UI says

| Case | Message |
| --- | --- |
| Repo not found or private | "الريبو مش موجود أو خاص" |
| No `addon.json` | "مفيش ملف addon.json في الريبو" |
| Manifest invalid | Names the missing field |
| File too large | Names the file and the cap |
| GitHub rate limited | Shows the reset time and offers retry |
