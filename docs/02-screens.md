# 02 — Screens

Fourteen screens. Arabic, RTL, light theme, one accent (`#2E6B5B`), ink `#1C1B19` on a warm white ground. Each screen is one Compose route; the drawer and the account sheet are overlays on the chat route, not routes of their own.

| # | Route | Screen | What it does |
| --- | --- | --- | --- |
| 1 | `onboarding/no-key` | No key | Shown instead of the composer when no key exists. Explains that the key stays on the device, one button to add a key, one link explaining where to get one. Never a blank screen. |
| 2 | `chat` (empty) | Chat home | Greeting with his name, three suggestion chips, the composer: attach, `/` skills, model chip, mic, send. |
| 3 | `chat/{id}` | Conversation | Streaming answer, markdown and code blocks with copy, attachment chips, tool-call cards, approval card inline, stop and regenerate. |
| 4 | overlay | Drawer | Search, new chat, Projects, Artifacts, Explore (beta), Add-ons, recent chats, account row. |
| 5 | `addons` | Add-ons | Tabs All / Skills / Connectors, search, Add, installed list with icon, name, verified badge, GitHub source, enable toggle. |
| 6 | `addons/{id}` | Add-on detail | Description, skills inside it, connectors inside it, pinned version and commit, source link, disable, remove. |
| 7 | `skills` | Skills | Every skill with its `/handle` and a toggle, plus a card showing the SKILL.md that loads on demand. |
| 8 | `connectors/new` | Connector setup | Name, MCP server URL, transport, auth header, test connection with tool count, tool list tagged read/write, the approval note, save. |
| 9 | `settings/keys` | Providers and keys | Ordered keys, per-key health, the active key, failover note, add key. |
| 10 | `settings` | Settings | Account card, providers and keys, default model, appearance, language, data and privacy, about. |
| 11 | `projects` | Projects | Projects with standing instructions and files, last used, new project. |
| 12 | `artifacts` | Artifacts | Files the agent produced, filters by code / document / image, open or share. |
| 13 | `explore` | Explore (beta) | Community add-ons with install, read-only guarantee, approval note. |
| 14 | overlay | Account sheet | Account, settings, language, upgrade (disabled), apps and add-ons, sign out. |
| 15 | overlay | Composer "+" sheet | Files, design system (not available), add-ons, memory (not available), in that order. |
| 16 | `composer-addons` | Installed add-ons | Every installed add-on and imported plugin, name and status, then the manage-and-add row. |
| 17 | `composer-addons/{id}/skills` | One add-on's skills | What the component declares: name and one line each. Picking one returns to the chat with its `/token` in the composer. |

## Screen rules

- **Empty states are real states.** No key, no chats, no add-ons, no connectors, no artifacts each get a sentence and one action.
- **The composer is always the same component.** Model chip, `/` picker, "+" menu, attach, mic, send. The model chip opens the key picker and shows which key is active. The "+" menu and the `/` picker both end up putting a `/skill-name` token in the field, and the skill in play is written under it in words.
- **Approvals are inline, not modal.** The card sits in the conversation where the tool call happened, with Allow once / Always allow this tool / Deny.
- **Nothing important is behind a long press.** Every action has a visible control.
- **Touch targets are 44dp minimum**, and every icon has a content description in Arabic for TalkBack.
- **RTL is the default layout**, not a mirror: chevrons point the reading direction, the send arrow points left, and the drawer opens from the right.

## Navigation

A single `NavHost` with typed routes. The drawer and account sheet are `ModalBottomSheet` / drawer overlays that never push a route. Back from the conversation returns to chat home; back from a detail returns to its list.

## States per screen

Each route has four states: loading, empty, content, error. Error states name the cause in Arabic and offer the one action that helps (retry, add a key, fix the URL).
