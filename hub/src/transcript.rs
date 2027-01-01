//! Reads Claude Code's chat files and turns them into OpenCode's message format.
//!
//! The files are only ever read. They grow line by line, so each read continues at the last one.

use std::{
    collections::HashMap,
    fs::File,
    io::{BufRead, BufReader, Seek, SeekFrom},
    path::PathBuf,
};

use anyhow::Result;
use serde_json::{Value, json};

pub const PROVIDER: &str = "claude-code";
/// Long tool output is cut, a phone cannot show megabytes.
const MAX_OUTPUT: usize = 20_000;

pub struct Chat {
    pub path: PathBuf,
    pub cwd: Option<String>,
    pub created: u64,
    pub updated: u64,
    pub model: Option<String>,
    custom_title: Option<String>,
    ai_title: Option<String>,
    first_prompt: Option<String>,
    /// Whether messages are kept, or only the facts for the list of chats.
    keep: bool,
    pub messages: Vec<Value>,
    by_id: HashMap<String, usize>,
    tools: HashMap<String, (usize, usize)>,
    offset: u64,
}

impl Chat {
    pub fn new(path: PathBuf, keep: bool) -> Self {
        Self {
            path,
            cwd: None,
            created: 0,
            updated: 0,
            model: None,
            custom_title: None,
            ai_title: None,
            first_prompt: None,
            keep,
            messages: Vec::new(),
            by_id: HashMap::new(),
            tools: HashMap::new(),
            offset: 0,
        }
    }

    pub fn title(&self) -> Option<&str> {
        self.custom_title.as_deref().or(self.ai_title.as_deref()).or(self.first_prompt.as_deref())
    }

    /// A chat without a message from a person is not worth showing.
    pub fn is_real(&self) -> bool {
        self.first_prompt.is_some()
    }

    /// Reads what is new. Returns whether anything visible changed.
    pub fn read(&mut self) -> Result<bool> {
        let mut file = File::open(&self.path)?;
        let size = file.metadata()?.len();
        if size < self.offset {
            *self = Self::new(std::mem::take(&mut self.path), self.keep);
        }
        if size == self.offset {
            return Ok(false);
        }
        file.seek(SeekFrom::Start(self.offset))?;
        let mut reader = BufReader::new(file);
        let mut line = Vec::new();
        let mut changed = false;
        loop {
            line.clear();
            let n = reader.read_until(b'\n', &mut line)?;
            // An unfinished last line is read again next time.
            if n == 0 || line.last() != Some(&b'\n') {
                return Ok(changed);
            }
            self.offset += n as u64;
            if !line.starts_with(b"{\"type\":\"api-request")
                && let Ok(row) = serde_json::from_slice::<Value>(&line)
            {
                changed |= self.row(&row);
            }
        }
    }

    fn row(&mut self, row: &Value) -> bool {
        match row["type"].as_str().unwrap_or("") {
            "custom-title" => {
                self.custom_title = text(&row["customTitle"]);
                return true;
            }
            "ai-title" => {
                self.ai_title = text(&row["aiTitle"]);
                return true;
            }
            "user" | "assistant" | "attachment" if row["isSidechain"] != true => {}
            _ => return false,
        }
        let time = row["timestamp"].as_str().and_then(millis).unwrap_or(self.updated);
        if self.cwd.is_none() {
            self.cwd = text(&row["cwd"]);
        }
        let changed = match row["type"].as_str() {
            Some("assistant") => self.assistant(row, time),
            Some("user") => self.user(row, time),
            _ => self.queued(row, time),
        };
        if changed {
            if self.created == 0 {
                self.created = time;
            }
            self.updated = self.updated.max(time);
        }
        changed
    }

    fn assistant(&mut self, row: &Value, time: u64) -> bool {
        let message = &row["message"];
        let Some(id) = message["id"].as_str() else { return false };
        if let Some(model) = message["model"].as_str().filter(|m| !m.starts_with('<')) {
            self.model = Some(model.to_string());
        }
        if !self.keep {
            return true;
        }
        // One answer is spread over several lines, one for each part.
        let index = *self.by_id.entry(id.to_string()).or_insert_with(|| {
            self.messages.push(json!({
                "id": id, "type": "assistant", "agent": "claude", "content": [],
                "model": self.model.as_ref().map(|m| json!({ "id": m, "providerID": PROVIDER })),
                "time": { "created": time },
            }));
            self.messages.len() - 1
        });
        self.messages[index]["time"]["completed"] = json!(time);
        let Some(parts) = self.messages[index]["content"].as_array_mut() else { return false };
        for block in message["content"].as_array().into_iter().flatten() {
            match block["type"].as_str() {
                Some("text") => parts.push(json!({ "type": "text", "text": block["text"] })),
                Some("thinking") if block["thinking"].as_str().is_some_and(|t| !t.is_empty()) => parts.push(json!({
                    "type": "reasoning", "text": block["thinking"], "time": { "created": time, "completed": time },
                })),
                Some("tool_use") => {
                    if let Some(tool) = block["id"].as_str() {
                        self.tools.insert(tool.to_string(), (index, parts.len()));
                    }
                    parts.push(json!({
                        "type": "tool", "id": block["id"], "name": block["name"], "executed": true,
                        "state": { "status": "running", "input": block["input"], "content": [] },
                        "time": { "created": time },
                    }));
                }
                _ => {}
            }
        }
        true
    }

    fn user(&mut self, row: &Value, time: u64) -> bool {
        let content = &row["message"]["content"];
        let mut changed = false;
        let mut words = Vec::new();
        let mut files = Vec::new();
        match content {
            Value::String(s) => words.push(s.as_str()),
            Value::Array(blocks) => {
                for block in blocks {
                    match block["type"].as_str() {
                        Some("text") => words.extend(block["text"].as_str()),
                        Some("tool_result") => changed |= self.tool_result(block, time),
                        Some(kind @ ("image" | "document")) => files.push(json!({ "name": kind, "mime": block["source"]["media_type"] })),
                        _ => {}
                    }
                }
            }
            _ => {}
        }
        let words = words.join("\n");
        if row["isCompactSummary"] == true {
            return self.push(json!({
                "id": row["uuid"], "type": "compaction", "status": "completed", "summary": words, "time": { "created": time, "completed": time },
            }));
        }
        // Messages from the phone come in through the channel or the add-on and carry their own ID.
        let woken = row["origin"]["kind"] == "task-notification";
        if let Some((id, words)) = from_channel(&words).or_else(|| from_hook(&words).filter(|_| woken)) {
            return self.person(id, words, files, time);
        }
        if row["isMeta"] == true || row["origin"]["kind"].as_str().is_some_and(|k| k != "human") {
            return changed;
        }
        if words.starts_with("[Request interrupted by user") {
            return self.push(json!({ "id": row["uuid"], "type": "idle", "outcome": "interrupted", "time": { "created": time } })) | changed;
        }
        // "/model" in the terminal shows before the next answer does.
        if let Some(said) = words.strip_prefix("<local-command-stdout>Set model to ") {
            let said = said.to_lowercase();
            if let Some(model) = ["opus", "sonnet", "haiku", "fable"].into_iter().find(|name| said.contains(name)) {
                self.model = Some(model.into());
            }
        }
        match typed(&words) {
            Some(words) => self.person(row["uuid"].as_str().unwrap_or(""), words, files, time),
            None if !files.is_empty() => self.person(row["uuid"].as_str().unwrap_or(""), String::new(), files, time),
            None => changed,
        }
    }

    /// Messages written while Claude was busy are stored as attachments.
    fn queued(&mut self, row: &Value, time: u64) -> bool {
        let a = &row["attachment"];
        if a["type"] != "queued_command" {
            return false;
        }
        let words = match &a["prompt"] {
            Value::String(s) => s.clone(),
            Value::Array(blocks) => blocks.iter().filter_map(|b| b["text"].as_str()).collect::<Vec<_>>().join("\n"),
            _ => return false,
        };
        let woken = a["commandMode"] == "task-notification";
        if let Some((id, words)) = from_channel(&words).or_else(|| from_hook(&words).filter(|_| woken)) {
            return self.person(id, words, Vec::new(), time);
        }
        if a["commandMode"] != "prompt" || a["isMeta"] == true || a["origin"]["kind"].as_str().is_some_and(|k| k != "human") {
            return false;
        }
        let id = a["source_uuid"].as_str().or(row["uuid"].as_str()).unwrap_or("").to_string();
        typed(&words).is_some_and(|words| self.person(&id, words, Vec::new(), time))
    }

    fn person(&mut self, id: &str, words: String, files: Vec<Value>, time: u64) -> bool {
        if self.first_prompt.is_none() {
            let line: String = words.lines().find(|l| !l.trim().is_empty()).unwrap_or("Chat").trim().chars().take(80).collect();
            self.first_prompt = Some(line);
        }
        self.push(json!({ "id": id, "type": "user", "text": words, "files": files, "time": { "created": time } }))
    }

    fn push(&mut self, message: Value) -> bool {
        if self.keep {
            let id = message["id"].as_str().unwrap_or("").to_string();
            if self.by_id.contains_key(&id) {
                return false;
            }
            self.by_id.insert(id, self.messages.len());
            self.messages.push(message);
        }
        true
    }

    fn tool_result(&mut self, block: &Value, time: u64) -> bool {
        let Some(&(message, part)) = block["tool_use_id"].as_str().and_then(|id| self.tools.get(id)) else { return false };
        let part = &mut self.messages[message]["content"][part];
        finish_tool(part, block, time);
        true
    }

    /// One page of messages, newest first. The cursor is the position of the first message shown.
    pub fn page(&self, limit: usize, cursor: Option<&str>, busy: bool) -> Value {
        let end = cursor.and_then(|c| c.parse().ok()).unwrap_or(self.messages.len()).min(self.messages.len());
        let start = end.saturating_sub(limit.clamp(1, 200));
        let data: Vec<Value> = self.messages[start..end]
            .iter()
            .rev()
            .map(|m| {
                let mut m = m.clone();
                if !busy {
                    for part in m["content"].as_array_mut().into_iter().flatten() {
                        if part["state"]["status"] == "running" {
                            part["state"]["status"] = json!("error");
                            part["state"]["error"] = json!({ "message": "Stopped before it finished" });
                        }
                    }
                }
                m
            })
            .collect();
        json!({ "data": data, "cursor": { "next": (start > 0).then(|| start.to_string()) } })
    }
}

pub fn finish_tool(part: &mut Value, result: &Value, time: u64) {
    let output = output(&result["content"]);
    let failed = result["is_error"] == true;
    part["state"]["status"] = json!(if failed { "error" } else { "completed" });
    if failed {
        part["state"]["error"] = json!({ "message": output });
    }
    part["state"]["content"] = json!([{ "type": "text", "text": output }]);
    part["time"]["completed"] = json!(time);
}

pub fn output(content: &Value) -> String {
    let full = match content {
        Value::String(s) => s.clone(),
        Value::Array(blocks) => blocks
            .iter()
            .map(|b| match b["type"].as_str() {
                Some("text") => b["text"].as_str().unwrap_or("").to_string(),
                Some(other) => format!("[{other}]"),
                None => String::new(),
            })
            .collect::<Vec<_>>()
            .join("\n"),
        _ => String::new(),
    };
    match full.char_indices().nth(MAX_OUTPUT) {
        Some((cut, _)) => format!("{}\n… (shortened)", &full[..cut]),
        None => full,
    }
}

fn text(value: &Value) -> Option<String> {
    value.as_str().map(str::trim).filter(|s| !s.is_empty()).map(str::to_string)
}

fn between<'a>(s: &'a str, open: &str, close: &str) -> Option<&'a str> {
    let start = s.find(open)? + open.len();
    Some(&s[start..start + s[start..].find(close)?])
}

/// What a person typed, without the notes Claude Code adds.
fn typed(raw: &str) -> Option<String> {
    let mut s = raw.to_string();
    while let (Some(start), Some(end)) = (s.find("<system-reminder>"), s.find("</system-reminder>")) {
        if end < start {
            break;
        }
        s.replace_range(start..end + "</system-reminder>".len(), "");
    }
    let s = s.trim();
    if let Some(command) = between(s, "<command-name>", "</command-name>") {
        let args = between(s, "<command-args>", "</command-args>").unwrap_or("");
        return Some(format!("{command} {args}").trim().to_string());
    }
    if s.is_empty() || ["<local-command", "<task-notification>", "<bash-stdout>"].iter().any(|t| s.starts_with(t)) {
        return None;
    }
    Some(s.to_string())
}

/// A message the add-on woke Claude with. Claude Code stores it as a note about a hook.
fn from_hook(raw: &str) -> Option<(&str, String)> {
    if !raw.contains("hook blocking error") {
        return None;
    }
    let start = raw.find("<remoteagent id=\"")?;
    let tag_end = start + raw[start..].find('>')?;
    let id = between(&raw[start..tag_end], "id=\"", "\"")?;
    let body = &raw[tag_end + 1..];
    Some((id, body[..body.rfind("</remoteagent>")?].trim().to_string()))
}

fn from_channel(raw: &str) -> Option<(&str, String)> {
    let start = raw.find("<channel source=\"")?;
    let tag_end = start + raw[start..].find('>')?;
    let tag = &raw[start..tag_end];
    if !tag.contains("remoteagent") {
        return None;
    }
    let id = between(tag, "message_id=\"", "\"")?;
    let body = &raw[tag_end + 1..];
    let body = body[..body.rfind("</channel>")?].trim();
    Some((id, body.to_string()))
}

/// "2026-12-31T23:59:59.123Z" as Unix milliseconds.
pub fn millis(s: &str) -> Option<u64> {
    let n = |from: usize, to: usize| s.get(from..to)?.parse::<i64>().ok();
    let (y, m, d) = (n(0, 4)?, n(5, 7)?, n(8, 10)?);
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let doy = (153 * (m + if m > 2 { -3 } else { 9 }) + 2) / 5 + d - 1;
    let days = era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468;
    let seconds = days * 86_400 + n(11, 13)? * 3600 + n(14, 16)? * 60 + n(17, 19)?;
    u64::try_from(seconds * 1000 + n(20, 23).unwrap_or(0)).ok()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn time() {
        assert_eq!(millis("1970-01-01T00:00:00.000Z"), Some(0));
        assert_eq!(millis("2027-01-01T00:47:33.893Z"), Some(1_798_764_453_893));
        assert_eq!(millis("2024-02-29T12:00:00Z"), Some(1_709_208_000_000));
        assert_eq!(millis("nonsense"), None);
    }

    #[test]
    fn a_chat_is_read_piece_by_piece() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("c.jsonl");
        let mut file = File::create(&path).unwrap();
        let t = "2027-01-01T00:00:0";
        let rows = [
            json!({"type":"user","uuid":"meta","isMeta":true,"timestamp":format!("{t}0.000Z"),"message":{"content":"hidden"}}),
            json!({"type":"user","uuid":"u1","cwd":"/p","timestamp":format!("{t}1.000Z"),"message":{"content":"<system-reminder>x</system-reminder>Hello\nthere"}}),
            json!({"type":"assistant","timestamp":format!("{t}2.000Z"),"message":{"id":"m1","model":"claude-x","content":[{"type":"thinking","thinking":""}]}}),
            json!({"type":"assistant","timestamp":format!("{t}2.000Z"),"message":{"id":"m1","model":"claude-x","content":[{"type":"tool_use","id":"t1","name":"Bash","input":{"command":"ls"}}]}}),
            json!({"type":"assistant","isSidechain":true,"timestamp":format!("{t}2.000Z"),"message":{"id":"m9","content":[{"type":"text","text":"sub"}]}}),
        ];
        for r in &rows {
            writeln!(file, "{r}").unwrap();
        }
        let mut chat = Chat::new(path, true);
        assert!(chat.read().unwrap());
        assert_eq!((chat.title(), chat.cwd.as_deref(), chat.messages.len()), (Some("Hello"), Some("/p"), 2));
        assert_eq!(chat.page(10, None, true)["data"][0]["content"][0]["state"]["status"], "running");
        assert_eq!(chat.page(10, None, false)["data"][0]["content"][0]["state"]["status"], "error");

        let result = json!({"type":"user","uuid":"r","timestamp":format!("{t}3.000Z"),"message":{"content":[{"type":"tool_result","tool_use_id":"t1","content":"ok"}]}}).to_string();
        let (a, b) = result.split_at(40);
        write!(file, "{a}").unwrap();
        assert!(!chat.read().unwrap());
        writeln!(file, "{b}").unwrap();
        writeln!(file, "{}", json!({"type":"attachment","uuid":"q","timestamp":format!("{t}4.000Z"),"attachment":{"type":"queued_command","commandMode":"prompt","source_uuid":"u2","prompt":"and this"}})).unwrap();
        writeln!(file, "{}", json!({"type":"user","uuid":"c","isMeta":true,"timestamp":format!("{t}5.000Z"),"message":{"content":"<channel source=\"remoteagent\" message_id=\"p1\">\nfrom my phone\n</channel>"}})).unwrap();
        writeln!(file, "{}", json!({"type":"custom-title","customTitle":"Named"})).unwrap();
        assert!(chat.read().unwrap());
        assert_eq!(chat.title(), Some("Named"));
        let page = chat.page(2, None, false);
        assert_eq!((&page["data"][0]["id"], &page["data"][0]["text"]), (&json!("p1"), &json!("from my phone")));
        assert_eq!(page["data"][1]["id"], "u2");
        let older = chat.page(10, page["cursor"]["next"].as_str(), false);
        assert_eq!(older["data"][0]["content"][0]["state"]["content"][0]["text"], "ok");
        assert_eq!(older["cursor"]["next"], Value::Null);
    }
}
