//! Pairing codes and paired phones.
//!
//! A code is random, works once and expires after five minutes. Redeeming it gives the phone its
//! own token. Only the SHA-256 of a token is stored, so the file does not let anyone in.

use std::{
    collections::HashMap,
    fs,
    io::Write,
    os::unix::fs::OpenOptionsExt,
    path::{Path, PathBuf},
    sync::Mutex,
    time::{Duration, Instant},
};

use anyhow::{Context, Result};
use base64::{Engine, prelude::BASE64_URL_SAFE_NO_PAD};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::now;

const CODE_LIFETIME: Duration = Duration::from_secs(5 * 60);
const MAX_OPEN_CODES: usize = 16;

#[derive(Clone, Serialize, Deserialize)]
pub struct Device {
    pub id: String,
    pub name: String,
    hash: String,
    pub created: u64,
    pub seen: u64,
}

pub struct Auth {
    file: PathBuf,
    devices: Mutex<Vec<Device>>,
    codes: Mutex<HashMap<String, Instant>>,
}

/// 192 random bits, safe in a URL.
pub fn secret() -> String {
    let mut bytes = [0u8; 24];
    getrandom::fill(&mut bytes).expect("the system has no randomness");
    BASE64_URL_SAFE_NO_PAD.encode(bytes)
}

fn hash(token: &str) -> String {
    Sha256::digest(token.as_bytes()).iter().map(|b| format!("{b:02x}")).collect()
}

/// Writes a file only this user can read, without ever leaving a half-written one.
pub fn write_private(path: &Path, content: &[u8]) -> Result<()> {
    let temp = path.with_extension("tmp");
    let _ = fs::remove_file(&temp);
    fs::OpenOptions::new().write(true).create_new(true).mode(0o600).open(&temp)?.write_all(content)?;
    fs::rename(&temp, path).with_context(|| format!("cannot write {}", path.display()))
}

impl Auth {
    pub fn load(dir: &Path) -> Result<Self> {
        let file = dir.join("devices.json");
        let devices = match fs::read(&file) {
            Ok(raw) => serde_json::from_slice(&raw).with_context(|| format!("{} is damaged", file.display()))?,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Vec::new(),
            Err(e) => return Err(e.into()),
        };
        Ok(Self { file, devices: Mutex::new(devices), codes: Mutex::default() })
    }

    pub fn new_code(&self) -> String {
        let mut codes = self.codes.lock().unwrap();
        codes.retain(|_, made| made.elapsed() < CODE_LIFETIME);
        if codes.len() >= MAX_OPEN_CODES {
            codes.clear();
        }
        let code = secret();
        codes.insert(code.clone(), Instant::now());
        code
    }

    /// Trades a code for a token. The code is gone afterwards, whatever happens.
    pub fn redeem(&self, code: &str, name: &str) -> Result<Option<String>> {
        match self.codes.lock().unwrap().remove(code) {
            Some(made) if made.elapsed() < CODE_LIFETIME => {}
            _ => return Ok(None),
        }
        let token = secret();
        let name: String = name.chars().filter(|c| !c.is_control()).take(60).collect();
        let mut devices = self.devices.lock().unwrap();
        devices.push(Device {
            id: secret()[..8].to_string(),
            name: if name.trim().is_empty() { "Phone".into() } else { name.trim().into() },
            hash: hash(&token),
            created: now(),
            seen: now(),
        });
        self.save(&devices)?;
        Ok(Some(token))
    }

    /// The device a token belongs to.
    pub fn check(&self, token: &str) -> Option<String> {
        let hash = hash(token);
        let mut devices = self.devices.lock().unwrap();
        let device = devices.iter_mut().find(|d| d.hash == hash)?;
        let id = device.id.clone();
        if now().saturating_sub(device.seen) > 60_000 {
            device.seen = now();
            let _ = self.save(&devices);
        }
        Some(id)
    }

    pub fn exists(&self, id: &str) -> bool {
        self.devices.lock().unwrap().iter().any(|d| d.id == id)
    }

    pub fn devices(&self) -> Vec<Device> {
        self.devices.lock().unwrap().clone()
    }

    pub fn remove(&self, id: &str) -> Result<bool> {
        let mut devices = self.devices.lock().unwrap();
        let before = devices.len();
        devices.retain(|d| d.id != id);
        self.save(&devices)?;
        Ok(devices.len() < before)
    }

    fn save(&self, devices: &[Device]) -> Result<()> {
        write_private(&self.file, &serde_json::to_vec_pretty(devices)?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_code_works_once_and_a_removed_phone_is_out() {
        let dir = tempfile::tempdir().unwrap();
        let auth = Auth::load(dir.path()).unwrap();
        let code = auth.new_code();
        assert!(auth.redeem("wrong", "x").unwrap().is_none());
        let token = auth.redeem(&code, "Pixel\n9").unwrap().unwrap();
        assert!(auth.redeem(&code, "again").unwrap().is_none());
        let id = auth.check(&token).unwrap();
        assert!(auth.check("wrong").is_none());
        assert!(!fs::read_to_string(dir.path().join("devices.json")).unwrap().contains(&token));

        let again = Auth::load(dir.path()).unwrap();
        assert_eq!(again.devices()[0].name, "Pixel9");
        assert_eq!(again.check(&token).unwrap(), id);
        assert!(again.remove(&id).unwrap());
        assert!(again.check(&token).is_none());
    }
}
