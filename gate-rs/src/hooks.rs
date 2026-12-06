use std::path::{Path, PathBuf};

use regex::Regex;
use serde::Deserialize;
use serde_json::Value;

use crate::config::ConfigException;
use crate::process::CommandRunner;

const MARKER: &str = "# code-check-kit";
const IGNORE_FILES: &[&str] = &[".gitleaksignore", ".semgrepignore", ".trivyignore"];

/// Frase trocada em relação ao Java: o programa é o executável `codecheck`, não um `codecheck.jar`.
pub fn install(project: &Path, program: &Path, runner: &dyn CommandRunner) -> Result<String, InstallFailure> {
    let repo = crate::gitinfo::GitRepo::new(project, runner);
    if !repo.is_repository() {
        return Err(InstallFailure::Config(ConfigException::new(format!(
            "A pasta não é a raiz de um repositório Git: {}",
            project.display()
        ))));
    }
    let shown = program.to_string_lossy().replace('\\', "/");
    let safe = Regex::new(r#"^[^"$`\\\p{Cc}]+$"#).unwrap();
    if !safe.is_match(&shown) {
        return Err(InstallFailure::Config(ConfigException::new(format!(
            "Instale o hook a partir do executável codecheck em um caminho sem aspas, cifrão ou crase: {shown}"
        ))));
    }
    let where_ = runner
        .run(
            &["git".into(), "-C".into(), project.to_string_lossy().to_string(), "rev-parse".into(), "--git-path".into(), "hooks".into()],
            std::time::Duration::from_secs(60),
            None,
            &[],
        )
        .map_err(InstallFailure::Io)?;
    if where_.exit_code != 0 {
        return Err(InstallFailure::Io(std::io::Error::other(format!(
            "git rev-parse falhou: {}",
            where_.stderr.trim()
        ))));
    }
    let folder = project.join(where_.stdout.trim());
    let hook = folder.join("pre-commit");
    let command = format!("\"{shown}\" check --modo preparados");
    if hook.exists() {
        let current = std::fs::read_to_string(&hook).map_err(InstallFailure::Io)?;
        if !current.contains(MARKER) {
            return Err(InstallFailure::Config(ConfigException::new(format!(
                "Já existe um pre-commit em {} e não foi alterado. Acrescente esta linha ao final dele, antes de qualquer 'exit':\n{command} || exit 1",
                hook.display()
            ))));
        }
    }
    std::fs::create_dir_all(&folder).map_err(InstallFailure::Io)?;
    let script = format!(
        "#!/bin/sh\n{MARKER} (reinstale com 'hook instalar'; não edite)\n{command}\nstatus=$?\nif [ $status -ne 0 ]; then\n  echo \"code-check-kit: commit barrado (saída $status). Se o Docker estiver desligado, ligue-o. Para pular só desta vez: git commit --no-verify.\" >&2\nfi\nexit $status\n"
    );
    std::fs::write(&hook, script.replace('\r', "")).map_err(InstallFailure::Io)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let mut permissions = std::fs::metadata(&hook).map_err(InstallFailure::Io)?.permissions();
        permissions.set_mode(0o755);
        std::fs::set_permissions(&hook, permissions).map_err(InstallFailure::Io)?;
    }
    Ok(format!(
        "Hook instalado em {}. A cada commit, o kit procura segredos no que foi preparado.",
        hook.display()
    ))
}

#[derive(Debug)]
pub enum InstallFailure {
    Config(ConfigException),
    Io(std::io::Error),
}

impl std::fmt::Display for InstallFailure {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Config(error) => write!(formatter, "{error}"),
            Self::Io(error) => write!(formatter, "{error}"),
        }
    }
}

/// Motivo para pedir confirmação, ou `None` quando a edição pode seguir.
pub fn decide(input: &str, project_dir: Option<&str>) -> Option<String> {
    let value = match parse_json(input) {
        Ok(value) => value,
        Err(_) => return Some(cautious_read()),
    };
    let Some(event) = value.as_object() else {
        return Some(cautious_read());
    };
    let Some(tool) = event.get("tool_input").and_then(Value::as_object) else {
        return Some(cautious_read());
    };
    let path = ["file_path", "notebook_path", "path"].iter().find_map(|key| {
        tool.get(*key).and_then(Value::as_str).filter(|text| !text.trim().is_empty())
    });
    let cwd = event.get("cwd").and_then(Value::as_str);
    let root = project_dir.filter(|dir| !dir.trim().is_empty()).or(cwd);
    let Some(path) = path else {
        return Some(cautious_path());
    };
    let absolute = path.starts_with('/') || path.starts_with('\\') || drive_letter(path);
    if !absolute && root.is_none() {
        return Some(cautious_path());
    }
    let full = if absolute { path.to_string() } else { format!("{}/{}", root.unwrap_or(""), path) };
    let segments = segments(&full);
    if !is_policy(&segments) {
        return None;
    }
    Some(format!(
        "code-check-kit: esta edição muda a política do projeto ({}), que decide o que o gate verifica. Confirme só se foi você que pediu.",
        segments.join("/")
    ))
}

pub fn ask_json(reason: &str) -> String {
    format!(
        "{{\"hookSpecificOutput\":{{\"hookEventName\":\"PreToolUse\",\"permissionDecision\":\"ask\",\"permissionDecisionReason\":\"{}\"}}}}",
        escape(reason)
    )
}

fn cautious_read() -> String {
    "code-check-kit: não consegui ler o pedido de edição, então peço confirmação por precaução.".into()
}

fn cautious_path() -> String {
    "code-check-kit: não consegui descobrir qual arquivo será editado, então peço confirmação por precaução.".into()
}

fn drive_letter(path: &str) -> bool {
    let mut chars = path.chars();
    matches!((chars.next(), chars.next()), (Some(letter), Some(':')) if letter.is_ascii_alphabetic())
}

fn segments(path: &str) -> Vec<String> {
    let mut segments = Vec::new();
    for part in path.replace('\\', "/").split('/') {
        if part.is_empty() || part == "." {
            continue;
        }
        if part == ".." {
            segments.pop();
        } else {
            segments.push(part.to_ascii_lowercase());
        }
    }
    segments
}

fn is_policy(path: &[String]) -> bool {
    let Some(last) = path.last() else {
        return false;
    };
    if IGNORE_FILES.contains(&last.as_str()) {
        return true;
    }
    for index in 0..path.len().saturating_sub(1) {
        let next = &path[index + 1];
        match path[index].as_str() {
            ".codecheck" if next != "out" => return true,
            ".github" if next == "workflows" => return true,
            ".git" if next == "hooks" => return true,
            _ => {}
        }
    }
    last == ".codecheck"
}

fn escape(text: &str) -> String {
    let mut out = String::new();
    for character in text.chars() {
        match character {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            other if (other as u32) < 0x20 || (other as u32) > 0x7e => {
                out.push_str(&format!("\\u{:04x}", other as u32));
            }
            other => out.push(other),
        }
    }
    out
}

fn parse_json(input: &str) -> Result<Value, ()> {
    let mut deserializer = serde_json::Deserializer::from_str(input);
    let value = Value::deserialize(&mut deserializer).map_err(|_| ())?;
    deserializer.end().map_err(|_| ())?;
    Ok(value)
}

pub fn program_path() -> Result<PathBuf, ConfigException> {
    std::env::current_exe().map_err(|_| ConfigException::new("Não foi possível descobrir onde está o executável codecheck."))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::process::SystemCommandRunner;
    use std::process::Command;

    fn repo() -> PathBuf {
        static NEXT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let n = NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let dir = std::env::temp_dir().join(format!("cck-hook-{}-{n}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        assert!(Command::new("git").args(["init", "-q"]).current_dir(&dir).status().unwrap().success());
        dir
    }

    fn hook_path(dir: &Path) -> PathBuf {
        let output = Command::new("git").args(["rev-parse", "--git-path", "hooks"]).current_dir(dir).output().unwrap();
        dir.join(String::from_utf8(output.stdout).unwrap().trim()).join("pre-commit")
    }

    #[test]
    fn instala_um_hook_que_roda_o_modo_preparados() {
        let dir = repo();
        let message = install(&dir, Path::new("C:/kit/codecheck.exe"), &SystemCommandRunner).unwrap();
        let script = std::fs::read_to_string(hook_path(&dir)).unwrap();
        assert!(script.starts_with("#!/bin/sh\n"), "{script}");
        assert!(script.contains("# code-check-kit"));
        assert!(script.contains("check --modo preparados"));
        assert!(script.contains("\"C:/kit/codecheck.exe\""));
        assert!(script.contains("git commit --no-verify"));
        assert!(script.contains("exit $status"));
        assert!(!script.contains('\r'));
        assert!(message.contains("Hook instalado"));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn nao_sobrescreve_um_hook_que_ja_existe() {
        let dir = repo();
        let hook = hook_path(&dir);
        std::fs::create_dir_all(hook.parent().unwrap()).unwrap();
        std::fs::write(&hook, "#!/bin/sh\necho meu hook\n").unwrap();
        let error = install(&dir, Path::new("C:/kit/codecheck.exe"), &SystemCommandRunner).unwrap_err().to_string();
        assert!(error.contains("pre-commit") && error.contains("check --modo preparados") && error.contains("C:/kit/codecheck.exe"), "{error}");
        assert_eq!(std::fs::read_to_string(&hook).unwrap(), "#!/bin/sh\necho meu hook\n");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn reinstalar_substitui_so_o_hook_do_kit() {
        let dir = repo();
        install(&dir, Path::new("C:/kit/codecheck.exe"), &SystemCommandRunner).unwrap();
        install(&dir, Path::new("C:/outro/codecheck.exe"), &SystemCommandRunner).unwrap();
        let script = std::fs::read_to_string(hook_path(&dir)).unwrap();
        assert!(script.contains("C:/outro/codecheck.exe") && !script.contains("C:/kit"));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn respeita_o_caminho_de_hooks_configurado() {
        let dir = repo();
        assert!(Command::new("git").args(["config", "core.hooksPath", ".githooks"]).current_dir(&dir).status().unwrap().success());
        install(&dir, Path::new("C:/kit/codecheck.exe"), &SystemCommandRunner).unwrap();
        assert!(dir.join(".githooks/pre-commit").exists());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn fora_de_um_repositorio_e_erro() {
        let dir = std::env::temp_dir().join(format!("cck-solta-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let error = install(&dir, Path::new("C:/kit/codecheck.exe"), &SystemCommandRunner).unwrap_err().to_string();
        assert!(error.contains("Git"), "{error}");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn caminho_perigoso_e_erro() {
        let dir = repo();
        for path in ["/tmp/$x/codecheck.exe", "/tmp/`x`/codecheck.exe", "C:\\kit\\$(x)\\codecheck.exe"] {
            assert!(install(&dir, Path::new(path), &SystemCommandRunner).is_err(), "{path}");
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    fn edit(cwd: &Path, tool: &str, key: &str, path: &str) -> String {
        serde_json::json!({
            "hook_event_name": "PreToolUse",
            "cwd": cwd,
            "tool_name": tool,
            "tool_input": { key: path, "content": "\"file_path\", \"src/Main.java\"" }
        })
        .to_string()
    }

    fn asks(input: &str) -> bool {
        decide(input, None).is_some_and(|reason| reason.contains("code-check-kit"))
    }

    #[test]
    fn editar_a_politica_pede_confirmacao() {
        let project = repo();
        for relative in [
            ".codecheck/config.json",
            ".codecheck/excecoes.json",
            ".codecheck/regras.md",
            ".codecheck/memoria.md",
            ".codecheck/semgrep/sem-exit.yaml",
            ".codecheck/frozen/x.json",
            ".github/workflows/ci.yml",
            "api/.semgrepignore",
            ".gitleaksignore",
            ".trivyignore",
            ".git/hooks/pre-commit",
            "src/../.codecheck/regras.md",
            "./.codecheck/./config.json",
            ".CODECHECK/Config.JSON",
            ".GitHub/Workflows/ci.yml",
            ".codecheck",
            "api/.codecheck/excecoes.json",
            "api/.github/workflows/ci.yml",
            "a/b/.git/hooks/pre-commit",
            "api/.gitleaksignore",
        ] {
            let path = project.join(relative);
            assert!(asks(&edit(&project, "Edit", "file_path", &path.to_string_lossy())), "{relative}");
        }
        assert!(asks(&edit(&project, "NotebookEdit", "notebook_path", &project.join(".codecheck/regras.md").to_string_lossy())));
        assert!(asks(&edit(&project, "Write", "file_path", ".codecheck/config.json")));
        let up = format!("{}/src/../.codecheck/memoria.md", project.to_string_lossy());
        assert!(asks(&edit(&project, "MultiEdit", "file_path", &up)));
        let windows = format!("{}\\.codecheck\\config.json", project.to_string_lossy().replace('/', "\\"));
        assert!(asks(&edit(&project, "Edit", "file_path", &windows)));
        let upper = format!("{}\\.CODECHECK\\CONFIG.JSON", project.to_string_lossy().to_uppercase());
        assert!(asks(&edit(&project, "Edit", "file_path", &upper)));
        let _ = std::fs::remove_dir_all(&project);
    }

    #[test]
    fn outros_arquivos_passam_sem_perguntar() {
        let project = repo();
        for relative in ["src/Main.java", ".codecheck/out/summary.md", "docs/codecheck.md", "codecheck/config.json", "a/.codecheck.md", ".github/CODEOWNERS", ".github/workflows-notes/x.md"] {
            assert!(decide(&edit(&project, "Edit", "file_path", &project.join(relative).to_string_lossy()), None).is_none(), "{relative}");
        }
        let elsewhere = std::env::temp_dir().join(format!("cck-fora-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&elsewhere);
        std::fs::create_dir_all(&elsewhere).unwrap();
        assert!(asks(&edit(&project, "Edit", "file_path", &elsewhere.join(".codecheck/config.json").to_string_lossy())));
        assert!(decide(&edit(&project, "Edit", "file_path", &elsewhere.join("src/Main.java").to_string_lossy()), None).is_none());
        assert!(asks(&edit(&project, "Write", "file_path", &project.join(".codecheck/config.json").to_string_lossy())));
        assert!(decide(&edit(&project, "Write", "file_path", &project.join("src/Main.java").to_string_lossy()), None).is_none());
        let _ = std::fs::remove_dir_all(&project);
        let _ = std::fs::remove_dir_all(&elsewhere);
    }

    #[test]
    fn entrada_ilegivel_pede_confirmacao_e_a_saida_e_ascii() {
        for input in ["", "{", "[]", "null", "{\"tool_input\":1}", "{\"tool_input\":{}}", "{\"tool_input\":{\"file_path\":\"\"}}", "{\"tool_input\":{\"file_path\":\"a\"}}", "não é json", "{\"tool_input\":{\"file_path\":\"x\"}} lixo"] {
            let reason = decide(input, None).unwrap();
            assert!(reason.contains("code-check-kit"), "{input} -> {reason}");
            let json = ask_json(&reason);
            assert!(json.is_ascii(), "{json}");
            assert!(json.contains("permissionDecision\":\"ask\""));
        }
    }
}
