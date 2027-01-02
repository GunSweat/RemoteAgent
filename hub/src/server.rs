//! What the phones talk to: OpenCode's interface, with the chats of all agents in it.
//!
//! Every request needs the token of a paired phone. Requests that are not listed here are refused.

use std::{collections::HashMap, convert::Infallible, sync::Arc, time::Duration};

use axum::{
    Router,
    body::to_bytes,
    extract::{DefaultBodyLimit, Request, State},
    http::{HeaderMap, Method, StatusCode, header},
    response::{
        IntoResponse, Response,
        sse::{Event, KeepAlive, Sse},
    },
};
use base64::{Engine, prelude::BASE64_STANDARD};
use futures_util::StreamExt;
use serde_json::{Value, json};
use tokio_stream::wrappers::{BroadcastStream, IntervalStream};

use crate::{
    Hub, codex, system,
    claude::{Fail, MODE, MODES, PREFIX},
    transcript::PROVIDER,
};

/// Attachments are at most 8 MB, as base64 inside JSON.
const MAX_BODY: usize = 48 * 1024 * 1024;
const MODELS: [(&str, &str); 4] = [("opus", "Claude Opus"), ("sonnet", "Claude Sonnet"), ("haiku", "Claude Haiku"), ("fable", "Claude Fable")];

pub fn router(hub: Arc<Hub>) -> Router {
    Router::new().fallback(handle).layer(DefaultBodyLimit::max(MAX_BODY)).with_state(hub)
}

fn ok(value: Value) -> Response {
    ([(header::CONTENT_TYPE, "application/json")], value.to_string()).into_response()
}

impl IntoResponse for Fail {
    fn into_response(self) -> Response {
        let status = StatusCode::from_u16(self.0).unwrap_or(StatusCode::INTERNAL_SERVER_ERROR);
        (status, [(header::CONTENT_TYPE, "application/json")], json!({ "message": self.1 }).to_string()).into_response()
    }
}

fn token(headers: &HeaderMap) -> Option<String> {
    let value = headers.get(header::AUTHORIZATION)?.to_str().ok()?;
    let raw = BASE64_STANDARD.decode(value.strip_prefix("Basic ")?).ok()?;
    String::from_utf8(raw).ok()?.split_once(':').map(|(_, token)| token.to_string())
}

async fn handle(State(hub): State<Arc<Hub>>, request: Request) -> Response {
    // The app is not a web page. Refusing browsers keeps other websites out.
    if request.headers().contains_key(header::ORIGIN) {
        return Fail(403, "Use the RemoteAgent app".into()).into_response();
    }
    let path = request.uri().path().to_string();
    if let Some(code) = path.strip_prefix("/auth/connect/") {
        if request.method() != Method::POST {
            return (StatusCode::OK, "Open the RemoteAgent app on your phone and scan the code or paste this link there.\n").into_response();
        }
        let name = request.headers().get("x-device-name").and_then(|n| n.to_str().ok()).unwrap_or("Phone").to_string();
        return match hub.auth.redeem(code, &name) {
            Ok(Some(token)) => {
                tracing::info!("a new phone is paired: {name:?}");
                ok(json!({ "token": token }))
            }
            Ok(None) => Fail(401, "This code was already used or is too old".into()).into_response(),
            Err(e) => Fail::from(e).into_response(),
        };
    }
    let Some(device) = token(request.headers()).and_then(|t| hub.auth.check(&t)) else {
        return Fail(401, "This phone is not paired".into()).into_response();
    };
    if path == "/api/event" && request.method() == Method::GET {
        return events(hub, device);
    }
    route(hub, request, &path).await.unwrap_or_else(IntoResponse::into_response)
}

/// Live events. The stream ends as soon as the phone is removed.
fn events(hub: Arc<Hub>, device: String) -> Response {
    let live = BroadcastStream::new(hub.bus.subscribe()).map(Some);
    let clock = IntervalStream::new(tokio::time::interval(Duration::from_secs(2))).map(|_| None);
    let stream = futures_util::stream::select(live, clock)
        .take_while(move |_| std::future::ready(hub.auth.exists(&device)))
        // A phone that is too slow misses events, so it has to connect again and reload.
        .take_while(|item| std::future::ready(!matches!(item, Some(Err(_)))))
        .filter_map(|item| {
            std::future::ready(match item {
                Some(Ok(event)) => Some(Ok::<_, Infallible>(Event::default().data(event.to_string()))),
                _ => None,
            })
        });
    Sse::new(stream).keep_alive(KeepAlive::new().interval(Duration::from_secs(15))).into_response()
}

async fn route(hub: Arc<Hub>, request: Request, path: &str) -> Result<Response, Fail> {
    let method = request.method().clone();
    // Apps that know Codex say so. Older ones would offer its models for OpenCode chats.
    let knows_codex = request.headers().get("x-agents").and_then(|v| v.to_str().ok()).is_some_and(|v| v.split(',').any(|a| a == "codex"));
    let full = request.uri().path_and_query().map_or(path, |p| p.as_str()).to_string();
    let query: HashMap<String, String> = request
        .uri()
        .query()
        .unwrap_or("")
        .split('&')
        .filter_map(|pair| pair.split_once('='))
        .map(|(k, v)| (k.to_string(), v.to_string()))
        .collect();
    let body = to_bytes(request.into_body(), MAX_BODY).await.map_err(|_| Fail(413, "This is too large".into()))?;
    let json: Value = if body.is_empty() { json!({}) } else { serde_json::from_slice(&body).map_err(|_| Fail(400, "Not JSON".into()))? };

    if path.contains("..") || path.contains('%') && path.to_ascii_lowercase().contains("%2e%2e") {
        return Err(Fail(400, "Bad path".into()));
    }
    let parts: Vec<&str> = path.trim_start_matches("/api/").split('/').collect();
    let get = method == Method::GET;
    match parts.as_slice() {
        ["info"] if get => {
            let name = system::hostname().unwrap_or_else(|| "Computer".into());
            return Ok(ok(json!({ "version": env!("CARGO_PKG_VERSION"), "hostname": name.trim(), "remoteagent": true })));
        }
        ["project"] if get => return Ok(ok(projects(&hub).await.into())),
        ["session"] if get => {
            let projects = projects(&hub).await;
            let mut all = list(&hub, &full).await;
            for session in &mut all {
                session["source"] = json!("opencode");
            }
            all.extend(hub.claude.list().into_iter().map(|s| complete(s, &projects)));
            all.extend(hub.codex.list().await.into_iter().map(|s| complete(s, &projects)));
            all.sort_by_key(|s| std::cmp::Reverse(s["time"]["updated"].as_f64().unwrap_or(0.0) as u64));
            return Ok(ok(json!({ "data": all, "cursor": {} })));
        }
        ["session"] if method == Method::POST && json["agent"] == "claude" => {
            let folder = json["location"]["directory"].as_str().unwrap_or("");
            let session = hub.claude.create(folder, json["title"].as_str())?;
            return Ok(ok(json!({ "data": complete(session, &projects(&hub).await) })));
        }
        ["session"] if method == Method::POST && json["agent"] == "codex" => {
            let folder = json["location"]["directory"].as_str().unwrap_or("");
            let session = hub.codex.create(folder, json["title"].as_str()).await?;
            return Ok(ok(json!({ "data": complete(session, &projects(&hub).await) })));
        }
        ["session", "active"] if get => {
            let mut active = hub.opencode.get(&full).await.ok().and_then(|v| v["data"].as_object().cloned()).unwrap_or_default();
            let running = hub.claude.active().into_iter().chain(hub.codex.active());
            active.extend(running.map(|id| (id, json!({ "type": "running" }))));
            return Ok(ok(json!({ "data": active })));
        }
        ["agent"] if get => {
            let mut all = loaded(&hub, &full).await;
            all.push(json!({ "id": "claude", "name": "Claude Code", "description": "Starts a Claude Code chat in this folder", "mode": "primary", "source": PROVIDER }));
            all.extend(MODES.iter().map(|(id, name, description)| {
                // "subagent" keeps them out of the pickers of app versions that do not know them.
                json!({ "id": format!("{MODE}{id}"), "name": name, "description": description, "mode": "subagent", "source": PROVIDER })
            }));
            if hub.codex.available() {
                // Also "subagent", so that older apps do not take Codex for an OpenCode mode.
                let source = codex::PROVIDER;
                all.push(json!({ "id": "codex", "name": "Codex", "description": "Starts a Codex chat in this folder", "mode": "subagent", "source": source }));
                all.extend(codex::MODES.iter().map(|(id, name, description, ..)| {
                    json!({ "id": format!("{}{id}", codex::MODE), "name": name, "description": description, "mode": "subagent", "source": source })
                }));
            }
            return Ok(ok(json!({ "data": all })));
        }
        ["model"] if get => {
            let mut all = loaded(&hub, &full).await;
            all.extend(MODELS.iter().map(|(id, name)| json!({ "id": id, "modelID": id, "providerID": PROVIDER, "name": name })));
            if knows_codex {
                all.extend(hub.codex.models().await);
            }
            return Ok(ok(json!({ "data": all })));
        }
        ["command"] if get => return Ok(ok(json!({ "data": loaded(&hub, &full).await }))),
        ["permission", "request"] | ["form"] if get => {
            let mut all = list(&hub, &full).await;
            all.extend(hub.claude.asks(parts[0] == "form", None));
            all.extend(hub.codex.asks(parts[0] == "form", None));
            return Ok(ok(json!({ "data": all })));
        }
        ["session", id, rest @ ..] if id.starts_with(codex::PREFIX) => {
            let id = id.trim_start_matches(codex::PREFIX);
            return codex(&hub, &method, id, rest, &json, &query).await;
        }
        ["session", id, rest @ ..] if id.starts_with(PREFIX) => {
            let id = id.trim_start_matches(PREFIX);
            return claude(&hub, &method, id, rest, &json, &query).await;
        }
        _ => {}
    }

    // Everything else belongs to OpenCode, but only what the app needs.
    let allowed = match parts.as_slice() {
        ["model", "default"] | ["fs", "list"] | ["fs", "read", ..] | ["session", _] if get => true,
        ["session"] => method == Method::POST,
        ["session", _] => method == Method::PATCH || method == Method::DELETE,
        ["session", _, "message" | "permission" | "form" | "diff" | "inbox"] => get,
        ["session", _, "prompt" | "command" | "shell" | "interrupt" | "agent" | "model" | "fork" | "compact"] => method == Method::POST,
        ["session", _, "permission" | "form", _, "reply"] => method == Method::POST,
        ["session", _, "form", _] => method == Method::DELETE,
        _ => false,
    };
    if !allowed || !path.starts_with("/api/") {
        return Err(Fail(404, "Not available".into()));
    }
    hub.opencode.pass(method, &full, body.to_vec()).await.map_err(|e| Fail(503, format!("{e:#}")))
}

/// A list from OpenCode, or nothing while it is not running.
async fn list(hub: &Hub, path: &str) -> Vec<Value> {
    hub.opencode.get(path).await.ok().and_then(|v| v["data"].as_array().cloned()).unwrap_or_default()
}

/// Like `list`, for things that are never empty. OpenCode loads them only when asked for the first
/// time and answers with an empty list until then.
async fn loaded(hub: &Hub, path: &str) -> Vec<Value> {
    for _ in 0..8 {
        match hub.opencode.get(path).await {
            Ok(v) if v["data"].as_array().is_some_and(Vec::is_empty) => tokio::time::sleep(Duration::from_millis(250)).await,
            Ok(v) => return v["data"].as_array().cloned().unwrap_or_default(),
            Err(_) => break,
        }
    }
    Vec::new()
}

/// OpenCode's projects, plus the folders that only have Claude Code or Codex chats.
async fn projects(hub: &Hub) -> Vec<Value> {
    let mut all = hub.opencode.get("/api/project").await.ok().and_then(|v| v.as_array().cloned()).unwrap_or_default();
    let mut folders: HashMap<String, u64> = HashMap::new();
    for session in hub.claude.list().into_iter().chain(hub.codex.list().await) {
        let time = session["time"]["updated"].as_u64().unwrap_or(0);
        let last = folders.entry(session["location"]["directory"].as_str().unwrap_or("").into()).or_default();
        *last = time.max(*last);
    }
    for (folder, time) in folders {
        match all.iter_mut().find(|p| p["canonical"] == folder) {
            Some(project) => {
                if project["time"]["active"].as_u64().unwrap_or(0) < time {
                    project["time"]["active"] = json!(time);
                }
            }
            None => all.push(json!({ "id": format!("folder:{folder}"), "canonical": folder, "time": { "created": time, "updated": time, "active": time } })),
        }
    }
    // A central server offers its workspace and the folders in it, also before they have a chat.
    if let Some(workspace) = &hub.workspace {
        let inside = std::fs::read_dir(workspace).into_iter().flatten().flatten().map(|entry| entry.path());
        let folders = std::iter::once(workspace.clone())
            .chain(inside.filter(|p| p.is_dir() && !p.file_name().is_some_and(|n| n.to_string_lossy().starts_with('.'))));
        for folder in folders {
            let folder = folder.to_string_lossy().into_owned();
            if !all.iter().any(|p| p["canonical"] == folder) {
                all.push(json!({ "id": format!("folder:{folder}"), "canonical": folder, "time": { "created": 0, "updated": 0, "active": 0 } }));
            }
        }
    }
    all
}

fn complete(mut session: Value, projects: &[Value]) -> Value {
    let folder = session["location"]["directory"].clone();
    let project = projects.iter().find(|p| p["canonical"] == folder).map(|p| p["id"].clone());
    session["projectID"] = project.unwrap_or_else(|| json!(format!("folder:{}", folder.as_str().unwrap_or(""))));
    session
}

async fn claude(hub: &Hub, method: &Method, id: &str, rest: &[&str], body: &Value, query: &HashMap<String, String>) -> Result<Response, Fail> {
    let claude = &hub.claude;
    let session = claude.info(id)?;
    let done = || Ok(ok(json!({})));
    match (method.as_str(), rest) {
        ("GET", []) => Ok(ok(json!({ "data": complete(session, &projects(hub).await) }))),
        ("PATCH", []) => {
            if let Some(title) = body["title"].as_str().filter(|t| !t.trim().is_empty()) {
                claude.rename(id, title)?;
            }
            if body["archived"] == true {
                claude.hide(id)?;
            }
            done()
        }
        ("GET", ["message"]) => {
            let limit = query.get("limit").and_then(|l| l.parse().ok()).unwrap_or(40);
            Ok(ok(claude.messages(id, limit, query.get("cursor").map(String::as_str))?))
        }
        ("GET", ["permission"]) => Ok(ok(json!({ "data": claude.asks(false, Some(id)) }))),
        ("GET", ["form"]) => Ok(ok(json!({ "data": claude.asks(true, Some(id)) }))),
        ("GET", ["diff" | "inbox"]) => Ok(ok(json!({ "data": [] }))),
        ("POST", ["prompt"]) => {
            let text = body["text"].as_str().unwrap_or("");
            let files = body["files"].as_array().cloned().unwrap_or_default();
            if text.trim().is_empty() && files.is_empty() {
                return Err(Fail(400, "The message is empty".into()));
            }
            Ok(ok(claude.prompt(id, text, &files)?))
        }
        ("POST", ["interrupt"]) => claude.interrupt(id).and_then(|()| done()),
        ("POST", ["agent"]) => {
            let mode = body["agent"].as_str().and_then(|a| a.strip_prefix(MODE)).unwrap_or("");
            claude.set_mode(id, mode).and_then(|()| done())
        }
        ("POST", ["model"]) => claude.set_model(id, body["model"]["id"].as_str().unwrap_or("")).and_then(|()| done()),
        ("POST", ["permission", ask, "reply"]) => claude.decide(ask, body["decision"].as_str().unwrap_or("")).and_then(|()| done()),
        ("POST", ["form", ask, "reply"]) => claude.fill(ask, Some(&body["answer"])).and_then(|()| done()),
        ("DELETE", ["form", ask]) => claude.fill(ask, None).and_then(|()| done()),
        _ => Err(Fail(409, "This does not work with Claude Code chats".into())),
    }
}

async fn codex(hub: &Hub, method: &Method, id: &str, rest: &[&str], body: &Value, query: &HashMap<String, String>) -> Result<Response, Fail> {
    let codex = &hub.codex;
    let session = codex.info(id).await?;
    let done = || Ok(ok(json!({})));
    match (method.as_str(), rest) {
        ("GET", []) => Ok(ok(json!({ "data": complete(session, &projects(hub).await) }))),
        ("PATCH", []) => {
            if let Some(title) = body["title"].as_str().filter(|t| !t.trim().is_empty()) {
                codex.rename(id, title).await?;
            }
            if body["archived"] == true {
                codex.archive(id).await?;
            }
            done()
        }
        ("GET", ["message"]) => {
            let limit = query.get("limit").and_then(|l| l.parse().ok()).unwrap_or(40);
            Ok(ok(codex.messages(id, limit, query.get("cursor").map(String::as_str)).await?))
        }
        ("GET", ["permission"]) => Ok(ok(json!({ "data": codex.asks(false, Some(id)) }))),
        ("GET", ["form"]) => Ok(ok(json!({ "data": codex.asks(true, Some(id)) }))),
        ("GET", ["diff" | "inbox"]) => Ok(ok(json!({ "data": [] }))),
        ("POST", ["prompt"]) => {
            let text = body["text"].as_str().unwrap_or("");
            let files = body["files"].as_array().cloned().unwrap_or_default();
            if text.trim().is_empty() && files.is_empty() {
                return Err(Fail(400, "The message is empty".into()));
            }
            Ok(ok(codex.prompt(id, text, &files).await?))
        }
        ("POST", ["interrupt"]) => codex.interrupt(id).await.and_then(|()| done()),
        ("POST", ["agent"]) => {
            let mode = body["agent"].as_str().and_then(|a| a.strip_prefix(codex::MODE)).unwrap_or("");
            codex.set_mode(id, mode).and_then(|()| done())
        }
        ("POST", ["model"]) => codex.set_model(id, body["model"]["id"].as_str().unwrap_or("")).and_then(|()| done()),
        ("POST", ["permission", ask, "reply"]) => codex.decide(ask, body["decision"].as_str().unwrap_or("")).await.and_then(|()| done()),
        ("POST", ["form", ask, "reply"]) => codex.fill(ask, Some(&body["answer"])).await.and_then(|()| done()),
        ("DELETE", ["form", ask]) => codex.fill(ask, None).await.and_then(|()| done()),
        _ => Err(Fail(409, "This does not work with Codex chats".into())),
    }
}
