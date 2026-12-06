use std::cell::RefCell;
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::time::{Duration, SystemTime};

use serde_json::Value;

use crate::config::Suite;
use crate::gate::ScanContext;
use crate::project_checks::junit::{self, TestCaseResult};

pub struct Execution {
    pub failure: Option<String>,
    pub exit_code: i32,
    pub cases: Vec<TestCaseResult>,
    pub unproven: Vec<String>,
}

pub struct TestRun {
    cached: RefCell<Option<Execution>>,
}

impl TestRun {
    pub fn new() -> Self {
        Self { cached: RefCell::new(None) }
    }

    pub fn execute(&self, ctx: &ScanContext) -> Execution {
        if self.cached.borrow().is_none() {
            *self.cached.borrow_mut() = Some(run(ctx));
        }
        self.cached.borrow().as_ref().unwrap().clone()
    }
}

impl Clone for Execution {
    fn clone(&self) -> Self {
        Self {
            failure: self.failure.clone(),
            exit_code: self.exit_code,
            cases: self.cases.clone(),
            unproven: self.unproven.clone(),
        }
    }
}

fn clear_evidence(ctx: &ScanContext) {
    let Ok(entries) = std::fs::read_dir(ctx.out_dir) else {
        return;
    };
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        if name.ends_with(".jsonl") && (name.starts_with("testes-") || name.starts_with("padroes-") || name.starts_with("consultas-")) {
            let _ = std::fs::remove_file(entry.path());
        }
    }
}

pub fn evidence(ctx: &ScanContext, prefix: &str) -> std::io::Result<Vec<Value>> {
    let mut lines = Vec::new();
    let mut files: Vec<_> = std::fs::read_dir(ctx.out_dir)?.collect::<Result<Vec<_>, _>>()?;
    files.sort_by_key(|entry| entry.file_name());
    for entry in files {
        let name = entry.file_name().to_string_lossy().to_string();
        if !(name.starts_with(&format!("{prefix}-")) && name.ends_with(".jsonl")) {
            continue;
        }
        let text = std::fs::read(entry.path())?;
        let text = String::from_utf8(text).map_err(|_| std::io::Error::other("UTF-8"))?;
        for line in text.lines() {
            if !line.trim().is_empty() {
                lines.push(serde_json::from_str(line).map_err(|error| std::io::Error::other(error.to_string()))?);
            }
        }
    }
    Ok(lines)
}

fn run(ctx: &ScanContext) -> Execution {
    let configured = ctx.config.suites();
    let default = Suite { name: "projeto".into(), folder: String::new(), command: Vec::new(), reports: Vec::new() };
    let suites: Vec<&Suite> = if configured.is_empty() { vec![&default] } else { configured.iter().collect() };
    clear_evidence(ctx);
    let mut failures = Vec::new();
    let mut cases = Vec::new();
    let mut unproven = Vec::new();
    let mut log = String::new();
    let mut exit_code = 0;
    for suite in &suites {
        let label = if suites.len() == 1 { String::new() } else { format!("Suíte {}: ", suite.name) };
        match run_suite(ctx, suite, &label, suites.len(), &mut log, &mut exit_code, &mut cases) {
            Ok(Some(problem)) => unproven.push(format!("Suíte {}: {problem}", suite.name)),
            Ok(None) => {}
            Err(problem) => failures.push(problem),
        }
    }
    if failures.is_empty() {
        Execution { failure: None, exit_code, cases, unproven }
    } else {
        Execution { failure: Some(failures.join(" ")), exit_code: -1, cases: Vec::new(), unproven: Vec::new() }
    }
}

fn run_suite(
    ctx: &ScanContext,
    suite: &Suite,
    label: &str,
    suite_count: usize,
    log: &mut String,
    exit_code: &mut i32,
    cases: &mut Vec<TestCaseResult>,
) -> Result<Option<String>, String> {
    let folder = ctx.project_dir.join(&suite.folder);
    if !folder.is_dir() || !inside(&folder, ctx.project_dir) {
        return Err(format!("Suíte {}: a pasta '{}' não existe dentro do projeto.", suite.name, suite.folder));
    }
    let command = command_of(&folder, &suite.command);
    if command.is_empty() {
        return Err(format!("{label}Não há pom.xml nem build.gradle: informe 'testes.comando' no config.json."));
    }
    let before = snapshot(&folder, &suite.reports).map_err(|error| format!("{label}Não foi possível executar os testes: {error}"))?;
    let proven = executed_by_library(ctx).map_err(|error| format!("{label}Não foi possível executar os testes: {error}"))?;
    let outcome = ctx.runner.run(&command, Duration::from_secs(30 * 60), Some(&folder), &[
        ("CODECHECK_OUT".into(), ctx.out_dir.display().to_string()),
        ("CODECHECK_CONGELAR".into(), "0".into()),
    ]).map_err(|error| format!("{label}Não foi possível executar os testes: {error}"))?;
    if !label.is_empty() {
        log.push_str(&format!("=== {} ===\n", suite.name));
    }
    log.push_str(&outcome.stdout);
    log.push_str(&outcome.stderr);
    let _ = std::fs::write(ctx.out_dir.join("testes.log"), log.as_str());
    if outcome.timed_out {
        return Err(format!("{label}Os testes passaram de 30 minutos e foram interrompidos."));
    }
    if *exit_code == 0 {
        *exit_code = outcome.exit_code;
    }
    if !suite.reports.is_empty() {
        let after = snapshot(&folder, &suite.reports).map_err(|error| format!("{label}Não foi possível executar os testes: {error}"))?;
        return Ok(read_reports(&changed(&before, &after), cases));
    }
    if suite_count > 1 && executed_by_library(ctx).unwrap_or(proven) == proven {
        return Ok(Some("nenhum teste foi comprovado pela biblioteca do kit; configure 'relatorios' se ela não for Java.".into()));
    }
    Ok(None)
}

fn inside(folder: &Path, project: &Path) -> bool {
    match (std::fs::canonicalize(folder), std::fs::canonicalize(project)) {
        (Ok(folder), Ok(project)) => folder.starts_with(project),
        _ => false,
    }
}

fn read_reports(reports: &[PathBuf], cases: &mut Vec<TestCaseResult>) -> Option<String> {
    if reports.is_empty() {
        return Some("nenhum relatório novo apareceu: confira o comando e o padrão em 'relatorios'.".into());
    }
    let mut read = Vec::new();
    for report in reports {
        match junit::read(report) {
            Ok(found) => read.extend(found),
            Err(error) => return Some(error.to_string()),
        }
    }
    let skipped = read.iter().all(|result| result.status == "pulado");
    cases.extend(read);
    if skipped { Some("nenhum teste foi executado, segundo os relatórios.".into()) } else { None }
}

fn executed_by_library(ctx: &ScanContext) -> std::io::Result<i64> {
    Ok(evidence(ctx, "testes")?.iter().map(|line| line.get("executados").and_then(Value::as_i64).unwrap_or(0)).sum())
}

fn command_of(project: &Path, configured: &[String]) -> Vec<String> {
    let mut command = if configured.is_empty() { standard(project) } else { configured.to_vec() };
    if let Some(first) = command.first_mut() {
        *first = executable(project, first);
    }
    command
}

fn standard(project: &Path) -> Vec<String> {
    if project.join("pom.xml").exists() {
        let tool = if project.join("mvnw").exists() { "mvnw" } else { "mvn" };
        return vec![tool.into(), "-B".into(), "verify".into()];
    }
    if project.join("build.gradle").exists() || project.join("build.gradle.kts").exists() {
        let tool = if project.join("gradlew").exists() { "gradlew" } else { "gradle" };
        return vec![tool.into(), "test".into(), "--rerun-tasks".into(), "--no-daemon".into()];
    }
    Vec::new()
}

fn executable(project: &Path, name: &str) -> String {
    let names: Vec<String> = if cfg!(windows) {
        vec![format!("{name}.cmd"), format!("{name}.bat"), format!("{name}.exe"), name.to_string()]
    } else {
        vec![name.to_string()]
    };
    let mut folders = vec![project.to_path_buf()];
    if cfg!(windows) {
        if let Some(path) = std::env::var_os("Path").or_else(|| std::env::var_os("PATH")) {
            for folder in path.to_string_lossy().split(';') {
                if !folder.trim().is_empty() && !folder.contains('"') {
                    folders.push(PathBuf::from(folder));
                }
            }
        }
    }
    for folder in folders {
        for candidate in &names {
            let file = folder.join(candidate);
            if file.is_file() {
                return std::path::absolute(&file).unwrap_or(file).display().to_string();
            }
        }
    }
    name.to_string()
}

#[derive(Clone, PartialEq, Eq)]
struct Stamp {
    modified: Option<SystemTime>,
    size: u64,
}

fn snapshot(base: &Path, patterns: &[String]) -> std::io::Result<BTreeMap<PathBuf, Stamp>> {
    let mut found = BTreeMap::new();
    if patterns.is_empty() || !base.is_dir() {
        return Ok(found);
    }
    walk(base, base, patterns, &mut found)?;
    Ok(found)
}

fn walk(base: &Path, dir: &Path, patterns: &[String], found: &mut BTreeMap<PathBuf, Stamp>) -> std::io::Result<()> {
    for entry in std::fs::read_dir(dir)? {
        let entry = match entry {
            Ok(entry) => entry,
            Err(_) => continue,
        };
        let path = entry.path();
        let meta = match std::fs::symlink_metadata(&path) {
            Ok(meta) => meta,
            Err(_) => continue,
        };
        if meta.file_type().is_symlink() || reparse(&meta) {
            continue;
        }
        if meta.is_dir() {
            let name = path.file_name().map(|name| name.to_string_lossy().to_string()).unwrap_or_default();
            if path != base && (name == ".git" || name == "node_modules") {
                continue;
            }
            let _ = walk(base, &path, patterns, found);
        } else if meta.is_file() {
            if let Ok(relative) = path.strip_prefix(base) {
                if patterns.iter().any(|pattern| matches_glob(pattern, &portable(relative))) {
                    found.insert(path, Stamp { modified: meta.modified().ok(), size: meta.len() });
                }
            }
        }
    }
    Ok(())
}

fn matches_glob(pattern: &str, path: &str) -> bool {
    glob_regex(pattern).is_match(path) || pattern.strip_prefix("**/").is_some_and(|rest| glob_regex(rest).is_match(path))
}

fn glob_regex(pattern: &str) -> regex::Regex {
    let mut expression = String::from("^");
    let chars: Vec<char> = pattern.chars().collect();
    let mut index = 0;
    while index < chars.len() {
        if chars[index] == '*' && chars.get(index + 1) == Some(&'*') {
            index += 2;
            if chars.get(index) == Some(&'/') {
                index += 1;
                expression.push_str(".*/");
            } else {
                expression.push_str(".*");
            }
        } else if chars[index] == '*' {
            expression.push_str("[^/]*");
            index += 1;
        } else if chars[index] == '?' {
            expression.push_str("[^/]");
            index += 1;
        } else {
            expression.push_str(&regex::escape(&chars[index].to_string()));
            index += 1;
        }
    }
    expression.push('$');
    regex::Regex::new(&expression).unwrap()
}

fn changed(before: &BTreeMap<PathBuf, Stamp>, after: &BTreeMap<PathBuf, Stamp>) -> Vec<PathBuf> {
    after.iter().filter(|(path, stamp)| before.get(*path) != Some(*stamp)).map(|(path, _)| path.clone()).collect()
}

fn portable(path: &Path) -> String {
    path.components().map(|component| component.as_os_str().to_string_lossy().to_string()).collect::<Vec<_>>().join("/")
}

fn reparse(meta: &std::fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        meta.file_attributes() & 0x400 != 0
    }
    #[cfg(not(windows))]
    {
        let _ = meta;
        false
    }
}
