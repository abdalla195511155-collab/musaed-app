# 07 — Connectors over MCP

A connector is a Model Context Protocol server the app talks to directly from the phone. This is the piece that turns a settings screen into an agent: the model sees real tools and can call them.

Grounded in the MCP specification revision `2025-06-18`:
- tools: https://modelcontextprotocol.io/specification/2025-06-18/server/tools
- transport: https://modelcontextprotocol.io/specification/2025-06-18/basic/transports
- top level: https://modelcontextprotocol.io/specification/2025-06-18

## Transport

**Streamable HTTP only** in v1. One endpoint URL per connector (for example `https://mcp.example.com/mcp`). Every JSON-RPC message is a POST to that endpoint with `Accept: application/json, text/event-stream`; the server answers either with a single JSON object or an SSE stream, and the client handles both. `MCP-Protocol-Version: 2025-06-18` goes on every request after `initialize`.

The old HTTP+SSE transport from `2024-11-05` is out of scope: fewer servers use it, and supporting both doubles the failure surface. A server that only speaks the old transport fails the connection test with a clear message.

Local servers on the phone are out of scope for v1 (no embedded Node runtime). A server on the LAN works if it is reachable over HTTP.

## Session

1. `initialize` with the client info and the protocol version; read the server's capabilities.
2. `notifications/initialized`.
3. `tools/list`, following `nextCursor` until exhausted, capped at 200 tools.
4. Cache the tool list with the connector row. Refresh on demand, and when the server declares `listChanged`.

If the server sends a `Mcp-Session-Id` header, it is stored for the session and sent on later requests.

## Tool mapping

Each MCP tool becomes a function the model can call:

| MCP field | Becomes |
| --- | --- |
| `name` | function name, prefixed `connectorName__toolName` so two connectors cannot collide |
| `description` | function description |
| `inputSchema` | JSON Schema for the arguments |
| `annotations.readOnlyHint` | **one input** to the read/write decision, never the decision itself |

The specification says annotations are hints and that clients should never make tool-use decisions based on annotations from untrusted servers. So the app decides like this:

```
mode = ToolPolicy[connector, tool]        // ASK (default) | ALLOW | BLOCK
if mode == BLOCK: refuse without asking
if mode == ALLOW: run
if mode == ASK:
    readOnly = annotations.readOnlyHint == true AND the tool is not on the app's write-name list
    readOnly -> run
    otherwise -> ask
```

The write-name list catches the obvious liars: `write`, `create`, `update`, `delete`, `remove`, `send`, `post`, `pay`, `upload`, `move`, `rename`, `execute`, `run`. A tool whose name looks like a write always asks, whatever its annotation claims.

## The approval card

Inline in the conversation, at the point of the call:

- connector name and tool name, in monospace,
- the arguments, pretty-printed and truncated to 20 lines,
- one sentence in Arabic saying what it will change,
- **Allow once** / **Always allow this tool** / **Deny**.

"Always allow" writes `ToolPolicy = ALLOW` for that connector and tool only. Deny writes nothing; the model gets a `ToolDenied` result and can carry on.

The turn is suspended while the card is open. If the user leaves the app, the card is still there when they return; if they never answer, the turn ends as `STOPPED` after ten minutes.

## Calling

`tools/call` with the name and arguments. Results:

- `content[]` text blocks are concatenated and appended as the tool result message.
- `structuredContent` is stored alongside for the tool-call card.
- `isError: true` is passed to the model as an error result, not as a protocol failure, so the model can self-correct.
- A protocol-level error (unknown tool, unsupported) fails the call and is shown as such.

Timeouts: 30 seconds per call, 90 seconds per turn of tool work. A result over 32 KB is truncated with a marker and the full text stays on the device for the detail view.

## Audit log

Every call is a `ToolCall` row: connector, tool, arguments, result, approval mode, start and finish, error. The connector detail screen lists the last 50, and the conversation card opens the exact row. This is the record that answers "what did it actually do on my account".

## Adding a connector

Three ways, all landing on the same screen:

1. From an add-on's `mcp.json` (arrives disabled).
2. By URL, typed in.
3. From Explore (beta), as a suggestion.

The screen requires a successful test connection before save: `initialize`, `tools/list`, and the tool count. Auth is a header (bearer or a custom header name), stored as a secret alias, never displayed again after save.

## Out of scope for v1

Resources and prompts (tools only), sampling, elicitation, OAuth flows for MCP servers, server-initiated requests beyond notifications.
