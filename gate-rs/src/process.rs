use std::io::{self, Read};
use std::path::Path;
use std::process::{Command, Stdio};
use std::thread;
use std::time::{Duration, Instant};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ProcessOutcome {
    pub exit_code: i32,
    pub timed_out: bool,
    pub stdout: String,
    pub stderr: String,
}

pub trait CommandRunner {
    fn run(
        &self,
        command: &[String],
        timeout: Duration,
        working_dir: Option<&Path>,
        env: &[(String, String)],
    ) -> io::Result<ProcessOutcome>;
}

pub struct SystemCommandRunner;

impl CommandRunner for SystemCommandRunner {
    fn run(
        &self,
        command: &[String],
        timeout: Duration,
        working_dir: Option<&Path>,
        env: &[(String, String)],
    ) -> io::Result<ProcessOutcome> {
        let mut process = Command::new(&command[0]);
        process.args(&command[1..]);
        if let Some(dir) = working_dir {
            process.current_dir(dir);
        }
        for (key, value) in env {
            process.env(key, value);
        }
        process.stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped());
        let mut child = process.spawn()?;
        let mut stdout = child.stdout.take().expect("stdout");
        let mut stderr = child.stderr.take().expect("stderr");
        let stdout_thread = thread::spawn(move || read_lossy(&mut stdout));
        let stderr_thread = thread::spawn(move || read_lossy(&mut stderr));
        let started = Instant::now();
        loop {
            if let Some(status) = child.try_wait()? {
                return Ok(ProcessOutcome {
                    exit_code: status.code().unwrap_or(-1),
                    timed_out: false,
                    stdout: stdout_thread.join().unwrap_or_default(),
                    stderr: stderr_thread.join().unwrap_or_default(),
                });
            }
            if started.elapsed() >= timeout {
                let _ = child.kill();
                let _ = child.wait();
                let _ = stdout_thread.join();
                let _ = stderr_thread.join();
                return Ok(ProcessOutcome {
                    exit_code: -1,
                    timed_out: true,
                    stdout: String::new(),
                    stderr: String::new(),
                });
            }
            thread::sleep(Duration::from_millis(20));
        }
    }
}

fn read_lossy(stream: &mut dyn Read) -> String {
    let mut bytes = Vec::new();
    let _ = stream.read_to_end(&mut bytes);
    String::from_utf8_lossy(&bytes).into_owned()
}

#[derive(Debug)]
pub struct DockerCommand {
    image: String,
    options: Vec<String>,
    arguments: Vec<String>,
    network: bool,
}

impl DockerCommand {
    pub fn image(reference: &str) -> Self {
        Self {
            image: reference.to_string(),
            options: Vec::new(),
            arguments: Vec::new(),
            network: false,
        }
    }

    pub fn read_only(mut self, host: &Path, target: &str) -> Result<Self, io::Error> {
        self.mount(&format!("type=bind,source={},target={target},readonly", safe(host)?))?;
        Ok(self)
    }

    pub fn writable(mut self, host: &Path, target: &str) -> Result<Self, io::Error> {
        self.mount(&format!("type=bind,source={},target={target}", safe(host)?))?;
        Ok(self)
    }

    pub fn volume(mut self, name: &str, target: &str) -> Self {
        let _ = self.mount(&format!("type=volume,source={name},target={target}"));
        self
    }

    pub fn env(mut self, name: &str, value: &str) -> Self {
        self.options.push("-e".into());
        self.options.push(format!("{name}={value}"));
        self
    }

    pub fn network(mut self, enabled: bool) -> Self {
        self.network = enabled;
        self
    }

    pub fn args(mut self, values: &[&str]) -> Self {
        self.arguments.extend(values.iter().map(|v| (*v).to_string()));
        self
    }

    pub fn build(self) -> Vec<String> {
        let mut command = vec!["docker".into(), "run".into(), "--rm".into()];
        if !self.network {
            command.push("--network".into());
            command.push("none".into());
        }
        command.extend(self.options);
        command.push(self.image);
        command.extend(self.arguments);
        command
    }

    fn mount(&mut self, specification: &str) -> Result<(), io::Error> {
        self.options.push("--mount".into());
        self.options.push(specification.to_string());
        Ok(())
    }
}

fn safe(host: &Path) -> Result<String, io::Error> {
    let path = std::path::absolute(host)?;
    let text = path.to_string_lossy().to_string();
    if text.contains(',') {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!("O Docker não aceita vírgula no caminho: {text}"),
        ));
    }
    Ok(text)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;

    #[test]
    fn docker_sem_rede_por_padrao() {
        let command = DockerCommand::image("img@sha256:abc").build();
        assert_eq!(
            command,
            vec![
                "docker".to_string(),
                "run".into(),
                "--rm".into(),
                "--network".into(),
                "none".into(),
                "img@sha256:abc".into(),
            ]
        );
    }

    #[test]
    fn caminho_com_virgula_nao_entra_no_docker() {
        let path = std::env::temp_dir().join("pasta,com,virgula");
        let error = DockerCommand::image("img").read_only(&path, "/work").unwrap_err();
        assert!(error.to_string().contains("vírgula"));
        assert!(error.to_string().contains(&path.to_string_lossy().to_string()));
    }

    #[test]
    fn stdout_em_pipe_e_lido_como_utf8() {
        let outcome = SystemCommandRunner
            .run(&invalid_utf8_stdout(), Duration::from_secs(20), None, &[])
            .unwrap();
        assert!(!outcome.timed_out);
        assert_eq!(outcome.exit_code, 0);
        assert!(outcome.stdout.contains('\u{FFFD}'));
    }

    #[test]
    fn estouro_de_tempo_devolve_timed_out() {
        let outcome = SystemCommandRunner
            .run(&sleep_for_30_seconds(), Duration::from_millis(200), None, &[])
            .unwrap();
        assert!(outcome.timed_out);
        assert_eq!(outcome.exit_code, -1);
        assert!(outcome.stdout.is_empty());
        assert!(outcome.stderr.is_empty());
    }

    #[cfg(windows)]
    fn invalid_utf8_stdout() -> Vec<String> {
        vec![
            "powershell".into(),
            "-NoProfile".into(),
            "-Command".into(),
            "[Console]::OpenStandardOutput().WriteByte(0xE1)".into(),
        ]
    }

    #[cfg(not(windows))]
    fn invalid_utf8_stdout() -> Vec<String> {
        vec![
            "python3".into(),
            "-c".into(),
            "import sys; sys.stdout.buffer.write(bytes([0xE1]))".into(),
        ]
    }

    #[cfg(windows)]
    fn sleep_for_30_seconds() -> Vec<String> {
        vec![
            "powershell".into(),
            "-NoProfile".into(),
            "-Command".into(),
            "Start-Sleep -Seconds 30".into(),
        ]
    }

    #[cfg(not(windows))]
    fn sleep_for_30_seconds() -> Vec<String> {
        vec!["sleep".into(), "30".into()]
    }
}
