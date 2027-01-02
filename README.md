# RemoteAgent

The chats of all your coding agents in one app, on your phone or another PC. Read along live, answer, and approve or
refuse what an agent wants to do, wherever you are.

| Agent       | Status   |
| ----------- | -------- |
| OpenCode    | works    |
| Claude Code | works    |
| Codex CLI   | untested |
| Gemini CLI  | planned  |

RemoteAgent has two parts: a small program on your computer (`hub/`, Rust) and the app for
Android (`android/app`) and for Linux and Windows PCs (`android/desktop`). Both apps are built from
the same Kotlin screens.

## Install

Get the files from the [latest release](https://github.com/GunSweat/RemoteAgent/releases/latest).

**Linux:** unpack `remoteagent-linux-x64.tar.gz` and put the program into your path:

```sh
tar xzf remoteagent-linux-x64.tar.gz
install -Dm755 remoteagent ~/.local/bin/remoteagent
remoteagent
```

To start it on login, see [contrib/remoteagent.service](contrib/remoteagent.service).

**Windows:** unpack `remoteagent-windows-x64.zip`, open a terminal in that folder and run
`.\remoteagent.exe`. The program is not signed, so Windows may warn you the first time.

**Android:** open `remoteagent.apk` on your phone and allow the installation. Needs Android 8 or newer.

**PC app:** for a second computer, or to use your own from a window. It needs no Java.

- Linux: unpack `remoteagent-app-linux-x64.tar.gz` and start `RemoteAgentApp/bin/RemoteAgentApp`.
- Windows: unpack `remoteagent-app-windows-x64.zip` and start `RemoteAgentApp\RemoteAgentApp.exe`.

**Scan code** darkens your screens and puts a square at your mouse. Move it over the code, for
example in a remote desktop or a terminal window; scroll to resize, Esc to close. On Wayland this
uses `spectacle`, `grim` or `gnome-screenshot`. Pasting the link works too. The PC app keeps its key
in `~/.config/remoteagent-app/` (Windows: `%APPDATA%\remoteagent-app\`), readable by your user.

Keep the program on the computer running while you use the app. OpenCode chats show up while
OpenCode's background service runs (`opencode service start`).

### Build it yourself

```sh
cargo install --path hub                  # the program, needs Rust
cd android && ./gradlew assembleRelease   # the phone app, needs the Android SDK and Java 17 or 21
cd android && ./gradlew :desktop:createDistributable   # the PC app, needs the Android SDK and Java 21
```

## Connect your phone or PC

```sh
remoteagent pair
```

Scan the code with the app. It works once and for five minutes.

**Claude Code modes:** every Claude Code chat has a **Mode** button (Ask first, Accept edits, Plan, Auto, Don't ask, Bypass permissions). In Auto it works without asking for each step. A chat that runs in a terminal gets its mode there, with Shift+Tab.

## The Claude Code add-on

```sh
remoteagent addon install
```

After this, a normal `claude` terminal works with the app too, without `remoteagent claude`:

- You can write into it from your phone or PC app, also while it is idle.
- Its permission questions show up there as well. Whoever answers first wins.

It is a small Claude Code plugin with hooks, and takes effect in terminals started afterwards. It stays
silent while RemoteAgent is not running. `remoteagent addon remove` takes it out again.

## A server for your chats

Instead of your own computer, a server can do the work: Claude Code runs there, and your phone and PCs
connect to it. With Docker:

```sh
git clone https://github.com/GunSweat/RemoteAgent.git && cd RemoteAgent
docker compose up -d --build
docker compose exec remoteagent claude          # once: log in with /login, then /exit
docker compose exec remoteagent remoteagent pair
```

Run `pair` once for each phone or PC. No port has to be opened. New chats can start in `/workspace`
and in every folder in it, so put your projects there (`docker compose cp`, `git clone`, or mount a
folder, see [compose.yaml](compose.yaml)). To update, pull and run `docker compose up -d --build` again.

Instead of logging in you can set `ANTHROPIC_API_KEY`, or `CLAUDE_CODE_OAUTH_TOKEN` from
`claude setup-token`. Without Docker, `remoteagent host claude --workspace <folder>` does the same.

## Alerts

Turn on **Alerts** in the menu of the chat list (Android). The phone then tells you when an agent needs permission,
asks a question, finishes or fails, even while the app is closed. A permission alert has **Allow** and **Deny**.
Allow needs an unlocked phone and is only there for short requests that the alert shows completely.

- Android shows a permanent "Listening for your agents" notice, and listening uses some battery.
- Alerts come from the computer you are connected to. After a phone restart, open the app once.
- Each kind of alert can be silenced in the phone's notification settings.
- Chats in a plain `claude` terminal: questions are not sent to the phone, and a turn that ended in an error is reported as finished.

## Commands

| Command                   | What it does                                            |
| ------------------------- | ------------------------------------------------------- |
| `remoteagent`             | Runs the program                                        |
| `remoteagent addon install` | Adds the add-on to Claude Code                        |
| `remoteagent host claude` | Runs it as a server for your chats                      |
| `remoteagent stop`        | Stops it again, from any terminal                       |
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

## Codex chats

If `codex` is installed on the computer (set `REMOTEAGENT_CODEX` if it is not on the `PATH`),
its chats appear in the app and new ones can be started there. RemoteAgent talks to
`codex app-server`, with your own Codex login and settings.

- **Mode:** Ask first, Auto, Read only or Full access. Without a choice your Codex settings apply.
- You can read and continue chats that were started in a terminal, but **not live**: what happens in
  an open terminal shows up when you open the chat again. Do not write from the phone into a chat that
  is open in a terminal, the two do not know of each other.
- Renaming and archiving change the chat in Codex too.
- **Untested with real Codex.** It was only run with Codex 0.180 and a stand-in for the model, never with a real account.

## How safe is it?

A paired phone can do what your agents can do: read files and run commands on your computer.
Treat it like a key.

- The connection runs through [OpenTunnel](https://github.com/anomalyco/opentunnel). It is encrypted
  between your phone and your computer, and the service normally only passes encrypted data on. But it
  controls the web address, so you have to trust its operator: with a false certificate they could read
  along, and the app would not notice yet.
- The app has no lock of its own yet and a paired phone stays paired. Use a good screen lock, and remove
  a lost phone with `remoteagent remove`.
- The program itself only listens on your own computer (`127.0.0.1`).
- Every phone has its own token. The computer stores only a hash of it.
- Agents ask for permission exactly as they are set up to, and what they may do without asking also runs
  without asking from the phone. OpenCode's `!` commands always run directly. The question then shows up on your phone.
- Claude Code does not show its "Trust this folder?" question for chats that are started or continued
  from the phone. Only use folders you trust.

Do not want OpenTunnel? `remoteagent run --public-url https://your.address` uses your own reverse
proxy or VPN, and the `OPENTUNNEL_API` variable selects your own OpenTunnel server.

More about how it works: [docs/design.md](docs/design.md)

## License

[MIT](LICENSE)
