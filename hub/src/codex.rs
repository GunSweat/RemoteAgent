//! Codex CLI: its chats, through `codex app-server` (JSON-RPC, one message per line).
//!
//! One app server runs for all chats and is started when a phone first needs it. It reads the
//! same chats as Codex in a terminal. What happens in a terminal is not followed live.

use std::{
    collections::{HashMap, HashSet},
    path::{Path, PathBuf},
    process::Stdio,
    sync::{
        Arc, Mutex,
        atomic::{AtomicU64, Ordering},
    },
    time::{Duration, Instant},
};

use base64::{Engine, prelude::BASE64_STANDARD, prelude::BASE64_URL_SAFE_NO_PAD};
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
    claude::{Fail, permission},
    now, system,
    transcript::output,
};

pub const PREFIX: &str = "codex_";
pub const PROVIDER: &str = "codex";
/// What the app sends back for a mode, for example `codex:auto`.
pub const MODE: &str = "codex:";

/// ID, name, description, when to ask, and what the sandbox allows.
pub const MODES: [(&str, &str, &str, &str, &str); 4] = [
    ("ask", "Ask first", "Asks before commands it does not know to be harmless", "untrusted", "workspace-write"),
    ("auto", "Auto", "Works in the project on its own, asks to go beyond it", "on-request", "workspace-write"),
    ("read", "Read only", "Reads and answers, asks before it changes anything", "on-request", "read-only"),
    ("full", "Full access", "Does everything without any check. Be careful", "never", "danger-full-access"),
];

const CALL: Duration = Duration::from_secs(60);
/// How long a list of chats is good for. The app asks for it several times in a row.
const FRESH: Duration = Duration::from_secs(2);
/// How long the phone waits for a new list before it gets the old one.
const PATIENCE: Duration = Duration::from_secs(3);
/// How long a Codex that failed is left alone.
const BACK_OFF: Duration = Duration::from_secs(30);

#[derive(Default, Serialize, Deserialize)]
#[serde(default)]
struct Prefs {
    models: HashMap<String, String>,
    modes: HashMap<String, String>,
}

/// A question that waits for an answer from the phone.
struct Ask {
    /// The chat the phone shows it in.
    chat: String,
    /// Who asked: the chat itself, or a helper it started.
    thread: String,
    info: Value,
    form: bool,
    /// The app server's own request, and how to answer it.
    request: Value,
    kind: Kind,
}

enum Kind {
    Command,
    FileChange,
    /// The requested permissions, to grant them.
    Permissions(Value),
    Input,
}

#[derive(Default)]
struct Inner {
    /// Chats by ID, as the app server describes them.
    threads: HashMap<String, Value>,
    /// New chats without a message yet. Codex does not list those.
    drafts: HashMap<String, Value>,
    /// Until when the list of chats is good.
    fresh_until: Option<Instant>,
    /// Chats the running app server has open.
    loaded: HashSet<String>,
    /// Turns running now, with their ID once known.
    running: HashMap<String, Option<String>>,
    asks: HashMap<String, Ask>,
    /// What running turns are doing, to describe file changes: (chat, item) -> item.
    items: HashMap<(String, String), Value>,
    /// Parts of live messages that were announced.
    started: HashSet<(String, String)>,
    models: Vec<Value>,
    prefs: Prefs,
}

type Pending = Mutex<HashMap<u64, oneshot::Sender<Result<Value, String>>>>;

struct Server {
    input: mpsc::UnboundedSender<Value>,
    pending: Arc<Pending>,
    next: AtomicU64,
    /// Ends the process when the server is dropped.
    _stop: oneshot::Sender<()>,
}

impl Server {
    fn send(&self, message: Value) -> bool {
        self.input.send(message).is_ok()
    }

    async fn call(&self, method: &str, params: Value) -> Result<Value, Fail> {
        let id = self.next.fetch_add(1, Ordering::Relaxed);
        let (reply, answer) = oneshot::channel();
        self.pending.lock().unwrap().insert(id, reply);
        if !self.send(json!({ "id": id, "method": method, "params": params })) {
            return Err(Fail(503, "Codex stopped, try again".into()));
        }
        match tokio::time::timeout(CALL, answer).await {
            Ok(Ok(Ok(result))) => Ok(result),
            Ok(Ok(Err(message))) => Err(Fail(409, format!("Codex: {message}"))),
            Ok(Err(_)) => Err(Fail(503, "Codex stopped, try again".into())),
            Err(_) => {
                self.pending.lock().unwrap().remove(&id);
                Err(Fail(504, "Codex does not answer".into()))
            }
        }
    }
}

pub struct Codex {
    program: Option<PathBuf>,
    prefs_file: PathBuf,
    bus: Bus,
    server: tokio::sync::Mutex<Option<Arc<Server>>>,
    /// One list of chats is fetched at a time.
    listing: tokio::sync::Mutex<()>,
    inner: Mutex<Inner>,
}

impl Codex {
    pub fn new(data: &Path, bus: Bus) -> Arc<Self> {
        let prefs_file = data.join("codex.json");
        let prefs = std::fs::read(&prefs_file).ok().and_then(|raw| serde_json::from_slice(&raw).ok()).unwrap_or_default();
        Arc::new(Self {
            program: system::codex(),
            prefs_file,
            bus,
            server: Default::default(),
            listing: Default::default(),
            inner: Mutex::new(Inner { prefs, ..Default::default() }),
        })
    }

    /// Whether Codex is installed.
    pub fn available(&self) -> bool {
        self.program.is_some()
    }

    // ------------------------------------------------------------------ the app server

    async fn server(self: &Arc<Self>) -> Result<Arc<Server>, Fail> {
        let mut current = self.server.lock().await;
        if let Some(server) = current.as_ref().filter(|s| !s.input.is_closed()) {
            return Ok(server.clone());
        }
        let program = self.program.as_ref().ok_or(Fail(404, "Codex is not installed on the computer".into()))?;
        let mut child = Command::new(program)
            .arg("app-server")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .kill_on_drop(true)
            .spawn()
            .map_err(|e| Fail(503, format!("Codex could not be started: {e}")))?;
        let mut stdin = child.stdin.take().expect("piped");
        let mut stdout = BufReader::new(child.stdout.take().expect("piped")).lines();
        let (input, mut lines) = mpsc::unbounded_channel::<Value>();
        let (stop, mut stopped) = oneshot::channel::<()>();
        let server = Arc::new(Server { input, pending: Default::default(), next: AtomicU64::new(1), _stop: stop });

        // Holds the server weakly, so that dropping it ends this task and the process.
        let (codex, pending, reply) = (self.clone(), server.pending.clone(), server.input.downgrade());
        tokio::spawn(async move {
            loop {
                tokio::select! {
                    _ = &mut stopped => break,
                    Some(message) = lines.recv() => {
                        if stdin.write_all(format!("{message}\n").as_bytes()).await.is_err() || stdin.flush().await.is_err() {
                            break;
                        }
                    }
                    line = stdout.next_line() => {
                        let Ok(Some(line)) = line else { break };
                        let Ok(message) = serde_json::from_str::<Value>(&line) else { continue };
                        if let Some(answer) = codex.received(&pending, message)
                            && let Some(reply) = reply.upgrade()
                        {
                            let _ = reply.send(answer);
                        }
                    }
                }
            }
            let _ = child.kill().await;
            lines.close();
            pending.lock().unwrap().clear();
            codex.gone();
        });

        server
            .call("initialize", json!({ "clientInfo": { "name": "remoteagent", "title": "RemoteAgent", "version": env!("CARGO_PKG_VERSION") }, "capabilities": null }))
            .await?;
        server.send(json!({ "method": "initialized" }));
        tracing::info!("Codex is connected");
        *current = Some(server.clone());
        Ok(server)
    }

    async fn call(self: &Arc<Self>, method: &str, params: Value) -> Result<Value, Fail> {
        self.server().await?.call(method, params).await
    }

    /// Handles one line from the app server. Returns what to answer at once.
    fn received(self: &Arc<Self>, pending: &Pending, message: Value) -> Option<Value> {
        match (message["method"].as_str(), message.get("id")) {
            // An answer to something asked here.
            (None, Some(id)) => {
                if let Some(reply) = id.as_u64().and_then(|id| pending.lock().unwrap().remove(&id)) {
                    let _ = reply.send(match message["error"]["message"].as_str() {
                        Some(error) => Err(error.to_string()),
                        None => Ok(message["result"].clone()),
                    });
                }
                None
            }
            (Some(method), Some(id)) => {
                let thread = message["params"]["threadId"].as_str().unwrap_or("").to_string();
                if thread.is_empty() || self.inner.lock().unwrap().loaded.contains(&thread) {
                    return self.asked(method, id, &message["params"], &thread);
                }
                // A helper of one of the chats. Finding which takes a question of our own,
                // so this cannot wait here.
                let (codex, method, id) = (self.clone(), method.to_string(), id.clone());
                let params = message["params"].clone();
                tokio::spawn(async move {
                    let answer = match codex.chat_of(&thread).await {
                        Some(chat) => codex.asked(&method, &id, &params, &chat),
                        None => Some(json!({ "id": id, "error": { "code": -32601, "message": "No chat to ask in" } })),
                    };
                    if let Some(answer) = answer
                        && let Ok(server) = codex.server().await
                    {
                        server.send(answer);
                    }
                });
                None
            }
            (Some(method), None) => {
                self.notified(method, &message["params"]);
                None
            }
            (None, None) => None,
        }
    }

    /// The chat that started a helper, possibly through other helpers.
    async fn chat_of(self: &Arc<Self>, thread: &str) -> Option<String> {
        let mut current = thread.to_string();
        for _ in 0..5 {
            let read = self.call("thread/read", json!({ "threadId": current })).await.ok()?;
            current = read["thread"]["parentThreadId"].as_str()?.to_string();
            if self.inner.lock().unwrap().loaded.contains(&current) {
                return Some(current);
            }
        }
        None
    }

    /// The app server ended: nothing runs any more.
    fn gone(&self) {
        let mut inner = self.inner.lock().unwrap();
        inner.loaded.clear();
        inner.items.clear();
        inner.started.clear();
        let asks: Vec<String> = inner.asks.keys().cloned().collect();
        for ask in asks {
            self.drop_ask(&mut inner, &ask);
        }
        for (chat, _) in inner.running.drain() {
            self.emit(&chat, "session.execution.failed", json!({ "error": { "message": "Codex stopped unexpectedly" } }));
        }
    }

    fn emit(&self, chat: &str, kind: &str, mut data: Value) {
        data["sessionID"] = json!(format!("{PREFIX}{chat}"));
        self.bus.emit(kind, data);
    }

    // ------------------------------------------------------------------ what Codex reports

    fn notified(&self, method: &str, params: &Value) {
        let Some(chat) = params["threadId"].as_str() else {
            return;
        };
        let mut inner = self.inner.lock().unwrap();
        let turn = params["turnId"].as_str().unwrap_or("");
        // Helpers report too. Their steps are not part of any chat on the phone.
        if !inner.loaded.contains(chat) {
            match method {
                "item/started" => {
                    if let Some(id) = params["item"]["id"].as_str() {
                        inner.items.insert((chat.into(), id.into()), params["item"].clone());
                    }
                }
                "turn/completed" => {
                    inner.items.retain(|(c, _), _| c != chat);
                    self.drop_asks_of(&mut inner, chat);
                }
                "serverRequest/resolved" => self.resolved(&mut inner, chat, &params["requestId"]),
                _ => {}
            }
            return;
        }
        match method {
            "turn/started" => {
                let id = params["turn"]["id"].as_str().map(str::to_string);
                if inner.running.insert(chat.into(), id).is_none() {
                    self.emit(chat, "session.execution.started", json!({}));
                }
            }
            "turn/completed" => {
                inner.running.remove(chat);
                inner.items.retain(|(c, _), _| c != chat);
                inner.started.retain(|(c, _)| c != chat);
                inner.fresh_until = None;
                self.drop_asks_of(&mut inner, chat);
                match params["turn"]["status"].as_str() {
                    Some("interrupted") => self.emit(chat, "session.execution.interrupted", json!({})),
                    Some("failed") => {
                        let message = params["turn"]["error"]["message"].as_str().unwrap_or("Codex reported an error");
                        self.emit(chat, "session.execution.failed", json!({ "error": { "message": message } }));
                    }
                    _ => self.emit(chat, "session.execution.succeeded", json!({})),
                }
            }
            "item/started" | "item/completed" => {
                let item = &params["item"];
                let Some(id) = item["id"].as_str() else {
                    return;
                };
                let done = method == "item/completed";
                let message = format!("{turn}/{id}");
                match item["type"].as_str() {
                    Some("agentMessage") if done => {
                        if inner.started.remove(&(chat.into(), message.clone())) {
                            self.emit(chat, "session.text.ended", json!({ "assistantMessageID": message, "ordinal": 0 }));
                            self.emit(chat, "session.step.ended", json!({ "assistantMessageID": message }));
                        }
                    }
                    Some("reasoning") if done => {
                        if inner.started.remove(&(chat.into(), message.clone())) {
                            self.emit(chat, "session.reasoning.ended", json!({ "assistantMessageID": message, "ordinal": 0 }));
                            self.emit(chat, "session.step.ended", json!({ "assistantMessageID": message }));
                        }
                    }
                    _ => {
                        let Some((name, input)) = tool(item) else {
                            return;
                        };
                        inner.items.insert((chat.into(), id.into()), item.clone());
                        if inner.started.insert((chat.into(), message.clone())) {
                            self.step(chat, &message);
                            self.emit(chat, "session.tool.input.started", json!({ "assistantMessageID": message, "id": id, "name": name }));
                            self.emit(chat, "session.tool.called", json!({ "assistantMessageID": message, "id": id, "input": input, "executed": true }));
                        }
                        if done {
                            let part = tool_part(item, now());
                            let kind = if part["state"]["status"] == "error" { "session.tool.failed" } else { "session.tool.success" };
                            self.emit(chat, kind, json!({ "assistantMessageID": message, "id": id,
                                "content": part["state"]["content"], "error": part["state"]["error"] }));
                            self.emit(chat, "session.step.ended", json!({ "assistantMessageID": message }));
                        }
                    }
                }
            }
            "item/agentMessage/delta" | "item/reasoning/summaryTextDelta" => {
                let (Some(id), Some(delta)) = (params["itemId"].as_str(), params["delta"].as_str()) else {
                    return;
                };
                let part = if method == "item/agentMessage/delta" { "text" } else { "reasoning" };
                let message = format!("{turn}/{id}");
                if inner.started.insert((chat.into(), message.clone())) {
                    self.step(chat, &message);
                    self.emit(chat, &format!("session.{part}.started"), json!({ "assistantMessageID": message, "ordinal": 0 }));
                }
                self.emit(chat, &format!("session.{part}.delta"), json!({ "assistantMessageID": message, "ordinal": 0, "delta": delta }));
            }
            "thread/name/updated" => {
                let name = params["threadName"].clone();
                if let Some(thread) = inner.threads.get_mut(chat) {
                    thread["name"] = name.clone();
                }
                self.emit(chat, "session.renamed", json!({ "title": name }));
            }
            "serverRequest/resolved" => self.resolved(&mut inner, chat, &params["requestId"]),
            _ => {}
        }
    }

    /// Questions nobody waits for any more.
    fn drop_asks_of(&self, inner: &mut Inner, thread: &str) {
        let over: Vec<String> = inner.asks.iter().filter(|(_, a)| a.thread == thread).map(|(id, _)| id.clone()).collect();
        for ask in over {
            self.drop_ask(inner, &ask);
        }
    }

    fn resolved(&self, inner: &mut Inner, thread: &str, request: &Value) {
        let over: Vec<String> =
            inner.asks.iter().filter(|(_, a)| a.thread == thread && a.request == *request).map(|(id, _)| id.clone()).collect();
        for ask in over {
            self.drop_ask(inner, &ask);
        }
    }

    fn step(&self, chat: &str, message: &str) {
        self.emit(chat, "session.step.started", json!({ "assistantMessageID": message, "agent": PROVIDER }));
    }

    /// Codex wants to do something, or asks the user something. `chat` is where to show it.
    fn asked(&self, method: &str, request: &Value, params: &Value, chat: &str) -> Option<Value> {
        let refuse = || Some(json!({ "id": request, "error": { "code": -32601, "message": "RemoteAgent cannot answer this" } }));
        // Questions from tools that are not built for this are turned down.
        if method == "mcpServer/elicitation/request" {
            return Some(json!({ "id": request, "result": { "action": "decline", "content": null, "_meta": null } }));
        }
        let Some(thread) = params["threadId"].as_str() else {
            return refuse();
        };
        let id = format!("{PREFIX}{}", uuid::Uuid::new_v4());
        let session = format!("{PREFIX}{chat}");
        let mut inner = self.inner.lock().unwrap();
        let reason = params["reason"].clone();
        let (info, form, kind) = match method {
            "item/commandExecution/requestApproval" => {
                let folder = inner.threads.get(chat).or_else(|| inner.drafts.get(chat)).and_then(|t| t["cwd"].as_str());
                let (lines, input) = command_request(params, folder);
                let always = params["availableDecisions"].as_array().is_none_or(|d| d.iter().any(|d| d == "acceptForSession"));
                (shown(&id, &session, "Command", &reason, &input, lines, always), false, Kind::Command)
            }
            "item/fileChange/requestApproval" => {
                let item = params["itemId"].as_str().and_then(|i| inner.items.get(&(thread.to_string(), i.to_string())));
                let changes = item.map(|i| i["changes"].clone()).unwrap_or_else(|| json!([]));
                let (lines, input) = change_request(&changes, params["grantRoot"].as_str());
                (shown(&id, &session, "Change files", &reason, &input, lines, true), false, Kind::FileChange)
            }
            "item/permissions/requestApproval" => {
                let wanted = params["permissions"].clone();
                let input = json!({ "permissions": wanted });
                let lines = vec![serde_json::to_string_pretty(&wanted).unwrap_or_default()];
                (shown(&id, &session, "More permissions", &reason, &input, lines, true), false, Kind::Permissions(wanted))
            }
            "item/tool/requestUserInput" => {
                let info = json!({ "id": id, "sessionID": session, "title": "Codex has a question", "fields": fields(&params["questions"]) });
                (info, true, Kind::Input)
            }
            _ => return refuse(),
        };
        let mut info = info;
        info["created"] = json!(now());
        inner.asks.insert(id, Ask { chat: chat.into(), thread: thread.into(), info: info.clone(), form, request: request.clone(), kind });
        if form {
            self.bus.emit("form.created", json!({ "form": info }));
        } else {
            self.bus.emit("permission.asked", info);
        }
        None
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

    // ------------------------------------------------------------------ what the phone sees

    /// All chats. Empty when Codex is not there or does not work.
    pub async fn list(self: &Arc<Self>) -> Vec<Value> {
        if !self.available() {
            return Vec::new();
        }
        if !self.is_fresh() {
            let codex = self.clone();
            // Left to finish by itself when it takes long; the next list has it.
            let _ = tokio::time::timeout(PATIENCE, tokio::spawn(async move { codex.refresh().await })).await;
        }
        let inner = self.inner.lock().unwrap();
        inner.threads.keys().chain(inner.drafts.keys()).filter_map(|id| info(&inner, id)).collect()
    }

    fn is_fresh(&self) -> bool {
        self.inner.lock().unwrap().fresh_until.is_some_and(|until| Instant::now() < until)
    }

    async fn refresh(self: Arc<Self>) {
        let _one = self.listing.lock().await;
        if self.is_fresh() {
            return;
        }
        let params = json!({ "limit": 100, "sortKey": "updated_at", "sourceKinds": ["cli", "vscode", "appServer"] });
        let result = self.call("thread/list", params).await;
        let mut inner = self.inner.lock().unwrap();
        match result {
            Ok(result) => {
                inner.threads = result["data"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .filter(|t| t["parentThreadId"].is_null() && t["preview"].as_str().is_some_and(|p| !p.is_empty()))
                    .filter_map(|t| Some((t["id"].as_str()?.to_string(), t.clone())))
                    .collect();
                let Inner { threads, drafts, .. } = &mut *inner;
                drafts.retain(|id, _| !threads.contains_key(id));
                inner.fresh_until = Some(Instant::now() + FRESH);
            }
            Err(e) => {
                tracing::warn!("Codex chats: {}", e.1);
                inner.fresh_until = Some(Instant::now() + BACK_OFF);
            }
        }
    }

    pub async fn info(self: &Arc<Self>, id: &str) -> Result<Value, Fail> {
        if let Some(info) = info(&self.inner.lock().unwrap(), id) {
            return Ok(info);
        }
        self.list().await;
        info(&self.inner.lock().unwrap(), id).ok_or(Fail(404, "This chat does not exist".into()))
    }

    pub fn active(&self) -> Vec<String> {
        self.inner.lock().unwrap().running.keys().map(|id| format!("{PREFIX}{id}")).collect()
    }

    /// One page of messages, newest first. Codex pages by turns.
    pub async fn messages(self: &Arc<Self>, id: &str, limit: usize, cursor: Option<&str>) -> Result<Value, Fail> {
        // A chat nobody wrote into yet has no history to ask for.
        if self.inner.lock().unwrap().drafts.get(id).is_some_and(|d| d["preview"].as_str().is_none_or(str::is_empty)) {
            return Ok(json!({ "data": [], "cursor": {} }));
        }
        let cursor = cursor
            .map(|c| BASE64_URL_SAFE_NO_PAD.decode(c).ok().and_then(|raw| String::from_utf8(raw).ok()).ok_or(Fail(400, "Bad cursor".into())))
            .transpose()?;
        let params = json!({ "threadId": id, "limit": (limit / 4).clamp(3, 30), "sortDirection": "desc", "itemsView": "full", "cursor": cursor });
        let result = match self.call("thread/turns/list", params).await {
            // A chat without a first message has nothing to list.
            Err(e) if e.1.contains("not materialized") => return Ok(json!({ "data": [], "cursor": {} })),
            other => other?,
        };
        let busy = self.inner.lock().unwrap().running.contains_key(id);
        let mut data = Vec::new();
        for turn in result["data"].as_array().into_iter().flatten() {
            data.extend(messages_of(turn, busy).into_iter().rev());
        }
        let next = result["nextCursor"].as_str().map(|c| BASE64_URL_SAFE_NO_PAD.encode(c));
        Ok(json!({ "data": data, "cursor": { "next": next } }))
    }

    pub fn asks(&self, form: bool, chat: Option<&str>) -> Vec<Value> {
        let inner = self.inner.lock().unwrap();
        inner.asks.values().filter(|a| a.form == form && chat.is_none_or(|c| c == a.chat)).map(|a| a.info.clone()).collect()
    }

    pub async fn models(self: &Arc<Self>) -> Vec<Value> {
        if !self.available() {
            return Vec::new();
        }
        let known = self.inner.lock().unwrap().models.clone();
        if !known.is_empty() {
            return known;
        }
        let codex = self.clone();
        let fetch = tokio::spawn(async move {
            let Ok(result) = codex.call("model/list", json!({})).await else {
                return Vec::new();
            };
            let models: Vec<Value> = result["data"]
                .as_array()
                .into_iter()
                .flatten()
                .filter(|m| m["hidden"] != true)
                .map(|m| json!({ "id": m["model"], "modelID": m["model"], "providerID": PROVIDER, "name": m["displayName"] }))
                .collect();
            codex.inner.lock().unwrap().models = models.clone();
            models
        });
        tokio::time::timeout(PATIENCE, fetch).await.ok().and_then(Result::ok).unwrap_or_default()
    }

    // ------------------------------------------------------------------ changes from the phone

    pub async fn create(self: &Arc<Self>, cwd: &str, title: Option<&str>) -> Result<Value, Fail> {
        if !Path::new(cwd).is_absolute() || !Path::new(cwd).is_dir() {
            return Err(Fail(400, "This folder does not exist on the computer".into()));
        }
        let result = self.call("thread/start", json!({ "cwd": cwd })).await?;
        let mut thread = result["thread"].clone();
        let id = thread["id"].as_str().ok_or(Fail(500, "Codex made no chat".into()))?.to_string();
        if let Some(title) = title {
            thread["name"] = json!(title);
        }
        let mut inner = self.inner.lock().unwrap();
        inner.loaded.insert(id.clone());
        inner.drafts.insert(id.clone(), thread);
        info(&inner, &id).ok_or(Fail(500, "The chat could not be created".into()))
    }

    pub async fn rename(self: &Arc<Self>, id: &str, title: &str) -> Result<(), Fail> {
        self.call("thread/name/set", json!({ "threadId": id, "name": title.trim() })).await?;
        let mut inner = self.inner.lock().unwrap();
        let inner = &mut *inner;
        if let Some(thread) = inner.threads.get_mut(id).or_else(|| inner.drafts.get_mut(id)) {
            thread["name"] = json!(title.trim());
        }
        Ok(())
    }

    pub async fn archive(self: &Arc<Self>, id: &str) -> Result<(), Fail> {
        let draft = self.inner.lock().unwrap().drafts.remove(id).is_some();
        if !draft {
            self.call("thread/archive", json!({ "threadId": id })).await?;
            self.inner.lock().unwrap().threads.remove(id);
        }
        self.emit(id, "session.archived", json!({}));
        Ok(())
    }

    pub fn set_model(&self, id: &str, model: &str) -> Result<(), Fail> {
        if model.is_empty() {
            return Err(Fail(400, "Unknown model".into()));
        }
        let mut inner = self.inner.lock().unwrap();
        inner.prefs.models.insert(id.into(), model.into());
        self.save(&inner.prefs)?;
        self.emit(id, "session.model.selected", json!({ "model": { "id": model, "providerID": PROVIDER } }));
        Ok(())
    }

    /// Applies from the next turn.
    pub fn set_mode(&self, id: &str, mode: &str) -> Result<(), Fail> {
        if !MODES.iter().any(|m| m.0 == mode) {
            return Err(Fail(400, "Unknown mode".into()));
        }
        let mut inner = self.inner.lock().unwrap();
        // The turn that runs would go on as before, whatever the phone then shows.
        if inner.running.contains_key(id) {
            return Err(Fail(409, "Codex is working. Stop it or wait, then change the mode".into()));
        }
        inner.prefs.modes.insert(id.into(), mode.into());
        self.save(&inner.prefs)?;
        self.emit(id, "session.agent.selected", json!({ "agent": format!("{MODE}{mode}") }));
        Ok(())
    }

    fn save(&self, prefs: &Prefs) -> Result<(), Fail> {
        Ok(write_private(&self.prefs_file, &serde_json::to_vec_pretty(prefs).map_err(anyhow::Error::from)?)?)
    }

    pub async fn prompt(self: &Arc<Self>, id: &str, text: &str, files: &[Value]) -> Result<Value, Fail> {
        let message = uuid::Uuid::new_v4().to_string();
        let answer = json!({ "data": { "id": message, "type": "user", "time": { "created": now() } } });
        let input = user_input(text, files)?;
        let server = self.server().await?;
        if !self.inner.lock().unwrap().loaded.contains(id) {
            server.call("thread/resume", json!({ "threadId": id, "excludeTurns": true })).await?;
            self.inner.lock().unwrap().loaded.insert(id.into());
        }

        // While a turn runs, the message joins it.
        let running = self.inner.lock().unwrap().running.get(id).cloned();
        match running {
            Some(Some(turn)) => {
                let params = json!({ "threadId": id, "expectedTurnId": turn, "input": input, "clientUserMessageId": message });
                server.call("turn/steer", params).await?;
                return Ok(answer);
            }
            Some(None) => return Err(Fail(503, "Codex is just starting, try again".into())),
            None => {}
        }

        let mut params = json!({ "threadId": id, "input": input, "clientUserMessageId": message });
        {
            let mut inner = self.inner.lock().unwrap();
            if let Some(model) = inner.prefs.models.get(id) {
                params["model"] = json!(model);
            }
            if let Some((.., approval, sandbox)) = inner.prefs.modes.get(id).and_then(|m| MODES.iter().find(|k| k.0 == m)) {
                params["approvalPolicy"] = json!(approval);
                params["sandboxPolicy"] = sandbox_policy(sandbox);
            }
            if inner.running.insert(id.into(), None).is_some() {
                return Err(Fail(503, "Codex is just starting, try again".into()));
            }
        }
        if let Some(draft) = self.inner.lock().unwrap().drafts.get_mut(id)
            && draft["preview"].as_str().is_none_or(str::is_empty)
        {
            draft["preview"] = json!(if text.is_empty() { "Attachment" } else { text });
        }
        self.emit(id, "session.execution.started", json!({}));
        match server.call("turn/start", params).await {
            Ok(result) => {
                // The turn may already be over, then there is nothing to note.
                if let Some(turn @ None) = self.inner.lock().unwrap().running.get_mut(id) {
                    *turn = result["turn"]["id"].as_str().map(str::to_string);
                }
                Ok(answer)
            }
            Err(e) => {
                self.inner.lock().unwrap().running.remove(id);
                self.emit(id, "session.execution.failed", json!({ "error": { "message": e.1 } }));
                Err(e)
            }
        }
    }

    pub async fn interrupt(self: &Arc<Self>, id: &str) -> Result<(), Fail> {
        let running = self.inner.lock().unwrap().running.get(id).cloned();
        match running {
            Some(Some(turn)) => self.call("turn/interrupt", json!({ "threadId": id, "turnId": turn })).await.map(|_| ()),
            Some(None) => Err(Fail(503, "Codex is just starting, try again".into())),
            None => Ok(()),
        }
    }

    pub async fn stop_all(self: &Arc<Self>) {
        let running: Vec<String> = self.inner.lock().unwrap().running.keys().cloned().collect();
        for id in running {
            let _ = tokio::time::timeout(Duration::from_secs(2), self.interrupt(&id)).await;
        }
        // Dropping the server ends the process.
        self.server.lock().await.take();
    }

    /// Answers a permission question: "once", "always" or "reject".
    pub async fn decide(self: &Arc<Self>, ask: &str, decision: &str) -> Result<(), Fail> {
        if !["once", "always", "reject"].contains(&decision) {
            return Err(Fail(400, "Unknown decision".into()));
        }
        let server = self.server().await?;
        let mut inner = self.inner.lock().unwrap();
        let Some(found) = inner.asks.get(ask).filter(|a| !a.form) else {
            return Err(Fail(404, "This question was already answered".into()));
        };
        server.send(json!({ "id": found.request, "result": decision_reply(&found.kind, decision) }));
        self.drop_ask(&mut inner, ask);
        Ok(())
    }

    /// Answers a question Codex asked, or cancels it.
    pub async fn fill(self: &Arc<Self>, ask: &str, answer: Option<&Value>) -> Result<(), Fail> {
        let server = self.server().await?;
        let mut inner = self.inner.lock().unwrap();
        let Some(found) = inner.asks.get(ask).filter(|a| a.form) else {
            return Err(Fail(404, "This question was already answered".into()));
        };
        let mut answers = serde_json::Map::new();
        for field in found.info["fields"].as_array().into_iter().flatten() {
            let Some(key) = field["key"].as_str() else {
                continue;
            };
            let given = match answer.map(|a| &a[key]) {
                Some(Value::Array(many)) => many.clone(),
                Some(one @ Value::String(_)) => vec![one.clone()],
                _ => continue,
            };
            answers.insert(key.into(), json!({ "answers": given }));
        }
        server.send(json!({ "id": found.request, "result": { "answers": answers } }));
        self.drop_ask(&mut inner, ask);
        Ok(())
    }
}

fn info(inner: &Inner, id: &str) -> Option<Value> {
    let thread = inner.threads.get(id).or_else(|| inner.drafts.get(id))?;
    let first = thread["preview"].as_str().unwrap_or("").lines().find(|l| !l.trim().is_empty());
    let title = thread["name"].as_str().map(str::to_string).or_else(|| first.map(|l| l.trim().chars().take(80).collect()));
    let model = inner.prefs.models.get(id).map(String::as_str).or_else(|| thread["model"].as_str());
    let agent = inner.prefs.modes.get(id).map_or_else(|| PROVIDER.to_string(), |mode| format!("{MODE}{mode}"));
    // Codex counts in seconds, the app in milliseconds.
    let time = |key: &str| thread[key].as_u64().unwrap_or(0) * 1000;
    Some(json!({
        "id": format!("{PREFIX}{id}"),
        "agent": agent,
        "source": PROVIDER,
        "title": title,
        "model": model.map(|m| json!({ "id": m, "providerID": PROVIDER })),
        "time": { "created": time("createdAt"), "updated": time("updatedAt") },
        "location": { "directory": thread["cwd"] },
        "terminal": false,
        "writable": true,
    }))
}

/// A permission request. The app's card shows `lines` and nothing else of the input, so they
/// have to say everything that is being allowed.
fn shown(id: &str, session: &str, action: &str, reason: &Value, input: &Value, lines: Vec<String>, always: bool) -> Value {
    let mut info = permission(id, session, action, reason, input, always);
    info["resources"] = json!(lines);
    info
}

/// A command, and where it runs or what it reaches if that is not plain.
fn command_request(params: &Value, chat_folder: Option<&str>) -> (Vec<String>, Value) {
    let command = unwrapped(params["command"].as_str().unwrap_or(""));
    let (mut lines, mut input) = (Vec::new(), json!({}));
    if !command.is_empty() {
        lines.push(command.to_string());
        input["command"] = json!(command);
    }
    if let Some(folder) = params["cwd"].as_str().filter(|f| chat_folder != Some(*f)) {
        lines.push(format!("In folder: {folder}"));
        input["folder"] = json!(folder);
    }
    if let Some(host) = params["networkApprovalContext"]["host"].as_str() {
        lines.push(format!("Network access: {host}"));
        input["network"] = json!(host);
    }
    (lines, input)
}

/// What would happen to which file, with the differences.
fn change_request(changes: &Value, root: Option<&str>) -> (Vec<String>, Value) {
    let mut lines = Vec::new();
    if let Some(root) = root {
        lines.push(format!("Allows writing anywhere in: {root}"));
    }
    for change in changes.as_array().into_iter().flatten() {
        let path = change["path"].as_str().unwrap_or("");
        let what = match change["kind"]["type"].as_str() {
            Some("add") => "New file",
            Some("delete") => "DELETE",
            _ => "Change",
        };
        let moved = change["kind"]["move_path"].as_str().map_or_else(String::new, |to| format!(" and move to {to}"));
        let diff = output(&change["diff"]);
        lines.push(format!("{what}{moved}: {path}\n{diff}"));
    }
    if changes.as_array().is_none_or(Vec::is_empty) {
        lines.push("Codex did not say which files".into());
    }
    let mut input = json!({ "changes": changes });
    if let Some(root) = root {
        input["allowsWritingIn"] = json!(root);
    }
    (lines, input)
}

/// `/bin/bash -lc 'ls'` as `ls`, when that loses nothing.
fn unwrapped(command: &str) -> &str {
    ["/bin/bash -lc '", "/bin/zsh -lc '", "bash -lc '"]
        .iter()
        .find_map(|start| command.strip_prefix(start)?.strip_suffix('\''))
        .filter(|inner| !inner.contains('\''))
        .unwrap_or(command)
}

fn sandbox_policy(sandbox: &str) -> Value {
    match sandbox {
        "read-only" => json!({ "type": "readOnly", "networkAccess": false }),
        "danger-full-access" => json!({ "type": "dangerFullAccess" }),
        _ => json!({ "type": "workspaceWrite", "writableRoots": [], "networkAccess": false, "excludeTmpdirEnvVar": false, "excludeSlashTmp": false }),
    }
}

fn decision_reply(kind: &Kind, decision: &str) -> Value {
    match kind {
        Kind::Permissions(wanted) => {
            let mut granted = serde_json::Map::new();
            if decision != "reject" {
                for (key, value) in wanted.as_object().into_iter().flatten().filter(|(_, v)| !v.is_null()) {
                    granted.insert(key.clone(), value.clone());
                }
            }
            json!({ "permissions": granted, "scope": if decision == "always" { "session" } else { "turn" } })
        }
        _ => json!({ "decision": match decision {
            "once" => "accept",
            "always" => "acceptForSession",
            _ => "decline",
        } }),
    }
}

/// Codex's questions as form fields.
fn fields(questions: &Value) -> Value {
    let questions = questions.as_array().into_iter().flatten();
    questions
        .map(|q| {
            let options: Vec<Value> = q["options"]
                .as_array()
                .into_iter()
                .flatten()
                .map(|o| json!({ "value": o["label"], "label": o["label"], "description": o["description"] }))
                .collect();
            json!({
                "key": q["id"], "type": "string", "title": q["question"], "required": true,
                "custom": q["isOther"] == true || options.is_empty(), "options": options,
            })
        })
        .collect()
}

/// A message from the phone as Codex input.
fn user_input(text: &str, files: &[Value]) -> Result<Vec<Value>, Fail> {
    let bad = || Fail(400, "Codex accepts images and text files".into());
    let words = |text: String| json!({ "type": "text", "text": text, "text_elements": [] });
    let mut input = Vec::new();
    for file in files {
        let uri = file["uri"].as_str().ok_or_else(bad)?;
        let (mime, data) = uri.strip_prefix("data:").and_then(|u| u.split_once(";base64,")).ok_or_else(bad)?;
        if ["image/png", "image/jpeg", "image/gif", "image/webp"].contains(&mime.split(';').next().unwrap_or("")) {
            input.push(json!({ "type": "image", "url": uri }));
        } else {
            let content = BASE64_STANDARD.decode(data).ok().and_then(|raw| String::from_utf8(raw).ok()).ok_or_else(bad)?;
            let name = file["name"].as_str().unwrap_or("file");
            input.push(words(format!("Attached file {name}:\n\n{content}")));
        }
    }
    if !text.is_empty() {
        input.push(words(text.into()));
    }
    Ok(input)
}

/// The name and input the app shows for an item that does something.
fn tool(item: &Value) -> Option<(String, Value)> {
    Some(match item["type"].as_str()? {
        "commandExecution" => ("Bash".into(), json!({ "command": unwrapped(item["command"].as_str().unwrap_or("")) })),
        "fileChange" => {
            let paths: Vec<&str> = item["changes"].as_array().into_iter().flatten().filter_map(|c| c["path"].as_str()).collect();
            ("Edit".into(), json!({ "file_path": paths.join(", ") }))
        }
        "mcpToolCall" => {
            let name = format!("{}.{}", item["server"].as_str().unwrap_or(""), item["tool"].as_str().unwrap_or(""));
            (name, item["arguments"].clone())
        }
        "webSearch" => ("WebSearch".into(), json!({ "query": item["query"] })),
        _ => return None,
    })
}

fn tool_part(item: &Value, time: u64) -> Value {
    let (name, input) = tool(item).unwrap_or_default();
    let text = match item["type"].as_str() {
        Some("commandExecution") => item["aggregatedOutput"].as_str().unwrap_or("").to_string(),
        Some("fileChange") => {
            let diffs: Vec<&str> = item["changes"].as_array().into_iter().flatten().filter_map(|c| c["diff"].as_str()).collect();
            diffs.join("\n")
        }
        Some("mcpToolCall") => item["error"]["message"].as_str().map_or_else(|| item["result"]["content"].to_string(), str::to_string),
        _ => String::new(),
    };
    let text = output(&Value::String(text));
    let status = match item["status"].as_str() {
        Some("inProgress") => "running",
        Some("failed" | "declined") => "error",
        _ => "completed",
    };
    let mut part = json!({
        "type": "tool", "id": item["id"], "name": name, "executed": true,
        "state": { "status": status, "input": input, "content": [{ "type": "text", "text": text }] },
        "time": { "created": item["startedAtMs"].as_u64().unwrap_or(time), "completed": time },
    });
    if status == "error" {
        let why = if item["status"] == "declined" { "Not allowed".into() } else if text.is_empty() { "Failed".into() } else { text };
        part["state"]["error"] = json!({ "message": why });
    }
    part
}

/// The messages of one turn, oldest first. The IDs match the live events.
fn messages_of(turn: &Value, busy: bool) -> Vec<Value> {
    let turn_id = turn["id"].as_str().unwrap_or("");
    let began = turn["startedAt"].as_u64().unwrap_or(0) * 1000;
    let mut messages = Vec::new();
    for item in turn["items"].as_array().into_iter().flatten() {
        let Some(id) = item["id"].as_str() else {
            continue;
        };
        let time = item["startedAtMs"].as_u64().unwrap_or(began);
        let assistant = |part: Value| {
            json!({ "id": format!("{turn_id}/{id}"), "type": "assistant", "agent": PROVIDER, "content": [part],
                "time": { "created": time, "completed": time } })
        };
        match item["type"].as_str() {
            Some("userMessage") => {
                let content = item["content"].as_array().into_iter().flatten();
                let words: Vec<&str> = content.clone().filter_map(|c| c["text"].as_str()).collect();
                let files: Vec<Value> = content
                    .filter(|c| matches!(c["type"].as_str(), Some("image" | "localImage")))
                    .map(|_| json!({ "name": "image", "mime": "image/png" }))
                    .collect();
                let id = item["clientId"].as_str().unwrap_or(id);
                messages.push(json!({ "id": id, "type": "user", "text": words.join("\n"), "files": files, "time": { "created": time } }));
            }
            Some("agentMessage") => messages.push(assistant(json!({ "type": "text", "text": item["text"] }))),
            Some("reasoning") => {
                let summary: Vec<&str> = item["summary"].as_array().into_iter().flatten().filter_map(Value::as_str).collect();
                if !summary.is_empty() {
                    messages.push(assistant(json!({ "type": "reasoning", "text": summary.join("\n\n"), "time": { "created": time, "completed": time } })));
                }
            }
            Some("plan") => messages.push(assistant(json!({ "type": "text", "text": item["text"] }))),
            Some("contextCompaction") => messages.push(json!({ "id": format!("{turn_id}/{id}"), "type": "compaction", "status": "completed",
                "summary": "", "time": { "created": time, "completed": time } })),
            _ if tool(item).is_some() => {
                let mut part = tool_part(item, time);
                if !busy && part["state"]["status"] == "running" {
                    part["state"]["status"] = json!("error");
                    part["state"]["error"] = json!({ "message": "Stopped before it finished" });
                }
                messages.push(assistant(part));
            }
            _ => {}
        }
    }
    if turn["status"] == "interrupted" {
        messages.push(json!({ "id": format!("{turn_id}/stopped"), "type": "idle", "outcome": "interrupted", "time": { "created": began } }));
    }
    messages
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_a_plain_shell_wrapper_is_removed() {
        assert_eq!(unwrapped("/bin/bash -lc 'touch a'"), "touch a");
        let tricky = "/bin/bash -lc 'echo '\\''hi'\\'''";
        assert_eq!(unwrapped(tricky), tricky);
        assert_eq!(unwrapped("rm -rf build"), "rm -rf build");
    }

    /// As `codex app-server` 0.180 reports a turn with a command.
    #[test]
    fn a_turn_becomes_messages() {
        let turn = json!({ "id": "t1", "status": "completed", "startedAt": 5, "items": [
            { "type": "userMessage", "id": "u", "clientId": "mine", "content": [{ "type": "text", "text": "do it" }], "startedAtMs": 5001 },
            { "type": "commandExecution", "id": "call1", "command": "/bin/bash -lc 'touch x'", "status": "completed", "aggregatedOutput": null },
            { "type": "reasoning", "id": "r", "summary": [], "content": [] },
            { "type": "agentMessage", "id": "msg1", "text": "Done" },
        ] });
        let messages = messages_of(&turn, false);
        assert_eq!(messages.len(), 3);
        assert_eq!((&messages[0]["id"], &messages[0]["text"]), (&json!("mine"), &json!("do it")));
        assert_eq!(messages[1]["content"][0]["state"]["input"]["command"], "touch x");
        assert_eq!(messages[1]["content"][0]["state"]["status"], "completed");
        assert_eq!((&messages[2]["id"], &messages[2]["content"][0]["text"]), (&json!("t1/msg1"), &json!("Done")));
    }

    #[test]
    fn answers_are_what_codex_expects() {
        assert_eq!(decision_reply(&Kind::Command, "once"), json!({ "decision": "accept" }));
        assert_eq!(decision_reply(&Kind::FileChange, "reject"), json!({ "decision": "decline" }));
        let wanted = Kind::Permissions(json!({ "network": { "enabled": true }, "fileSystem": null }));
        assert_eq!(decision_reply(&wanted, "reject"), json!({ "permissions": {}, "scope": "turn" }));
        assert_eq!(decision_reply(&wanted, "always"), json!({ "permissions": { "network": { "enabled": true } }, "scope": "session" }));
    }

    #[test]
    fn a_question_says_everything_it_allows() {
        let (lines, _) = command_request(&json!({ "command": "rm -rf build", "cwd": "/other" }), Some("/project"));
        assert_eq!(lines, ["rm -rf build", "In folder: /other"]);
        let (lines, _) = command_request(&json!({ "cwd": "/p", "networkApprovalContext": { "host": "example.com" } }), Some("/p"));
        assert_eq!(lines, ["Network access: example.com"]);
        let (lines, _) = command_request(&json!({ "command": "ls", "cwd": "/p" }), None);
        assert_eq!(lines, ["ls", "In folder: /p"]);

        let changes = json!([
            { "path": "a", "kind": { "type": "delete" }, "diff": "-x" },
            { "path": "b", "kind": { "type": "update", "move_path": "c" }, "diff": "+y" },
        ]);
        let (lines, _) = change_request(&changes, Some("/"));
        assert_eq!(lines, ["Allows writing anywhere in: /", "DELETE: a\n-x", "Change and move to c: b\n+y"]);
    }

    #[test]
    fn only_images_and_text_go_to_codex() {
        let file = |uri: &str| json!({ "uri": uri, "name": "f" });
        assert_eq!(user_input("hi", &[file("data:image/png;base64,AA==")]).unwrap()[0]["type"], "image");
        assert!(user_input("", &[file("data:application/pdf;base64,/9j/")]).is_err());
    }
}
