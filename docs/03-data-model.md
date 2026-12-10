# 03 — Data model

Room holds everything durable except secrets. Settings live in DataStore; secrets live in the Keystore, referenced by alias only.

## Entities

```
Conversation(id, title, projectId?, createdAt, updatedAt, pinned, archived)
Message(id, conversationId, role, content, reasoning?, status, createdAt, model, keyId?, errorCode?, tokensIn, tokensOut)
Attachment(id, messageId, name, mime, sizeBytes, localPath, kind, extractedText?, pageCount?)
Project(id, name, instructions, createdAt, updatedAt)
ProviderKey(id, label, kind, baseUrl, model, secretAlias, priority, enabled, health, lastError?, cooldownUntil?)
AddOn(id, repo, ref, commitSha, name, version, description, author, kind, manifestJson, installedAt, enabled, verified)
Skill(id, addOnId?, name, description, bodyPath, handle, enabled, source)
Connector(id, addOnId?, name, url, transport, authAlias?, enabled, status, lastCheckedAt, toolsJson)
ToolCall(id, messageId, connectorId, toolName, argumentsJson, resultJson?, status, approval, startedAt, finishedAt)
ToolPolicy(connectorId, toolName, mode, updatedAt)
```

`role`: `USER | ASSISTANT | TOOL | SYSTEM`. `status`: `STREAMING | DONE | STOPPED | FAILED`.
`ProviderKey.kind`: `OPENAI_COMPATIBLE | ANTHROPIC`.
`ProviderKey.health`: `UNKNOWN | OK | RATE_LIMITED | QUOTA | REJECTED | NETWORK`.
`ToolCall.approval`: `NOT_REQUIRED | PENDING | ALLOWED_ONCE | ALLOWED_ALWAYS | DENIED`.
`ToolPolicy.mode`: `ASK | ALLOW | BLOCK`.

## Relationships

- A conversation has many messages; a message has many attachments and many tool calls.
- An add-on has many skills and many connectors; a connector can also exist on its own (added by URL).
- A tool call points at one connector and one message; its result is stored once, never re-fetched.
- `ToolPolicy` is the durable answer to "always allow this tool". It is keyed by connector and tool name, not by add-on, so removing an add-on revokes its policies through the connector.

## Indexes

- `Message(conversationId, createdAt)` for paging a thread.
- `Conversation(updatedAt DESC)` for the drawer list.
- `ToolCall(messageId)` for rendering a turn.
- Full-text search over `Message.content` with Room FTS4 for the drawer search field.

## Settings (DataStore)

```
theme: light | dark | system      (v1 ships light; dark is a later item)
language: ar | en                 (default ar)
activeKeyId: string?
defaultModel: string?
streamEnabled: boolean = true
maxToolIterations: int = 8
attachmentLimitMb: int = 20
sendOnEnter: boolean = false
```

## Secrets

`SecretBox` stores `alias → base64(iv || ciphertext)` in DataStore under `secret_<alias>`. Aliases are opaque (`key_7f3a`, `conn_2b91`). The Keystore key is `musaed_secret_key_v1`, AES-256-GCM, non-exportable.

Consequences that shape the UI:

- A saved key is shown as `••••••••` and its last four characters only.
- There is no "show password". The only recovery is to replace the key.
- If the Keystore is invalidated (reinstall, device restore, key reset), decryption returns null and the app starts with no keys rather than crashing.

## Migrations

Room migrations are explicit and versioned. Destructive migration is never allowed in release builds. The one legacy path: an early build stored settings as plaintext JSON in SharedPreferences; on first launch after upgrade, `SettingsStore` reads that once, re-encrypts, writes, and deletes the plaintext key.

## Retention

Deleting a conversation deletes its messages, attachments and tool calls in one transaction, and deletes the attachment files from app-private storage. Nothing is sent anywhere, so there is no remote copy to clean up.
