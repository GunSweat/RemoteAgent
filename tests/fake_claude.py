"""Stands in for Claude Code in the tests: asks for permission once, then answers."""

import json
import os
import sys
import time


def send(message):
    print(json.dumps(message), flush=True)


def main():
    args = sys.argv[1:]
    with open(os.path.join(os.environ["CLAUDE_CONFIG_DIR"], "args.txt"), "a", encoding="utf-8") as file:
        file.write(" ".join(args) + "\n")
    flag = "--session-id" if "--session-id" in args else "--resume"
    chat = args[args.index(flag) + 1]
    folder = os.path.join(os.environ["CLAUDE_CONFIG_DIR"], "projects", "test")
    os.makedirs(folder, exist_ok=True)
    now = time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime())

    def write(row):
        with open(os.path.join(folder, chat + ".jsonl"), "a", encoding="utf-8") as file:
            file.write(json.dumps({"timestamp": now, "cwd": os.getcwd(), **row}) + "\n")

    for line in sys.stdin:
        message = json.loads(line)
        if message["type"] == "user":
            write({"type": "user", "uuid": message["uuid"], "message": message["message"]})
            request = {"subtype": "can_use_tool", "tool_name": "Bash", "input": {"command": "echo ä"}}
            send({"type": "control_request", "request_id": "r1", "request": request})
        elif message["type"] == "control_response":
            text = message["response"]["response"]["behavior"]
            send({"type": "stream_event", "event": {"type": "message_start", "message": {"id": "m1", "model": "fake"}}})
            send({"type": "stream_event", "event": {"type": "content_block_start", "index": 0, "content_block": {"type": "text"}}})
            send({"type": "stream_event", "event": {"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": text}}})
            write({"type": "assistant", "message": {"id": "m1", "model": "fake", "content": [{"type": "text", "text": text}]}})
            send({"type": "result", "is_error": False})


main()
