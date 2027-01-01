//! Local control: a socket only this user can open. Used by the command line and by Claude Code.

use std::{os::unix::fs::PermissionsExt, path::PathBuf, sync::Arc};

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use tokio::{
    io::{AsyncBufReadExt, AsyncWriteExt, BufReader},
    net::{UnixListener, UnixStream},
};

use crate::Hub;

pub fn path() -> Result<PathBuf> {
    if let Some(path) = std::env::var_os("REMOTEAGENT_SOCKET") {
        return Ok(path.into());
    }
    let dir = match dirs::runtime_dir() {
        Some(dir) => dir,
        None => crate::data_dir()?,
    };
    Ok(dir.join("remoteagent.sock"))
}

pub async fn bind() -> Result<UnixListener> {
    let path = path()?;
    if UnixStream::connect(&path).await.is_ok() {
        bail!("RemoteAgent is already running");
    }
    let _ = std::fs::remove_file(&path);
    let listener = UnixListener::bind(&path).with_context(|| format!("cannot open {}", path.display()))?;
    std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o600))?;
    Ok(listener)
}

pub fn cleanup() {
    if let Ok(path) = path() {
        let _ = std::fs::remove_file(path);
    }
}

pub async fn connect() -> Result<UnixStream> {
    UnixStream::connect(path()?).await.context("RemoteAgent is not running, start it with `remoteagent`")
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

pub async fn serve(listener: UnixListener, hub: Arc<Hub>) {
    loop {
        match listener.accept().await {
            Ok((stream, _)) => {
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

async fn answer(stream: UnixStream, hub: Arc<Hub>) -> Result<()> {
    let (read, mut write) = stream.into_split();
    let mut read = BufReader::new(read);
    let mut line = String::new();
    read.read_line(&mut line).await?;
    let command: Value = serde_json::from_str(&line)?;
    let reply = match command["cmd"].as_str() {
        Some("channel") => {
            let pid = command["pid"].as_u64().context("no pid")? as u32;
            return hub.claude.clone().channel(pid, read, write).await;
        }
        Some("pair") => match hub.address.borrow().clone() {
            Some(address) => json!({ "link": format!("{address}/auth/connect/{}", hub.auth.new_code()) }),
            None => json!({ "error": "the tunnel is not ready yet, try again in a few seconds" }),
        },
        Some("status") => {
            let (chats, open) = hub.claude.counts();
            json!({
                "address": *hub.address.borrow(),
                "opencode": hub.opencode.running().await,
                "claudeChats": chats,
                "claudeOpen": open,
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
