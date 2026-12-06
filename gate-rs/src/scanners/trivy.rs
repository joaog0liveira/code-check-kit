use std::path::{Path, PathBuf};
use std::time::Duration;

use regex::Regex;
use serde_json::Value;

use crate::core::{CheckResult, Finding, Mode};
use crate::gate::{ScanContext, Scanner};
use crate::process::DockerCommand;
use crate::scanners::coverage;
use crate::scanners::pom;
use crate::scanners::uncovered;
use crate::scanners::{read_report, tail};

const ID: &str = "trivy";
const FINDINGS: i32 = 10;

pub struct TrivyScanner {
    maven_repository: PathBuf,
}

impl TrivyScanner {
    pub fn new() -> Self {
        Self::with_repository(home_maven())
    }

    pub fn with_repository(maven_repository: PathBuf) -> Self {
        Self { maven_repository }
    }
}

impl Default for TrivyScanner {
    fn default() -> Self {
        Self::new()
    }
}

impl Scanner for TrivyScanner {
    fn id(&self) -> &str {
        ID
    }

    fn runs_in(&self, mode: Mode) -> bool {
        mode == Mode::Full
    }

    fn run(&self, ctx: &ScanContext) -> CheckResult {
        match self.execute(ctx) {
            Ok(result) => result,
            Err(error) => CheckResult::not_run(ID, &error.to_string()),
        }
    }
}

impl TrivyScanner {
    fn execute(&self, ctx: &ScanContext) -> std::io::Result<CheckResult> {
        let files = uncovered::project_files(ctx.project_dir, ctx.runner)?;
        if let Some(problem) = coverage::missing_lock(ctx.project_dir, &files)? {
            return Ok(CheckResult::not_run(ID, &problem));
        }
        let report = ctx.out_dir.join("trivy.json");
        let _ = std::fs::remove_file(&report);
        let mut docker = DockerCommand::image(ctx.images.trivy());
        if self.maven_repository.is_dir() {
            docker = docker.read_only(&self.maven_repository, "/root/.m2/repository")?;
        }
        let exit_code = FINDINGS.to_string();
        let outcome = ctx.runner.run(
            &docker
                .read_only(ctx.project_dir, "/src")?
                .writable(ctx.out_dir, "/out")?
                .volume("codecheck-trivy-cache", "/root/.cache/trivy")
                .network(true)
                .args(&[
                    "fs",
                    "--scanners",
                    "vuln,misconfig",
                    "--list-all-pkgs",
                    "--exit-code",
                    &exit_code,
                    "--disable-telemetry",
                    "--skip-version-check",
                    "--skip-dirs",
                    ".codecheck",
                    "--ignorefile=",
                    "--debug",
                    "--format",
                    "json",
                    "--output",
                    "/out/trivy.json",
                    "/src",
                ])
                .build(),
            Duration::from_secs(20 * 60),
            None,
            &[],
        )?;
        if outcome.timed_out {
            return Ok(CheckResult::not_run(ID, "Tempo esgotado."));
        }
        if outcome.exit_code != 0 && outcome.exit_code != FINDINGS {
            return Ok(CheckResult::not_run(
                ID,
                &format!("O Trivy terminou com erro (saída {}). {}", outcome.exit_code, tail(&outcome.stderr)),
            ));
        }
        let Some(json) = read_report(&report).filter(Value::is_object) else {
            return Ok(CheckResult::not_run(ID, "O relatório está ausente ou ilegível."));
        };
        let mut unresolved = Vec::new();
        let repository_error = Regex::new(r#"\[pom\] Repository error\s+err="([^\s"]+)"#).unwrap();
        for found in repository_error.captures_iter(&outcome.stderr) {
            push_unique(&mut unresolved, found.get(1).unwrap().as_str().to_string());
        }
        if !unresolved.is_empty() {
            return Ok(CheckResult::not_run(ID, &format!("Dependências que não puderam ser resolvidas: {}", unresolved.join(", "))));
        }
        let results = json.get("Results").cloned().unwrap_or(Value::Array(vec![]));
        let poms: Vec<_> = files.iter().filter(|file| file.file_name().and_then(|name| name.to_str()) == Some("pom.xml")).cloned().collect();
        let declared = pom::declared(ctx.project_dir, &poms)?;
        if let Some(gap) = uncovered(&declared.required, &results) {
            return Ok(CheckResult::not_run(ID, &gap));
        }
        let checked = coverage::check(ctx.project_dir, &files, &results)?;
        if !checked.missing.is_empty() {
            return Ok(CheckResult::not_run(ID, &checked.missing.join(" ")));
        }
        let items = results.as_array().cloned().unwrap_or_default();
        if items.is_empty() {
            return Ok(CheckResult::not_run(ID, "Nada foi analisado: nenhum manifesto de dependências nem infraestrutura."));
        }
        let mut blocking = Vec::new();
        let mut warnings = Vec::new();
        let mut findings = Vec::new();
        for result in &items {
            let target = result.get("Target").and_then(Value::as_str).unwrap_or("?");
            if let Some(vulns) = result.get("Vulnerabilities").and_then(Value::as_array) {
                for item in vulns {
                    let fixed = item.get("FixedVersion").and_then(Value::as_str).unwrap_or("");
                    let id = item.get("VulnerabilityID").and_then(Value::as_str).unwrap_or("");
                    let pkg = item.get("PkgName").and_then(Value::as_str).unwrap_or("");
                    let version = item.get("InstalledVersion").and_then(Value::as_str).unwrap_or("");
                    let suffix = if fixed.is_empty() { format!("(sem correção publicada) {target}") } else { format!("(corrigido em {fixed}) {target}") };
                    add(item, &mut blocking, &mut warnings, &mut findings, id, target, 0, &format!("{id} {pkg}@{version} {suffix}"));
                }
            }
            if let Some(misconfigs) = result.get("Misconfigurations").and_then(Value::as_array) {
                for item in misconfigs {
                    if item.get("Status").and_then(Value::as_str).unwrap_or("FAIL") == "FAIL" {
                        let line = item.pointer("/CauseMetadata/StartLine").and_then(Value::as_i64).unwrap_or(0) as i32;
                        let id = item.get("ID").and_then(Value::as_str).unwrap_or("");
                        let shown = if line > 0 { format!("{id} {target}:{line}") } else { format!("{id} {target}") };
                        add(item, &mut blocking, &mut warnings, &mut findings, id, target, line, &shown);
                    }
                }
            }
        }
        let reported = !blocking.is_empty() || !warnings.is_empty();
        if (outcome.exit_code == FINDINGS) != reported {
            return Ok(CheckResult::not_run(ID, &format!("A saída {} não combina com o relatório.", outcome.exit_code)));
        }
        for (dependency, reason) in declared.skipped {
            warnings.push(format!("dependência não analisada pelo Trivy ({reason}): {dependency}"));
        }
        warnings.extend(checked.warnings);
        blocking.extend(suppressions(ctx.project_dir, &files)?);
        if blocking.is_empty() && warnings.is_empty() {
            return Ok(CheckResult::passed(ID, 0));
        }
        let mut evidence = blocking.clone();
        evidence.extend(warnings.iter().cloned());
        Ok(CheckResult::found_with(ID, !blocking.is_empty(), warnings.len() as i32, evidence, findings))
    }
}

fn add(item: &Value, blocking: &mut Vec<String>, warnings: &mut Vec<String>, findings: &mut Vec<Finding>, rule: &str, file: &str, number: i32, line: &str) {
    let severity = item.get("Severity").and_then(Value::as_str).unwrap_or("");
    if severity == "HIGH" || severity == "CRITICAL" {
        blocking.push(line.to_string());
        findings.push(Finding { rule: rule.to_string(), file: file.to_string(), line: number, blocking: true, message: line.to_string() });
    } else {
        warnings.push(line.to_string());
    }
}

fn uncovered(declared: &[String], results: &Value) -> Option<String> {
    let mut resolved = Vec::new();
    let mut missing = Vec::new();
    if let Some(items) = results.as_array() {
        for result in items {
            if result.get("Type").and_then(Value::as_str) == Some("pom") {
                if let Some(packages) = result.get("Packages").and_then(Value::as_array) {
                    for item in packages {
                        let name = item.get("Name").and_then(Value::as_str).unwrap_or("").to_string();
                        if item.get("Version").and_then(Value::as_str).unwrap_or("").is_empty() {
                            push_unique(&mut missing, name);
                        } else {
                            push_unique(&mut resolved, name);
                        }
                    }
                }
            }
        }
    }
    for name in declared {
        if !resolved.iter().any(|item| item == name) {
            push_unique(&mut missing, name.clone());
        }
    }
    if missing.is_empty() { None } else { Some(format!("Dependências sem versão resolvida, portanto não analisadas: {}", missing.join(", "))) }
}

fn suppressions(root: &Path, files: &[PathBuf]) -> std::io::Result<Vec<String>> {
    let pattern = Regex::new(r"(#|//|/\*)\s*(trivy|tfsec):ignore:").unwrap();
    let mut found = Vec::new();
    for file in files {
        let name = file.file_name().and_then(|name| name.to_str()).unwrap_or("");
        if !is_infrastructure(name) {
            continue;
        }
        let absolute = root.join(file);
        if !absolute.is_file() || absolute.metadata().map(|meta| meta.len() > 1_000_000).unwrap_or(true) {
            continue;
        }
        let text = String::from_utf8_lossy(&std::fs::read(&absolute)?).into_owned();
        for (index, line) in text.lines().enumerate() {
            if pattern.is_match(line) {
                found.push(format!("supressão não aceita {}:{}", show(file), index + 1));
            }
        }
    }
    Ok(found)
}

fn is_infrastructure(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    lower.contains("dockerfile") || lower == "containerfile" || lower.ends_with(".tf") || lower.ends_with(".hcl") || lower.ends_with(".yaml") || lower.ends_with(".yml")
}

fn show(file: &Path) -> String {
    file.components().map(|component| component.as_os_str().to_string_lossy().to_string()).collect::<Vec<_>>().join("/")
}

fn push_unique(list: &mut Vec<String>, value: String) {
    if !list.iter().any(|item| item == &value) {
        list.push(value);
    }
}

fn home_maven() -> PathBuf {
    let home = std::env::var_os("USERPROFILE").or_else(|| std::env::var_os("HOME")).unwrap_or_default();
    PathBuf::from(home).join(".m2").join("repository")
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::{Config, Images};
    use crate::process::{CommandRunner, ProcessOutcome};
    use std::sync::Mutex;

    const POM: &str = "<project><groupId>ex</groupId><artifactId>app</artifactId><version>1</version>\
        <dependencyManagement><dependencies>\
        <dependency><groupId>g</groupId><artifactId>gerida-de-teste</artifactId><version>1</version><scope>test</scope></dependency>\
        </dependencies></dependencyManagement>\
        <dependencies>\
        <dependency><groupId>g</groupId><artifactId>lib</artifactId></dependency>\
        <dependency><groupId>g</groupId><artifactId>so-de-teste</artifactId><scope>test</scope></dependency>\
        <dependency><groupId>g</groupId><artifactId>gerida-de-teste</artifactId></dependency>\
        <dependency><groupId>${project.groupId}</groupId><artifactId>modulo</artifactId></dependency>\
        </dependencies></project>";
    const MODULE: &str = "<project><parent><groupId>ex</groupId><artifactId>app</artifactId><version>1</version></parent><artifactId>modulo</artifactId></project>";
    const LIB: &str = r#"{"Name":"g:lib","Version":"1.0"}"#;

    struct World {
        project: PathBuf,
        exit_code: Mutex<i32>,
        report: Mutex<Option<String>>,
        stderr: Mutex<String>,
        commands: Mutex<Vec<Vec<String>>>,
    }

    impl CommandRunner for World {
        fn run(&self, command: &[String], _: Duration, _: Option<&Path>, _: &[(String, String)]) -> std::io::Result<ProcessOutcome> {
            self.commands.lock().unwrap().push(command.to_vec());
            if let Some(body) = self.report.lock().unwrap().clone() {
                std::fs::write(self.project.join(".codecheck/out/trivy.json"), body)?;
            }
            Ok(ProcessOutcome { exit_code: *self.exit_code.lock().unwrap(), timed_out: false, stdout: String::new(), stderr: self.stderr.lock().unwrap().clone() })
        }
    }

    fn world(name: &str) -> World {
        let project = std::env::temp_dir().join(format!("cck-trivy-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&project);
        std::fs::create_dir_all(project.join(".codecheck/out")).unwrap();
        World { project, exit_code: Mutex::new(0), report: Mutex::new(None), stderr: Mutex::new(String::new()), commands: Mutex::new(vec![]) }
    }

    fn write(project: &Path, file: &str, content: &str) {
        let target = project.join(file);
        std::fs::create_dir_all(target.parent().unwrap()).unwrap();
        std::fs::write(target, content).unwrap();
    }

    fn report(packages: &str, vulnerabilities: &str) -> String {
        format!(r#"{{"Results":[{{"Target":"pom.xml","Class":"lang-pkgs","Type":"pom","Packages":[{packages}],"Vulnerabilities":[{vulnerabilities}]}}]}}"#)
    }

    fn vulnerability(severity: &str) -> String {
        format!(r#"{{"VulnerabilityID":"CVE-1","PkgName":"g:lib","InstalledVersion":"1.0","FixedVersion":"1.1","Severity":"{severity}"}}"#)
    }

    fn scan(world: &World) -> CheckResult {
        scan_with(world, &TrivyScanner::new())
    }

    fn scan_with(world: &World, scanner: &TrivyScanner) -> CheckResult {
        let images = Images::load().unwrap();
        let config = Config::defaults();
        let rules = std::env::temp_dir();
        let out = world.project.join(".codecheck/out");
        let ctx = ScanContext { project_dir: &world.project, out_dir: &out, rules_dir: &rules, mode: Mode::Full, images: &images, runner: world, config: &config };
        scanner.run(&ctx)
    }

    fn maven(world: &World) {
        write(&world.project, "pom.xml", POM);
        write(&world.project, "modulo/pom.xml", MODULE);
    }

    #[test]
    fn roda_so_no_modo_completo() {
        assert!(!TrivyScanner::new().runs_in(Mode::Quick));
        assert!(TrivyScanner::new().runs_in(Mode::Full));
        assert!(!TrivyScanner::new().runs_in(Mode::Staged));
        assert_eq!(TrivyScanner::new().id(), "trivy");
    }

    #[test]
    fn limpo_passa_e_severidade_alta_barra_media_so_avisa() {
        let world = world("limpo");
        maven(&world);
        *world.report.lock().unwrap() = Some(report(LIB, ""));
        assert_eq!(scan(&world).status(), crate::core::Status::Passed);
        *world.exit_code.lock().unwrap() = 10;
        *world.report.lock().unwrap() = Some(report(LIB, &vulnerability("HIGH")));
        let high = scan(&world);
        assert!(high.blocking());
        assert_eq!(high.evidence(), ["CVE-1 g:lib@1.0 (corrigido em 1.1) pom.xml"]);
        assert_eq!(high.findings(), &[Finding { rule: "CVE-1".into(), file: "pom.xml".into(), line: 0, blocking: true, message: "CVE-1 g:lib@1.0 (corrigido em 1.1) pom.xml".into() }]);
        *world.report.lock().unwrap() = Some(report(LIB, &vulnerability("MEDIUM")));
        let medium = scan(&world);
        assert_eq!(medium.status(), crate::core::Status::Found);
        assert!(!medium.blocking());
        assert_eq!(medium.warnings(), 1);
        assert!(medium.findings().is_empty());
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn configuracao_supressao_e_lacunas_nao_contam_ou_barram() {
        let world = world("config");
        write(&world.project, "Dockerfile", "FROM x\nUSER root\n");
        *world.exit_code.lock().unwrap() = 10;
        *world.report.lock().unwrap() = Some(r#"{"Results":[{"Target":"Dockerfile","Class":"config","Misconfigurations":[{"ID":"DS-0002","Severity":"HIGH","Status":"FAIL","CauseMetadata":{"StartLine":2}}]}]}"#.into());
        let result = scan(&world);
        assert!(result.blocking());
        assert_eq!(result.evidence(), ["DS-0002 Dockerfile:2"]);
        maven(&world);
        write(&world.project, "Dockerfile", "FROM x\n#trivy:ignore:DS-0002\nUSER root\n");
        *world.exit_code.lock().unwrap() = 0;
        *world.report.lock().unwrap() = Some(report(LIB, ""));
        let suppressed = scan(&world);
        assert!(suppressed.blocking());
        assert_eq!(suppressed.evidence(), ["supressão não aceita Dockerfile:2"]);
        *world.report.lock().unwrap() = Some(report("", ""));
        assert!(scan(&world).detail().contains("g:lib"));
        *world.report.lock().unwrap() = Some(report(r#"{"Name":"g:lib"}"#, ""));
        assert!(scan(&world).detail().contains("g:lib"));
        *world.report.lock().unwrap() = Some(report(&format!("{LIB},{{\"Name\":\"g:indireta\"}}"), ""));
        assert!(scan(&world).detail().contains("g:indireta"));
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn provided_opcional_cache_e_repositorio() {
        let world = world("provided");
        write(&world.project, "pom.xml", "<project><groupId>ex</groupId><artifactId>app</artifactId><version>1</version><dependencies>\
            <dependency><groupId>g</groupId><artifactId>lib</artifactId></dependency>\
            <dependency><groupId>g</groupId><artifactId>servidor</artifactId><scope>provided</scope></dependency>\
            <dependency><groupId>g</groupId><artifactId>extra</artifactId><optional>true</optional></dependency>\
            </dependencies></project>");
        *world.report.lock().unwrap() = Some(report(LIB, ""));
        let result = scan(&world);
        assert_eq!(result.status(), crate::core::Status::Found);
        assert!(!result.blocking());
        assert_eq!(result.warnings(), 2);
        assert_eq!(result.evidence(), ["dependência não analisada pelo Trivy (provided): g:servidor", "dependência não analisada pelo Trivy (optional): g:extra"]);
        let cache = std::env::temp_dir().join(format!("cck-m2-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&cache);
        std::fs::create_dir_all(&cache).unwrap();
        *world.exit_code.lock().unwrap() = 1;
        *world.report.lock().unwrap() = None;
        scan_with(&world, &TrivyScanner::with_repository(cache.clone()));
        let command = world.commands.lock().unwrap().last().unwrap().clone();
        let absolute = std::path::absolute(&cache).unwrap();
        assert!(command.iter().any(|part| part.contains(&format!("source={},target=/root/.m2/repository,readonly", absolute.display()))));
        scan_with(&world, &TrivyScanner::with_repository(cache.join("nao-existe")));
        let command = world.commands.lock().unwrap().last().unwrap().clone();
        assert!(command.iter().all(|part| !part.contains("/root/.m2")));
        *world.exit_code.lock().unwrap() = 0;
        *world.report.lock().unwrap() = Some(report(LIB, ""));
        *world.stderr.lock().unwrap() = "x DEBUG [pom] Repository error err=\"g:sumiu:2 was not found in local/remote repositories\"\n".into();
        assert!(scan(&world).detail().contains("g:sumiu:2"));
        let _ = std::fs::remove_dir_all(&world.project);
        let _ = std::fs::remove_dir_all(&cache);
    }

    #[test]
    fn lockfiles_manifestos_e_relatorio_invalido() {
        let world = world("locks");
        write(&world.project, "build.gradle.kts", "");
        *world.report.lock().unwrap() = Some(r#"{"Results":[]}"#.into());
        assert!(scan(&world).detail().contains("gradle.lockfile"));
        let _ = std::fs::remove_dir_all(&world.project);
        std::fs::create_dir_all(world.project.join(".codecheck/out")).unwrap();
        write(&world.project, "web/package.json", r#"{"dependencies":{"a":"1"}}"#);
        write(&world.project, "package-lock.json", "{}");
        assert!(scan(&world).detail().contains("web/package.json"));
        let _ = std::fs::remove_dir_all(&world.project);
        std::fs::create_dir_all(world.project.join(".codecheck/out")).unwrap();
        write(&world.project, "package.json", r#"{"workspaces":["pacotes/*"]}"#);
        write(&world.project, "yarn.lock", "");
        write(&world.project, "pacotes/a/package.json", r#"{"dependencies":{"a":"1"}}"#);
        write(&world.project, "solto/package.json", r#"{"name":"sem-dependencias"}"#);
        write(&world.project, "outro/package.json", r#"{"dependencies":{"a":"1"}}"#);
        write(&world.project, "outro/pnpm-lock.yaml", "");
        *world.report.lock().unwrap() = Some(r#"{"Results":[{"Target":"yarn.lock","Packages":[{"Name":"a","Version":"1"}]},{"Target":"outro/pnpm-lock.yaml","Packages":[{"Name":"a","Version":"1"}]}]}"#.into());
        assert_eq!(scan(&world).status(), crate::core::Status::Passed);
        *world.report.lock().unwrap() = Some(r#"{"Results":[{"Target":"Dockerfile","Class":"config"}]}"#.into());
        assert!(scan(&world).detail().contains("yarn.lock"));
        let _ = std::fs::remove_dir_all(&world.project);
        std::fs::create_dir_all(world.project.join(".codecheck/out")).unwrap();
        write(&world.project, "api/Api.csproj", r#"<Project><ItemGroup><PackageReference Include="a" /></ItemGroup></Project>"#);
        write(&world.project, "Dockerfile", "FROM x\n");
        assert!(scan(&world).detail().contains("api/Api.csproj"));
        let _ = std::fs::remove_dir_all(&world.project);
        std::fs::create_dir_all(world.project.join(".codecheck/out")).unwrap();
        write(&world.project, "requirements-dev.txt", "pytest==8\n");
        *world.report.lock().unwrap() = Some(r#"{"Results":[{"Target":"Dockerfile","Class":"config"}]}"#.into());
        let dev = scan(&world);
        assert_eq!(dev.status(), crate::core::Status::Found);
        assert!(!dev.blocking());
        assert!(dev.evidence().iter().any(|line| line.contains("requirements-dev.txt")));
        let _ = std::fs::remove_dir_all(&world.project);
        std::fs::create_dir_all(world.project.join(".codecheck/out")).unwrap();
        write(&world.project, "README.md", "x");
        *world.report.lock().unwrap() = Some("{}".into());
        assert!(scan(&world).detail().contains("Nada foi analisado"));
        maven(&world);
        *world.exit_code.lock().unwrap() = 1;
        *world.report.lock().unwrap() = Some(report(LIB, ""));
        assert!(scan(&world).detail().contains("saída 1"));
        *world.exit_code.lock().unwrap() = 10;
        assert!(scan(&world).detail().contains("saída 10"));
        *world.exit_code.lock().unwrap() = 0;
        *world.report.lock().unwrap() = Some(report(LIB, &vulnerability("HIGH")));
        assert!(scan(&world).detail().contains("saída 0"));
        *world.report.lock().unwrap() = None;
        assert!(scan(&world).detail().contains("relatório"));
        write(&world.project, "pom.xml", "<!DOCTYPE project [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><project>&x;</project>");
        *world.exit_code.lock().unwrap() = 0;
        *world.report.lock().unwrap() = Some(report(LIB, ""));
        assert!(scan(&world).detail().contains("pom.xml"));
        let _ = std::fs::remove_dir_all(&world.project);
    }
}
