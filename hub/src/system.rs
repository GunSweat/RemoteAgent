//! Everything that differs between Linux and Windows.

use std::path::PathBuf;

use anyhow::{Result, bail};
use tokio::io::{AsyncRead, AsyncWrite, ReadHalf, WriteHalf};

pub trait Pipe: AsyncRead + AsyncWrite + Send + Unpin {}
impl<T: AsyncRead + AsyncWrite + Send + Unpin> Pipe for T {}

/// A connection between two RemoteAgent processes of the same user.
pub type Local = Box<dyn Pipe>;
pub type LocalRead = ReadHalf<Local>;
pub type LocalWrite = WriteHalf<Local>;

pub use imp::*;

/// Finds Claude Code, also where its installer puts it.
pub fn claude() -> PathBuf {
    if let Some(path) = std::env::var_os("REMOTEAGENT_CLAUDE") {
        return path.into();
    }
    let names: &[&str] = if cfg!(windows) { &["claude.exe", "claude.cmd"] } else { &["claude"] };
    let path = std::env::var_os("PATH").unwrap_or_default();
    let folders: Vec<PathBuf> = std::env::split_paths(&path).chain([crate::home().join(".local").join("bin")]).collect();
    let mut places = names.iter().flat_map(|name| folders.iter().map(move |folder| folder.join(name)));
    places.find(|file| file.is_file()).unwrap_or_else(|| "claude".into())
}

/// Codex, if it is installed.
pub fn codex() -> Option<PathBuf> {
    if let Some(path) = std::env::var_os("REMOTEAGENT_CODEX") {
        return Some(path.into());
    }
    let names: &[&str] = if cfg!(windows) { &["codex.exe", "codex.cmd"] } else { &["codex"] };
    let path = std::env::var_os("PATH").unwrap_or_default();
    let folders: Vec<PathBuf> = std::env::split_paths(&path).chain([crate::home().join(".local").join("bin")]).collect();
    let mut places = names.iter().flat_map(|name| folders.iter().map(move |folder| folder.join(name)));
    places.find(|file| file.is_file())
}

#[cfg(unix)]
mod imp {
    use std::{fs, os::unix::fs::{OpenOptionsExt, PermissionsExt}, os::unix::process::CommandExt, path::Path};

    use anyhow::Context;
    use tokio::net::{UnixListener, UnixStream};

    use super::*;

    fn socket() -> Result<PathBuf> {
        if let Some(path) = std::env::var_os("REMOTEAGENT_SOCKET") {
            return Ok(path.into());
        }
        let dir = match dirs::runtime_dir() {
            Some(dir) => dir,
            None => crate::data_dir()?,
        };
        Ok(dir.join("remoteagent.sock"))
    }

    /// A socket only this user can open.
    pub struct Listener(UnixListener);

    impl Listener {
        pub async fn bind() -> Result<Self> {
            let path = socket()?;
            if UnixStream::connect(&path).await.is_ok() {
                bail!("RemoteAgent is already running");
            }
            let _ = fs::remove_file(&path);
            let listener = UnixListener::bind(&path).with_context(|| format!("cannot open {}", path.display()))?;
            fs::set_permissions(&path, fs::Permissions::from_mode(0o600))?;
            Ok(Self(listener))
        }

        pub async fn accept(&mut self) -> Result<Local> {
            Ok(Box::new(self.0.accept().await?.0))
        }
    }

    pub async fn connect() -> Result<Local> {
        Ok(Box::new(UnixStream::connect(socket()?).await?))
    }

    pub fn cleanup() {
        if let Ok(path) = socket() {
            let _ = fs::remove_file(path);
        }
    }

    /// Creates a file only this user can read.
    pub fn create_private(path: &Path) -> std::io::Result<fs::File> {
        fs::OpenOptions::new().write(true).create_new(true).mode(0o600).open(path)
    }

    pub fn parent_pid() -> Option<u32> {
        Some(std::os::unix::process::parent_id())
    }

    pub fn alive(pid: u32) -> bool {
        // Signal 0 only checks whether the process exists.
        i32::try_from(pid).is_ok_and(|pid| pid > 0 && unsafe { libc::kill(pid, 0) } == 0)
    }

    pub fn hostname() -> Option<String> {
        fs::read_to_string("/proc/sys/kernel/hostname").ok()
    }

    /// Turns this process into the given program.
    pub fn become_program(mut command: std::process::Command) -> Result<()> {
        Err(command.exec().into())
    }

    pub async fn terminated() {
        match tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()) {
            Ok(mut signal) => {
                signal.recv().await;
            }
            Err(_) => std::future::pending().await,
        }
    }
}

#[cfg(windows)]
mod imp {
    use std::{ffi::OsString, fs, path::Path, time::Duration};

    use tokio::net::windows::named_pipe::{ClientOptions, NamedPipeServer, ServerOptions};
    use windows_sys::Win32::{
        Foundation::{CloseHandle, ERROR_PIPE_BUSY, INVALID_HANDLE_VALUE, STILL_ACTIVE},
        System::{
            Diagnostics::ToolHelp::{CreateToolhelp32Snapshot, PROCESSENTRY32W, Process32FirstW, Process32NextW, TH32CS_SNAPPROCESS},
            Threading::{GetExitCodeProcess, OpenProcess, PROCESS_QUERY_LIMITED_INFORMATION},
        },
    };

    use super::*;

    fn name() -> OsString {
        std::env::var_os("REMOTEAGENT_SOCKET").unwrap_or_else(|| {
            let user = std::env::var("USERNAME").unwrap_or_default().replace('\\', "_");
            format!(r"\\.\pipe\remoteagent-{user}").into()
        })
    }

    /// A named pipe. Windows lets only this user and administrators write to it.
    pub struct Listener(NamedPipeServer);

    impl Listener {
        pub async fn bind() -> Result<Self> {
            match ServerOptions::new().first_pipe_instance(true).create(name()) {
                Ok(pipe) => Ok(Self(pipe)),
                Err(e) => bail!("RemoteAgent is already running ({e})"),
            }
        }

        pub async fn accept(&mut self) -> Result<Local> {
            let connected = self.0.connect().await;
            // The next pipe has to exist before this one is used.
            let pipe = std::mem::replace(&mut self.0, ServerOptions::new().create(name())?);
            connected?;
            Ok(Box::new(pipe))
        }
    }

    pub async fn connect() -> Result<Local> {
        for _ in 0..40 {
            match ClientOptions::new().open(name()) {
                Err(e) if e.raw_os_error() == Some(ERROR_PIPE_BUSY as i32) => tokio::time::sleep(Duration::from_millis(50)).await,
                other => return Ok(Box::new(other?)),
            }
        }
        bail!("RemoteAgent is busy")
    }

    pub fn cleanup() {}

    /// Files in the user's own folder are already closed to other users.
    pub fn create_private(path: &Path) -> std::io::Result<fs::File> {
        fs::OpenOptions::new().write(true).create_new(true).open(path)
    }

    pub fn parent_pid() -> Option<u32> {
        let me = std::process::id();
        // SAFETY: the snapshot handle is checked and closed, the entry has its size set.
        unsafe {
            let snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
            if snapshot == INVALID_HANDLE_VALUE {
                return None;
            }
            let mut entry: PROCESSENTRY32W = std::mem::zeroed();
            entry.dwSize = size_of::<PROCESSENTRY32W>() as u32;
            let mut more = Process32FirstW(snapshot, &mut entry);
            let mut parent = None;
            while more != 0 && parent.is_none() {
                if entry.th32ProcessID == me {
                    parent = Some(entry.th32ParentProcessID);
                }
                more = Process32NextW(snapshot, &mut entry);
            }
            CloseHandle(snapshot);
            parent
        }
    }

    pub fn alive(pid: u32) -> bool {
        // SAFETY: the process handle is checked and closed.
        unsafe {
            let process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
            if process.is_null() {
                return false;
            }
            let mut code = 0;
            let known = GetExitCodeProcess(process, &mut code) != 0;
            CloseHandle(process);
            known && code == STILL_ACTIVE as u32
        }
    }

    pub fn hostname() -> Option<String> {
        std::env::var("COMPUTERNAME").ok()
    }

    /// Windows cannot replace a process, so wait for the program and end like it.
    pub fn become_program(mut command: std::process::Command) -> Result<()> {
        // Ctrl+C is meant for the program, not for this process.
        let _ctrl_c = tokio::signal::windows::ctrl_c()?;
        let status = command.status()?;
        std::process::exit(status.code().unwrap_or(1));
    }

    pub async fn terminated() {
        match tokio::signal::windows::ctrl_close() {
            Ok(mut signal) => {
                signal.recv().await;
            }
            Err(_) => std::future::pending().await,
        }
    }
}
