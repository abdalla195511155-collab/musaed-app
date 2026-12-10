# 08 — Attachments, any format

The rule: **every file the user picks is accepted, and the app says what it could do with it.** No "unsupported format" dead end.

## Ingest

1. Pick from the system file picker (or share into the app).
2. Copy into app-private storage under `files/attachments/<conversationId>/`.
3. Sniff the real type from the bytes, not the extension. Trust the extension only when the sniff is inconclusive.
4. Extract according to type (table below).
5. Attach to the next message; the composer shows a chip with name, size and what was extracted.

Caps: 20 MB per file, 5 files per message, 60,000 characters of extracted text per file. Over the cap, the file is still attached and the message says the model got a truncated version.

## Extraction

| Type | What happens | What the model sees |
| --- | --- | --- |
| `text/*`, `md`, `csv`, `json`, `xml`, code files | Read as UTF-8, normalise line endings | The text |
| `application/pdf` | PdfBox-Android text extraction per page; if a page has no text, render it with PdfRenderer at 150 dpi | Text with page markers, plus page images for scanned pages |
| `docx` | Unzip, read `word/document.xml`, strip tags, keep paragraph breaks | Text |
| `xlsx` | Unzip, read shared strings and sheet XML, render as CSV per sheet | CSV text per sheet, capped at 20 rows per sheet in the prompt |
| `pptx` | Unzip, read slide XML in order | Slide-by-slide text |
| Images (`png`, `jpg`, `webp`, `heic`) | Decode, downscale to 1568 px on the long edge, JPEG 85 | Base64 image part, if the active model accepts images; otherwise OCR text if available |
| Audio (`m4a`, `mp3`, `wav`, `ogg`) | No local transcription in v1 | A note that audio needs a transcription provider; if the active key offers one, the file is sent to it |
| Archives (`zip`) | List entries, extract text-like entries | A listing plus the text of the small text entries |
| Anything else | Sniff failed or binary | A note with type, size and a hex preview of the first 64 bytes; the file is kept and can be shared out |

## Prompt shape

Attachments become parts of the user message, in order:

- text parts carry a header: `[ملف: name.pdf · 12 صفحة · 8,431 حرف]`,
- image parts carry the image,
- the extraction note (truncated, unsupported, OCR'd) goes in the header, so the model knows what it is missing rather than guessing.

## Token budget

Before sending, the app estimates tokens (characters / 3.5 for Arabic-heavy text, / 4 for Latin) and, if the total exceeds 70% of the model's context, truncates the oldest attachment text first, then the oldest messages, and says so in the UI.

## Where files live

App-private storage, excluded from cloud backup. Deleting a message deletes its files. Nothing is uploaded anywhere except to the model provider as part of the request the user sent.

## Why this matters

The old build accepted a file and then failed silently on anything that was not text. The design here is the opposite: a visible chip per file, a stated extraction result, and a kept original so nothing is lost when extraction fails.
