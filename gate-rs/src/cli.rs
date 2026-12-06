use std::io::Write;
use std::path::Path;

use crate::config::ConfigException;
use crate::core::Mode;
use crate::gate::{Gate, GateFailure};
use crate::process::SystemCommandRunner;
use crate::project_checks::architecture::ArchitectureScanner;
use crate::project_checks::commands::TestRun;
use crate::project_checks::queries::QueryScanner;
use crate::project_checks::rules::RulesScanner;
use crate::project_checks::tests_scan::ProjectTestsScanner;
use crate::scanners::gitleaks::GitleaksScanner;
use crate::scanners::semgrep::SemgrepScanner;
use crate::scanners::trivy::TrivyScanner;

const USAGE: &str = "\
Uso: codecheck check [--modo rapido|completo] [--projeto <pasta>] [--base <ref>]
       codecheck hook instalar [--projeto <pasta>]";

const HOOK_USAGE: &str = "Uso: codecheck hook instalar [--projeto <pasta>]";

pub fn run(args: &[String], stdout: &mut dyn Write, stderr: &mut dyn Write) -> i32 {
    match execute(args) {
        Ok((code, text)) => {
            if !text.is_empty() {
                let _ = writeln!(stdout, "{text}");
            }
            code
        }
        Err(Failure::Config(error)) => {
            let _ = writeln!(stderr, "{error}");
            3
        }
        Err(Failure::Crashed(error)) => {
            let _ = writeln!(stderr, "O gate não conseguiu terminar: {error}");
            2
        }
    }
}

enum Failure {
    Config(ConfigException),
    Crashed(String),
}

fn execute(args: &[String]) -> Result<(i32, String), Failure> {
    if args.first().map(String::as_str) == Some("hook") {
        return Err(Failure::Config(ConfigException::new(HOOK_USAGE)));
    }
    if args.first().map(String::as_str) != Some("check") {
        return Err(Failure::Config(ConfigException::new(USAGE)));
    }
    let mut mode = Mode::Full;
    let mut project = Path::new("").to_path_buf();
    let mut base = None;
    let mut index = 1;
    while index < args.len() {
        let option = &args[index];
        if index + 1 >= args.len() {
            return Err(Failure::Config(ConfigException::new(format!("Falta o valor de {option}. {USAGE}"))));
        }
        let value = &args[index + 1];
        match option.as_str() {
            "--modo" => mode = Mode::parse(value).map_err(Failure::Config)?,
            "--projeto" => project = Path::new(value).to_path_buf(),
            "--base" => base = Some(value.clone()),
            _ => {
                return Err(Failure::Config(ConfigException::new(format!(
                    "Opção desconhecida: {option}. {USAGE}"
                ))))
            }
        }
        index += 2;
    }
    let project = std::path::absolute(&project).unwrap_or(project);
    if !project.is_dir() {
        return Err(Failure::Config(ConfigException::new(format!(
            "A pasta do projeto não existe: {}",
            project.display()
        ))));
    }
    let runner = SystemCommandRunner;
    let tests = TestRun::new();
    let gate = Gate::new(
        vec![
            Box::new(GitleaksScanner),
            Box::new(SemgrepScanner),
            Box::new(TrivyScanner::new()),
            Box::new(ProjectTestsScanner::new(&tests)),
            Box::new(ArchitectureScanner::new(&tests)),
            Box::new(QueryScanner::new(&tests)),
            Box::new(RulesScanner::new(&tests)),
        ],
        &runner,
    );
    match gate.check(&project, mode, base.as_deref()) {
        Ok(decision) => {
            let summary = std::fs::read_to_string(project.join(".codecheck/out/summary.md")).map_err(|e| Failure::Crashed(e.to_string()))?;
            Ok((decision.exit_code, summary.trim_end_matches('\n').to_string()))
        }
        Err(GateFailure::Config(error)) => Err(Failure::Config(error)),
        Err(GateFailure::Io(error)) => Err(Failure::Crashed(error.to_string())),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sem_argumentos_sai_com_tres() {
        let mut out = Vec::new();
        let mut err = Vec::new();
        let code = run(&[], &mut out, &mut err);
        assert_eq!(code, 3);
        let text = String::from_utf8(err).unwrap();
        assert!(text.contains("Uso:"));
        assert!(text.contains("check"));
    }

    #[test]
    fn modo_desconhecido_ou_pasta_inexistente_sai_com_tres() {
        let mut out = Vec::new();
        let mut err = Vec::new();
        assert_eq!(run(&["check".into(), "--modo".into(), "tudo".into()], &mut out, &mut err), 3);
        assert!(String::from_utf8(err.clone()).unwrap().contains("Modo desconhecido"));
        err.clear();
        let missing = std::env::temp_dir().join("cck-nao-existe-pasta");
        let _ = std::fs::remove_dir_all(&missing);
        let code = run(&["check".into(), "--projeto".into(), missing.display().to_string()], &mut out, &mut err);
        assert_eq!(code, 3);
        assert!(String::from_utf8(err).unwrap().contains("não existe"));
    }
}
