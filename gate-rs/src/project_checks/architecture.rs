use std::path::{Path, PathBuf};

use serde_json::Value;

use crate::config::Config;
use crate::core::{CheckResult, Finding, Mode};
use crate::gate::{ScanContext, Scanner};
use crate::project_checks::commands::{self, TestRun};
use crate::scanners::project_files;

const ID: &str = "padroes";
const RULES: &[&str] = &[
    "endpoint-sem-autorizacao",
    "entidade-no-controller",
    "controller-acessa-repository",
    "injecao-por-campo",
    "anotacao-ignorada-pelo-proxy",
    "chamada-interna-ignora-proxy",
    "instancia-com-new",
];

pub struct ArchitectureScanner<'a> {
    tests: &'a TestRun,
}

impl<'a> ArchitectureScanner<'a> {
    pub fn new(tests: &'a TestRun) -> Self {
        Self { tests }
    }
}

impl Scanner for ArchitectureScanner<'_> {
    fn id(&self) -> &str { ID }
    fn runs_in(&self, mode: Mode) -> bool { mode == Mode::Full }

    fn run(&self, ctx: &ScanContext) -> CheckResult {
        let execution = self.tests.execute(ctx);
        if let Some(failure) = execution.failure {
            return CheckResult::not_run(ID, &failure);
        }
        let lines = match commands::evidence(ctx, "padroes") {
            Ok(lines) => lines,
            Err(error) => return CheckResult::not_run(ID, &format!("Evidência de padrões ilegível: {error}")),
        };
        let mut evaluated = Vec::new();
        let mut violations = Vec::new();
        let mut findings = Vec::new();
        let mut problems = Vec::new();
        let mut covered = Vec::new();
        for line in &lines {
            let id = text(line, "regra");
            if !RULES.contains(&id.as_str()) {
                return CheckResult::not_run(ID, &format!("Evidência com regra desconhecida: '{id}'."));
            }
            if let Some(modules) = line.get("modulos").and_then(Value::as_array) {
                for module in modules {
                    covered.push(real(&PathBuf::from(module.as_str().unwrap_or(""))));
                }
            }
            if line.get("congelado").and_then(Value::as_bool).unwrap_or(false) && !ctx.config.freeze() {
                problems.push(format!("{id} foi avaliada com congelamento que a configuração da raiz não liga"));
            }
            match text(line, "situacao").as_str() {
                "passou" => push_unique(&mut evaluated, id),
                "falhou" => {
                    push_unique(&mut evaluated, id.clone());
                    let items = line.get("violacoes").and_then(Value::as_array).cloned().unwrap_or_default();
                    if items.is_empty() {
                        let text = format!("{id}: falhou");
                        push_unique(&mut violations, text.clone());
                        findings.push(Finding { rule: id, file: "falhou".into(), line: 0, blocking: true, message: text });
                    } else {
                        for violation in items {
                            let body = violation.as_str().unwrap_or("").to_string();
                            let text = format!("{id}: {body}");
                            push_unique(&mut violations, text.clone());
                            findings.push(Finding { rule: id.clone(), file: body, line: 0, blocking: true, message: text });
                        }
                    }
                }
                "desligada" => {
                    if ctx.config.disabled_rules().contains_key(&id) {
                        push_unique(&mut evaluated, id);
                    } else {
                        problems.push(format!("{id} foi desligada fora da configuração da raiz"));
                    }
                }
                _ => problems.push(format!("{id} não analisou nenhuma classe: confira os pacotes")),
            }
        }
        let missing: Vec<_> = RULES.iter().filter(|rule| !evaluated.iter().any(|seen| seen == *rule)).copied().collect();
        if !missing.is_empty() {
            problems.push(format!("sem resultado: {}. O projeto precisa de uma classe que estenda CodeCheckArchitectureTest", missing.join(", ")));
        }
        let modules = match modules(ctx) {
            Ok(modules) => modules,
            Err(error) => return CheckResult::not_run(ID, &error.to_string()),
        };
        let unread: Vec<_> = modules.iter().filter(|(path, _)| !covered.iter().any(|item| item == path)).map(|(_, name)| name.clone()).collect();
        if missing.is_empty() && !unread.is_empty() {
            problems.push(format!("módulos com código que nenhuma regra analisou: {}. Cada um precisa ser alcançado por uma classe de arquitetura", unread.join(", ")));
        }
        if !problems.is_empty() {
            let seen = if violations.is_empty() { String::new() } else { format!(" Violações já vistas: {}.", violations.join("; ")) };
            return CheckResult::not_run(ID, &format!("{}.{seen}", problems.join("; ")));
        }
        if !violations.is_empty() {
            return CheckResult::found_with(ID, true, 0, violations, findings);
        }
        CheckResult::passed_with_detail(ID, &notes(ctx.config))
    }
}

fn modules(ctx: &ScanContext) -> std::io::Result<Vec<(PathBuf, String)>> {
    let mut modules = Vec::new();
    for file in project_files(ctx.project_dir, ctx.runner)? {
        let path = file.to_string_lossy().replace('\\', "/");
        let marked = format!("/{path}");
        let Some(source) = marked.find("/src/main/java/") else { continue };
        if path.ends_with(".java") && !path.ends_with("-info.java") {
            let name = if source == 0 { String::new() } else { path[..source - 1].to_string() };
            let real_path = real(&ctx.project_dir.join(&name));
            if !modules.iter().any(|(path, _)| path == &real_path) {
                modules.push((real_path, if name.is_empty() { "(raiz)".into() } else { name }));
            }
        }
    }
    Ok(modules)
}

fn notes(config: &Config) -> String {
    let mut disabled: Vec<_> = config.disabled_rules().iter().map(|(rule, reason)| format!("Desligada: {rule} ({reason})")).collect();
    disabled.sort();
    let frozen = if config.freeze() { "Violações antigas congeladas são aceitas." } else { "" };
    format!("{}\n{frozen}", disabled.join("\n")).trim().to_string()
}

fn real(path: &Path) -> PathBuf {
    std::fs::canonicalize(path).unwrap_or_else(|_| std::path::absolute(path).unwrap_or_else(|_| path.to_path_buf()))
}

fn text(value: &Value, key: &str) -> String {
    value.get(key).and_then(Value::as_str).unwrap_or("").to_string()
}

fn push_unique(list: &mut Vec<String>, value: String) {
    if !list.iter().any(|item| item == &value) {
        list.push(value);
    }
}
