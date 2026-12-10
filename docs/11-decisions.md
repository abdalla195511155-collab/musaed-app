# 11 — Decisions

Each entry: the decision, the reason, and what would make us revisit it.

**D1. One Gradle module, packages as boundaries.** A solo build on a phone-adjacent machine stays fast and a module split buys nothing at this size. Revisit if build time passes two minutes or two people work on it at once.

**D2. Manual DI (`AppGraph`) instead of Hilt.** No annotation processing, no generated code, one file that shows every dependency. Revisit if the graph passes ~40 objects.

**D3. Room for data, DataStore for settings.** Two stores, each doing what it is good at. Revisit never; this is the boring correct choice.

**D4. Keystore AES-256-GCM for secrets, no plaintext fallback.** A copied preferences file or a cloud backup must be useless. The trade is that a lost key means re-entering it, which is the right trade.

**D5. Failover only before the first token.** Switching mid-stream would duplicate or splice answers. Visible failure plus a one-tap retry is honest.

**D6. Two provider adapters, not five.** OpenAI-compatible covers most vendors through base URL; Anthropic needs its own shape. Anything else is a config, not a class.

**D7. Skills load in three levels, routed locally.** Metadata always, body on mention or match, resources on demand. No extra model call for routing: cheaper, faster, and a miss is recoverable.

**D8. Add-ons are data, never code.** The moment a repo can ship executable code, the app needs a sandbox, a permission model and a review process. Markdown and JSON keep the whole feature shippable in a week.

**D9. MCP over Streamable HTTP only.** One transport, current revision (`2025-06-18`), no legacy SSE path. Revisit if a server he actually wants only speaks the old transport.

**D10. Writes ask by default, and name-based write detection backs the annotations.** The MCP spec calls annotations hints and says not to base tool decisions on them from untrusted servers. Belt and braces: annotation plus a name list.

**D11. Approval lives in the conversation, not a modal.** The user sees the exact call in context, and the transcript keeps the evidence of what was allowed.

**D12. "Always allow" is per connector and per tool.** Not per add-on, not global. Smallest scope that removes the annoyance.

**D13. Conversations are not encrypted at rest in v1.** The device lock is the boundary; encrypting large bodies with a Keystore key adds cost and failure modes for a threat it does not remove. Stated plainly in the privacy screen.

**D14. No telemetry, no crash reporting to a third party.** The user's data is his. Debugging happens through the on-device log screen.

**D15. Arabic is the source language of the UI.** Strings live in `values-ar/` as the default and English in `values-en/`. Building in English and translating later produces an interface that reads like a translation.

**D16. The app is called Musaed and looks like itself.** The structure he pointed at is the reference; the name, palette, type and icon are his own, and no Anthropic mark appears anywhere.

**D17. No Play Store in v1.** A signed APK he installs directly is faster, and store review would block the GitHub-install and MCP features that are the point.

**D18. Ship chat first.** Failover and streaming are the parts he uses every day; connectors are the part that impresses. Order follows daily use.
