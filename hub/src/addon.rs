//! The add-on for Claude Code: a plugin with hooks, so that the phone can write into a normal
//! `claude` terminal and answer its permission questions.
//!
//! - A background hook waits for a message from the phone. When one comes it ends with code 2,
//!   which wakes Claude Code with the text (`asyncRewake`).
//! - The permission hook runs next to the terminal's own question. Whoever answers first wins.

use std::{path::PathBuf, process::Command, time::Duration};

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};

use crate::{control, system};

const NAME: &str = "remoteagent";
const PLUGIN: &str = "remoteagent@remoteagent";

/// Writes the plugin and its marketplace to disk and returns the folder.
pub fn write() -> Result<PathBuf> {
    let root = crate::data_dir()?.join("addon");
    let plugin = root.join(NAME);
    std::fs::create_dir_all(root.join(".claude-plugin"))?;
    std::fs::create_dir_all(plugin.join(".claude-plugin"))?;
    std::fs::create_dir_all(plugin.join("hooks"))?;
    let about = "Write into this terminal and answer its permission questions from the RemoteAgent app";
    let version = env!("CARGO_PKG_VERSION");
    let me = std::env::current_exe()?;
    let hook = |kind: &str, timeout: u32| json!({ "type": "command", "command": me, "args": ["hook", kind], "timeout": timeout });
    let wait = {
        let mut hook = hook("wait", 86400);
        hook["asyncRewake"] = json!(true);
        json!([{ "hooks": [hook] }])
    };
    let files = [
        (root.join(".claude-plugin").join("marketplace.json"), json!({
            "name": NAME, "owner": { "name": "RemoteAgent" },
            "plugins": [{ "name": NAME, "source": "./remoteagent", "description": about }],
        })),
        (plugin.join(".claude-plugin").join("plugin.json"), json!({ "name": NAME, "version": version, "description": about })),
        (plugin.join("hooks").join("hooks.json"), json!({ "hooks": {
            "SessionStart": wait, "Stop": wait,
            "PermissionRequest": [{ "hooks": [hook("ask", 3600)] }],
        } })),
    ];
    for (path, content) in files {
        std::fs::write(&path, serde_json::to_string_pretty(&content)?).with_context(|| format!("cannot write {}", path.display()))?;
    }
    Ok(root)
}

fn claude(args: &[&str]) -> Result<bool> {
    let status = Command::new(system::claude()).args(args).status().context("cannot start Claude Code, is `claude` installed?")?;
    Ok(status.success())
}

pub fn install() -> Result<()> {
    let root = write()?;
    let root = root.to_string_lossy();
    if !claude(&["plugin", "marketplace", "add", &root])? && !claude(&["plugin", "marketplace", "update", NAME])? {
        bail!("Claude Code did not take the add-on");
    }
    // An older version is replaced. Failing is fine if there is none.
    let quiet = |args: &[&str]| Command::new(system::claude()).args(args).output();
    let _ = quiet(&["plugin", "uninstall", PLUGIN]);
    if !claude(&["plugin", "install", PLUGIN])? {
        bail!("Claude Code did not install the add-on");
    }
    println!("\nInstalled. Claude Code terminals started from now on can be used from your phone.");
    println!("Keep `remoteagent` running. To take it out again: `remoteagent addon remove`.");
    Ok(())
}

pub fn remove() -> Result<()> {
    let removed = claude(&["plugin", "uninstall", PLUGIN])?;
    claude(&["plugin", "marketplace", "remove", NAME])?;
    if !removed {
        bail!("the add-on was not installed");
    }
    Ok(())
}

/// What the hooks run. Without a running RemoteAgent they stay silent.
pub async fn hook(kind: &str) -> Result<()> {
    // Chats that RemoteAgent runs itself already reach the phone.
    if std::env::var_os("REMOTEAGENT_OFF").is_some() {
        return Ok(());
    }
    let mut input = String::new();
    tokio::io::stdin().read_to_string(&mut input).await?;
    let input: Value = serde_json::from_str(&input)?;
    let command = json!({ "cmd": format!("hook_{kind}"), "session": input["session_id"], "cwd": input["cwd"], "tool": input["tool_name"],
        "input": input["tool_input"], "suggestions": input["permission_suggestions"] });
    // Claude Code started this. When it is gone, nobody is left to tell.
    let parent = system::parent_pid().context("cannot find Claude Code")?;
    loop {
        if let Some(answer) = ask_hub(&command, parent).await {
            if let Some(text) = answer["text"].as_str() {
                eprintln!("{text}");
                std::process::exit(2);
            }
            if let Some(decision) = answer.get("decision") {
                println!("{}", json!({ "hookSpecificOutput": { "hookEventName": "PermissionRequest", "decision": decision } }));
            }
            return Ok(());
        }
        // RemoteAgent is not running or was restarted. A waiting hook tries again, a question does not.
        if kind != "wait" || !system::alive(parent) {
            return Ok(());
        }
        tokio::time::sleep(Duration::from_secs(5)).await;
    }
}

async fn ask_hub(command: &Value, parent: u32) -> Option<Value> {
    let (read, mut write) = tokio::io::split(control::connect().await.ok()?);
    write.write_all(format!("{command}\n").as_bytes()).await.ok()?;
    let mut lines = BufReader::new(read).lines();
    let mut check = tokio::time::interval(Duration::from_secs(2));
    loop {
        tokio::select! {
            line = lines.next_line() => return serde_json::from_str(&line.ok()??).ok(),
            _ = check.tick() => if !system::alive(parent) { return Some(json!({})) },
        }
    }
}
