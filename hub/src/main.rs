//! RemoteAgent: the chats of your coding agents, on your phone.

mod addon;
mod auth;
mod channel;
mod claude;
mod codex;
mod control;
mod opencode;
mod server;
mod system;
mod transcript;

use std::{path::PathBuf, sync::Arc};

use anyhow::{Context, Result, bail};
use clap::{Parser, Subcommand};
use serde_json::{Value, json};
use tokio::sync::broadcast;

#[derive(Parser)]
#[command(version, about = "Brings the chats of your coding agents to your phone")]
struct Cli {
    #[command(subcommand)]
    command: Option<Command>,
}

#[derive(Subcommand)]
enum Command {
    /// Run the program (the default). Keep it running while you want to use the phone.
    Run {
        /// Local port
        #[arg(long, default_value_t = 47610)]
        port: u16,
        /// Do not open an OpenTunnel address
        #[arg(long)]
        no_tunnel: bool,
        /// Address under which phones reach this computer, if you do not use OpenTunnel
        #[arg(long)]
        public_url: Option<String>,
    },
    /// Run as a central server: chats live here, phones and PCs connect to it. For Docker.
    Host {
        /// The agent that works on this server
        #[arg(value_parser = ["claude"])]
        agent: String,
        /// Folder with the projects. New chats can start in it and in its subfolders.
        /// Also set by REMOTEAGENT_WORKSPACE. The current folder if neither is given.
        #[arg(long)]
        workspace: Option<PathBuf>,
        /// Local port
        #[arg(long, default_value_t = 47610)]
        port: u16,
        /// Do not open an OpenTunnel address
        #[arg(long)]
        no_tunnel: bool,
        /// Address under which phones reach this server, if you do not use OpenTunnel
        #[arg(long)]
        public_url: Option<String>,
    },
    /// Stop the running program
    Stop,
    /// Show a QR code that connects one phone
    Pair,
    /// Show what is connected
    Status,
    /// List the paired phones
    Devices,
    /// Remove a paired phone. It is locked out at once.
    Remove { id: String },
    /// Start Claude Code so that the phone can write into this chat
    Claude {
        #[arg(trailing_var_arg = true, allow_hyphen_values = true)]
        args: Vec<String>,
    },
    /// The add-on for Claude Code: use normal `claude` terminals from the phone
    Addon {
        #[arg(value_parser = ["install", "remove", "files"])]
        action: String,
    },
    /// What the add-on's hooks run
    #[command(hide = true)]
    Hook {
        #[arg(value_parser = ["wait", "ask"])]
        kind: String,
    },
    /// The connection between Claude Code and RemoteAgent, started by Claude Code
    #[command(hide = true)]
    ClaudeChannel,
}

/// Live events for all connected phones.
#[derive(Clone)]
pub struct Bus(broadcast::Sender<Arc<Value>>);

impl Default for Bus {
    fn default() -> Self {
        Self(broadcast::channel(4096).0)
    }
}

impl Bus {
    pub fn send(&self, event: Value) {
        let _ = self.0.send(Arc::new(event));
    }
    pub fn emit(&self, kind: &str, data: Value) {
        self.send(json!({ "type": kind, "created": now(), "data": data }));
    }
    pub fn subscribe(&self) -> broadcast::Receiver<Arc<Value>> {
        self.0.subscribe()
    }
}

pub struct Hub {
    pub auth: auth::Auth,
    pub bus: Bus,
    pub opencode: opencode::OpenCode,
    pub claude: Arc<claude::Claude>,
    pub codex: Arc<codex::Codex>,
    pub address: tokio::sync::watch::Sender<Option<String>>,
    pub stop: tokio::sync::Notify,
    /// Set on a central server: the folder with its projects.
    pub workspace: Option<PathBuf>,
}

pub fn now() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}

pub fn home() -> PathBuf {
    dirs::home_dir().expect("no home directory")
}

fn data_dir() -> Result<PathBuf> {
    let dir = dirs::data_local_dir().context("no data directory")?.join("remoteagent");
    std::fs::create_dir_all(&dir)?;
    Ok(dir)
}

#[tokio::main]
async fn main() -> Result<()> {
    match Cli::parse().command.unwrap_or(Command::Run { port: 47610, no_tunnel: false, public_url: None }) {
        Command::Run { port, no_tunnel, public_url } => run(port, no_tunnel, public_url, None).await,
        Command::Host { agent: _, workspace, port, no_tunnel, public_url } => {
            let folder = workspace.or_else(|| std::env::var_os("REMOTEAGENT_WORKSPACE").map(PathBuf::from)).unwrap_or_else(|| ".".into());
            let folder = std::path::absolute(&folder)?;
            if !folder.is_dir() {
                bail!("the workspace {} is not a folder", folder.display());
            }
            run(port, no_tunnel, public_url, Some(folder)).await
        }
        Command::Stop => {
            if system::connect().await.is_err() {
                println!("RemoteAgent is not running.");
                return Ok(());
            }
            control::ask(json!({ "cmd": "stop" })).await?;
            // Running turns get a moment to end cleanly.
            for _ in 0..100 {
                if system::connect().await.is_err() {
                    println!("RemoteAgent is stopped.");
                    return Ok(());
                }
                tokio::time::sleep(std::time::Duration::from_millis(100)).await;
            }
            bail!("RemoteAgent does not stop, close its terminal instead")
        }
        Command::Pair => {
            let answer = control::ask(json!({ "cmd": "pair" })).await?;
            let link = answer["link"].as_str().context("no link")?;
            println!("{}", qr(link)?);
            println!("Scan this with the RemoteAgent app, or paste the link there:\n\n  {link}\n");
            println!("It works once and for 5 minutes. A paired phone can run commands on this");
            println!("computer through your agents, so do not share it.");
            Ok(())
        }
        Command::Status => {
            let s = control::ask(json!({ "cmd": "status" })).await?;
            let yes = |key: &str| if s[key] == true { "connected" } else { "not running" };
            println!("Address      {}", s["address"].as_str().unwrap_or("not ready yet"));
            println!("OpenCode     {}", yes("opencode"));
            println!("Claude Code  {} chats, {} open in a terminal", s["claudeChats"], s["claudeOpen"]);
            println!("Codex        {}", if s["codex"] == true { "installed" } else { "not installed" });
            println!("Phones       {}", s["devices"]);
            Ok(())
        }
        Command::Devices => {
            let answer = control::ask(json!({ "cmd": "devices" })).await?;
            let devices = answer["devices"].as_array().cloned().unwrap_or_default();
            if devices.is_empty() {
                println!("No phone is paired. Run `remoteagent pair`.");
            }
            for d in devices {
                let minutes = now().saturating_sub(d["seen"].as_u64().unwrap_or(0)) / 60_000;
                println!("{}  {}  (last seen {minutes} min ago)", d["id"].as_str().unwrap_or(""), d["name"].as_str().unwrap_or(""));
            }
            Ok(())
        }
        Command::Remove { id } => {
            let answer = control::ask(json!({ "cmd": "remove", "id": id })).await?;
            if answer["removed"] != true {
                bail!("there is no phone with this id, see `remoteagent devices`");
            }
            println!("Removed.");
            Ok(())
        }
        Command::Claude { args } => channel::start_claude(args),
        Command::ClaudeChannel => channel::serve().await,
        Command::Addon { action } => match action.as_str() {
            "install" => addon::install(),
            "remove" => addon::remove(),
            _ => addon::write().map(|folder| println!("{}", folder.display())),
        },
        Command::Hook { kind } => addon::hook(&kind).await,
    }
}

/// The link as a QR code for the terminal. It brings its own black and white: in the colours of a
/// dark terminal the code would be inverted, and many scanners cannot read that.
fn qr(link: &str) -> Result<String> {
    const BORDER: usize = 4;
    let code = qrcode::QrCode::with_error_correction_level(link, qrcode::EcLevel::L)?;
    let (width, modules) = (code.width(), code.to_colors());
    let size = width + 2 * BORDER;
    let shade = |x: usize, y: usize| {
        let inside = (BORDER..BORDER + width).contains(&x) && (BORDER..BORDER + width).contains(&y);
        if inside && modules[(y - BORDER) * width + x - BORDER] == qrcode::Color::Dark { 0 } else { 255 }
    };
    let mut text = String::new();
    for y in (0..size).step_by(2) {
        for x in 0..size {
            // Each character shows two modules, the upper one in the text colour.
            let (up, down) = (shade(x, y), if y + 1 < size { shade(x, y + 1) } else { 255 });
            text += &format!("\x1b[38;2;{up};{up};{up};48;2;{down};{down};{down}m▀");
        }
        text += "\x1b[0m\n";
    }
    Ok(text)
}

async fn run(port: u16, no_tunnel: bool, public_url: Option<String>, workspace: Option<PathBuf>) -> Result<()> {
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "remoteagent=info,warn".into()))
        .with_target(false)
        .init();
    // Shared by the tunnel and the HTTP client, needed before either is created.
    // The tunnel library uses ring as well.
    #[allow(deprecated)]
    let _ = rustls::crypto::ring::default_provider().install_default();
    let data = data_dir()?;
    let control = system::Listener::bind().await?;
    let listener = tokio::net::TcpListener::bind(("127.0.0.1", port))
        .await
        .with_context(|| format!("port {port} is in use, choose another one with --port"))?;
    let port = listener.local_addr()?.port();

    let bus = Bus::default();
    let hub = Arc::new(Hub {
        auth: auth::Auth::load(&data)?,
        opencode: opencode::OpenCode::new(),
        claude: claude::Claude::new(&data, bus.clone())?,
        codex: codex::Codex::new(&data, bus.clone()),
        bus,
        address: tokio::sync::watch::channel(None).0,
        stop: tokio::sync::Notify::new(),
        workspace,
    });

    tokio::spawn(control::serve(control, hub.clone()));
    tokio::spawn(hub.claude.clone().watch());
    tokio::spawn({
        let hub = hub.clone();
        async move { hub.opencode.follow(hub.bus.clone()).await }
    });
    if let Some(url) = public_url {
        hub.address.send_replace(Some(url.trim_end_matches('/').to_string()));
    } else if no_tunnel {
        hub.address.send_replace(Some(format!("http://127.0.0.1:{port}")));
    } else {
        tokio::spawn(tunnel(data, port, hub.clone()));
    }

    tracing::info!("running, connect a phone with `remoteagent pair`");
    if let Some(folder) = &hub.workspace {
        tracing::info!("hosting Claude Code chats, projects are in {}", folder.display());
        tokio::spawn(first_code(hub.clone()));
    }
    let server = axum::serve(listener, server::router(hub.clone()));
    tokio::select! {
        result = server => result?,
        _ = tokio::signal::ctrl_c() => {}
        _ = system::terminated() => {}
        _ = hub.stop.notified() => tracing::info!("stopped with `remoteagent stop`"),
    }
    hub.claude.stop_all().await;
    hub.codex.stop_all().await;
    system::cleanup();
    Ok(())
}

/// A new server shows its first pairing code by itself, so that it is in the log.
async fn first_code(hub: Arc<Hub>) {
    let mut address = hub.address.subscribe();
    let Ok(ready) = address.wait_for(Option::is_some).await.map(|a| a.clone().unwrap_or_default()) else { return };
    if !hub.auth.devices().is_empty() {
        return;
    }
    let link = format!("{ready}/auth/connect/{}", hub.auth.new_code());
    if let Ok(code) = qr(&link) {
        println!("{code}\nScan this with the RemoteAgent app, or paste the link there:\n\n  {link}\n");
        println!("It works once and for 5 minutes. For another one run `remoteagent pair` on this server.");
    }
}

/// Keeps the OpenTunnel address open. TLS ends in this process, the service only sees encrypted data.
async fn tunnel(data: PathBuf, port: u16, hub: Arc<Hub>) {
    loop {
        match tunnel_once(&data, port, &hub).await {
            Ok(()) => tracing::warn!("the tunnel was closed, opening it again"),
            Err(e) => tracing::warn!("no tunnel: {e:#}, trying again in 20 seconds"),
        }
        hub.address.send_replace(None);
        tokio::time::sleep(std::time::Duration::from_secs(20)).await;
    }
}

async fn tunnel_once(data: &std::path::Path, port: u16, hub: &Hub) -> Result<()> {
    // The route name never shows up in public certificate lists, so keep a random one.
    let file = data.join("route");
    let route = match std::fs::read_to_string(&file) {
        Ok(name) if name.len() == 16 => name,
        _ => {
            let name: String = auth::secret().bytes().take(16).map(|b| char::from(b"abcdefghijklmnop"[(b % 16) as usize])).collect();
            auth::write_private(&file, name.as_bytes())?;
            name
        }
    };
    let client = opentunnel::Client::new(opentunnel::ClientOptions {
        storage: Some(opentunnel::Storage::at(data.join("tunnel"))),
        ..Default::default()
    });
    let identity = client.ensure("default").await?;
    let routes = [(route.clone(), format!("127.0.0.1:{port}").as_str().into())].into();
    let mut tunnel = client.connect("default", routes)?;
    tunnel.ready().await?;
    let address = format!("https://{route}.{}", identity.hostname);
    tracing::info!("the tunnel is open");
    hub.address.send_replace(Some(address));
    tunnel.wait().await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    #[test]
    fn the_code_has_a_white_border_and_its_own_colours() {
        let text = super::qr("https://example.com/auth/connect/abc").unwrap();
        let lines: Vec<&str> = text.lines().collect();
        assert!(lines[..2].iter().all(|l| !l.contains(";0;0;0")));
        assert!(lines[2].contains("38;2;0;0;0"));
        assert!(lines.iter().all(|l| l.ends_with("\x1b[0m") && l.starts_with("\x1b[38;2;255;255;255")));
    }
}
