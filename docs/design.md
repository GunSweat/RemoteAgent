# How RemoteAgent works

```
 phone ── encrypted ── OpenTunnel ── encrypted ── remoteagent ─┬─ OpenCode server
                                                               ├─ Claude Code chat files (read only)
                                                               ├─ claude -p --resume   (closed chats)
                                                               └─ channel              (open terminals)
```

## One interface for all agents

The app speaks the HTTP interface of OpenCode v2. The hub passes requests for OpenCode chats on, and
answers requests for all other chats itself in the same format. Each chat stays with its own agent,
the hub only brings them into one list. An ID that starts with `claude_` belongs to Claude Code.

Only the requests the app needs are passed on (`route` in `hub/src/server.rs`), all others are refused.

Additions to OpenCode's interface:

| Addition                         | Meaning                                                         |
| -------------------------------- | --------------------------------------------------------------- |
| `source` of a session            | `opencode` or `claude-code`                                     |
| `terminal`, `writable`           | Open in a terminal right now, and whether the phone may write   |
| event `session.messages.changed` | Messages changed outside the app, load them again               |
| `POST /auth/connect/<code>`      | Trades a pairing code for a token. `GET` does not use the code  |

## Claude Code

- **Reading:** `transcript.rs` reads `~/.claude/projects/*/*.jsonl` line by line and continues where it
  stopped. It never writes there.
- **Closed chats:** each turn runs `claude -p --resume <id>` with the stream-json protocol.
  Permission questions arrive as `can_use_tool` requests and go to the phone.
- **Open chats:** two programs must not write into one chat. The hub sees in `~/.claude/sessions` which
  chats are open and refuses to start a second one. `remoteagent claude` adds a channel, a small MCP
  server that hands messages from the phone to the running Claude Code.
- **Add-on:** `addon.rs` is a plugin with hooks, for terminals started as plain `claude`. A background
  hook with `asyncRewake` waits for a message and wakes Claude Code with it. The `PermissionRequest`
  hook runs next to the terminal's own question.
- **Server:** `remoteagent host claude` is the same program with a workspace folder, whose
  subfolders are offered as projects.

## Adding an agent

An agent needs a list of chats, their messages, a way to send a message, a way to stop and, if it asks
for permission, a way to answer. `claude.rs` is the example, `server.rs` connects it.

- Codex CLI: `codex app-server` (JSON-RPC)
- Gemini CLI: `gemini --acp` (Agent Client Protocol)
