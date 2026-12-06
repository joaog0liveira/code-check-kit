use std::path::Path;
use std::time::Duration;

use serde_json::Value;

use crate::core::{CheckResult, Finding, Mode};
use crate::gate::{ScanContext, Scanner};
use crate::gitinfo::GitRepo;
use crate::process::DockerCommand;
use crate::scanners::{read_report, relative, tail};

const ID: &str = "gitleaks";
const LEAKS: i32 = 10;

pub struct GitleaksScanner;

impl Scanner for GitleaksScanner {
    fn id(&self) -> &str {
        ID
    }

    fn runs_in(&self, _mode: Mode) -> bool {
        true
    }

    fn run(&self, ctx: &ScanContext) -> CheckResult {
        match execute(ctx) {
            Ok(result) => result,
            Err(error) => CheckResult::not_run(ID, &error.to_string()),
        }
    }
}

fn execute(ctx: &ScanContext) -> std::io::Result<CheckResult> {
    let repo = GitRepo::new(ctx.project_dir, ctx.runner);
    if !repo.is_repository() {
        return Ok(CheckResult::not_run(ID, "A pasta não é a raiz de um repositório Git."));
    }
    if repo.is_linked_worktree() {
        return Ok(CheckResult::not_run(ID, "Pasta de worktree ou submódulo: rode no repositório principal."));
    }
    let staged = ctx.mode == Mode::Staged;
    if !staged && repo.is_shallow()? {
        return Ok(CheckResult::not_run(
            ID,
            "Clone raso: o histórico não está completo. No GitHub Actions use 'fetch-depth: 0'.",
        ));
    }
    let ignore = ctx.project_dir.join(".gitleaksignore");
    if let Ok(meta) = std::fs::symlink_metadata(&ignore) {
        if !meta.file_type().is_file() || meta.file_type().is_symlink() || reparse(&meta) {
            return Ok(CheckResult::not_run(ID, ".gitleaksignore é um link ou não é um arquivo comum: remova-o."));
        }
    }
    if !staged {
        let inner = repo.inner_repositories()?;
        if !inner.is_empty() {
            return Ok(CheckResult::not_run(
                ID,
                &format!("Submódulos ou repositórios dentro do projeto não são analisados: {}", inner.join(", ")),
            ));
        }
    }
    let mut evidence = Vec::new();
    let mut findings = Vec::new();
    if staged {
        if let Some(failure) = scan(ctx, ctx.project_dir, "git", "gitleaks-preparados.json", &mut evidence, &mut findings, true)? {
            return Ok(CheckResult::not_run(ID, &format!("Arquivos preparados: {failure}")));
        }
        return Ok(finish(evidence, findings));
    }
    if repo.has_commits()? {
        if let Some(failure) = scan(ctx, ctx.project_dir, "git", "gitleaks-historico.json", &mut evidence, &mut findings, false)? {
            return Ok(CheckResult::not_run(ID, &format!("Histórico: {failure}")));
        }
    }
    let pending = repo.uncommitted_files()?;
    if !pending.is_empty() {
        let copy = std::env::temp_dir().join(format!("codecheck-pendentes-{}", std::process::id()));
        let _ = crate::bundle::delete_tree(&copy);
        std::fs::create_dir_all(&copy)?;
        let result = (|| {
            for file in &pending {
                let target = copy.join(file);
                if let Some(parent) = target.parent() {
                    std::fs::create_dir_all(parent)?;
                }
                std::fs::copy(ctx.project_dir.join(file), &target)?;
            }
            if let Some(failure) = scan(ctx, &copy, "dir", "gitleaks-arquivos.json", &mut evidence, &mut findings, false)? {
                return Ok(CheckResult::not_run(ID, &format!("Arquivos não commitados: {failure}")));
            }
            Ok(finish(evidence, findings))
        })();
        let _ = crate::bundle::delete_tree(&copy);
        return result;
    }
    Ok(finish(evidence, findings))
}

fn finish(evidence: Vec<String>, findings: Vec<Finding>) -> CheckResult {
    if evidence.is_empty() {
        CheckResult::passed(ID, 0)
    } else {
        CheckResult::found_with(ID, true, 0, evidence, findings)
    }
}

fn scan(
    ctx: &ScanContext,
    source: &Path,
    command: &str,
    report_name: &str,
    evidence: &mut Vec<String>,
    structured: &mut Vec<Finding>,
    staged: bool,
) -> std::io::Result<Option<String>> {
    let report = ctx.out_dir.join(report_name);
    let _ = std::fs::remove_file(&report);
    let rules = ctx.rules_dir.join("gitleaks");
    let mut docker = DockerCommand::image(ctx.images.gitleaks())
        .read_only(source, "/src")?
        .writable(ctx.out_dir, "/out")?
        .read_only(&rules, "/rules")?;
    if source.join(".gitleaksignore").exists() {
        docker = docker.read_only(&rules.join("sem-ignorados"), "/src/.gitleaksignore")?;
    }
    let mut arguments = vec![
        command.to_string(),
        "--redact".into(),
        "--ignore-gitleaks-allow".into(),
        "--no-banner".into(),
        "--no-color".into(),
        "--exit-code".into(),
        LEAKS.to_string(),
        "--config".into(),
        "/rules/gitleaks.toml".into(),
        "--gitleaks-ignore-path".into(),
        "/rules/sem-ignorados".into(),
        "--report-format".into(),
        "json".into(),
        "--report-path".into(),
        format!("/out/{report_name}"),
    ];
    if staged {
        arguments.push("--staged".into());
    } else if command == "git" {
        arguments.push("--log-opts=--all --full-history --text".into());
    }
    arguments.push("/src".into());
    let refs: Vec<&str> = arguments.iter().map(String::as_str).collect();
    let outcome = ctx.runner.run(
        &docker
            .env("GIT_CONFIG_COUNT", "1")
            .env("GIT_CONFIG_KEY_0", "safe.directory")
            .env("GIT_CONFIG_VALUE_0", "*")
            .args(&refs)
            .build(),
        Duration::from_secs(600),
        None,
        &[],
    )?;
    if outcome.timed_out {
        return Ok(Some("tempo esgotado.".into()));
    }
    if error_line(&outcome.stderr) || (outcome.exit_code != 0 && outcome.exit_code != LEAKS) {
        return Ok(Some(format!(
            "o Gitleaks terminou com erro (saída {}). {}",
            outcome.exit_code,
            tail(&outcome.stderr)
        )));
    }
    let Some(findings) = read_report(&report).filter(Value::is_array) else {
        return Ok(Some("relatório ausente ou ilegível.".into()));
    };
    let empty = findings.as_array().unwrap().is_empty();
    if (outcome.exit_code == LEAKS) == empty {
        return Ok(Some(format!("saída {} não combina com o relatório.", outcome.exit_code)));
    }
    for finding in findings.as_array().unwrap() {
        let commit = finding.get("Commit").and_then(Value::as_str).unwrap_or("");
        let rule = finding.get("RuleID").and_then(Value::as_str).unwrap_or("regra");
        let file = relative(finding.get("File").and_then(Value::as_str).unwrap_or("?"));
        let line_no = finding.get("StartLine").and_then(Value::as_i64).unwrap_or(0) as i32;
        let mut line = format!("{rule} {file}:{line_no}");
        if commit.len() >= 7 {
            line.push_str(&format!(" (commit {})", &commit[..7]));
        }
        evidence.push(line.clone());
        structured.push(Finding {
            rule: rule.to_string(),
            file: file.to_string(),
            line: line_no,
            blocking: true,
            message: line,
        });
    }
    Ok(None)
}

fn error_line(text: &str) -> bool {
    for line in text.lines() {
        let bytes = line.as_bytes();
        for (index, _) in bytes.iter().enumerate() {
            let rest = &bytes[index..];
            let marker = rest.starts_with(b"ERR ") || rest.starts_with(b"ERR\t") || rest.starts_with(b"FTL ") || rest.starts_with(b"FTL\t");
            if marker && (index == 0 || bytes[index - 1].is_ascii_whitespace()) {
                return true;
            }
        }
    }
    false
}

fn reparse(meta: &std::fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        return meta.file_attributes() & 0x400 != 0;
    }
    #[cfg(not(windows))]
    {
        let _ = meta;
        false
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::{Config, Images};
    use crate::process::{CommandRunner, ProcessOutcome};
    use std::path::{Path, PathBuf};
    use std::sync::Mutex;

    struct World {
        project: PathBuf,
        shallow: bool,
        docker_exit: i32,
        report: Mutex<Option<String>>,
        stderr: String,
        submodules: String,
        untracked: String,
        commands: Mutex<Vec<Vec<String>>>,
    }

    impl CommandRunner for World {
        fn run(&self, command: &[String], _: Duration, _: Option<&Path>, _: &[(String, String)]) -> std::io::Result<ProcessOutcome> {
            self.commands.lock().unwrap().push(command.to_vec());
            if command.first().map(String::as_str) == Some("git") {
                if command.iter().any(|p| p == "--is-shallow-repository") {
                    return Ok(done(0, &format!("{}\n", self.shallow), ""));
                }
                if command.iter().any(|p| p == "--verify") {
                    return Ok(done(0, "abc\n", ""));
                }
                if command.iter().any(|p| p == "--stage") {
                    return Ok(done(0, &self.submodules, ""));
                }
                if command.iter().any(|p| p == "--others") && !command.iter().any(|p| p == "--cached") {
                    return Ok(done(0, &self.untracked, ""));
                }
                return Ok(done(0, "", ""));
            }
            let report_flag = command.iter().position(|p| p == "--report-path").unwrap();
            let name = command[report_flag + 1].trim_start_matches("/out/");
            if let Some(body) = self.report.lock().unwrap().clone() {
                std::fs::write(self.project.join(".codecheck/out").join(name), body)?;
            }
            Ok(done(self.docker_exit, "", &self.stderr))
        }
    }

    fn done(exit_code: i32, stdout: &str, stderr: &str) -> ProcessOutcome {
        ProcessOutcome { exit_code, timed_out: false, stdout: stdout.into(), stderr: stderr.into() }
    }

    fn world(name: &str) -> World {
        let project = std::env::temp_dir().join(format!("cck-gl-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&project);
        std::fs::create_dir_all(project.join(".git")).unwrap();
        std::fs::create_dir_all(project.join(".codecheck/out")).unwrap();
        World {
            project,
            shallow: false,
            docker_exit: 0,
            report: Mutex::new(Some("[]".into())),
            stderr: String::new(),
            submodules: String::new(),
            untracked: String::new(),
            commands: Mutex::new(vec![]),
        }
    }

    use crate::gate::Scanner;

    fn scan(world: &World, mode: Mode) -> CheckResult {
        let images = Images::load().unwrap();
        let config = Config::defaults();
        let rules = std::env::temp_dir();
        let ctx = ScanContext {
            project_dir: &world.project,
            out_dir: &world.project.join(".codecheck/out"),
            rules_dir: &rules,
            mode,
            images: &images,
            runner: world,
            config: &config,
        };
        GitleaksScanner.run(&ctx)
    }

    const LEAK: &str = r#"[{"RuleID":"github-pat","File":"src/A.java","StartLine":3,"Commit":"0123456789abcdef","Secret":"valor-ficticio","Match":"valor-ficticio"}]"#;

    #[test]
    fn saida_e_relatorio_incoerentes_nao_contam() {
        let mut w = world("incoerente");
        *w.report.lock().unwrap() = Some(LEAK.into());
        assert!(scan(&w, Mode::Full).detail().contains("saída 0"));
        w.docker_exit = 10;
        *w.report.lock().unwrap() = Some("[]".into());
        assert!(scan(&w, Mode::Full).detail().contains("saída 10"));
        w.docker_exit = 1;
        assert!(scan(&w, Mode::Full).detail().contains("saída 1"));
        assert_eq!(scan(&w, Mode::Full).status(), crate::core::Status::NotRun);
        let _ = std::fs::remove_dir_all(&w.project);
    }

    #[test]
    fn achado_barra_sem_revelar_o_segredo() {
        let mut w = world("achado");
        w.docker_exit = 10;
        *w.report.lock().unwrap() = Some(LEAK.into());
        let result = scan(&w, Mode::Full);
        assert_eq!(result.status(), crate::core::Status::Found);
        assert!(result.blocking());
        assert_eq!(result.evidence(), ["github-pat src/A.java:3 (commit 0123456)"]);
        assert!(!result.findings()[0].message.contains("valor-ficticio"));
        assert!(!result.evidence().join(" ").contains("valor-ficticio"));
        let _ = std::fs::remove_dir_all(&w.project);
    }

    #[test]
    fn relatorio_vazio_passa_e_raso_ou_sem_repo_nao_contam() {
        let mut w = world("vazio");
        assert_eq!(scan(&w, Mode::Full).status(), crate::core::Status::Passed);
        w.shallow = true;
        assert!(scan(&w, Mode::Full).detail().contains("fetch-depth: 0"));
        let _ = std::fs::remove_dir(&w.project.join(".git"));
        assert!(scan(&w, Mode::Full).detail().contains("repositório Git"));
        let _ = std::fs::remove_dir_all(&w.project);
    }

    #[test]
    fn modo_preparados_so_olha_o_que_vai_no_commit() {
        let mut w = world("preparados");
        w.untracked = "novo.txt\0".into();
        w.shallow = true;
        w.submodules = "160000 abc 0\tsub\0".into();
        let result = scan(&w, Mode::Staged);
        assert_eq!(result.status(), crate::core::Status::Passed);
        let commands = w.commands.lock().unwrap();
        let docker: Vec<_> = commands.iter().filter(|c| c.iter().any(|p| p == "--report-path")).collect();
        assert_eq!(docker.len(), 1);
        assert!(docker[0].iter().any(|p| p == "--staged"));
        assert!(docker[0].iter().all(|p| !p.starts_with("--log-opts")));
        let _ = std::fs::remove_dir_all(&w.project);
    }

    #[test]
    fn erro_submodulo_e_relatorio_ilegivel_nao_contam() {
        let mut w = world("resto");
        w.stderr = "10:01PM ERR error=\"stderr is not empty\"\n".into();
        assert!(scan(&w, Mode::Full).detail().contains("erro"));
        w.stderr.clear();
        w.submodules = "160000 0123456789012345678901234567890123456789 0\tlibs/outra\0".into();
        assert!(scan(&w, Mode::Full).detail().contains("libs/outra"));
        w.submodules.clear();
        *w.report.lock().unwrap() = None;
        assert!(scan(&w, Mode::Full).detail().contains("relatório"));
        std::fs::create_dir_all(w.project.join(".gitleaksignore")).unwrap();
        *w.report.lock().unwrap() = Some("[]".into());
        assert!(scan(&w, Mode::Full).detail().contains(".gitleaksignore"));
        let _ = std::fs::remove_dir_all(&w.project);
    }
}
