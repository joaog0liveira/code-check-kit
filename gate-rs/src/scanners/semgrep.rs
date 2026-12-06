use std::path::Path;
use std::time::Duration;

use serde_json::Value;

use crate::core::{CheckResult, Finding, Mode};
use crate::gate::{ScanContext, Scanner};
use crate::process::DockerCommand;
use crate::scanners::patterns;
use crate::scanners::uncovered;
use crate::scanners::{read_report, relative, tail};

const ID: &str = "semgrep";
const SCOPE: &str = "Analisado só com as regras do kit: SQL concatenado e dado sensível em log.";
const UNREADABLE: &[&str] = &["PartialParsing", "Syntax error", "Lexical error", "Timeout"];
const OTHER: &[&str] = &["cs", "js", "jsx", "mjs", "cjs", "ts", "tsx", "py", "go", "php"];
const BLOCKING: &[&str] = &["ERROR", "HIGH", "CRITICAL"];

pub struct SemgrepScanner;

impl Scanner for SemgrepScanner {
    fn id(&self) -> &str {
        ID
    }

    fn runs_in(&self, mode: Mode) -> bool {
        mode != Mode::Staged
    }

    fn run(&self, ctx: &ScanContext) -> CheckResult {
        let project = match patterns::prepare(ctx) {
            Ok(project) => project,
            Err(error) => return CheckResult::not_run(ID, &error.to_string()),
        };
        let kit = match scan(ctx, &ctx.rules_dir.join("semgrep"), "/rules", "semgrep.json", "", true) {
            Ok(scan) => scan,
            Err(error) => return CheckResult::not_run(ID, &error.to_string()),
        };
        if let Some(failure) = kit.failure {
            return failure;
        }
        let mut blocking = kit.blocking;
        let mut findings = kit.findings;
        let mut warnings = kit.warnings;
        if let Some(directory) = &project.directory {
            let own = match scan(ctx, directory, "/projeto-rules", "semgrep-projeto.json", "projeto:", false) {
                Ok(scan) => scan,
                Err(error) => {
                    return CheckResult::not_run_with(
                        ID,
                        &format!("Regras do projeto: {error}"),
                        join_seen(&blocking, &warnings),
                    )
                }
            };
            if let Some(failure) = own.failure {
                return CheckResult::not_run_with(
                    ID,
                    &format!("Regras do projeto: {}", failure.detail()),
                    join_seen(&blocking, &warnings),
                );
            }
            if own.scanned.as_array().map(|items| items.is_empty()).unwrap_or(true) {
                push_unique(
                    &mut warnings,
                    "as regras do projeto não analisaram nenhum arquivo: confira a linguagem e o padrão delas".into(),
                );
            }
            blocking.extend(own.blocking);
            findings.extend(own.findings);
            for warning in own.warnings {
                push_unique(&mut warnings, warning);
            }
        }
        for warning in project.warnings {
            push_unique(&mut warnings, warning);
        }
        let files = uncovered::project_files(ctx.project_dir, ctx.runner).unwrap_or_default();
        for warning in uncovered::list(&files, &kit.scanned) {
            push_unique(&mut warnings, warning);
        }
        if blocking.is_empty() && warnings.is_empty() {
            return CheckResult::passed_with_detail(ID, SCOPE);
        }
        let blocking_hit = !blocking.is_empty();
        let warning_count = warnings.len() as i32;
        let mut evidence = blocking;
        evidence.extend(warnings);
        CheckResult::found_detailed(ID, blocking_hit, warning_count, evidence, SCOPE, findings)
    }
}

struct Scan {
    failure: Option<CheckResult>,
    blocking: Vec<String>,
    warnings: Vec<String>,
    findings: Vec<Finding>,
    scanned: Value,
}

fn scan(
    ctx: &ScanContext,
    rules: &Path,
    mount: &str,
    report_name: &str,
    prefix: &str,
    kit: bool,
) -> std::io::Result<Scan> {
    let report = ctx.out_dir.join(report_name);
    let _ = std::fs::remove_file(&report);
    let output = format!("/out/{report_name}");
    let command = DockerCommand::image(ctx.images.semgrep())
        .read_only(ctx.project_dir, "/src")?
        .writable(ctx.out_dir, "/out")?
        .read_only(rules, mount)?
        .env("GIT_CONFIG_COUNT", "1")
        .env("GIT_CONFIG_KEY_0", "safe.directory")
        .env("GIT_CONFIG_VALUE_0", "*")
        .args(&[
            "semgrep",
            "scan",
            "--config",
            mount,
            "--metrics=off",
            "--disable-version-check",
            "--disable-nosem",
            "--x-ignore-semgrepignore-files",
            "--max-target-bytes",
            "0",
            "--error",
            "--exclude",
            ".codecheck",
            "--exclude",
            "*.min.js",
            "--json",
            "--output",
            &output,
            "/src",
        ])
        .build();
    let outcome = ctx.runner.run(&command, Duration::from_secs(15 * 60), None, &[])?;
    if outcome.timed_out {
        return Ok(failed(CheckResult::not_run(ID, "Tempo esgotado.")));
    }
    if outcome.exit_code != 0 && outcome.exit_code != 1 {
        return Ok(failed(CheckResult::not_run(
            ID,
            &format!("O Semgrep terminou com erro (saída {}). {}", outcome.exit_code, tail(&outcome.stderr)),
        )));
    }
    let Some(json) = read_report(&report).filter(|node| node.get("results").map(Value::is_array).unwrap_or(false)) else {
        return Ok(failed(CheckResult::not_run(ID, "O relatório está ausente ou ilegível.")));
    };
    let mut unread = Vec::new();
    let mut failures = Vec::new();
    if let Some(errors) = json.get("errors").and_then(Value::as_array) {
        for error in errors {
            let path = relative(error.get("path").and_then(Value::as_str).unwrap_or("erro sem arquivo")).to_string();
            if tolerated(error) {
                push_unique(&mut unread, path);
            } else {
                push_unique(&mut failures, path);
            }
        }
    }
    if !failures.is_empty() {
        for path in &unread {
            push_unique(&mut failures, path.clone());
        }
        return Ok(failed(CheckResult::not_run(
            ID,
            &format!("Análise incompleta: {}", failures.join(", ")),
        )));
    }
    let scanned = json.pointer("/paths/scanned").cloned().unwrap_or(Value::Array(vec![]));
    let scanned_empty = scanned.as_array().map(|items| items.is_empty()).unwrap_or(true);
    if kit && scanned_empty {
        return Ok(failed(CheckResult::not_run(ID, "O Semgrep não analisou nenhum arquivo.")));
    }
    if kit && !scanned_empty && scanned.as_array().unwrap().iter().all(|path| {
        unread.iter().any(|item| item == relative(path.as_str().unwrap_or("")))
    }) {
        return Ok(failed(CheckResult::not_run(
            ID,
            &format!("O Semgrep não leu nenhum arquivo por inteiro: {}", unread.join(", ")),
        )));
    }
    let results = json.get("results").and_then(Value::as_array).cloned().unwrap_or_default();
    if outcome.exit_code == 1 && results.is_empty() {
        return Ok(failed(CheckResult::not_run(ID, "A saída 1 não combina com o relatório vazio.")));
    }
    let mut blocking = Vec::new();
    let mut warnings = Vec::new();
    let mut findings = Vec::new();
    for result in &results {
        let rule = result.get("check_id").and_then(Value::as_str).unwrap_or("regra");
        let short = rule.rsplit('.').next().unwrap_or(rule);
        let id = format!("{prefix}{short}");
        let file = relative(result.get("path").and_then(Value::as_str).unwrap_or("?")).to_string();
        let number = result.pointer("/start/line").and_then(Value::as_i64).unwrap_or(0) as i32;
        let line = format!("{id} {file}:{number}");
        let severity = result.pointer("/extra/severity").and_then(Value::as_str).unwrap_or("");
        if BLOCKING.contains(&severity) {
            blocking.push(line.clone());
            findings.push(Finding { rule: id, file, line: number, blocking: true, message: line });
        } else {
            warnings.push(line);
        }
    }
    for path in unread {
        warnings.push(format!("não lido por inteiro pelo Semgrep: {path}"));
    }
    Ok(Scan { failure: None, blocking, warnings, findings, scanned })
}

fn failed(failure: CheckResult) -> Scan {
    Scan {
        failure: Some(failure),
        blocking: Vec::new(),
        warnings: Vec::new(),
        findings: Vec::new(),
        scanned: Value::Null,
    }
}

fn tolerated(error: &Value) -> bool {
    let kind = match error.get("type") {
        Some(Value::Array(items)) => items.first().and_then(Value::as_str).unwrap_or(""),
        Some(Value::String(text)) => text.as_str(),
        _ => "",
    };
    let path = error.get("path").and_then(Value::as_str).unwrap_or("");
    let dot = path.rfind('.').map(|index| index + 1).unwrap_or(0);
    let extension = path[dot..].to_ascii_lowercase();
    UNREADABLE.contains(&kind) && path.starts_with("/src/") && OTHER.contains(&extension.as_str())
}

fn push_unique(list: &mut Vec<String>, value: String) {
    if !list.iter().any(|item| item == &value) {
        list.push(value);
    }
}

fn join_seen(blocking: &[String], warnings: &[String]) -> Vec<String> {
    let mut seen = blocking.to_vec();
    seen.extend(warnings.iter().cloned());
    seen
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::{Config, Images};
    use crate::process::{CommandRunner, ProcessOutcome};
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::sync::Mutex;

    struct World {
        project: PathBuf,
        exit_code: Mutex<i32>,
        project_exit: Mutex<i32>,
        report: Mutex<Option<String>>,
        project_report: Mutex<Option<String>>,
        commands: Mutex<Vec<Vec<String>>>,
        timed_out: Mutex<bool>,
    }

    impl CommandRunner for World {
        fn run(&self, command: &[String], _: Duration, _: Option<&Path>, _: &[(String, String)]) -> std::io::Result<ProcessOutcome> {
            self.commands.lock().unwrap().push(command.to_vec());
            let mine = command.iter().any(|part| part.contains("/projeto-rules"));
            let name = if mine { "semgrep-projeto.json" } else { "semgrep.json" };
            let body = if mine { self.project_report.lock().unwrap().clone() } else { self.report.lock().unwrap().clone() };
            if let Some(body) = body {
                std::fs::write(self.project.join(".codecheck/out").join(name), body)?;
            }
            let code = if mine { *self.project_exit.lock().unwrap() } else { *self.exit_code.lock().unwrap() };
            Ok(ProcessOutcome {
                exit_code: code,
                timed_out: *self.timed_out.lock().unwrap(),
                stdout: String::new(),
                stderr: String::new(),
            })
        }
    }

    fn world(name: &str) -> World {
        static COUNTER: AtomicU64 = AtomicU64::new(0);
        let project = std::env::temp_dir().join(format!(
            "cck-sg-{}-{}-{}",
            name,
            std::process::id(),
            COUNTER.fetch_add(1, Ordering::Relaxed)
        ));
        let _ = std::fs::remove_dir_all(&project);
        std::fs::create_dir_all(project.join(".codecheck/out")).unwrap();
        World {
            project,
            exit_code: Mutex::new(0),
            project_exit: Mutex::new(0),
            report: Mutex::new(Some(report("", "", "\"/src/A.java\""))),
            project_report: Mutex::new(Some(report("", "", "\"/src/A.java\""))),
            commands: Mutex::new(vec![]),
            timed_out: Mutex::new(false),
        }
    }

    fn result(rule: &str, severity: &str) -> String {
        format!(
            "{{\"check_id\":\"rules.{rule}\",\"path\":\"/src/A.java\",\"start\":{{\"line\":4}},\"extra\":{{\"severity\":\"{severity}\",\"lines\":\"trecho-do-codigo\"}}}}"
        )
    }

    fn report(results: &str, errors: &str, scanned: &str) -> String {
        format!("{{\"results\":[{results}],\"errors\":[{errors}],\"paths\":{{\"scanned\":[{scanned}]}}}}")
    }

    fn error(kind: &str, path: &str) -> String {
        format!("{{\"type\":{kind},\"level\":\"warn\",\"path\":\"{path}\"}}")
    }

    fn scan(world: &World) -> CheckResult {
        let images = Images::load().unwrap();
        let config = Config::defaults();
        let rules = std::env::temp_dir();
        let out = world.project.join(".codecheck/out");
        let ctx = ScanContext {
            project_dir: &world.project,
            out_dir: &out,
            rules_dir: &rules,
            mode: Mode::Full,
            images: &images,
            runner: world,
            config: &config,
        };
        SemgrepScanner.run(&ctx)
    }

    fn write(project: &Path, file: &str, content: &str) {
        let target = project.join(file);
        std::fs::create_dir_all(target.parent().unwrap()).unwrap();
        std::fs::write(target, content).unwrap();
    }

    fn lesson(id: &str, status: &str, becomes: &str) -> String {
        format!("## {id} — Padrão\n- tipo: defeito\n- situacao: {status}\n- virou: {becomes}\n\n")
    }

    fn own_hit(rule: &str, severity: &str) -> String {
        format!(
            "{{\"results\":[{{\"check_id\":\"projeto-rules.{rule}\",\"path\":\"/src/A.java\",\"start\":{{\"line\":3}},\"extra\":{{\"severity\":\"{severity}\"}}}}],\"errors\":[],\"paths\":{{\"scanned\":[\"/src/A.java\"]}}}}"
        )
    }

    fn own_runs(world: &World) -> usize {
        world.commands.lock().unwrap().iter().filter(|command| command.iter().any(|part| part.contains("/projeto-rules"))).count()
    }

    const PARTIAL: &str = "[\"PartialParsing\",[]]";

    #[test]
    fn roda_no_rapido_e_no_completo_e_nao_nos_preparados() {
        assert!(SemgrepScanner.runs_in(Mode::Quick));
        assert!(SemgrepScanner.runs_in(Mode::Full));
        assert!(!SemgrepScanner.runs_in(Mode::Staged));
        assert_eq!(SemgrepScanner.id(), "semgrep");
    }

    #[test]
    fn sem_resultados_passa_e_o_detalhe_cita_o_alcance() {
        let world = world("passa");
        let result = scan(&world);
        assert_eq!(result.status(), crate::core::Status::Passed);
        assert_eq!(result.detail(), SCOPE);
        *world.exit_code.lock().unwrap() = 1;
        *world.report.lock().unwrap() = Some(report(&result_line("sql-concatenado", "ERROR"), "", "\"/src/A.java\""));
        assert_eq!(scan(&world).detail(), SCOPE);
        let _ = std::fs::remove_dir_all(&world.project);
    }

    fn result_line(rule: &str, severity: &str) -> String {
        result(rule, severity)
    }

    #[test]
    fn erro_barra_sem_copiar_o_codigo_e_aviso_nao_vira_achado() {
        let world = world("erro");
        *world.exit_code.lock().unwrap() = 1;
        *world.report.lock().unwrap() = Some(report(&result("sql-concatenado", "ERROR"), "", "\"/src/A.java\""));
        let result = scan(&world);
        assert!(result.blocking());
        assert_eq!(result.evidence(), ["sql-concatenado A.java:4"]);
        assert!(!format!("{result:?}").contains("trecho-do-codigo"));
        assert_eq!(
            result.findings(),
            &[Finding {
                rule: "sql-concatenado".into(),
                file: "A.java".into(),
                line: 4,
                blocking: true,
                message: "sql-concatenado A.java:4".into(),
            }]
        );
        *world.report.lock().unwrap() = Some(report(&result_line("dado-sensivel-em-log", "WARNING"), "", "\"/src/A.java\""));
        let warning = scan(&world);
        assert_eq!(warning.status(), crate::core::Status::Found);
        assert!(!warning.blocking());
        assert_eq!(warning.warnings(), 1);
        assert!(warning.findings().is_empty());
        assert_eq!(warning.evidence(), ["dado-sensivel-em-log A.java:4"]);
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn linguagem_sem_regra_do_kit_aparece_como_nao_analisada() {
        let world = world("linguas");
        write(&world.project, "A.java", "class A {}");
        write(&world.project, "api/B.cs", "class B {}");
        write(&world.project, "api/C.cs", "class C {}");
        write(&world.project, "web/app.ts", "export {}");
        write(&world.project, "README.md", "x");
        let result = scan(&world);
        assert_eq!(result.status(), crate::core::Status::Found);
        assert!(!result.blocking());
        assert_eq!(
            result.evidence(),
            [
                "código não analisado pelo kit, em C#: 2 arquivo(s)",
                "código não analisado pelo kit, em TypeScript: 1 arquivo(s)",
            ]
        );
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn saidas_relatorio_e_leitura_incompleta_nao_contam() {
        let world = world("naoconta");
        *world.exit_code.lock().unwrap() = 2;
        assert!(scan(&world).detail().contains("saída 2"));
        *world.exit_code.lock().unwrap() = 7;
        assert!(scan(&world).detail().contains("saída 7"));
        *world.exit_code.lock().unwrap() = 1;
        assert!(scan(&world).detail().contains("saída 1"));
        *world.exit_code.lock().unwrap() = 0;
        *world.report.lock().unwrap() = Some(report("", "{\"level\":\"warn\",\"path\":\"/src/B.java\"}", "\"/src/A.java\""));
        assert!(scan(&world).detail().contains("B.java"));
        *world.report.lock().unwrap() = Some(report("", "", ""));
        assert!(scan(&world).detail().contains("nenhum arquivo"));
        *world.report.lock().unwrap() = None;
        assert!(scan(&world).detail().contains("relatório"));
        let scanned = "\"/src/A.java\",\"/src/B.cs\"";
        *world.report.lock().unwrap() = Some(report("", &error(PARTIAL, "/src/A.java"), scanned));
        assert!(scan(&world).detail().contains("A.java"));
        *world.report.lock().unwrap() = Some(report(
            "",
            &format!("{},{}", error(PARTIAL, "/src/B.cs"), error(PARTIAL, "/src/A.java")),
            scanned,
        ));
        assert!(scan(&world).detail().contains("A.java"));
        *world.report.lock().unwrap() = Some(report("", &error("\"Out of memory\"", "/src/B.cs"), scanned));
        assert!(scan(&world).detail().contains("B.cs"));
        *world.report.lock().unwrap() = Some(report("", &error(PARTIAL, "/rules/x.yaml"), scanned));
        assert!(scan(&world).detail().contains("incompleta"));
        *world.report.lock().unwrap() = Some(report("", "{\"type\":\"Syntax error\"}", scanned));
        assert!(scan(&world).detail().contains("incompleta"));
        *world.report.lock().unwrap() = Some(report("", &error(PARTIAL, "/src/B.cs"), "\"/src/B.cs\""));
        assert!(scan(&world).detail().contains("nenhum arquivo por inteiro"));
        assert_eq!(scan(&world).status(), crate::core::Status::NotRun);
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn arquivo_nao_lido_fora_do_java_vira_aviso_e_achado_continua_barrando() {
        let world = world("aviso");
        for kind in [PARTIAL, "\"Syntax error\"", "\"Timeout\"", "\"Lexical error\""] {
            *world.exit_code.lock().unwrap() = 0;
            *world.report.lock().unwrap() = Some(report(
                "",
                &format!("{},{}", error(kind, "/src/api/B.cs"), error(kind, "/src/api/B.cs")),
                "\"/src/A.java\",\"/src/api/B.cs\"",
            ));
            let result = scan(&world);
            assert_eq!(result.status(), crate::core::Status::Found, "{kind} {}", result.detail());
            assert!(!result.blocking());
            assert_eq!(result.warnings(), 1);
            assert_eq!(result.evidence(), ["não lido por inteiro pelo Semgrep: api/B.cs"]);
        }
        *world.exit_code.lock().unwrap() = 1;
        *world.report.lock().unwrap() = Some(report(
            &result("sql-concatenado", "ERROR"),
            &error(PARTIAL, "/src/B.ts"),
            "\"/src/A.java\",\"/src/B.ts\"",
        ));
        let result = scan(&world);
        assert!(result.blocking());
        assert_eq!(
            result.evidence(),
            ["sql-concatenado A.java:4", "não lido por inteiro pelo Semgrep: B.ts"]
        );
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn padrao_aprovado_roda_a_parte_e_severidade_alta_barra() {
        let world = world("padrao");
        write(&world.project, ".codecheck/memoria.md", &lesson("M-001", "aprovada", "padrao sem-sleep"));
        write(&world.project, ".codecheck/semgrep/sem-sleep.yaml", "rules: []");
        *world.project_exit.lock().unwrap() = 1;
        *world.project_report.lock().unwrap() = Some(own_hit("sem-sleep", "ERROR"));
        let result = scan(&world);
        assert!(result.blocking());
        assert_eq!(result.evidence(), ["projeto:sem-sleep A.java:3"]);
        assert_eq!(own_runs(&world), 1);
        let commands = world.commands.lock().unwrap();
        let command = commands.iter().find(|command| command.iter().any(|part| part.contains("/projeto-rules"))).unwrap();
        assert!(command.iter().any(|part| part == "--network"));
        assert!(command.iter().any(|part| part == "none"));
        assert!(command.iter().any(|part| part == "--metrics=off"));
        assert!(command.iter().any(|part| part == "/out/semgrep-projeto.json"));
        assert!(command.iter().any(|part| part.contains("target=/projeto-rules,readonly")));
        assert!(command.iter().any(|part| part.contains("target=/src,readonly")));
        assert!(command.iter().all(|part| part != "--autofix"));
        drop(commands);
        assert!(world.project.join(".codecheck/out/regras-projeto/sem-sleep.yaml").exists());
        for severity in ["HIGH", "CRITICAL", "ERROR"] {
            *world.project_report.lock().unwrap() = Some(own_hit("sem-sleep", severity));
            assert!(scan(&world).blocking(), "{severity}");
        }
        *world.project_report.lock().unwrap() = Some(own_hit("sem-sleep", "INFO"));
        assert!(!scan(&world).blocking());
        *world.project_report.lock().unwrap() = Some(own_hit("sem-sleep", "WARNING"));
        let warning = scan(&world);
        assert_eq!(warning.status(), crate::core::Status::Found);
        assert!(!warning.blocking());
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn regra_do_projeto_sem_arquivo_ou_quebrada_nao_esconde_o_kit() {
        let world = world("projeto");
        write(&world.project, ".codecheck/memoria.md", &lesson("M-001", "aprovada", "padrao vazia"));
        write(&world.project, ".codecheck/semgrep/vazia.yaml", "rules: []");
        *world.project_report.lock().unwrap() = Some(report("", "", ""));
        let empty = scan(&world);
        assert_eq!(empty.status(), crate::core::Status::Found);
        assert!(!empty.blocking());
        assert_eq!(
            empty.evidence(),
            ["as regras do projeto não analisaram nenhum arquivo: confira a linguagem e o padrão delas"]
        );
        write(&world.project, ".codecheck/memoria.md", &lesson("M-001", "aprovada", "padrao quebrada"));
        write(&world.project, ".codecheck/semgrep/quebrada.yaml", "rules: []");
        let _ = std::fs::remove_file(world.project.join(".codecheck/semgrep/vazia.yaml"));
        *world.project_exit.lock().unwrap() = 2;
        *world.report.lock().unwrap() = Some(report(&result("sql-concatenado", "ERROR"), "", "\"/src/A.java\""));
        *world.exit_code.lock().unwrap() = 1;
        let broken = scan(&world);
        assert_eq!(broken.status(), crate::core::Status::NotRun);
        assert_eq!(broken.evidence(), ["sql-concatenado A.java:4"]);
        assert!(broken.detail().starts_with("Regras do projeto:"));
        *world.report.lock().unwrap() = Some(report("", "", "\"/src/A.java\""));
        *world.exit_code.lock().unwrap() = 0;
        let only = scan(&world);
        assert_eq!(only.status(), crate::core::Status::NotRun);
        assert!(only.detail().starts_with("Regras do projeto:"));
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn licao_proposta_nao_roda_e_arquivo_ou_link_ausente_nao_conta() {
        let folder = world("licao");
        write(&folder.project, ".codecheck/memoria.md", &lesson("M-001", "proposta", "padrao um"));
        write(&folder.project, ".codecheck/semgrep/um.yaml", "rules: []");
        write(&folder.project, ".codecheck/semgrep/dois.yml", "rules: []");
        let result = scan(&folder);
        assert_eq!(own_runs(&folder), 0);
        assert_eq!(result.status(), crate::core::Status::Found);
        assert!(!result.blocking());
        assert_eq!(
            result.evidence(),
            [
                "regra do projeto sem lição aprovada, não executada: dois.yml",
                "regra do projeto sem lição aprovada, não executada: um.yaml",
            ]
        );
        write(&folder.project, ".codecheck/memoria.md", &lesson("M-001", "aprovada", "padrao sql-concatenado"));
        write(&folder.project, ".codecheck/semgrep/sql-concatenado.yaml", "rules: []");
        let _ = std::fs::remove_file(folder.project.join(".codecheck/semgrep/um.yaml"));
        let _ = std::fs::remove_file(folder.project.join(".codecheck/semgrep/dois.yml"));
        *folder.project_exit.lock().unwrap() = 1;
        *folder.project_report.lock().unwrap() = Some(own_hit("sql-concatenado", "ERROR"));
        assert_eq!(scan(&folder).evidence(), ["projeto:sql-concatenado A.java:3"]);
        write(&folder.project, ".codecheck/memoria.md", &lesson("M-001", "aprovada", "padrao sumiu"));
        let _ = std::fs::remove_file(folder.project.join(".codecheck/semgrep/sql-concatenado.yaml"));
        let missing = scan(&folder);
        assert_eq!(missing.status(), crate::core::Status::NotRun);
        assert!(missing.detail().contains("sumiu"));
        let _ = std::fs::remove_dir_all(folder.project.join(".codecheck/semgrep"));
        assert_eq!(scan(&folder).status(), crate::core::Status::NotRun);
        let bare = world("sem-memoria");
        assert_eq!(scan(&bare).status(), crate::core::Status::Passed);
        assert_eq!(own_runs(&bare), 0);
        let _ = std::fs::remove_dir_all(&folder.project);
        let _ = std::fs::remove_dir_all(&bare.project);
    }

    #[test]
    fn link_para_fora_do_projeto_nao_conta() {
        let world = world("link");
        let outside = std::env::temp_dir().join(format!("cck-sg-fora-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&outside);
        std::fs::create_dir_all(&outside).unwrap();
        std::fs::write(outside.join("fora.yaml"), "rules: []").unwrap();
        write(&world.project, ".codecheck/memoria.md", &lesson("M-001", "aprovada", "padrao fora"));
        std::fs::create_dir_all(world.project.join(".codecheck/semgrep")).unwrap();
        let link = world.project.join(".codecheck/semgrep/fora.yaml");
        #[cfg(windows)]
        let created = std::os::windows::fs::symlink_file(outside.join("fora.yaml"), &link);
        #[cfg(not(windows))]
        let created = std::os::unix::fs::symlink(outside.join("fora.yaml"), &link);
        if created.is_ok() {
            assert_eq!(scan(&world).status(), crate::core::Status::NotRun);
            assert_eq!(own_runs(&world), 0);
        }
        let _ = std::fs::remove_dir_all(&world.project);
        let _ = std::fs::remove_dir_all(&outside);
    }

    #[test]
    fn juncao_do_windows_para_fora_do_projeto_nao_conta() {
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            let world = world("juncao");
            let outside = std::env::temp_dir().join(format!("cck-sg-juncao-{}", std::process::id()));
            let _ = std::fs::remove_dir_all(&outside);
            std::fs::create_dir_all(&outside).unwrap();
            std::fs::write(outside.join("fora.yaml"), "rules: []").unwrap();
            write(&world.project, ".codecheck/memoria.md", &lesson("M-001", "aprovada", "padrao fora"));
            std::fs::create_dir_all(world.project.join(".codecheck")).unwrap();
            let link = world.project.join(".codecheck/semgrep");
            let line = format!("/c mklink /J \"{}\" \"{}\"", link.display(), outside.display());
            let output = std::process::Command::new("cmd").raw_arg(&line).output().expect("cmd");
            assert!(
                output.status.success(),
                "Não foi possível criar a junção: {}",
                String::from_utf8_lossy(&output.stdout)
            );
            assert_eq!(scan(&world).status(), crate::core::Status::NotRun);
            assert_eq!(own_runs(&world), 0);
            let _ = std::fs::remove_dir_all(&world.project);
            let _ = std::fs::remove_dir_all(&outside);
        }
    }
}
