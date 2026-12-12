# Claude conformance

One row per behaviour of Claude's add-on handling: what Claude does, what Musaed does, where it
lives in our code, and the file in the reference repository that demonstrates it. Built from a
read of `anthropics/knowledge-work-plugins` at `main` and Anthropic's own plugin and skill
documentation, not from a list of bugs.

Status is one of:

- **matching** - the behaviour is the same, and a test says so.
- **different** - Musaed does something else, with the reason. Some of these are ours by choice and
  are not going to change; the reason says which.
- **missing** - Claude does it and Musaed does not.

Reference files are named relative to the plugin they belong to, in
`anthropics/knowledge-work-plugins`. "Docs" means the Claude Code documentation page named in the
row.

## Manifest and packaging

| Behaviour | Claude | Musaed | Our code | Reference | Status |
| --- | --- | --- | --- | --- | --- |
| A plugin is a folder with `.claude-plugin/plugin.json` | The manifest names the plugin; it is optional when the standard layout is present | The manifest is how a plugin root is found at all | `ClaudePlugin.kt:93`, `pluginRoots` | `finance/.claude-plugin/plugin.json` | different - a folder with `skills/` and no manifest is not offered as a plugin |
| `name`, `version`, `description`, `author` | Read and shown | Read and shown | `ClaudePlugin.kt:93-115`, `ExtensionInstaller.kt:382` | `finance/.claude-plugin/plugin.json` | matching |
| `homepage`, `keywords` | Shown in the plugin's details | Parsed, carried on the plan and the installed record, and shown on the review screen and in the library | `ClaudePlugin.kt:17-26`, `InstallPlan.kt:52-60`, `ExtensionStore.kt:42-56`, `ExtensionLibraryScreen.kt:278-280` | `finance/.claude-plugin/plugin.json` | matching - `DisplayNameTest` |
| `license` | Shown | Read, and a missing one is a warning on the review screen | `ExtensionInstaller.kt:226`, `:382` | `finance/LICENSE` | matching |
| `displayName` | Shown instead of the name | Read from the manifest and shown in the library and on the review screen; the folder name stays the identity, because every installed path starts with it | `ClaudePlugin.kt:17-26, 122-131`, `ExtensionStore.kt:42-52`, `ExtensionLibraryScreen.kt:267` | Docs, plugin manifest reference | matching - `DisplayNameTest` |
| Component paths declared in the manifest (`skills`, `commands`, `agents`, `hooks`, `mcpServers`, `lspServers`, `outputStyles`) | A component can live outside its default folder | `skills`, `commands`, `agents`, `hooks` and `mcpServers` are read as paths, relative to the plugin and clamped to the repository; `lspServers` and `outputStyles` are not | `ClaudePlugin.kt:17-40, 145-200, 215-265` | Docs, plugin manifest reference | different - the five that carry skills, commands and servers are done; the two that need runtimes this app does not have are not |
| Inline component definitions in the manifest | A command or agent can be defined in `plugin.json` | Counted, and named on the review with the files, so the count of what will not run is not understated; they are not run here either | `ClaudePlugin.kt:17-45, 145-165`, `ExtensionInstaller.kt:394-410` | Docs, plugin manifest reference | different - counted and said, not run |
| `userConfig` (values the user is prompted for) | Prompted at install, substituted into `${user_config.KEY}` | The manifest's fields are read in order and named on the review before the install, with a default where the plugin declared one; `${user_config.KEY}` is replaced by that default, and a field with none is said to be not set rather than left as a placeholder. Nothing collects a value from the person yet, so a plugin that needs one runs without it | `ClaudePlugin.kt:45-61, 181`, `InstallPlan.kt:57-58, 186-193`, `ExtensionStore.kt:48-49`, `ExtensionInstaller.kt:419`, `ExtensionSkills.kt:27, 53-66, 250-253`, `ExtensionImportScreen.kt:439` | Docs, plugin manifest reference | different - read, named, defaulted and substituted; no screen asks for the value |
| `${CLAUDE_PLUGIN_ROOT}` in paths and configs | Substituted | Substituted in the text a skill hands the model, with the component's own folder, so a path built from it points at the installed copy | `ExtensionSkills.kt:27, 73-78, 256` | Docs, plugin manifest reference | different - done for file text (`PluginRootSubstitutionTest`), not for connector configuration |
| `dependencies` between plugins | Installed as a dependency | Read in all three declared shapes (bare name, `name@marketplace`, object with marketplace and version) and named on the review against what is installed here, with a missing one said to break the plugin. Not installed automatically: this app installs one tree at a time and has no marketplace | `ClaudePlugin.kt:45-70, 200-225`, `InstallPlan.kt:58-59, 195-210`, `ExtensionInstaller.kt:420`, `ExtensionImportScreen.kt:443` | Docs, plugin manifest reference | different - read and said before the install, not installed for you |
| `defaultEnabled` | Installs enabled or disabled as declared | A new install follows the manifest; a reinstall keeps the user's choice; and a disabled component's skills are absent from the model's catalog, so disabled is a state and not a label | `ClaudePlugin.kt:17-32`, `InstallPlan.kt:52-62`, `ExtensionStore.kt:196-215` | Docs, plugin manifest reference | matching - `DefaultEnabledTest` |
| Unrecognized top-level keys | Stripped, and `claude plugin validate` warns | Ignored silently (`ignoreUnknownKeys`) | `ClaudePlugin.kt:88` | Docs, plugin manifest reference | different - no warning reaches the user |
| Path containment | A path outside the plugin root is an error | Reads are contained to the installed copy | `ExtensionStore.kt:163-171` | Docs, plugin manifest reference | matching |

## Marketplace and install

| Behaviour | Claude | Musaed | Our code | Reference | Status |
| --- | --- | --- | --- | --- | --- |
| `.claude-plugin/marketplace.json` as a catalog | Added once, then plugins install by name | Read when a repository root is pasted: its entries become the picker, with the display name and description the repository intends, the folder each one lives in, and the ones whose files are in another repository at a pinned sha named as such and not offered. Counts still come from the tree, because the tree is what would be fetched. There is no "add a marketplace" step and no install by name | `ClaudePlugin.kt:120-160, 380-440`, `ExtensionInstaller.kt:64-71`, `ExtensionImportScreen.kt:400-420` | `.claude-plugin/marketplace.json` | different - read as the catalog for a pasted repo, not a marketplace you add |
| `plugin@marketplace` install | The install unit | `plugin@owner/repo` is accepted as the install unit: the repository half is where the catalog is read, the plugin half is resolved in that catalog, and the three answers are given plainly - install that folder, its files are in another repository at a pinned sha, or no such name with the names that do exist listed. Claude names a marketplace it added; this app has no marketplace list, so the repository has to be named | `ExtensionUrl.kt:60-80`, `ExtensionInstaller.kt:58-92`, `ClaudePlugin.kt:380-440` | `README.md` install block | different - install by name works against a named repository, not against a marketplace you added once |
| `git-subdir` sources pinned to a sha | Fetched from another repository at that sha | A catalog entry whose source is `git-subdir` is read from the repository it names, at exactly the sha the catalog pins, with the declared subdirectory as the plugin folder. The plan's source and commit are the other repository and that sha, and the picker still says which entries those are | `ClaudePlugin.kt:495-520, 525-545`, `ExtensionInstaller.kt:62-95, 640-660` | `.claude-plugin/marketplace.json` (`noibu`) | matching - `PluginAtMarketplaceTest` (proved on two repositories, `Noibu/ai-plugin` and `acme/audit-plugin`) |
| Install scopes (user, project, local) | Three scopes | One install per app | `ExtensionStore.kt` | Docs, plugins overview | missing - one device, one install |
| Enable and disable | `/plugin` toggle | Toggle on the component screen | `ExtensionStore.setEnabled` | Docs, plugins overview | matching |
| Updates pinned by `version` | A new version is what triggers an update | Pinned by the commit it was installed from; `version` is shown | `InstallRecord.active.commit`, `UpdateCheck` | `finance/.claude-plugin/plugin.json` | different - the commit is the stronger pin, and the app's rule |
| Validation before install | `claude plugin validate` | The app's own manifest checks, and a refusal list | `ManifestParser`, `ExtensionInstaller.kt:62-130` | Docs, plugin manifest reference | different - no Claude-format validator, only what the importer can read |

## Skills

| Behaviour | Claude | Musaed | Our code | Reference | Status |
| --- | --- | --- | --- | --- | --- |
| `skills/<name>/SKILL.md` is a skill | Discovered in the folder | Discovered in the folder | `ClaudePlugin.kt:137-200` | `finance/skills/reconciliation/SKILL.md` | matching |
| Frontmatter `name` and `description` | Shown, and used to decide when to load | Read and shown | `ClaudePlugin.kt:252-262` | `finance/skills/reconciliation/SKILL.md:1-4` | matching |
| A missing description falls back to the first line of the body | Yes | Both: the app's own skills and a plugin's, whose front matter is read and whose body's first real line is used when no description is declared | `SkillsRepository.kt:206-208`, `FrontMatter.kt:60-75`, `ClaudePlugin.kt:255-275` | `finance/skills/reconciliation/SKILL.md` | matching - `FrontMatterTest` |
| `when_to_use` | Appended to the description in the listing | Appended to the skill's line in the model's catalog | `ClaudePlugin.kt:270-280`, `ExtensionSkills.kt:52-75` | Docs, skills frontmatter | matching - `FrontMatterKeysTest` |
| `argument-hint` | Shown during autocomplete | Carried on the skill and shown with it in the `/` menu | `ClaudePlugin.kt:270-280`, `ChatViewModel.kt:290-310` | `finance/skills/reconciliation/SKILL.md:4` | matching - `FrontMatterKeysTest` |
| `user-invocable: false` | Hidden from `/`, still available to the model | Hidden from the `/` menu and from typed tokens, still named in the model's catalog | `ChatViewModel.kt:276-291`, `ClaudePlugin.kt:264-273`, `ChatRepository.kt:276-303` | `partner-built/zoom-plugin/skills/rtms/SKILL.md:4` | matching - `UserInvocableTest`, and the flag is proved on zoom-plugin (`false`), apollo (`true`) and finance (absent) |
| `disable-model-invocation: true` | The model may not invoke it | Kept out of the model's catalog, still offered in the `/` menu | `ClaudePlugin.kt:270-280`, `ExtensionSkills.kt:56-60` | Docs, skills frontmatter | matching - `FrontMatterKeysTest` |
| `context: fork`, `model`, `allowed-tools` | Skill runs in its own context, model and tool set | All three. `model` and `allowed-tools` apply to the turn; a `context: fork` skill is offered as `musaed__run_skill`, and that call runs one nested completion holding only the skill's body and the request, on the skill's model, with no tools, returning one result. Limits, by design: the fork cannot see the conversation unless the request carries what it needs, it cannot fork again (no tools inside it), and its progress is one tool step rather than a stream | `ForkedSkill.kt`, `ClaudePlugin.kt:38-52`, `ChatRepository.kt:495-530, 840-905`, `OpenAiClient.kt:55-72` | Docs, skills frontmatter | matching - `SkillModelToolsTest` and `ForkedSkillTest`, with the three limits stated here rather than left to be discovered |
| Folded and block scalars, lists, nested keys in frontmatter | Full YAML | Folded (`>`) and literal (`|`) block scalars, quoted values, plain multi-line values, lists, and nested keys kept under their parent; a skill with no description is described by the first real line of its body | `FrontMatter.kt`, `ClaudePlugin.kt:250-275` | `partner-built/brand-voice/skills/discover-brand/SKILL.md:3`, `partner-built/zoom-plugin/skills/zoom-mcp/whiteboard/SKILL.md:3`, `partner-built/apollo/skills/prospect/SKILL.md:3` | matching - `FrontMatterTest` |
| Namespacing (`/plugin:skill`) | Every component is namespaced under the plugin | The component-qualified token is accepted everywhere a bare one is, and the `/` menu qualifies a name only when more than one component offers it, so an ordinary name stays what the user types | `SkillSelection.qualified`, `ChatViewModel.kt:275-300`, `ChatRepository.kt:250-285` | Docs, plugins overview | matching - `SkillNamespaceTest`, proved with two components that both ship `reconciliation` |
| Files next to a skill (`references/`, `scripts/`) | Stay with the skill and are readable | Kept with the skill; scripts make the whole plugin uninstallable | `ClaudePlugin.kt:160-186`, `:57` | `bio-research/skills/single-cell-rna-qc/scripts/` | different - code execution is refused on purpose |
| The model chooses a skill from its description | Yes, and reads the body itself | Yes, since the catalog names each skill's file and the prompt says to read it | `ChatRepository.kt:995-1066`, `ExtensionSkills.kt:22`, `SkillsRepository.kt:160` | `finance/skills/reconciliation/SKILL.md` | matching |
| The user can invoke a skill directly | `/skill-name` | `/skill-name` in the composer | `ChatRepository.resolveSkillBlock` | Docs, skills | matching |
| A skill name in ordinary text loads it | No: the model decides | No longer: removed with the description-driven selection | `ChatRepository.kt:1038-1050` | - | matching |
| Name and description are always in context; the body only when used | Yes | Yes. Every list keeps every skill: a budget shortens descriptions to their first sentence and then to names and files, and never drops a skill. A reference file longer than one read says in its own text how much of it is shown | `SkillsRepository.kt:160-190`, `AddOns.kt:107-130`, `ExtensionSkills.kt:52`, `SkillFiles.kt:44-58` | Docs, plugins overview | matching - `SkillCatalogCapTest`, proved with sixty skills that do not fit and a file cut mid-way |
| Arguments (`$ARGUMENTS`) substituted into the body | Yes | Substituted with the words typed after the name, and with nothing on a later turn so the placeholder never reads as content | `SkillSelection.kt:107-135`, `ChatRepository.kt:1040-1080` | `product-management/skills/sprint-planning/SKILL.md:17` | matching - `FrontMatterKeysTest` |

## Commands, agents and hooks

| Behaviour | Claude | Musaed | Our code | Reference | Status |
| --- | --- | --- | --- | --- | --- |
| `commands/*.md` become slash commands | Yes | Not imported at all, and the review screen says so before the install: how many commands, agents and hooks the plugin ships | `ExtensionInstaller.kt:375-400`, `ExtensionImportScreen.kt:430-440` | `product-management/commands/brainstorm.md` | different - the review is honest; making a command run is still open |
| Commands merged into skills | A command file is a skill with a body | Not imported at all: the review says, before the install, how many commands, agents and hooks the plugin ships and that they are not imported | `ExtensionInstaller.kt:375-400`, `InstallPlan.kt:66-105`, `ExtensionImportScreen.kt:430-440` | `product-management/commands/brainstorm.md` | different - the review is honest about it; making a command run is still open |
| `agents/*.md` are subagents | Yes | Counted and named on the review as agents that will not be imported, so a plugin whose value is its subagents is not installed as if it had them. They do not run here | `ExtensionInstaller.kt:340-350`, `InstallPlan.kt:159-177` | `partner-built/brand-voice/agents/` | different - counted and said, not run |
| `hooks/hooks.json` runs at lifecycle points | Yes | Not imported, and not supported on purpose: there are no hook points, and a hook is code execution | - | Docs, plugins overview | missing - deliberate |
| `lspServers`, `outputStyles`, `experimental.themes` | Loaded | Not imported | - | Docs, plugin manifest reference | missing |

## Connectors

| Behaviour | Claude | Musaed | Our code | Reference | Status |
| --- | --- | --- | --- | --- | --- |
| `.mcp.json` `mcpServers` with an `http` url | Connected | Read, shown, connected after approval | `ClaudePlugin.kt:117-130`, `McpRuntime` | `finance/.mcp.json` (`bigquery`, `slack`) | matching |
| A server declared with an empty url | A placeholder, not connected | Shown as declared and not configured | `ClaudePlugin.kt:38-44` | `finance/.mcp.json` (`snowflake`, `databricks`) | matching |
| `oauth` (clientId, callbackPort) | The server signs the user in | Read as a fact about the server and named on the review: this app does not sign in to a plugin's server, so a connector behind OAuth works only if the server answers without one. The client id and callback port are not used | `ClaudePlugin.kt:109-125, 288-296`, `InstallPlan.kt:229-241`, `ExtensionImportScreen.kt:473` | `finance/.mcp.json` (`slack`) | different - said before the install, no sign-in |
| `headers` on a server | Sent with each request | The header names are read and the review says which servers ask for them and that this app sends none, so a server behind `Authorization` is not silently imported as one that works. The values are never read: a header value in a repository is a published secret | `ClaudePlugin.kt:109-120, 283-292`, `InstallPlan.kt:215-228`, `ExtensionImportScreen.kt:472` | Docs, MCP | different - named before the install, not sent |
| `command`/`args` (stdio servers) | Supported | Dropped: the app only speaks http | `ClaudePlugin.kt:117-130` | Docs, MCP | missing - deliberate, there is no process to run one |
| `CONNECTORS.md` and the `~~category` placeholders | The category is replaced by the server the user connected | Read from the plugin's own table and answered under each file that uses one: the server that is set up, or plainly that nothing is and what the plugin offers | `ConnectorPlaceholders.kt`, `ExtensionSkills.kt:20-45` | `finance/CONNECTORS.md:13-19`, `finance/skills/journal-entry/SKILL.md:35`, `product-management/skills/stakeholder-update/SKILL.md:38` | matching - `ConnectorPlaceholderTest`, proved on finance (a category with no server) and product-management (five) |
| A connector's tools go through an approval | Permission modes per tool | A card per call, with a policy per tool | `ChatRepository.runTool`, `ToolBridge.needsApproval` | Docs, plugin security | different - the app's approval is per call by default |

## Files and references

| Behaviour | Claude | Musaed | Our code | Reference | Status |
| --- | --- | --- | --- | --- | --- |
| A skill can point at a file next to it and the model reads it | Yes, with its file tools | Yes, through `read_skill_file` | `SkillFiles.kt:24-44` | `finance/skills/reconciliation/SKILL.md` | matching |
| A relative link (`../../CONNECTORS.md`) resolves | Relative to the skill | Resolved where the file sits and written into the body as `<component>/<path>`, the form the file tool takes; a link that leaves the component is marked and stays unreadable, and `..` inside the component is allowed | `RelativeLinks.kt`, `ExtensionSkills.kt:120-160` | `finance/skills/journal-entry/SKILL.md:9`, `product-management/skills/write-spec/SKILL.md:9` | matching - `RelativeLinkTest`, proved on finance and product-management |
| A file read is capped | Chunked reads | 20,000 characters per read | `SkillFiles.kt:18` | - | different - one read, one cap |

## What Musaed has that Claude does not

| Behaviour | Why it is here |
| --- | --- |
| `musaed.extension.json` (`ExtensionManifest.kt:27-49`) | One manifest for the app's own add-ons and connectors, with type, runtime, source pin and integrity. A Claude plugin is synthesised into it at install. |
| A permissions model and a publisher badge (`Capabilities.kt`, `InstallPlan.kt:8-30`) | The app tells the user what a component may do before it is installed. Claude has no per-component permission list. |
| Scripts refused, network guarded (`ClaudePlugin.kt:57`, `PythonRuntime`) | A plugin that ships code is not installed; Python runs with no network. Deliberate. |
| Project instructions and the untrusted-content rule (`ChatRepository.buildSystemPrompt`) | Part of the app's prompt, with no counterpart in the format. |

## How this list stays true

- After every fix, the whole list is re-read, not only the rows the fix touched. A fix for one row
  can make another row wrong, and the row it made wrong is the one nobody looks at.
- A row marked **matching** names a test, and the test starts where the row starts: it drives the
  entry point the row is about, not something next to it.
- A behaviour that holds for one plugin is not matching. Each of these fixes is proved on a second
  plugin of a different shape - finance (skills only) and product-management (skills and commands),
  with bio-research (skills with `scripts/`) as the third when scripts are involved.
- At the end, someone who did not write the fixes reads this page against the code, and their
  findings are rows here before they are anything else.
