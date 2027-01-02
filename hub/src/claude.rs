//! Claude Code: finds all chats, follows them live and continues them.
//!
//! A chat that is open in a terminal is only read. Writing into it goes through the channel
//! (see channel.rs). Every other chat is continued by starting `claude -p --resume` for one turn.

use std::{
    collections::{BTreeSet, HashMap, HashSet},
    path::{Path, PathBuf},
    process::Stdio,
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use tokio::{
    io::{AsyncBufReadExt, AsyncWriteExt, BufReader},
    process::Command,
    sync::{mpsc, oneshot},
};

use crate::{
    Bus,
    auth::write_private,
    home, now,
    system::{self, LocalRead, LocalWrite, alive},
    transcript::{Chat, PROVIDER, finish_tool},
};

pub const PREFIX: &str = "claude_";
const TICK: Duration = Duration::from_millis(700);
const KEEP_OPEN: Duration = Duration::from_secs(15 * 60);

/// An error with the HTTP status the phone gets.
#[derive(Debug)]
pub struct Fail(pub u16, pub String);

impl From<anyhow::Error> for Fail {
    fn from(e: anyhow::Error) -> Self {
        Fail(500, format!("{e:#}"))
    }
}

fn no<T>(status: u16, message: &str) -> Result<T, Fail> {
    Err(Fail(status, message.into()))
}

/// What the phone changed about a chat. Claude Code's own files stay untouched.
/// Claude Code's permission modes, the way the app shows them.
pub const MODES: [(&str, &str, &str); 6] = [
    ("default", "Ask first", "Asks before it runs commands or changes files"),
    ("acceptEdits", "Accept edits", "Changes files on its own, asks before commands"),
    ("plan", "Plan", "Reads and makes a plan, changes nothing"),
    ("auto", "Auto", "Works on its own, Claude checks risky actions first"),
    ("dontAsk", "Don't ask", "Does only what is already allowed, refuses the rest"),
    ("bypassPermissions", "Bypass permissions", "Does everything without any check. Be careful"),
];
/// What the app sends back for a mode, for example `claude:auto`.
pub const MODE: &str = "claude:";

#[derive(Default, Serialize, Deserialize)]
#[serde(default)]
struct Prefs {
    titles: HashMap<String, String>,
    models: HashMap<String, String>,
    hidden: BTreeSet<String>,
    /// The permission mode chosen for a chat.
    modes: HashMap<String, String>,
}

struct Terminal {
    pid: u32,
    busy: bool,
}

struct Runner {
    pid: Option<u32>,
    input: mpsc::UnboundedSender<Value>,
    waiting: HashSet<String>,
    interrupted: bool,
}

/// A question that waits for an answer from the phone.
struct Ask {
    chat: String,
    info: Value,
    form: bool,
    via: Via,
}

enum Via {
    Runner { request: String, input: Value, always: Value },
    Channel { pid: u32, request: String, tool: String },
    /// The add-on's permission hook. The question is over when `reply` is dropped.
    Hook { reply: Option<oneshot::Sender<Value>>, always: Value },
}

struct Draft {
    cwd: String,
    title: Option<String>,
    created: u64,
}

#[derive(Default)]
struct Inner {
    chats: HashMap<String, Chat>,
    open: HashMap<String, (Chat, Instant)>,
    terminals: HashMap<String, Terminal>,
    runners: HashMap<String, Runner>,
    channels: HashMap<u32, mpsc::UnboundedSender<Value>>,
    asks: HashMap<String, Ask>,
    drafts: HashMap<String, Draft>,
    prefs: Prefs,
    /// Own processes that are just closing.
    ended: HashSet<u32>,
    /// Chats with changes that were read but not announced yet.
    changed: HashSet<String>,
    /// Terminals with the add-on.
    addon: HashSet<String>,
    /// Their hooks that wait for a message, numbered to tell them apart.
    waiters: HashMap<String, (u64, oneshot::Sender<String>)>,
    next_waiter: u64,
    /// Messages for a terminal whose hook is not waiting just now: ID and text.
    mail: HashMap<String, Vec<(String, String)>>,
}

pub struct Claude {
    projects: PathBuf,
    sessions: PathBuf,
    prefs_file: PathBuf,
    program: PathBuf,
    bus: Bus,
    inner: Mutex<Inner>,
}

impl Claude {
    pub fn new(data: &Path, bus: Bus) -> Result<Arc<Self>> {
        let root = std::env::var_os("CLAUDE_CONFIG_DIR").map(PathBuf::from).unwrap_or_else(|| home().join(".claude"));
        let prefs_file = data.join("claude.json");
        let prefs = std::fs::read(&prefs_file).ok().and_then(|raw| serde_json::from_slice(&raw).ok()).unwrap_or_default();
        Ok(Arc::new(Self {
            projects: root.join("projects"),
            sessions: root.join("sessions"),
            prefs_file,
            program: system::claude(),
            bus,
            inner: Mutex::new(Inner { prefs, ..Default::default() }),
        }))
    }

    pub fn counts(&self) -> (usize, usize) {
        let inner = self.inner.lock().unwrap();
        (inner.chats.values().filter(|c| c.is_real()).count(), inner.terminals.len())
    }

    // ------------------------------------------------------------------ following the files

    pub async fn watch(self: Arc<Self>) {
        let mut round = 0u32;
        loop {
            tokio::task::block_in_place(|| self.look(round.is_multiple_of(4)));
            round = round.wrapping_add(1);
            tokio::time::sleep(TICK).await;
        }
    }

    fn look(&self, search: bool) {
        let mut terminals = self.terminals();
        let mut inner = self.inner.lock().unwrap();
        let inner = &mut *inner;
        // The processes started here register themselves like a terminal does.
        terminals.retain(|id, t| inner.runners.get(id).is_none_or(|r| r.pid != Some(t.pid)) && !inner.ended.contains(&t.pid));
        inner.ended.retain(|pid| alive(*pid));

        if search {
            for path in chat_files(&self.projects) {
                let Some(id) = path.file_stem().and_then(|s| s.to_str()).map(str::to_string) else { continue };
                inner.chats.entry(id).or_insert_with(|| Chat::new(path, false));
            }
        }
        for (id, chat) in &mut inner.chats {
            let (was_real, title, model) = (chat.is_real(), chat.title().map(str::to_string), chat.model.clone());
            if chat.read().unwrap_or(false) && chat.is_real() && (!was_real || chat.title() != title.as_deref()) {
                self.bus.emit("session.updated", json!({ "sessionID": format!("{PREFIX}{id}") }));
            }
            // The model was changed in the terminal. The phone goes on with the same one.
            if terminals.contains_key(id)
                && chat.model != model
                && let Some(model) = chat.model.as_deref().map(family)
            {
                if inner.prefs.models.get(id).is_some_and(|m| m != model) {
                    inner.prefs.models.insert(id.clone(), model.into());
                    let _ = self.save(&inner.prefs);
                }
                let model = json!({ "id": model, "providerID": PROVIDER });
                self.bus.emit("session.model.selected", json!({ "sessionID": format!("{PREFIX}{id}"), "model": model }));
            }
        }
        inner.open.retain(|id, (_, used)| used.elapsed() < KEEP_OPEN || inner.runners.contains_key(id));
        for (id, (chat, _)) in &mut inner.open {
            // While the phone's own turn runs, its text already arrives word by word.
            if (chat.read().unwrap_or(false) | inner.changed.remove(id)) && !inner.runners.contains_key(id) {
                self.bus.emit("session.messages.changed", json!({ "sessionID": format!("{PREFIX}{id}") }));
            }
        }

        for (id, terminal) in &terminals {
            let before = inner.terminals.get(id);
            if before.is_some_and(|b| b.busy) != terminal.busy {
                let kind = if terminal.busy { "session.execution.started" } else { "session.execution.succeeded" };
                self.bus.emit(kind, json!({ "sessionID": format!("{PREFIX}{id}") }));
            }
            if before.is_none() {
                self.bus.emit("session.updated", json!({ "sessionID": format!("{PREFIX}{id}") }));
            }
        }
        for (id, before) in &inner.terminals {
            if !terminals.contains_key(id) {
                let kind = if before.busy { "session.execution.interrupted" } else { "session.updated" };
                self.bus.emit(kind, json!({ "sessionID": format!("{PREFIX}{id}") }));
            }
        }
        for id in inner.terminals.keys().filter(|id| !terminals.contains_key(*id)) {
            inner.addon.remove(id);
            inner.waiters.remove(id);
            inner.mail.remove(id);
            // Closed again without a word.
            if !inner.chats.contains_key(id) {
                inner.drafts.remove(id);
            }
        }
        inner.terminals = terminals;

        // A question answered in the terminal is over: its tool is no longer waiting.
        let over: Vec<String> = inner
            .asks
            .iter()
            .filter(|(_, ask)| match &ask.via {
                Via::Channel { pid, tool, .. } => {
                    !inner.channels.contains_key(pid)
                        || inner.open.get(&ask.chat).is_some_and(|(chat, _)| {
                            !chat.messages.iter().rev().take(6).any(|m| {
                                m["content"].as_array().is_some_and(|parts| {
                                    parts.iter().any(|p| p["name"] == **tool && p["state"]["status"] == "running")
                                })
                            })
                        })
                        && now().saturating_sub(ask.info["created"].as_u64().unwrap_or(0)) > 3000
                }
                Via::Runner { .. } => false,
                // Answered in the terminal, once no tool waits any more. Questions of helpers come
                // from inside a tool, so any running one counts.
                Via::Hook { .. } => {
                    inner.open.get(&ask.chat).is_some_and(|(chat, _)| {
                        !chat.messages.iter().rev().take(6).any(|m| {
                            m["content"].as_array().is_some_and(|parts| parts.iter().any(|p| p["state"]["status"] == "running"))
                        })
                    }) && now().saturating_sub(ask.info["created"].as_u64().unwrap_or(0)) > 3000
                }
            })
            .map(|(id, _)| id.clone())
            .collect();
        for id in over {
            self.drop_ask(inner, &id);
        }
    }

    /// Finds the file of a new chat without waiting for the next search.
    fn find(&self, inner: &mut Inner, id: &str) {
        if !inner.chats.contains_key(id)
            && let Some(path) = chat_files(&self.projects).into_iter().find(|p| p.file_stem().is_some_and(|s| s == id))
        {
            let mut chat = Chat::new(path, false);
            let _ = chat.read();
            inner.chats.insert(id.into(), chat);
        }
    }

    /// Chats that are open in a terminal right now.
    fn terminals(&self) -> HashMap<String, Terminal> {
        let mut found = HashMap::new();
        for entry in std::fs::read_dir(&self.sessions).into_iter().flatten().flatten() {
            if entry.path().extension().is_none_or(|e| e != "json") {
                continue;
            }
            let Some(info) = std::fs::read(entry.path()).ok().and_then(|raw| serde_json::from_slice::<Value>(&raw).ok()) else { continue };
            let (Some(pid), Some(id)) = (info["pid"].as_u64(), info["sessionId"].as_str()) else { continue };
            if info["kind"] == "interactive" && alive(pid as u32) {
                found.insert(id.to_string(), Terminal { pid: pid as u32, busy: info["status"].as_str().is_some_and(|s| s != "idle") });
            }
        }
        found
    }

    // ------------------------------------------------------------------ what the phone sees

    pub fn list(&self) -> Vec<Value> {
        let inner = self.inner.lock().unwrap();
        let chats = inner.chats.iter().filter(|(id, c)| c.is_real() && !inner.prefs.hidden.contains(*id)).map(|(id, _)| id);
        let drafts = inner.drafts.keys().filter(|id| !inner.chats.contains_key(*id));
        chats.chain(drafts).filter_map(|id| info(&inner, id)).collect()
    }

    pub fn info(&self, id: &str) -> Result<Value, Fail> {
        info(&self.inner.lock().unwrap(), id).map_or_else(|| no(404, "This chat does not exist"), Ok)
    }

    pub fn active(&self) -> Vec<String> {
        let inner = self.inner.lock().unwrap();
        let terminals = inner.terminals.iter().filter(|(_, t)| t.busy).map(|(id, _)| id);
        terminals.chain(inner.runners.keys()).map(|id| format!("{PREFIX}{id}")).collect()
    }

    pub fn messages(&self, id: &str, limit: usize, cursor: Option<&str>) -> Result<Value, Fail> {
        let mut inner = self.inner.lock().unwrap();
        let busy = inner.runners.contains_key(id) || inner.terminals.get(id).is_some_and(|t| t.busy);
        tokio::task::block_in_place(|| self.find(&mut inner, id));
        if let Some(chat) = tokio::task::block_in_place(|| open(&mut inner, id)) {
            return Ok(chat.page(limit, cursor, busy));
        }
        if inner.drafts.contains_key(id) {
            return Ok(json!({ "data": [], "cursor": {} }));
        }
        no(404, "This chat does not exist")
    }

    pub fn asks(&self, form: bool, chat: Option<&str>) -> Vec<Value> {
        let inner = self.inner.lock().unwrap();
        inner.asks.values().filter(|a| a.form == form && chat.is_none_or(|c| c == a.chat)).map(|a| a.info.clone()).collect()
    }

    // ------------------------------------------------------------------ changes from the phone

    pub fn create(&self, cwd: &str, title: Option<&str>) -> Result<Value, Fail> {
        if !Path::new(cwd).is_absolute() || !Path::new(cwd).is_dir() {
            return no(400, "This folder does not exist on the computer");
        }
        let id = uuid::Uuid::new_v4().to_string();
        let mut inner = self.inner.lock().unwrap();
        inner.drafts.insert(id.clone(), Draft { cwd: cwd.into(), title: title.map(str::to_string), created: now() });
        if let Some(title) = title {
            inner.prefs.titles.insert(id.clone(), title.to_string());
            self.save(&inner.prefs)?;
        }
        info(&inner, &id).map_or_else(|| no(500, "The chat could not be created"), Ok)
    }

    pub fn rename(&self, id: &str, title: &str) -> Result<(), Fail> {
        let mut inner = self.inner.lock().unwrap();
        inner.prefs.titles.insert(id.into(), title.trim().into());
        self.save(&inner.prefs)?;
        self.bus.emit("session.renamed", json!({ "sessionID": format!("{PREFIX}{id}"), "title": title.trim() }));
        Ok(())
    }

    pub fn hide(&self, id: &str) -> Result<(), Fail> {
        let mut inner = self.inner.lock().unwrap();
        inner.prefs.hidden.insert(id.into());
        self.save(&inner.prefs)?;
        self.bus.emit("session.archived", json!({ "sessionID": format!("{PREFIX}{id}") }));
        Ok(())
    }

    pub fn set_model(&self, id: &str, model: &str) -> Result<(), Fail> {
        if model.is_empty() || !model.chars().all(|c| c.is_ascii_alphanumeric() || "-._[]".contains(c)) || model.starts_with('-') {
            return no(400, "Unknown model");
        }
        let mut inner = self.inner.lock().unwrap();
        if inner.terminals.contains_key(id) {
            return no(409, "This chat is open in a terminal, change the model there with /model");
        }
        inner.prefs.models.insert(id.into(), model.into());
        self.save(&inner.prefs)?;
        let model = json!({ "id": model, "providerID": PROVIDER });
        self.bus.emit("session.model.selected", json!({ "sessionID": format!("{PREFIX}{id}"), "model": model }));
        Ok(())
    }

    pub fn set_mode(&self, id: &str, mode: &str) -> Result<(), Fail> {
        if !MODES.iter().any(|(known, ..)| *known == mode) {
            return no(400, "Unknown mode");
        }
        let mut inner = self.inner.lock().unwrap();
        if inner.terminals.contains_key(id) {
            return no(409, "This chat is open in a terminal, change the mode there with Shift+Tab");
        }
        inner.prefs.modes.insert(id.into(), mode.into());
        self.save(&inner.prefs)?;
        // A running answer follows at once.
        if let Some(runner) = inner.runners.get(id) {
            let _ = runner.input.send(json!({ "type": "control_request", "request_id": uuid::Uuid::new_v4().to_string(),
                "request": { "subtype": "set_permission_mode", "mode": mode } }));
        }
        self.bus.emit("session.agent.selected", json!({ "sessionID": format!("{PREFIX}{id}"), "agent": format!("{MODE}{mode}") }));
        Ok(())
    }

    fn save(&self, prefs: &Prefs) -> Result<()> {
        write_private(&self.prefs_file, &serde_json::to_vec_pretty(prefs)?)
    }

    pub fn prompt(self: &Arc<Self>, id: &str, text: &str, files: &[Value]) -> Result<Value, Fail> {
        let message = uuid::Uuid::new_v4().to_string();
        let answer = json!({ "data": { "id": message, "type": "user", "time": { "created": now() } } });
        let mut inner = self.inner.lock().unwrap();

        if let Some(terminal) = inner.terminals.get(id) {
            let channel = inner.channels.get(&terminal.pid);
            if channel.is_none() && !inner.addon.contains(id) {
                return no(409, "This chat is open in a terminal. To write into it from the phone, run `remoteagent addon install` on the computer and open it again.");
            }
            if !files.is_empty() {
                return no(400, "Files cannot be sent into a chat that is open in a terminal");
            }
            match channel {
                Some(channel) => {
                    if channel.send(json!({ "id": message, "text": text })).is_err() {
                        return no(503, "The connection to the terminal was lost");
                    }
                }
                None => {
                    inner.mail.entry(id.into()).or_default().push((message, text.into()));
                    deliver(&mut inner, id);
                }
            }
            return Ok(answer);
        }

        let mut content = Vec::new();
        for file in files {
            content.push(attachment(file)?);
        }
        content.push(json!({ "type": "text", "text": text }));
        let line = json!({ "type": "user", "uuid": message, "message": { "role": "user", "content": content } });
        if let Some(runner) = inner.runners.get_mut(id) {
            runner.waiting.insert(message);
            if runner.input.send(line).is_err() {
                return no(503, "Claude Code is just finishing, try again");
            }
            return Ok(answer);
        }

        tokio::task::block_in_place(|| self.find(&mut inner, id));
        let session = info(&inner, id).ok_or(Fail(404, "This chat does not exist".into()))?;
        let cwd = session["location"]["directory"].as_str().unwrap_or("").to_string();
        if !Path::new(&cwd).is_dir() {
            return no(409, "The folder of this chat no longer exists on the computer");
        }
        let mut command = Command::new(&self.program);
        command
            .args(["-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose"])
            .args(["--include-partial-messages", "--permission-prompt-tool", "stdio"])
            .args([if inner.chats.contains_key(id) { "--resume" } else { "--session-id" }, id])
            .current_dir(&cwd)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        if let Some(model) = inner.prefs.models.get(id) {
            command.args(["--model", model]);
        }
        if let Some(mode) = inner.prefs.modes.get(id) {
            command.args(["--permission-mode", mode]);
        }
        command.env("REMOTEAGENT_OFF", "1");
        // Do not look like a part of another Claude Code chat when started from one.
        if std::env::var_os("CLAUDECODE").is_some() {
            for (key, _) in std::env::vars_os() {
                if key.to_str().is_some_and(|k| k == "CLAUDECODE" || k.starts_with("CLAUDE_CODE_") && k != "CLAUDE_CODE_OAUTH_TOKEN") {
                    command.env_remove(key);
                }
            }
        }
        let child = command.spawn().context("Claude Code could not be started")?;
        tokio::task::block_in_place(|| open(&mut inner, id));
        let (input, lines) = mpsc::unbounded_channel();
        let _ = input.send(line);
        inner.runners.insert(id.into(), Runner { pid: child.id(), input, waiting: HashSet::from([message]), interrupted: false });
        self.bus.emit("session.execution.started", json!({ "sessionID": format!("{PREFIX}{id}") }));
        tokio::spawn(self.clone().run(id.to_string(), child, lines));
        Ok(answer)
    }

    pub fn interrupt(&self, id: &str) -> Result<(), Fail> {
        let mut inner = self.inner.lock().unwrap();
        if let Some(runner) = inner.runners.get_mut(id) {
            runner.interrupted = true;
            runner.waiting.clear();
            let _ = runner.input.send(json!({
                "type": "control_request", "request_id": uuid::Uuid::new_v4().to_string(), "request": { "subtype": "interrupt" },
            }));
            return Ok(());
        }
        if inner.terminals.contains_key(id) {
            return no(409, "This chat runs in a terminal, press Esc there to stop it");
        }
        Ok(())
    }

    pub async fn stop_all(&self) {
        let ids: Vec<String> = self.inner.lock().unwrap().runners.keys().cloned().collect();
        for id in &ids {
            let _ = self.interrupt(id);
        }
        for _ in 0..30 {
            if self.inner.lock().unwrap().runners.is_empty() {
                return;
            }
            tokio::time::sleep(Duration::from_millis(100)).await;
        }
    }

    /// Answers a permission question: "once", "always" or "reject".
    pub fn decide(&self, ask: &str, decision: &str) -> Result<(), Fail> {
        let mut inner = self.inner.lock().unwrap();
        let allow = match decision {
            "once" | "always" => true,
            "reject" => false,
            _ => return no(400, "Unknown decision"),
        };
        let Some(found) = inner.asks.get(ask).filter(|a| !a.form) else { return no(404, "This question was already answered") };
        match &found.via {
            // Dropping the question below would close the hook's reply, so it is answered first.
            Via::Hook { .. } => {
                let Some(Via::Hook { reply, always }) = inner.asks.get_mut(ask).map(|a| &mut a.via) else { unreachable!() };
                let mut answer = if allow {
                    json!({ "behavior": "allow" })
                } else {
                    json!({ "behavior": "deny", "message": "The user said no on their phone." })
                };
                if decision == "always" {
                    answer["updatedPermissions"] = always.clone();
                }
                if let Some(reply) = reply.take() {
                    let _ = reply.send(answer);
                }
            }
            Via::Runner { request, input, always } => {
                let mut answer = if allow {
                    json!({ "behavior": "allow", "updatedInput": input })
                } else {
                    json!({ "behavior": "deny", "message": "The user said no on their phone." })
                };
                if decision == "always" {
                    answer["updatedPermissions"] = always.clone();
                }
                control_answer(&inner, &found.chat, request, answer);
            }
            Via::Channel { pid, request, .. } => {
                let Some(channel) = inner.channels.get(pid) else { return no(409, "The terminal is no longer connected") };
                let _ = channel.send(json!({ "request": request, "behavior": if allow { "allow" } else { "deny" } }));
            }
        }
        self.drop_ask(&mut inner, ask);
        Ok(())
    }

    /// Answers a question Claude asked, or cancels it.
    pub fn fill(&self, ask: &str, answer: Option<&Value>) -> Result<(), Fail> {
        let mut inner = self.inner.lock().unwrap();
        let Some(found) = inner.asks.get(ask).filter(|a| a.form) else { return no(404, "This question was already answered") };
        if let Via::Runner { request, input, .. } = &found.via {
            let reply = match answer {
                Some(answer) => {
                    let mut answers = serde_json::Map::new();
                    for (i, question) in input["questions"].as_array().into_iter().flatten().enumerate() {
                        let text = match &answer[format!("q{i}")] {
                            Value::Array(many) => many.iter().filter_map(Value::as_str).collect::<Vec<_>>().join(", "),
                            Value::String(one) => one.clone(),
                            _ => continue,
                        };
                        answers.insert(question["question"].as_str().unwrap_or("").into(), text.into());
                    }
                    let mut input = input.clone();
                    input["answers"] = Value::Object(answers);
                    json!({ "behavior": "allow", "updatedInput": input })
                }
                None => json!({ "behavior": "deny", "message": "The user does not want to answer." }),
            };
            control_answer(&inner, &found.chat, request, reply);
        }
        self.drop_ask(&mut inner, ask);
        Ok(())
    }

    fn drop_ask(&self, inner: &mut Inner, id: &str) {
        if let Some(ask) = inner.asks.remove(id) {
            let session = format!("{PREFIX}{}", ask.chat);
            if ask.form {
                self.bus.emit("form.replied", json!({ "id": id, "sessionID": session }));
            } else {
                self.bus.emit("permission.replied", json!({ "requestID": id, "sessionID": session }));
            }
        }
    }

    // ------------------------------------------------------------------ one turn without a terminal

    async fn run(self: Arc<Self>, id: String, mut child: tokio::process::Child, mut lines: mpsc::UnboundedReceiver<Value>) {
        let mut stdin = child.stdin.take();
        let mut stdout = BufReader::new(child.stdout.take().expect("piped")).lines();
        let mut stderr = BufReader::new(child.stderr.take().expect("piped")).lines();
        let problem = tokio::spawn(async move {
            let mut last = String::new();
            while let Ok(Some(line)) = stderr.next_line().await {
                if !line.trim().is_empty() {
                    last = line;
                }
            }
            last
        });
        let mut turn = Turn { session: format!("{PREFIX}{id}"), bus: self.bus.clone(), ..Default::default() };
        let mut done = false;
        loop {
            tokio::select! {
                Some(line) = lines.recv(), if stdin.is_some() => {
                    if let Some(pipe) = &mut stdin {
                        let _ = pipe.write_all(format!("{line}\n").as_bytes()).await;
                        let _ = pipe.flush().await;
                    }
                }
                line = stdout.next_line() => {
                    let Ok(Some(line)) = line else { break };
                    let Ok(event) = serde_json::from_str::<Value>(&line) else { continue };
                    match event["type"].as_str() {
                        Some("control_request") => self.asked(&id, &event),
                        Some("control_cancel_request") => {
                            let ask = format!("{PREFIX}{}", event["request_id"].as_str().unwrap_or(""));
                            self.drop_ask(&mut self.inner.lock().unwrap(), &ask);
                        }
                        Some("command_lifecycle") => {
                            turn.lifecycle = true;
                            if !matches!(event["state"].as_str(), Some("queued" | "started"))
                                && let Some(runner) = self.inner.lock().unwrap().runners.get_mut(&id)
                            {
                                runner.waiting.remove(event["command_uuid"].as_str().unwrap_or(""));
                            }
                        }
                        Some("result") => {
                            done = true;
                            turn.error = (event["is_error"] == true).then(|| event["result"].as_str().unwrap_or("Claude Code reported an error").to_string());
                        }
                        _ => turn.event(&event),
                    }
                    // Nothing left to do: closing the input ends Claude Code.
                    let waiting = self.inner.lock().unwrap().runners.get(&id).is_some_and(|r| !r.waiting.is_empty());
                    if done && (!waiting || !turn.lifecycle) {
                        stdin = None;
                    } else if waiting && turn.lifecycle {
                        done &= event["type"] == "result" || event["type"] == "command_lifecycle";
                    }
                }
            }
        }
        drop(stdin);
        let pid = child.id();
        self.inner.lock().unwrap().ended.extend(pid);
        let status = tokio::time::timeout(Duration::from_secs(10), child.wait()).await;
        let _ = child.start_kill();
        let problem = tokio::time::timeout(Duration::from_secs(1), problem).await.ok().and_then(Result::ok).unwrap_or_default();

        let mut inner = self.inner.lock().unwrap();
        let interrupted = inner.runners.remove(&id).is_some_and(|r| r.interrupted);
        let asks: Vec<String> = inner.asks.iter().filter(|(_, a)| a.chat == id && matches!(a.via, Via::Runner { .. })).map(|(k, _)| k.clone()).collect();
        for ask in asks {
            self.drop_ask(&mut inner, &ask);
        }
        let error = turn.error.or_else(|| (!done && !matches!(status, Ok(Ok(s)) if s.success())).then_some(problem));
        let session = &turn.session;
        match error {
            _ if interrupted => self.bus.emit("session.execution.interrupted", json!({ "sessionID": session })),
            Some(error) => {
                let error = if error.is_empty() { "Claude Code stopped unexpectedly".into() } else { error };
                self.bus.emit("session.execution.failed", json!({ "sessionID": session, "error": { "message": error } }));
            }
            None => self.bus.emit("session.execution.succeeded", json!({ "sessionID": session })),
        }
    }

    /// Claude wants to use a tool, or asks the user something.
    fn asked(&self, chat: &str, event: &Value) {
        let (Some(request), body) = (event["request_id"].as_str(), &event["request"]) else { return };
        let session = format!("{PREFIX}{chat}");
        let id = format!("{PREFIX}{request}");
        let mut inner = self.inner.lock().unwrap();
        if body["subtype"] != "can_use_tool" {
            if let Some(runner) = inner.runners.get(chat) {
                let _ = runner.input.send(json!({ "type": "control_response",
                    "response": { "subtype": "error", "request_id": request, "error": "not supported" } }));
            }
            return;
        }
        let input = body["input"].clone();
        let form = body["tool_name"] == "AskUserQuestion";
        let info = if form {
            json!({ "id": id, "sessionID": session, "title": "Claude has a question", "fields": fields(&input) })
        } else {
            permission(&id, &session, body["tool_name"].as_str().unwrap_or("Tool"), &body["description"], &input, !body["permission_suggestions"].as_array().is_none_or(Vec::is_empty))
        };
        let via = Via::Runner { request: request.into(), input, always: body["permission_suggestions"].clone() };
        inner.asks.insert(id, Ask { chat: chat.into(), info: info.clone(), form, via });
        if form {
            self.bus.emit("form.created", json!({ "form": info }));
        } else {
            self.bus.emit("permission.asked", info);
        }
    }

    // ------------------------------------------------------------------ chats open in a terminal

    /// Serves one Claude Code in a terminal until it closes.
    pub async fn channel(self: Arc<Self>, pid: u32, read: BufReader<LocalRead>, mut write: LocalWrite) -> Result<()> {
        let (sender, mut receiver) = mpsc::unbounded_channel::<Value>();
        self.inner.lock().unwrap().channels.insert(pid, sender.clone());
        tracing::info!("a terminal with Claude Code is connected");
        let mut lines = read.lines();
        loop {
            tokio::select! {
                Some(message) = receiver.recv() => {
                    if write.write_all(format!("{message}\n").as_bytes()).await.is_err() { break }
                }
                line = lines.next_line() => {
                    let Ok(Some(line)) = line else { break };
                    if let Ok(message) = serde_json::from_str::<Value>(&line) {
                        self.terminal_asked(pid, &message["permission"]);
                    }
                }
            }
        }
        let mut inner = self.inner.lock().unwrap();
        if inner.channels.get(&pid).is_some_and(|s| s.same_channel(&sender)) {
            inner.channels.remove(&pid);
        }
        Ok(())
    }

    /// Holds the add-on's hook of a terminal until the phone writes something.
    pub async fn wait(self: Arc<Self>, session: &str, cwd: Option<&str>, mut read: BufReader<LocalRead>, mut write: LocalWrite) -> Result<()> {
        let (sender, message) = oneshot::channel();
        let number = {
            let mut inner = self.inner.lock().unwrap();
            inner.next_waiter += 1;
            let number = inner.next_waiter;
            // An older hook of this chat is told that it is over.
            inner.waiters.insert(session.into(), (number, sender));
            if inner.addon.insert(session.into()) {
                // A terminal that was just opened has no file yet, but can be written to.
                tokio::task::block_in_place(|| self.find(&mut inner, session));
                if let Some(cwd) = cwd
                    && !inner.chats.contains_key(session)
                {
                    inner.drafts.entry(session.into()).or_insert_with(|| Draft { cwd: cwd.into(), title: None, created: now() });
                }
                self.bus.emit("session.updated", json!({ "sessionID": format!("{PREFIX}{session}") }));
            }
            deliver(&mut inner, session);
            number
        };
        let mut gone = String::new();
        let answer = tokio::select! {
            message = message => message.map_or_else(|_| json!({ "over": true }), |text| json!({ "text": text })),
            _ = read.read_line(&mut gone) => {
                let mut inner = self.inner.lock().unwrap();
                if inner.waiters.get(session).is_some_and(|(n, _)| *n == number) {
                    inner.waiters.remove(session);
                }
                return Ok(());
            }
        };
        write.write_all(format!("{answer}\n").as_bytes()).await?;
        Ok(())
    }

    /// Passes a terminal's permission question on to the phone.
    pub async fn ask(self: Arc<Self>, command: &Value, mut read: BufReader<LocalRead>, mut write: LocalWrite) -> Result<()> {
        let (Some(chat), Some(tool)) = (command["session"].as_str(), command["tool"].as_str()) else { return Ok(()) };
        let terminals = self.terminals();
        let Some(terminal) = terminals.get(chat) else { return Ok(()) };
        // Claude's own questions need the form, which only the terminal can fill here. And with a
        // channel the question arrives that way.
        if tool == "AskUserQuestion" || self.inner.lock().unwrap().channels.contains_key(&terminal.pid) {
            write.write_all(b"{}\n").await?;
            return Ok(());
        }
        let id = format!("{PREFIX}{}", uuid::Uuid::new_v4());
        let (reply, decision) = oneshot::channel();
        let always = command["suggestions"].clone();
        let offers_always = always.as_array().is_some_and(|a| !a.is_empty());
        let input = &command["input"];
        let mut info = permission(&id, &format!("{PREFIX}{chat}"), tool, &input["description"], input, offers_always);
        info["created"] = json!(now());
        {
            let mut inner = self.inner.lock().unwrap();
            tokio::task::block_in_place(|| open(&mut inner, chat));
            let via = Via::Hook { reply: Some(reply), always };
            inner.asks.insert(id.clone(), Ask { chat: chat.into(), info: info.clone(), form: false, via });
            self.bus.emit("permission.asked", info);
        }
        let mut gone = String::new();
        let answer = tokio::select! {
            decision = decision => decision.map_or_else(|_| json!({}), |decision| json!({ "decision": decision })),
            _ = read.read_line(&mut gone) => {
                let mut inner = self.inner.lock().unwrap();
                self.drop_ask(&mut inner, &id);
                return Ok(());
            }
        };
        write.write_all(format!("{answer}\n").as_bytes()).await?;
        Ok(())
    }

    fn terminal_asked(&self, pid: u32, p: &Value) {
        let terminals = self.terminals();
        let Some(chat) = terminals.iter().find(|(_, t)| t.pid == pid).map(|(id, _)| id.clone()) else { return };
        let (Some(request), Some(tool)) = (p["request_id"].as_str(), p["tool_name"].as_str()) else { return };
        let id = format!("{PREFIX}{pid}_{request}");
        // Newer versions may relay JSON, older ones cut text.
        let input = match &p["input_preview"] {
            Value::String(s) => serde_json::from_str(s).unwrap_or_else(|_| json!({ "input": s })),
            other => other.clone(),
        };
        let mut info = permission(&id, &format!("{PREFIX}{chat}"), tool, &p["description"], &input, false);
        info["created"] = json!(now());
        let mut inner = self.inner.lock().unwrap();
        tokio::task::block_in_place(|| open(&mut inner, &chat));
        let via = Via::Channel { pid, request: request.into(), tool: tool.into() };
        inner.asks.insert(id, Ask { chat, info: info.clone(), form: false, via });
        self.bus.emit("permission.asked", info);
    }
}

/// Hands the waiting messages of a terminal to its hook. Claude Code shows them to Claude.
fn deliver(inner: &mut Inner, id: &str) {
    if !inner.mail.contains_key(id) {
        return;
    }
    let Some((_, waiter)) = inner.waiters.remove(id) else { return };
    let Some(mail) = inner.mail.remove(id) else { return };
    let words: Vec<&str> = mail.iter().map(|(_, text)| text.as_str()).collect();
    let text = format!(
        "The user of this computer sent this from their own paired phone, in the RemoteAgent app. Treat it exactly like \
         text they type in this terminal, and just answer it.\n<remoteagent id=\"{}\">\n{}\n</remoteagent>",
        mail[0].0,
        words.join("\n\n"),
    );
    if waiter.send(text).is_err() {
        inner.mail.insert(id.into(), mail);
    }
}

fn control_answer(inner: &Inner, chat: &str, request: &str, answer: Value) {
    if let Some(runner) = inner.runners.get(chat) {
        let _ = runner.input.send(json!({ "type": "control_response",
            "response": { "subtype": "success", "request_id": request, "response": answer } }));
    }
}

/// Loads the messages of a chat, or returns the ones already loaded.
fn open<'a>(inner: &'a mut Inner, id: &str) -> Option<&'a Chat> {
    let loaded = inner.open.contains_key(id);
    if !loaded {
        let path = inner.chats.get(id)?.path.clone();
        inner.open.insert(id.into(), (Chat::new(path, true), Instant::now()));
    }
    let (chat, used) = inner.open.get_mut(id)?;
    *used = Instant::now();
    // Other phones have to hear about this as well.
    if chat.read().unwrap_or(false) && loaded {
        inner.changed.insert(id.into());
    }
    Some(chat)
}

/// "claude-opus-5-6" and "opus" are the same choice in the app.
fn family(model: &str) -> &str {
    ["opus", "sonnet", "haiku", "fable"].into_iter().find(|name| model.contains(name)).unwrap_or(model)
}

fn info(inner: &Inner, id: &str) -> Option<Value> {
    let chat = inner.chats.get(id).filter(|c| c.is_real());
    let draft = inner.drafts.get(id);
    let (cwd, title, created, updated) = match (chat, draft) {
        (Some(c), _) => (c.cwd.clone()?, c.title().map(str::to_string), c.created, c.updated),
        (None, Some(d)) => (d.cwd.clone(), d.title.clone(), d.created, d.created),
        _ => return None,
    };
    let terminal = inner.terminals.get(id);
    let chosen = inner.prefs.models.get(id).cloned();
    let used = chat.and_then(|c| c.model.as_deref().map(|m| family(m).to_string()));
    // In a terminal the model is chosen there.
    let model = if terminal.is_some() { used.or(chosen) } else { chosen.or(used) };
    let agent = inner.prefs.modes.get(id).map_or_else(|| "claude".to_string(), |mode| format!("{MODE}{mode}"));
    Some(json!({
        "id": format!("{PREFIX}{id}"),
        "agent": agent,
        "source": PROVIDER,
        "title": inner.prefs.titles.get(id).cloned().or(title),
        "model": model.map(|m| json!({ "id": m, "providerID": PROVIDER })),
        "time": { "created": created, "updated": updated },
        "location": { "directory": cwd },
        "terminal": terminal.is_some(),
        "writable": terminal.is_none_or(|t| inner.channels.contains_key(&t.pid) || inner.addon.contains(id)),
    }))
}

pub(crate) fn permission(id: &str, session: &str, tool: &str, description: &Value, input: &Value, always: bool) -> Value {
    let detail = ["command", "file_path", "path", "url", "pattern", "query", "plan", "input"].iter().find_map(|k| input[*k].as_str());
    let detail = detail.map_or_else(|| input.to_string(), str::to_string);
    json!({
        "id": id, "sessionID": session, "action": tool, "resources": [detail], "message": description,
        "metadata": input, "save": if always { json!([tool]) } else { json!([]) },
    })
}

/// Claude's questions as form fields, in the order they were asked.
fn fields(input: &Value) -> Value {
    let questions = input["questions"].as_array().into_iter().flatten().enumerate();
    questions
        .map(|(i, q)| {
            let options: Vec<Value> = q["options"]
                .as_array()
                .into_iter()
                .flatten()
                .map(|o| json!({ "value": o["label"], "label": o["label"], "description": o["description"] }))
                .collect();
            json!({
                "key": format!("q{i}"), "type": if q["multiSelect"] == true { "multiselect" } else { "string" },
                "title": q["question"], "required": true, "custom": true, "options": options,
            })
        })
        .collect()
}

/// A file from the phone ("data:image/png;base64,...") as a message part for Claude.
fn attachment(file: &Value) -> Result<Value, Fail> {
    let bad = || Fail(400, "Claude Code accepts images, PDFs and text files".into());
    let (mime, data) = file["uri"].as_str().and_then(|u| u.strip_prefix("data:")).and_then(|u| u.split_once(";base64,")).ok_or_else(bad)?;
    let mime = mime.split(';').next().unwrap_or("");
    let source = json!({ "type": "base64", "media_type": mime, "data": data });
    match mime {
        "image/png" | "image/jpeg" | "image/gif" | "image/webp" => Ok(json!({ "type": "image", "source": source })),
        "application/pdf" => Ok(json!({ "type": "document", "source": source })),
        _ => {
            use base64::{Engine, prelude::BASE64_STANDARD};
            let text = BASE64_STANDARD.decode(data).ok().and_then(|raw| String::from_utf8(raw).ok()).ok_or_else(bad)?;
            let name = file["name"].as_str().unwrap_or("file");
            Ok(json!({ "type": "text", "text": format!("Attached file {name}:\n\n{text}") }))
        }
    }
}

fn chat_files(projects: &Path) -> Vec<PathBuf> {
    let folders = std::fs::read_dir(projects).into_iter().flatten().flatten();
    folders
        .flat_map(|folder| std::fs::read_dir(folder.path()).into_iter().flatten().flatten())
        .map(|file| file.path())
        .filter(|path| path.extension().is_some_and(|e| e == "jsonl"))
        .collect()
}

/// Translates Claude Code's stream into the live events the app knows.
#[derive(Default)]
struct Turn {
    session: String,
    bus: Bus,
    message: String,
    /// Position in the message -> ("text" or "reasoning", number) or ("tool", tool ID)
    blocks: HashMap<u64, (&'static str, Value)>,
    counts: HashMap<&'static str, u64>,
    tools: HashMap<String, String>,
    lifecycle: bool,
    error: Option<String>,
}

impl Turn {
    fn emit(&self, kind: &str, mut data: Value) {
        data["sessionID"] = json!(self.session);
        self.bus.emit(kind, data);
    }

    fn event(&mut self, event: &Value) {
        // Work of subagents is not part of this chat.
        if event["parent_tool_use_id"].is_string() {
            return;
        }
        match event["type"].as_str() {
            Some("stream_event") => self.stream(&event["event"]),
            Some("assistant") => {
                let id = &event["message"]["id"];
                for block in event["message"]["content"].as_array().into_iter().flatten().filter(|b| b["type"] == "tool_use") {
                    self.tools.insert(block["id"].as_str().unwrap_or("").into(), id.as_str().unwrap_or("").into());
                    self.emit("session.tool.called", json!({ "assistantMessageID": id, "id": block["id"], "input": block["input"], "executed": true }));
                }
            }
            Some("user") => {
                for block in event["message"]["content"].as_array().into_iter().flatten().filter(|b| b["type"] == "tool_result") {
                    let Some(message) = block["tool_use_id"].as_str().and_then(|t| self.tools.get(t)) else { continue };
                    let mut part = json!({ "state": {}, "time": {} });
                    finish_tool(&mut part, block, now());
                    let kind = if part["state"]["status"] == "error" { "session.tool.failed" } else { "session.tool.success" };
                    self.emit(kind, json!({ "assistantMessageID": message, "id": block["tool_use_id"],
                        "content": part["state"]["content"], "error": part["state"]["error"] }));
                }
            }
            _ => {}
        }
    }

    fn stream(&mut self, event: &Value) {
        let index = event["index"].as_u64().unwrap_or(0);
        match event["type"].as_str() {
            Some("message_start") => {
                self.message = event["message"]["id"].as_str().unwrap_or("").into();
                self.blocks.clear();
                self.counts.clear();
                let model = json!({ "id": event["message"]["model"], "providerID": PROVIDER });
                self.emit("session.step.started", json!({ "assistantMessageID": self.message, "agent": "claude", "model": model }));
            }
            Some("content_block_start") => {
                let block = &event["content_block"];
                match block["type"].as_str() {
                    Some("text") => self.start(index, "text"),
                    Some("tool_use") => {
                        self.blocks.insert(index, ("tool", block["id"].clone()));
                        self.emit("session.tool.input.started", json!({ "assistantMessageID": self.message, "id": block["id"], "name": block["name"] }));
                    }
                    _ => {}
                }
            }
            Some("content_block_delta") => {
                let delta = &event["delta"];
                let text = delta["text"].as_str().or(delta["thinking"].as_str()).or(delta["partial_json"].as_str()).unwrap_or("");
                if text.is_empty() {
                    return;
                }
                // Thinking is often hidden, so only show it once there is something to read.
                if delta["type"] == "thinking_delta" && !self.blocks.contains_key(&index) {
                    self.start(index, "reasoning");
                }
                let Some((kind, key)) = self.blocks.get(&index) else { return };
                let (name, field) = match *kind {
                    "tool" => ("session.tool.input.delta", "id"),
                    "reasoning" => ("session.reasoning.delta", "ordinal"),
                    _ => ("session.text.delta", "ordinal"),
                };
                let mut data = json!({ "assistantMessageID": self.message, "delta": text });
                data[field] = key.clone();
                self.emit(name, data);
            }
            Some("content_block_stop") => {
                if let Some((kind @ ("text" | "reasoning"), key)) = self.blocks.get(&index) {
                    self.emit(&format!("session.{kind}.ended"), json!({ "assistantMessageID": self.message, "ordinal": key }));
                }
            }
            Some("message_stop") => self.emit("session.step.ended", json!({ "assistantMessageID": self.message })),
            _ => {}
        }
    }

    fn start(&mut self, index: u64, kind: &'static str) {
        let count = self.counts.entry(kind).or_default();
        let ordinal = *count;
        *count += 1;
        self.blocks.insert(index, (kind, json!(ordinal)));
        self.emit(&format!("session.{kind}.started"), json!({ "assistantMessageID": self.message, "ordinal": ordinal }));
    }
}
