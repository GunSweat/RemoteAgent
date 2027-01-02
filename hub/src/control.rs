//! Local control, only for this user. Used by the command line and by Claude Code.

use std::sync::Arc;

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};

use crate::{
    Hub,
    system::{self, Listener, Local},
};

pub async fn connect() -> Result<Local> {
    system::connect().await.context("RemoteAgent is not running, start it with `remoteagent`")
}

/// Sends one command and waits for the answer.
pub async fn ask(command: Value) -> Result<Value> {
    let mut stream = connect().await?;
    stream.write_all(format!("{command}\n").as_bytes()).await?;
    let mut line = String::new();
    BufReader::new(stream).read_line(&mut line).await?;
    let answer: Value = serde_json::from_str(&line).context("no answer")?;
    if let Some(error) = answer["error"].as_str() {
        bail!("{error}");
    }
    Ok(answer)
}

pub async fn serve(mut listener: Listener, hub: Arc<Hub>) {
    loop {
        match listener.accept().await {
            Ok(stream) => {
                let hub = hub.clone();
                tokio::spawn(async move {
                    if let Err(e) = answer(stream, hub).await {
                        tracing::debug!("control: {e:#}");
                    }
                });
            }
            Err(e) => {
                tracing::warn!("control: {e}");
                tokio::time::sleep(std::time::Duration::from_secs(1)).await;
            }
        }
    }
}

async fn answer(stream: Local, hub: Arc<Hub>) -> Result<()> {
    let (read, mut write) = tokio::io::split(stream);
    let mut read = BufReader::new(read);
    let mut line = String::new();
    read.read_line(&mut line).await?;
    let command: Value = serde_json::from_str(&line)?;
    let reply = match command["cmd"].as_str() {
        Some("channel") => {
            let pid = command["pid"].as_u64().context("no pid")? as u32;
            return hub.claude.clone().channel(pid, read, write).await;
        }
        Some("hook_wait") => {
            let session = command["session"].as_str().context("no session")?;
            return hub.claude.clone().wait(session, command["cwd"].as_str(), read, write).await;
        }
        Some("hook_ask") => return hub.claude.clone().ask(&command, read, write).await,
        Some("pair") => match hub.address.borrow().clone() {
            Some(address) => json!({ "link": format!("{address}/auth/connect/{}", hub.auth.new_code()) }),
            None => json!({ "error": "the tunnel is not ready yet, try again in a few seconds" }),
        },
        Some("stop") => {
            write.write_all(b"{}\n").await?;
            hub.stop.notify_one();
            return Ok(());
        }
        Some("status") => {
            let (chats, open) = hub.claude.counts();
            json!({
                "address": *hub.address.borrow(),
                "opencode": hub.opencode.running().await,
                "claudeChats": chats,
                "claudeOpen": open,
                "codex": hub.codex.available(),
                "devices": hub.auth.devices().len(),
            })
        }
        Some("devices") => {
            let devices: Vec<Value> =
                hub.auth.devices().iter().map(|d| json!({ "id": d.id, "name": d.name, "created": d.created, "seen": d.seen })).collect();
            json!({ "devices": devices })
        }
        Some("remove") => json!({ "removed": hub.auth.remove(command["id"].as_str().unwrap_or(""))? }),
        _ => json!({ "error": "unknown command" }),
    };
    write.write_all(format!("{reply}\n").as_bytes()).await?;
    Ok(())
}
