# 05 — Skills and progressive disclosure

## What a skill is

A folder with a `SKILL.md` file: YAML front matter (`name`, `description`, optional `when_to_use`) and a markdown body of instructions. Optional sibling files (`references/`, `templates/`) hold detail the body can point at.

```markdown
---
name: pdf-extract
description: Extracts text from a PDF page by page and returns it with page numbers
when_to_use: A PDF is attached, or the message starts with /pdf
---

1. Read the attached file.
2. Extract text page by page.
3. Return the text with page markers.
```

## Three levels of loading

This is the part that makes skills cheap and is the main difference from pasting every skill into every message.

| Level | What enters the prompt | When |
| --- | --- | --- |
| 1. Metadata | `name` + `description`, about 20 tokens each | Always, for every enabled skill |
| 2. Body | The whole `SKILL.md` | Only when the message mentions `/name` or matches the skill's description |
| 3. Resources | A `references/*.md` file | Only when the loaded body asks for it, through the `read_skill_file` tool |

A conversation with 12 enabled skills costs roughly 12 × 20 tokens of prompt instead of 12 full documents.

## How a skill gets selected

Two paths, no extra model call:

1. **Explicit.** `/name` at the start of a message, or picked from the `/` sheet. Always wins, always loads level 2.
2. **Implicit.** A local scorer compares the message against each enabled skill's `description` and `when_to_use` (normalised Arabic and English tokens, stop words removed, a small synonym list). Above the threshold, the top skill loads; two very close matches load both and the prompt says so.

Why local scoring: an extra model call to route a message costs money and adds a second of latency to every message. A keyword scorer is wrong sometimes, and the failure is cheap: the model still has the metadata and can ask for the body through `read_skill_file`.

## In the prompt

Level 1 goes in a single block, in a fixed order:

```
<skills>
pdf-extract: Extracts text from a PDF page by page and returns it with page numbers
code-review: Reviews a diff and suggests concrete changes
</skills>
```

Level 2 is appended as a tool-visible message, not as system text, so the transcript shows which skill was loaded:

```
<skill name="pdf-extract">
...body...
</skill>
```

## Limits

- A skill body over 8,000 characters is truncated and the prompt says so.
- Names are unique across built-in skills and installed add-ons; a collision is resolved in favour of the add-on and the UI says which one won.
- Skills cannot execute code. They are instructions and reference text.

## Built-in skills (v1)

`pdf-extract`, `code-review`, `meeting-notes`, `email-draft`. They ship inside the APK as assets, can be disabled, and cannot be deleted, so there is always something to demonstrate the mechanism.

## Testing

`SkillRouterTest` covers: explicit mention wins, description match loads one body, ambiguous match loads two, disabled skill never loads, name collision resolves to the add-on, oversized body truncates.
