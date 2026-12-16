# Tool schemas are parsed when the request body is built

Every tool declaration carries an `inputSchema` string. ToolBridge writes that string verbatim
into the tools array, and WireBody parses the array while it assembles a request, before anything
is sent.

A schema that is not valid JSON therefore throws inside `ChatRepository.send`, in the window
between the status turning to Thinking and the first request going out. The catch there turns the
throw into a message and ends the turn, so the turn makes no request at all. From outside that
reads like a dead network or a provider fault, and a test that counts requests can only tell you
the count was zero, not why.

Two defects shipped this way in the `write_rows` declaration: a JSON example written inside the
schema's own description string with its quotes unescaped, and a missing closing brace for the
root properties object. Both are fixed, and `ToolSchemaTest` now guards them.

What to do:

- When a description needs to show a JSON example, escape the quotes. Inside a Kotlin raw string
  that is `\"`.
- Never add or edit a tool schema without running `ToolSchemaTest`. It builds the real offered set
  through ToolBridge and WireBody and parses every declaration.
- If a suite goes red with many unrelated classes failing because no request reached the provider,
  suspect a malformed schema before anything else.
