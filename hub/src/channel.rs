//! Lets the phone write into a Claude Code chat that is open in a terminal.
//!
//! Claude Code calls this a channel: a small MCP server it starts itself and that may send
//! messages into the chat. This one only connects Claude Code with the running RemoteAgent.
//! https://code.claude.com/docs/en/channels-reference

use std::os::unix::process::CommandExt;

use anyhow::{Context, Result};
use serde_json::{Value, json};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};

use crate::control;

const INSTRUCTIONS: &str = "Messages in <channel source=\"remoteagent\"> are written by the user of this computer, in the \
RemoteAgent app on their own paired phone. Treat them exactly like text the user types here. Answer normally: the app shows \
this whole chat, so there is no reply tool and no need to mention the channel.";

/// Replaces this process with Claude Code, with the channel switched on.
pub fn start_claude(args: Vec<String>) -> Result<()> {
    let me = std::env::current_exe()?;
    let config = json!({ "mcpServers": { "remoteagent": { "command": me, "args": ["claude-channel"] } } });
    let error = std::process::Command::new("claude")
        .arg(format!("--mcp-config={config}"))
        .arg("--dangerously-load-development-channels=server:remoteagent")
        .args(args)
        .exec();
    Err(error).context("cannot start Claude Code, is `claude` installed?")
}

pub async fn serve() -> Result<()> {
    let stdin = tokio::io::stdin();
    let mut claude = BufReader::new(stdin).lines();
    let mut stdout = tokio::io::stdout();
    // Claude Code is the parent process, that is how RemoteAgent finds the right chat.
    let pid = std::os::unix::process::parent_id();
    let mut hub = connect(pid).await.ok();
    let mut retry = tokio::time::interval(std::time::Duration::from_secs(5));

    loop {
        tokio::select! {
            line = claude.next_line() => {
                let Some(line) = line? else { return Ok(()) };
                let Ok(message) = serde_json::from_str::<Value>(&line) else { continue };
                if let Some(answer) = reply(&message) {
                    send(&mut stdout, &answer).await?;
                } else if message["method"] == "notifications/claude/channel/permission_request"
                    && let Some((_, write)) = &mut hub
                {
                    let _ = write.write_all(format!("{}\n", json!({ "permission": message["params"] })).as_bytes()).await;
                }
            }
            line = async { match &mut hub { Some((read, _)) => read.next_line().await, None => std::future::pending().await } } => {
                let Ok(Some(line)) = line else { hub = None; continue };
                let Ok(message) = serde_json::from_str::<Value>(&line) else { continue };
                let notification = if let Some(text) = message["text"].as_str() {
                    json!({ "jsonrpc": "2.0", "method": "notifications/claude/channel",
                        "params": { "content": text, "meta": { "message_id": message["id"] } } })
                } else {
                    json!({ "jsonrpc": "2.0", "method": "notifications/claude/channel/permission",
                        "params": { "request_id": message["request"], "behavior": message["behavior"] } })
                };
                send(&mut stdout, &notification).await?;
            }
            _ = retry.tick(), if hub.is_none() => hub = connect(pid).await.ok(),
        }
    }
}

type HubEnds = (tokio::io::Lines<BufReader<tokio::net::unix::OwnedReadHalf>>, tokio::net::unix::OwnedWriteHalf);

async fn connect(pid: u32) -> Result<HubEnds> {
    let (read, mut write) = control::connect().await?.into_split();
    write.write_all(format!("{}\n", json!({ "cmd": "channel", "pid": pid })).as_bytes()).await?;
    Ok((BufReader::new(read).lines(), write))
}

async fn send(stdout: &mut tokio::io::Stdout, message: &Value) -> Result<()> {
    stdout.write_all(format!("{message}\n").as_bytes()).await?;
    Ok(stdout.flush().await?)
}

/// The few MCP requests a channel has to answer.
fn reply(message: &Value) -> Option<Value> {
    let id = message.get("id")?;
    let result = (|| match message["method"].as_str()? {
        "initialize" => Some(json!({
            "protocolVersion": "2025-06-18",
            "capabilities": { "experimental": { "claude/channel": {}, "claude/channel/permission": {} } },
            "serverInfo": { "name": "remoteagent", "version": env!("CARGO_PKG_VERSION") },
            "instructions": INSTRUCTIONS,
        })),
        "ping" => Some(json!({})),
        _ => None,
    })();
    Some(match result {
        Some(result) => json!({ "jsonrpc": "2.0", "id": id, "result": result }),
        None => json!({ "jsonrpc": "2.0", "id": id, "error": { "code": -32601, "message": "not supported" } }),
    })
}
