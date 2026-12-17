# Path map

Every path in the app, from the thing the user does to the thing they see, marked **working**,
**removed**, or **not called, kept**. Written 2026-12-12, after the merges up to `ec37451`, and
kept current with each merge since. Updated 2026-12-16 with the two paths 1.54 added (a scan read on
the phone, and the line a stopped turn writes itself) and with a plugin's commands and agents.

The rule for this file: an entry is only "working" if there is a test that proves the user-visible
end of it, named here. Where there is no such test, the entry says so instead of claiming one. That
is the honest state of the tree, not a wish for it.

## How to read an entry

- **Working** - reached from a screen or a tool call, and a named test asserts what the user sees.
- **Working, no user test** - reached and correct by code, but nothing asserts the visible result.
  These are the gaps, listed plainly.
- **Not called, kept** - nothing references it; it stays in the tree by the owner's rule until the
  owner decides, with the four questions answered.

The rule for the test column, which is the whole value of this file: **a row may only name a test
that exercises the entry point the row names.** A test that proves the same behaviour from a
different door - the ingestor instead of the picker, the store instead of the screen - is not that
test. When no test starts where the row starts, the row says **no user test** and names nothing,
rather than pointing at a nearby one. An audit on 2026-12-12 found three rows doing exactly that;
they are corrected below and the tests that were missing were added.

## Chat

| Path | Entry point | Result the user sees | Test |
| --- | --- | --- | --- |
| Send a message | composer, `ChatRepository.send` | the answer streams into the bubble | `UiTest`, `StreamParseTest` (transport), `TruncatedReplyTest` (cut reply) |
| Attach files and send | composer picker, `ChatViewModel.attach` -> `FileIngestor.ingest` | the record and the model's text are asserted; **no user test** for the chip the composer draws - a screenshot test renders it and nothing asserts it | `ComposerAttachTest` (the picker), `AttachmentIntakeTest` (the ingestor), `SkillOnlyTurnTest` (the request body) |
| Send with nothing typed but a skill and files | composer skill chip | the turn goes out with both | `SkillOnlyTurnTest` |
| Answer cut at the model's output limit | provider stream | a notice naming the cut call, nothing half-written runs | `TruncatedReplyTest`, `StreamParseTest` |
| Provider key fails | any turn | the turn moves to the next key and says which one served it | `KeyFailoverTest` |
| Every key fails | any turn | one message naming what each key said | `KeyFailoverTest` |
| Tool call needs approval | tool with confirmation on | the approval sheet; a decline is returned to the model, not swallowed | `ApprovalCardTest`, `AgentLoopTest` |
| Connector did not answer | any turn with connectors | a line naming the connector that did not answer | `ConnectorSilenceTest`, `ToolLookupTimeoutTest` |
| Tool loop runs away | any turn | stops at 40 rounds or the turn budget, and says so | `AgentLoopTest` |
| Corrupted conversation store | opening the chat | the damaged-data banner, with a copy to save | `ChatDamagedBannerTest` (the screen), `DamagedDataTest` (the store and the kept copy) |
| A conversation that did not reach the disk | any settled message | a line in the transcript saying it was not saved, and what is at risk | `TranscriptSaveFailureTest`, `TranscriptWriterTest` |
| A turn that stops | any turn that fails the same call three times, or reaches the turn budget | the app writes the last line itself: why it stopped, which files it wrote, how many steps ran | `TurnCloseoutTest` (the line and its counts), `CloseoutShotsTest` (the bubble on the device) |

## Files and outputs

| Path | Entry point | Result | Test |
| --- | --- | --- | --- |
| Add files | Files screen, "ضيف ملفات" | each file appears as a row, or as a row with its reason | `FilesViewModelTest`, `AttachmentIntakeTest` |
| Open a file the user brought in | tap a row | text, sheets, an image, or a plain sentence | `FilesOpenTest`, `ArtifactPreviewTest` |
| See what the assistant wrote | Files screen, outputs section | the same row and the same viewer | `FilesViewModelTest` |
| Delete an output | row, delete | the row and its bytes go | `FilesViewModelTest` |
| How much room the files take | Files screen, above the list | the total, that nothing was deleted, and the delete button as the action | `StoragePressureTest` |
| Save a file to the phone | row, save | the system save dialog, real bytes, not the preview | `FilesOpenTest` (path), no test of the write itself |
| Damaged files index | Files screen | banner naming the data, plus the kept copy listed | `DamagedDataTest`, `FilesViewModelTest` |
| File a file into a project | Files screen, "اختار" then "حطهم في مشروع" | the label on the record changes, the bytes do not move, and the project screen lists it | `FileProjectTest`, `FilesViewModelTest`, `ProjectFilesTest` |
| Add files to a project | project screen, "ضيف ملفات للمشروع" | the files are filed in that project in the same step | `ProjectFilesTest`, `FileProjectTest` |
| Send a set of files to the chat | Files screen, "اختار" then "ابعتهم للشات" | the chat's composer holds those files as attachments, from the records already stored | `ProjectFilesTest`, `FilesViewModelTest` |
| Send a set of files with a skill | Files screen, "اختار" then "مع مهارة" | the same attachments, and the skill sheet opens on them | `ProjectFilesTest` |
| Search every file for a word | Files screen, search box | results from the user's files and the assistant's outputs, with the words around the match; tapping one opens it in the same viewer | `FileWorkspaceTest`, `FileIndexTest`, `FileSearchTest` |
| A word spelled differently from the file | search box | the same results: the alef, the taa marbuta, the short vowels and the tatweel are folded before anything is compared | `ArabicSearchTextTest`, `FileIndexTest` |
| A file with no text in it | search box, or the row | the row says why (a format not read, or a picture the recognizer could not read), and the empty answer says how many files could not be searched | `FileWorkspaceTest`, `FileIndexTest` |
| A scanned statement with no text layer | add the file, then open or search it | the pages are read on the phone by the recognizer, the text is kept like any other file's, and the file opens and searches; the accuracy test measures the figures and the dates on two real pages, not the prose | `ScanIngestTest` (the app's own ingest path), `ScanReadingTest` (a scan is routed to the recognizer), `OcrTextTest` and `OcrGateTest` (what is accepted as text), `OcrAccuracyTest` (figures and dates on the device), `ScanSearchShotsTest` (a result row for the scanned file) |
| Files still being read | Files screen, under the box | the count waiting, the name being read, and a note that the answer is not final | `FileWorkspaceTest` |
| Open a file after it was read | tap a row | the text kept at ingest, not a second read of the file | `StoredContentTest`, `FileWorkspaceTest` |
| The app closed while files were waiting | next launch | the queue on disk is picked up where it stopped, and a file that cannot be read is failed aloud after its attempts | `ExtractionQueueTest`, `FileWorkspaceTest` |

## Workbooks

| Path | Entry point | Result | Test |
| --- | --- | --- | --- |
| Write a workbook from a reconciliation | `write_file` / reconciliation tool | an xlsx that opens in Excel, right to left, frozen header | `WorkbookWriterTest`, `ArtifactPreviewTest` |
| A sheet with no title block | same | header frozen, first data row scrollable, used range ends at the last row | `WorkbookWriterTest` |
| A workbook the app cannot parse | open it | a sentence saying so, not mojibake | `ArtifactPreviewTest` |

## Connectors and tools

| Path | Entry point | Result | Test |
| --- | --- | --- | --- |
| Add a connector | Connectors screen | saved, tested, and its state comes from the server | `ConnectorScreenTest` |
| Test a connector | Connectors screen | connected with a tool count, or the reason it refused | `ConnectorScreenTest` |
| Block a tool | tool policy | the tool is not offered to the model at all | `ConnectorFlowTest` (the offered list and the serialized tools), `ConnectorScreenTest` (the chip comes back from the store), `AuditDecisionTest` (the row says blocked) |
| The verdict on a tool call | every tool call | a log row whose decision is the one that was taken: allowed, approved, deny, blocked, no answer, or unknown | `AuditDecisionTest` |
| Read a skill's reference file | `read_skill_file` | the file's text | `SkillFilesTest`, `PluginSkillFileTest` (an imported component's file, compared to the copy on disk) |
| Read a file inside an imported component | `read_skill_file` with `component/path` | the file's text, or a message naming the form | `PluginSkillFileTest` |
| A connector audit that cannot be read | Connectors screen | the banner | `BannerOnEveryScreenTest` |

## Skills, components and add-ons

| Path | Entry point | Result | Test |
| --- | --- | --- | --- |
| Import a skill from a pasted SKILL.md | Skills screen | it appears and is usable | `SkillOnlyTurnTest` (path), no test of the paste itself |
| Import a plugin from GitHub | Components library, import | a review of what it declares, then an installed copy | `PluginSkillEndToEndTest`, `ExtensionReviewTest` |
| Pick a skill for one turn | composer `/` menu | the chip, and the skill's body in that turn | `SkillOnlyTurnTest`, `ComposerAddOnsFlowTest` |
| Disable a skill | Skills screen | it stops being offered | `SkillsRepository` unit coverage, no screen test |
| Damaged components index | Components library | the banner | `BannerOnEveryScreenTest` |
| Damaged add-ons index | Add-ons screen | the banner | `BannerOnEveryScreenTest` covers the library; the add-ons screen is wired the same way, no test of its own |
| Type a command a plugin brought | composer, `/name` (or `/component:name`) | the command's own body becomes that turn's instruction, with the words after the name where the body asks for them, and the token is not sent as text | `CommandsAndAgentsTest` (the body and `$ARGUMENTS`), `CommandsAndAgentsDeviceTest` (the request the app actually sends), `ExtensionReviewTest` (the command is named on the review before the install) |
| A plugin's agent answers | the model calls `run_agent` | the agent's own file and the request, one answer back, and nothing of the conversation | `CommandsAndAgentsTest` (the agent list and the tool), `CommandsAndAgentsDeviceTest` (the nested request and the answer) |

## Projects

| Path | Entry point | Result | Test |
| --- | --- | --- | --- |
| Create a project | Projects screen | the row, and chats can be filed under it | `ProjectsTest` |
| Delete a project | Projects screen | confirm, then it goes | `ProjectsTest` |
| Damaged projects index | Projects screen | the banner | `DamagedDataTest` |

## Settings and keys

| Path | Entry point | Result | Test |
| --- | --- | --- | --- |
| Add a key | Settings | the key is stored encrypted and used next turn | `KeysTest` |
| Change the theme | Settings | the app redraws in the other theme | `DarkModeTest` |
| Turn off "ask before running a tool" | Settings | `setConfirmToolCalls` writes it and it survives a reload | `ConfirmToolCallsSettingTest` |
| Settings blob unreadable | any screen | `SettingsStore.CORRUPT` and the message that says so | `SettingsStoreTest` |

## Start-up

| Path | Entry point | Result | Test |
| --- | --- | --- | --- |
| Cold start | `MusaedApp.onCreate` | `Graph.init` records the context and builds nothing; each store is built when a screen asks | `GraphLaunchTest` |

## Not called, kept

Nothing is removed without the owner's sign-off. These were analysed, and they stay.

| Name | Where | What it does | Referenced by | Reachable from a user action | Fallback / compat / future surface | Test-only |
| --- | --- | --- | --- | --- | --- | --- |
| `Capabilities.secretCap` | `data/extensions/Capabilities.kt` | builds a secret capability string | nothing (definition only) | no | **yes** - it is the only builder of a secret capability, and a capability is a permission a plugin declares and the app records, so it is the surface a future grant path would use | no |

It was cut with the eight below and put back in `efb75ad` for exactly that reason. Everything else
that was analysed and had no caller went, and is listed with its answers in the next table.

## Removed, with the analysis

Cut in `9a3930e`, each with one reference (its own definition) across `app/src/main`,
`app/src/test` and `app/src/androidTest`:

| Name | Where | What it did | Why it went |
| --- | --- | --- | --- |
| `SkillsViewModel.enabledPromptPreview` | `ui/skills/SkillsViewModel.kt:42` | returned the enabled skills prompt for a preview | no screen called it; not a fallback, not a migration, no external surface |
| `GitHubViewModel.closeFile` | `ui/github/GitHubViewModel.kt:116` | cleared the open file from state | the screen leaves a file through `openDir`/`clear` |
| `ChatViewModel.chatsInProject` | `ui/chat/ChatViewModel.kt:254` | filtered conversations by project | the projects screen builds its own list |
| `PdfExtractor.looksLikeContentStream` | `data/extract/PdfExtractor.kt:557` | private duplicate of `looksLikeContent()` in the nested object | both were private to the same file; the live one is untouched |
| `TinyXml.textOf` | `data/extract/TinyXml.kt:134` | text nodes under an element | no caller, no external surface |
| `Encodings.windows1256Name` | `data/extract/Encodings.kt:106` | encoding display name | nothing prints it |
| `Money.looksLikeDate` | `data/reconcile/Money.kt:124` | date-shape check | `Money.iso` is the live path and checks shapes itself |
| `AddOnStore.enabledSkillsPrompt` | `data/AddOns.kt:129` | add-on skill bodies for the system prompt | the live path is `enabledSkillBodies()`, called from `ChatRepository:965`; this was a second copy |

`Capabilities.secretCap` was cut with them and **restored** in the same session, because it fails
question three above.

## Gaps this map is honest about

- No test asserts the save-to-phone write itself; the dialog and the bytes are covered by code
  review only.
- The add-ons screen banner is wired but has no screen test of its own.
- Disabling a skill has store coverage, not a screen test.
- The emulator suite is green on the release commit (`3143b8f`, run `49822709561`, 91 tests), and it
  covers the paths its tests name, not every screen. A UI path outside them is caught at the release
  condition, not at the merge; see `docs/STATUS.md`.

## Removed from the chat UI on the owner's instruction (16 Dec 2026)

Both removals are UI only. The code underneath is untouched and still covered, so the capability
can come back by drawing a control again.

- **«تحقّق بمزوّد تاني»** (the second-provider check button under an answer). Gone from
  `ChatHomeScreen.kt`'s message row. Still present and tested: `ChatRepository.verifyWithAnotherKey`
  (the whole comparison, including the note about numbers the two answers disagree on),
  `ChatViewModel.verifyWithAnotherKey`, `onVerify` threaded through `Conversation`/`MessageRow`, the
  `verificationOf`/`crossCheckNote` fields on `ChatMessage`, and the cross-check note that is still
  drawn when an answer was verified. Nothing else in the app calls it, so the only entry point that
  disappeared is the button.
- **«مفتاح تجريبي»** (the test key's label, drawn under an answer by the app as `message.servedBy`).
  It was never app copy: it was the label the instrumented tests gave their own key
  (`UiTest.seedKey`), which the app then displayed honestly. The tests now name that key `NVIDIA`,
  so no screenshot of a run announces a test key. The `servedBy` line itself stays: it says which
  key answered, which is real information for the owner.
