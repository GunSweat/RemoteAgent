//! The OpenCode server on this computer. Requests are passed on as they are.

use std::path::PathBuf;

use anyhow::{Context, Result, bail};
use axum::{body::Body, http::{Method, StatusCode}, response::Response};
use futures_util::StreamExt;
use serde::Deserialize;
use serde_json::Value;

use crate::{Bus, home};

/// Written by OpenCode's background service, readable only by the user.
#[derive(Deserialize)]
struct Service {
    url: String,
    password: String,
}

pub struct OpenCode {
    http: reqwest::Client,
    service_file: PathBuf,
}

impl OpenCode {
    pub fn new() -> Self {
        let state = std::env::var_os("XDG_STATE_HOME").map(PathBuf::from).unwrap_or_else(|| home().join(".local/state"));
        Self {
            http: reqwest::Client::builder()
                .connect_timeout(std::time::Duration::from_secs(3))
                .no_proxy()
                .build()
                .expect("HTTP client"),
            service_file: state.join("opencode/service.json"),
        }
    }

    fn service(&self) -> Result<Service> {
        let raw = std::fs::read(&self.service_file).context("OpenCode is not running")?;
        let service: Service = serde_json::from_slice(&raw).context("cannot read OpenCode's service file")?;
        // The password must never leave this computer.
        let url = reqwest::Url::parse(&service.url)?;
        if !matches!(url.host_str(), Some("127.0.0.1" | "localhost" | "[::1]")) {
            bail!("OpenCode's service is not on this computer");
        }
        Ok(service)
    }

    fn request(&self, method: Method, path: &str) -> Result<reqwest::RequestBuilder> {
        let service = self.service()?;
        let url = format!("{}{path}", service.url.trim_end_matches('/'));
        Ok(self.http.request(method, url).basic_auth("opencode", Some(service.password)))
    }

    pub async fn get(&self, path: &str) -> Result<Value> {
        let answer = self
            .request(Method::GET, path)?
            .timeout(std::time::Duration::from_secs(20))
            .send()
            .await?
            .error_for_status()?;
        Ok(serde_json::from_slice(&answer.bytes().await?)?)
    }

    pub async fn running(&self) -> bool {
        self.get("/api/info").await.is_ok()
    }

    /// Passes one request on and streams the answer back.
    pub async fn pass(&self, method: Method, path: &str, body: Vec<u8>) -> Result<Response> {
        let mut request = self.request(method, path)?;
        if !body.is_empty() {
            request = request.header("content-type", "application/json").body(body);
        }
        let answer = request.send().await.context("OpenCode is not running")?;
        let mut response = Response::builder().status(StatusCode::from_u16(answer.status().as_u16())?);
        for name in ["content-type", "content-length"] {
            if let Some(value) = answer.headers().get(name) {
                response = response.header(name, value);
            }
        }
        Ok(response.body(Body::from_stream(answer.bytes_stream()))?)
    }

    /// Forwards OpenCode's live events to the phones, for as long as the program runs.
    pub async fn follow(&self, bus: Bus) {
        loop {
            if let Err(e) = self.follow_once(&bus).await {
                tracing::debug!("OpenCode events: {e:#}");
            }
            tokio::time::sleep(std::time::Duration::from_secs(3)).await;
        }
    }

    async fn follow_once(&self, bus: &Bus) -> Result<()> {
        let answer = self.request(Method::GET, "/api/event")?.header("accept", "text/event-stream").send().await?.error_for_status()?;
        tracing::info!("connected to OpenCode");
        let mut stream = answer.bytes_stream();
        let mut events = EventReader::default();
        while let Some(chunk) = stream.next().await {
            for event in events.push(&chunk?) {
                bus.send(event);
            }
        }
        Ok(())
    }
}

/// Splits a Server-Sent Events stream into its JSON messages.
#[derive(Default)]
struct EventReader {
    buffer: Vec<u8>,
    data: String,
}

impl EventReader {
    fn push(&mut self, chunk: &[u8]) -> Vec<Value> {
        self.buffer.extend_from_slice(chunk);
        let mut events = Vec::new();
        while let Some(end) = self.buffer.iter().position(|b| *b == b'\n') {
            let line: Vec<u8> = self.buffer.drain(..=end).collect();
            let line = String::from_utf8_lossy(&line);
            let line = line.trim_end_matches(['\r', '\n']);
            if line.is_empty() {
                if let Ok(value) = serde_json::from_str(&self.data) {
                    events.push(value);
                }
                self.data.clear();
            } else if let Some(data) = line.strip_prefix("data:") {
                if !self.data.is_empty() {
                    self.data.push('\n');
                }
                self.data.push_str(data.strip_prefix(' ').unwrap_or(data));
            }
        }
        events
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn events_survive_any_split() {
        let raw = ": hi\n\ndata: {\"type\":\"a\",\"t\":\"ä\"}\r\n\r\nid: 1\ndata: {\"type\":\ndata: \"b\"}\n\n".as_bytes();
        for cut in 0..raw.len() {
            let mut reader = EventReader::default();
            let mut all = reader.push(&raw[..cut]);
            all.extend(reader.push(&raw[cut..]));
            assert_eq!(all.len(), 2, "cut at {cut}");
            assert_eq!(all[0]["t"], "ä");
            assert_eq!(all[1]["type"], "b");
        }
    }
}
