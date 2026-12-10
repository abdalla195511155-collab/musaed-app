# 00 — Product

## What it is

Musaed is a phone-first AI agent. You give it a key from a model provider, and it works from your phone: it answers, reads the files you attach, follows skills you install, and calls tools on servers you connect. Every conversation, key, skill and add-on stays on the device.

The one-line version: **Claude's app structure, but yours — your keys, your skills, your connectors, your data, on Android.**

## Who it is for

One person: Abdalla. He wants an assistant that works in Arabic, on his phone, without a subscription, and that he can extend himself by pasting a GitHub repo URL. He already has provider keys and he changes providers when one gets expensive or rate-limited.

## What it replaces, and why it is better for him

| What he has now | Why Musaed wins for him |
| --- | --- |
| The Claude app | No skills or add-ons installed from a repo, no bring-your-own key, no provider switching, no MCP client he controls, and a monthly subscription. |
| ChatGPT on Android | No local add-ons, no MCP connectors, no per-key failover, no skill files he can edit. |
| OpenRouter chat clients | They stream text and stop there: no tool loop, no skills, no approvals, no projects. |
| Claude Code / CLI agents | They need a laptop and a terminal. Musaed is the phone in his hand. |

The gap that matters most: **a tool loop on the phone**. Other apps show you a connector. Musaed runs `tools/list`, lets the model choose a tool, shows the call, waits for approval when it writes, runs it, and feeds the result back.

## Principles

1. **Local first.** No backend, no account, no analytics. If the app is offline, only the model call fails.
2. **Bring your own key.** Any OpenAI-compatible endpoint plus Anthropic natively. Several keys, automatic failover.
3. **Data, not code.** Skills and add-ons are markdown and JSON. The app never executes code it downloaded.
4. **Writes wait.** Reading a connector tool can run; anything that changes state asks first.
5. **One accent, one typeface, RTL native.** Arabic is the first language of the interface, not a translation layer.

## Not in scope

- No server, no sync between devices, no web app.
- No account system or billing. The "upgrade" row in the account sheet is a placeholder and stays disabled.
- No Play Store publishing in v1; the APK is installed directly.
- No Anthropic branding, logo, wordmark or colour. The structure is inspired by the app he pointed at; the identity is his own.
- No jailbreak, prompt-injection or "unlock" features.

## Success for v1

He installs the APK, adds one key, sends a message in Arabic, gets a streamed answer, attaches a PDF and gets it summarised, installs an add-on from a GitHub URL, connects one MCP server, and approves one write. All of it without a crash and without a single plaintext secret on disk.
