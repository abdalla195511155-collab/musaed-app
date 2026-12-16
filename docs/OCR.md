# Reading a scanned statement on the device

The question this answers: can an on-device recognizer read a photographed or scanned Arabic bank
statement well enough that the figures in it can be trusted. Not "does OCR exist" — whether a
balance read as `21,302.25` is the balance on the page.

Everything below is measured on a generated Arabic statement page whose ground truth comes from the
same table as the drawing (`app/src/androidTest/assets/ocr/ground-truth.json`). No real bank data is
in this repository: the page is a synthetic Al Rajhi-style statement with an account number, an
IBAN, 11 dated movements and 21 figures.

## ML Kit has no Arabic model

The plan assumed ML Kit's on-device text recognition could read Arabic. It cannot, because it has no
Arabic model at all:

- `com.google.mlkit:text-recognition-arabic` is not in Google's Maven repository (HTTP 404).
  `text-recognition`, `-chinese`, `-devanagari`, `-japanese` and `-korean` all resolve.
- ML Kit's own supported-language table lists 164 Latin-script languages plus Chinese, Devanagari,
  Japanese and Korean. Arabic is not in it, and the bundled libraries are those five scripts.
- `OcrAccuracyTest.mlKitCannotReadTheArabicStatement` runs the Latin recognizer on the statement page
  on the emulator, so the claim is checked on a device as well as in the documentation.

## What does read it: Tesseract 5 with `ara+eng`

`cz.adaptech.tesseract4android:tesseract4android:4.9.0` (Tesseract 5.5.1, Leptonica 1.85) with the
`tessdata_fast` Arabic and English models, both inside the APK, read from
`app/src/main/assets/ocr/tessdata/` and copied out on first use.

Both models are required, and that is a measurement, not a precaution: on the clean page, `ara`
alone reads 2 of 11 dates and 1 of 22 amounts, because the figures on a statement are Latin digits
and the Arabic model does not read them. `ara+eng` reads all of them.

### Accuracy on the device

Tesseract 5.5.1 through Tesseract4Android, run by `OcrAccuracyTest` on the emulator
(run `49752107580`, Android API 30, x86_64), reading the same files that ship in
`app/src/androidTest/assets/ocr/`:

| Case | Dates | Amounts | Account | IBAN | Closing balance | Time |
| --- | --- | --- | --- | --- | --- | --- |
| Clean 200 dpi scan | 11/11 | 21/21 | exact | segments reversed | exact | 1.49 s |
| Phone photo (1500 px, 1.4°, JPEG 62) | 11/11 | 21/21 | exact | exact | exact | 1.24 s |
| Bad photo (1080 px, 3.2°, blur, JPEG 45) | 0/11 | 0/21 | none | none | none | 0.24 s |
| Scanned PDF, both pages through `PdfRenderer` | 14/14 | 26/26 | exact | segments reversed | exact | 2.49 s for two pages |

The figures are the ones that matter and they are exact: every date and every amount on every
page, on a clean scan, on a photo, and on a PDF with no text layer. The IBAN on two of the cases
comes back with its digit groups in reverse order (`9076 1016 6080 0000 8000 SA44`), which is the
RTL line being read right to left, not a wrong digit: the digits are all there, in the wrong
sequence for a string comparison. Anything that compares an IBAN has to reassemble it, and
`OcrText.digitRuns` is what gives it the pieces.

### Accuracy on the host

The same page, Tesseract 4.1.1 with the same `tessdata_fast` models, for the cases the device run
does not cover (density and digit style):

| Case | Dates | Amounts | Account | IBAN | Closing balance |
| --- | --- | --- | --- | --- | --- |
| Clean 200 dpi scan (1654 x 2339) | 11/11 | 21/21 | exact | exact | exact |
| 150 dpi scan, JPEG 75 (1241 x 1755) | 11/11 | 21/21 | exact | exact | exact |
| Arabic-Indic digits (٠١٢٣٤٥٦٧٨٩) | 0/11 | 0/21 | none | none | none |

The bad photo is the limit: a blurred, low-resolution photo in poor light reads as nothing usable,
and neither 3x upscaling, unsharp masking nor Otsu binarisation rescued it. `tessdata_best` was not
better than `tessdata_fast` (20/26 vs 21/26 on the photo) and costs 27 MB instead of 5.3 MB.

### What it does not read

- **Arabic-Indic digits.** A statement printed with ٠١٢٣٤٥٦٧٨٩ instead of 0123456789 reads as zero
  of 11 dates and zero figures, with `ara+eng`. A statement in that style needs a different approach
  before it can be trusted.
- **Handwriting**, and photographed pages with a fold or a finger across a column.

## What this means for the app

- A page that reads cleanly is worth indexing: the figures are exact, so search and extraction over
  them are sound.
- A page that does not read cleanly must say so rather than produce figures that are nearly right.
  The honest gate is a confidence and figure-count check on the reading (the reading is kept only if
  its dates and amounts are self-consistent), not a "best effort" text dump.
- Blurry photos should be reported as unreadable with a request for a sharper picture, not silently
  stored as text.

## Cost

- APK: ~5.3 MB of models plus the native libraries (~8 MB per ABI, arm64 and x86_64 are the ones
  this app builds).
- Time: one page at 200 dpi takes a few seconds on the emulator; the run's own timings are in
  `exports/ocr-summary-*.json` of the emulator job. A 63-page statement is therefore a background
  job, not a turn of the screen — it belongs on the same queue as indexing.

## Wiring it into ingest

The engine, the renderer and the folding are in `app/src/main/java/dev/musaed/app/data/ocr/`:

- `ScannedText.read(context, file, mime)` — a picture or a PDF in, an `OcrOutcome` out.
- `PdfPages.forEachPage(file, dpi, maxPages)` — Android's `PdfRenderer`, page by page.
- `OcrText` — Arabic-Indic and Persian digits folded to ASCII, bidi marks stripped, amounts, dates
  and account-digit runs pulled out. Pure Kotlin, covered by `OcrTextTest` in the fast gate.

The one call that wires it into the file pipeline belongs at the extraction step the index branch
owns: when `OcrText.looksLikeScan(embeddedText)` is true for a PDF, or when the file is an image,
call `ScannedText.read` and store its pages next to the embedded text of a normal document. It is
not wired here because that path is being changed on another branch in the same repo, and two
agents editing it at once is how a working build stops working.
