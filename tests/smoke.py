"""Runs the real program with a stand-in for Claude Code: python tests/smoke.py <program> [--tunnel]"""

import base64
import json
import os
import re
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
import uuid

program = os.path.abspath(sys.argv[1])
here = os.path.dirname(os.path.abspath(__file__))
windows = os.name == "nt"
temp = tempfile.mkdtemp()
config = os.path.join(temp, "claude")
work = os.path.join(temp, "work")
os.makedirs(os.path.join(config, "sessions"))
os.makedirs(work)

fake = os.path.join(temp, "fake.cmd" if windows else "fake")
with open(fake, "w") as file:
    script = os.path.join(here, "fake_claude.py")
    file.write(f'@"{sys.executable}" "{script}" %*\n' if windows else f'#!/bin/sh\nexec "{sys.executable}" "{script}" "$@"\n')
os.chmod(fake, 0o755)

name = "remoteagent-test-" + uuid.uuid4().hex[:8]
env = dict(
    os.environ,
    CLAUDE_CONFIG_DIR=config,
    REMOTEAGENT_CLAUDE=fake,
    REMOTEAGENT_SOCKET=rf"\\.\pipe\{name}" if windows else os.path.join(temp, "s.sock"),
    XDG_DATA_HOME=os.path.join(temp, "data"),
    XDG_STATE_HOME=os.path.join(temp, "state"),
    PYTHONUTF8="1",
)
base = "http://127.0.0.1:47655"
token = None
events = []
children = []


def cli(*args):
    return subprocess.run([program, *args], env=env, capture_output=True, text=True, encoding="utf-8", timeout=20)


def request(method, path, body=None):
    headers = {}
    if token:
        headers["Authorization"] = "Basic " + base64.b64encode(f"opencode:{token}".encode()).decode()
    data = json.dumps(body).encode() if body is not None else None
    return urllib.request.urlopen(urllib.request.Request(base + path, data, headers, method=method), timeout=20)


def call(method, path, body=None):
    try:
        with request(method, path, body) as answer:
            return answer.status, json.loads(answer.read())
    except urllib.error.HTTPError as e:
        return e.code, None


def check(what, good, detail=""):
    print("ok  " if good else "FAIL", what, "" if good else detail, flush=True)
    if not good:
        raise SystemExit(1)


def wait(condition, seconds=15):
    end = time.time() + seconds
    while time.time() < end:
        found = condition()
        if found:
            return found
        time.sleep(0.1)


def listen():
    try:
        for line in request("GET", "/api/event"):
            if line.startswith(b"data:"):
                events.append(json.loads(line[5:]))
    except OSError:
        pass
    events.append({"type": "end"})


def event(kind):
    return next((e for e in events if e["type"] == kind), None)


def pair():
    global token
    link = wait(lambda: re.search(r"(https?://\S+)/auth/connect/(\S+)", cli("pair").stdout), 60)
    check("pair shows a link", link)
    token = None
    token = call("POST", "/auth/connect/" + link[2])[1]["token"]
    return link


try:
    extra = [] if "--tunnel" in sys.argv else ["--no-tunnel"]
    hub = subprocess.Popen([program, "run", "--port", "47655", *extra], env=env)
    children.append(hub)
    wait(lambda: cli("status").returncode == 0)
    check("refuses strangers", call("GET", "/api/session")[0] == 401)
    second = cli("run", "--port", "47656", "--no-tunnel")
    check("runs only once", "already running" in second.stderr, second.stderr)
    link = pair()
    check("a code works once", call("POST", "/auth/connect/" + link[2])[0] == 401)
    if extra == []:
        local, base = base, link[1]
        check("works through the tunnel", call("GET", "/api/info")[0] == 200)
        base = local
    check("has a name", call("GET", "/api/info")[1]["hostname"] not in ("", "Computer"))
    threading.Thread(target=listen, daemon=True).start()
    time.sleep(0.5)

    status, chat = call("POST", "/api/session", {"agent": "claude", "location": {"directory": work}})
    check("new chat", status == 200)
    chat = chat["data"]["id"]
    status, sent = call("POST", f"/api/session/{chat}/prompt", {"text": "hello ä"})
    check("message sent", status == 200)
    asked = wait(lambda: event("permission.asked"))
    check("permission question", asked and asked["data"]["resources"] == ["echo ä"], asked)
    check("answered", call("POST", f"/api/session/{chat}/permission/{asked['data']['id']}/reply", {"decision": "once"})[0] == 200)
    check("turn ends", wait(lambda: event("session.execution.succeeded")), events)
    check("text arrives live", event("session.text.delta")["data"]["delta"] == "allow")
    messages = call("GET", f"/api/session/{chat}/message?limit=5")[1]["data"]
    check("messages", [m["type"] for m in messages] == ["assistant", "user"] and messages[1]["id"] == sent["data"]["id"], messages)
    check("chat is listed", wait(lambda: [s for s in call("GET", "/api/session")[1]["data"] if s["id"] == chat and s["title"] == "hello ä"]))

    events.clear()
    check("second message", call("POST", f"/api/session/{chat}/prompt", {"text": "again"})[0] == 200)
    asked = wait(lambda: event("permission.asked"))
    call("POST", f"/api/session/{chat}/permission/{asked['data']['id']}/reply", {"decision": "reject"})
    check("refused", wait(lambda: event("session.execution.succeeded")) and event("session.text.delta")["data"]["delta"] == "deny", events)

    modes = [a["id"] for a in call("GET", "/api/agent")[1]["data"] if a.get("source") == "claude-code"]
    check("claude modes", "claude:auto" in modes and "claude:bypassPermissions" in modes, modes)
    check("unknown mode refused", call("POST", f"/api/session/{chat}/agent", {"agent": "claude:root"})[0] == 400)
    check("mode chosen", call("POST", f"/api/session/{chat}/agent", {"agent": "claude:auto"})[0] == 200)
    check("mode kept", call("GET", f"/api/session/{chat}")[1]["data"]["agent"] == "claude:auto")
    events.clear()
    call("POST", f"/api/session/{chat}/prompt", {"text": "in auto"})
    asked = wait(lambda: event("permission.asked"))
    call("POST", f"/api/session/{chat}/permission/{asked['data']['id']}/reply", {"decision": "once"})
    wait(lambda: event("session.execution.succeeded"))
    with open(os.path.join(config, "args.txt"), encoding="utf-8") as file:
        check("claude starts in that mode", "--permission-mode auto" in file.read().splitlines()[-1])

    # An open terminal: this script plays Claude Code and starts the channel like it does.
    terminal = os.path.join(config, "sessions", f"{os.getpid()}.json")
    with open(terminal, "w") as file:
        json.dump({"pid": os.getpid(), "sessionId": chat.removeprefix("claude_"), "kind": "interactive", "status": "idle"}, file)
    check("terminal found", wait(lambda: call("GET", f"/api/session/{chat}")[1]["data"]["terminal"]))
    check("open chat is protected", call("POST", f"/api/session/{chat}/prompt", {"text": "x"})[0] == 409)
    events.clear()
    folder = os.path.join(config, "projects", "test", chat.removeprefix("claude_") + ".jsonl")
    with open(folder, "a", encoding="utf-8") as file:
        said = "<local-command-stdout>Set model to `Sonnet 5.6`</local-command-stdout>"
        file.write(json.dumps({"type": "user", "uuid": "m", "timestamp": "2027-01-01T00:00:00.000Z", "message": {"role": "user", "content": said}}) + "\n")
    changed = wait(lambda: event("session.model.selected"))
    check("model from the terminal", changed and changed["data"]["model"]["id"] == "sonnet", events)
    check("chat shows it", call("GET", f"/api/session/{chat}")[1]["data"]["model"]["id"] == "sonnet")
    channel = subprocess.Popen([program, "claude-channel"], env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8")
    children.append(channel)
    channel.stdin.write(json.dumps({"jsonrpc": "2.0", "id": 1, "method": "initialize"}) + "\n")
    channel.stdin.flush()
    check("channel starts", "claude/channel" in channel.stdout.readline())
    check("channel finds its chat", wait(lambda: call("GET", f"/api/session/{chat}")[1]["data"]["writable"]))
    check("phone writes into it", call("POST", f"/api/session/{chat}/prompt", {"text": "from the phone"})[0] == 200)
    check("message arrives", json.loads(channel.stdout.readline())["params"]["content"] == "from the phone")

    # The add-on: its hooks in a normal terminal. This script plays Claude Code again.
    channel.kill()
    channel.wait()
    check("read only without both", wait(lambda: not call("GET", f"/api/session/{chat}")[1]["data"]["writable"]))

    def hook(kind, **data):
        started = subprocess.Popen([program, "hook", kind], env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                   stderr=subprocess.PIPE, text=True, encoding="utf-8")
        children.append(started)
        started.stdin.write(json.dumps({"session_id": chat.removeprefix("claude_"), **data}))
        started.stdin.close()
        return started

    waiting = hook("wait")
    check("add-on makes it writable", wait(lambda: call("GET", f"/api/session/{chat}")[1]["data"]["writable"]))
    status, woke = call("POST", f"/api/session/{chat}/prompt", {"text": "wake up ä\nsecond line"})
    check("phone wakes the terminal", status == 200 and waiting.wait(5) == 2, waiting.returncode)
    told = waiting.stderr.read()
    check("with the message", "wake up ä\nsecond line" in told and woke["data"]["id"] in told, told)
    # Sent while Claude is busy: it waits for the next hook.
    check("kept while busy", call("POST", f"/api/session/{chat}/prompt", {"text": "later"})[0] == 200)
    waiting = hook("wait")
    check("delivered then", waiting.wait(5) == 2 and "later" in waiting.stderr.read())
    first = hook("wait")
    time.sleep(0.5)
    second = hook("wait")
    check("only one hook waits", first.wait(5) == 0 and second.poll() is None)

    with open(folder, "a", encoding="utf-8") as file:
        said = "<task-notification>\n<summary>Stop hook feedback</summary>\n</task-notification>\n<system-reminder>\nStop hook blocking error from command \"x\": " + told + "\n</system-reminder>"
        file.write(json.dumps({"type": "user", "uuid": "w", "timestamp": "2027-01-02T00:00:00.000Z", "origin": {"kind": "task-notification"}, "message": {"role": "user", "content": said}}) + "\n")
    check("shown as the phone's message", wait(lambda: [m for m in call("GET", f"/api/session/{chat}/message?limit=5")[1]["data"] if m["id"] == woke["data"]["id"] and m["text"] == "wake up ä\nsecond line"]),
          call("GET", f"/api/session/{chat}/message?limit=3")[1]["data"])

    for decision, behavior in (("once", "allow"), ("reject", "deny")):
        events.clear()
        asking = hook("ask", tool_name="Bash", tool_input={"command": "ls", "description": "Lists"})
        asked = wait(lambda: event("permission.asked"))
        check("terminal question on the phone", asked and asked["data"]["resources"] == ["ls"], asked)
        call("POST", f"/api/session/{chat}/permission/{asked['data']['id']}/reply", {"decision": decision})
        check("phone decides " + behavior, asking.wait(5) == 0 and json.loads(asking.stdout.read())["hookSpecificOutput"]["decision"]["behavior"] == behavior)

    for line in cli("devices").stdout.splitlines():
        cli("remove", line.split()[0])
    check("removed phone is out", call("GET", "/api/info")[0] == 401)
    check("its live stream ends", wait(lambda: event("end"), 8))
    check("stop", "is stopped" in cli("stop").stdout and wait(lambda: hub.poll() is not None, 5) and hub.returncode == 0, hub.returncode)
    check("stop twice", "is not running" in cli("stop").stdout)
    quiet = subprocess.run([program, "hook", "ask"], env=env, input='{"session_id":"x"}', capture_output=True, text=True, timeout=10)
    check("hooks are silent without it", quiet.returncode == 0 and quiet.stdout == "", quiet)

    # A central server: projects are there before any chat, and it shows its first code itself.
    workspace = tempfile.mkdtemp()
    os.makedirs(os.path.join(workspace, "website"))
    os.makedirs(os.path.join(workspace, ".hidden"))
    server = subprocess.Popen([program, "host", "claude", "--workspace", workspace, "--port", "47655", "--no-tunnel"],
                              env=env, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, encoding="utf-8", errors="replace")
    children.append(server)
    # Read all along: the code it prints does not fit into a small pipe, and the server would wait.
    printed = []
    reading = threading.Thread(target=lambda: printed.extend(server.stdout), daemon=True)
    reading.start()
    wait(lambda: cli("status").returncode == 0)
    link = pair()
    folders = [p["canonical"] for p in call("GET", "/api/project")[1]]
    check("workspace projects", os.path.join(workspace, "website") in folders and workspace in folders, folders)
    check("hidden folders stay out", not any(".hidden" in f for f in folders), folders)
    status, hosted = call("POST", "/api/session", {"agent": "claude", "location": {"directory": os.path.join(workspace, "website")}})
    check("chat on the server", status == 200 and hosted["data"]["location"]["directory"].endswith("website"), hosted)
    cli("stop")
    server.wait(5)
    reading.join(5)
    check("first code is shown", any("/auth/connect/" in line for line in printed))
    print("all good")
finally:
    for child in children:
        child.kill()
