# RemoteAgent

The chats of all your coding agents in one Android app. Read along live, answer, and approve or
refuse what an agent wants to do, wherever you are.

| Agent       | Status  |
| ----------- | ------- |
| OpenCode    | works   |
| Claude Code | works   |
| Codex CLI   | planned |
| Gemini CLI  | planned |

RemoteAgent has two parts: a small program on your computer (`hub/`, Rust) and the app
(`android/`, Kotlin).

## Install

**On the computer** (Linux, needs [Rust](https://rustup.rs)):

```sh
git clone https://github.com/GunSweat/RemoteAgent.git
cd RemoteAgent
cargo install --path hub
remoteagent
```

OpenCode chats show up while OpenCode's background service runs (`opencode service start`).

Keep RemoteAgent running, or let it start on login with [contrib/remoteagent.service](contrib/remoteagent.service).

**The app** (needs the Android SDK and Java 17 or 21):

```sh
cd android
./gradlew assembleRelease
adb install app/build/outputs/apk/release/app-release.apk
```

## Connect your phone

```sh
remoteagent pair
```

Scan the code with the app. It works once and for five minutes.

## Commands

| Command                   | What it does                                            |
| ------------------------- | ------------------------------------------------------- |
| `remoteagent`             | Runs the program                                        |
| `remoteagent pair`        | Shows a code for one phone                              |
| `remoteagent status`      | Shows what is connected                                 |
| `remoteagent devices`     | Lists the paired phones                                 |
| `remoteagent remove <id>` | Locks a phone out at once                               |
| `remoteagent claude`      | Starts Claude Code so that the phone can write into it  |

## Claude Code chats

- **Closed chats** can be continued from the phone.
- **Chats open in a terminal** can be read live. To write into one from the phone as well, start it
  with `remoteagent claude` instead of `claude`. All options work the same, for example
  `remoteagent claude --resume`. This uses Claude Code's
  [channels](https://code.claude.com/docs/en/channels-reference), a research preview, so Claude Code
  asks for a confirmation at the start.
- Renaming or archiving a chat on the phone only changes it in the app. Claude Code's own files are
  never changed by RemoteAgent.

## How safe is it?

A paired phone can do what your agents can do: read files and run commands on your computer.
Treat it like a key.

- The connection runs through [OpenTunnel](https://github.com/anomalyco/opentunnel). It is encrypted
  between your phone and your computer, the service only passes encrypted data on.
- The program itself only listens on your own computer (`127.0.0.1`).
- Every phone has its own token. The computer stores only a hash of it.
- Agents ask for permission exactly as they are set up to. The question then shows up on your phone.
- Claude Code does not show its "Trust this folder?" question for chats that are started or continued
  from the phone. Only use folders you trust.

Do not want OpenTunnel? `remoteagent run --public-url https://your.address` uses your own reverse
proxy or VPN, and the `OPENTUNNEL_API` variable selects your own OpenTunnel server.

More about how it works: [docs/design.md](docs/design.md)

## License

[MIT](LICENSE)
