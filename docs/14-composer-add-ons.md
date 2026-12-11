# 14 — The composer's "+": add-ons and the skill in play

The sequence the owner asked for, in order: the composer's "+", the add-ons list, one add-on,
its skills, a picked skill as a `/token` in the composer, then send.

## The sheet

`ComposerAddMenuSheet` lists four entries in this order:

| Entry | What it does |
| --- | --- |
| إرفاق أو إضافة ملفات | Opens the picker the composer's paperclip already uses. One attach path, not two. |
| نظام التصميم | Listed, labelled "لسه مش متاح", and not tappable. Nothing behind it yet. |
| الإضافات | The installed add-ons. |
| الذاكرة | Listed, labelled "لسه مش متاح", and not tappable. Nothing behind it yet. |

A row that cannot do anything says so in words and has no click action, so a tap cannot look
like it worked. The paperclip and the `/` button stay where they were: nothing was removed.

## The installed list

`AddOnComponentsScreen` (`composer-addons`) lists every installed thing by name, with one line
of status: `مفعّل · 8 مهارات`, `موقوف · مهارتين`, `مفعّل · كونكتور`, `مفعّل · مفيهاش مهارات`.
Two sources feed it, because to the user they are the same thing:

- an add-on imported from `addon.json` / `SKILL.md` (`data/AddOns.kt`), and
- a Claude plugin imported through the extension importer (`data/extensions`), whose `SKILL.md`
  files the importer already discovered.

The bottom row, `إدارة الإضافات وإضافة جديدة`, opens the existing `addons` screen, which is
where installing, enabling, removing and importing already live. The empty state says there is
nothing installed and points at that row; the row is there whether or not anything is installed.

## One add-on's skills

`AddOnSkillsScreen` (`composer-addons/{componentId}/skills`) lists what that component declares,
one row per skill with its name and one line about it. Nothing is invented: an add-on's skills
are the ones in its record, a plugin's are the `SKILL.md` files under its installed copy, with
the name and description from their own front matter. An add-on with no skills says
`الإضافة دي مفيهاش مهارات` and offers management; a component that was removed while the screen
was open says `الإضافة مش موجودة`.

## The skill in play

Picking a skill does three things:

1. It is stored on the conversation (`Conversation.skill`, a `SelectedSkill`), so switching chats
   switches skills with them and it survives a restart.
2. Its `/skill-name` token goes into the composer at the cursor, which is the visible state: he
   can edit or delete it like any other text.
3. The composer says which skill is in play under the field, and its × clears both the stored
   skill and the leading token.

The send path reads the token with `SkillMention.find`: a leading `/name` always counts, and a
`/name` later in the message counts when it names a skill that exists. The token is taken out of
the text, so it never reaches the model as words the user did not write. A token that matches
nothing is said plainly (`مفيش مهارة اسمها «/ghost»`) and the message stays in the composer
instead of being sent as ordinary text; a skill that exists but is switched off says it is
`مقفولة` rather than pretending it is missing.

The body reaches the model through the mechanism that was already there: the loaded-skill
section of the system prompt, resolved by name across built-in skills, add-on skills and plugin
skills. On a follow-up message, with no token in the text, the conversation's skill is added as
`## Skill in play for this conversation`; when the message itself carried the token, only one
copy is loaded. If the files behind a stored skill are gone, the prompt says so instead of
loading nothing, and the composer shows the chip in the error colour.

## Tests

- `AddOnComponentsTest` — the list and status mapping, including the real Anthropic finance
  plugin from the repository fixture (8 skills, their real names and descriptions).
- `SkillSelectionTest` — the selection state per conversation, the JSON round trip and an older
  conversation file with no skill field, resolution from an add-on and from an installed plugin,
  the prompt block, and token matching in a message.
- `ComposerScreensTest` — the sheet's four rows in order with only two of them tappable, the
  installed list with an empty state, and one add-on's skills including the empty case.
- `ComposerFlowTest` — the whole sequence on the real app: "+" → الإضافات → add-on → skill →
  token in the composer → the body in the system prompt → cleared; plus an imported plugin and
  a `/ghost` token that is refused.
