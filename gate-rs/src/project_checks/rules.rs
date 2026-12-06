use regex::Regex;

use crate::core::{CheckResult, Mode};
use crate::gate::{ScanContext, Scanner};
use crate::project_checks::commands::{self, TestRun};
use crate::project_checks::junit::TestCaseResult;
use crate::project_checks::rulebook::{self, TestRef};

const ID: &str = "regras";

pub struct RulesScanner<'a> {
    tests: &'a TestRun,
}

impl<'a> RulesScanner<'a> {
    pub fn new(tests: &'a TestRun) -> Self {
        Self { tests }
    }
}

impl Scanner for RulesScanner<'_> {
    fn id(&self) -> &str { ID }
    fn runs_in(&self, mode: Mode) -> bool { mode == Mode::Full }

    fn run(&self, ctx: &ScanContext) -> CheckResult {
        let book = match rulebook::read(ctx.project_dir) {
            Ok(book) => book,
            Err(error) => return CheckResult::not_run(ID, &error.to_string()),
        };
        let Some(book) = book else {
            return CheckResult::not_run(ID, "Falta .codecheck/regras.md: escreva as regras do projeto ou declare 'regras' em naoSeAplica.");
        };
        let confirmed: Vec<_> = book.iter().filter(|rule| rule.confirmed).cloned().collect();
        let pending = book.iter().filter(|rule| !rule.confirmed).map(|rule| rule.id.as_str()).collect::<Vec<_>>().join(", ");
        let mut blocking = Vec::new();
        let mut warnings = Vec::new();
        if confirmed.is_empty() {
            warnings.push("nenhuma regra confirmada".into());
        }
        let mut results = Vec::new();
        let mut unproven = Vec::new();
        if confirmed.iter().any(|rule| !rule.tests.is_empty()) {
            let execution = self.tests.execute(ctx);
            if let Some(failure) = execution.failure {
                return CheckResult::not_run(ID, &failure);
            }
            unproven = execution.unproven;
            results.extend(execution.cases);
            match recorded(ctx) {
                Ok(lines) => results.extend(lines),
                Err(error) => return CheckResult::not_run(ID, &format!("Evidência de testes ilegível: {error}")),
            }
        }
        let mut proven = 0;
        let mut failed = false;
        for rule in &confirmed {
            let name = format!("{} ({}): ", rule.id, rule.title);
            if rule.tests.is_empty() {
                warnings.push(format!("{name}confirmada sem teste"));
                continue;
            }
            let before = blocking.len();
            for test in &rule.tests {
                let statuses: Vec<_> = results.iter().filter(|result| matches(test, result)).map(|result| result.status.clone()).collect();
                if statuses.iter().any(|status| status == "falhou") {
                    failed = true;
                    blocking.push(format!("{name}{test} falhou"));
                } else if statuses.is_empty() {
                    blocking.push(format!("{name}{test} não rodou{}", similar(test, &results)));
                } else if statuses.iter().any(|status| status != "passou") {
                    blocking.push(format!("{name}{test} foi pulado"));
                }
            }
            if blocking.len() == before {
                proven += 1;
            }
        }
        if !failed && !unproven.is_empty() {
            return CheckResult::not_run(ID, &unproven.join(" "));
        }
        let detail = format!(
            "{}{}",
            if proven == 1 { "1 regra confirmada provada por teste.".into() } else { format!("{proven} regras confirmadas provadas por teste.") },
            if pending.is_empty() { String::new() } else { format!("\nRascunhos esperando revisão: {pending}") }
        );
        if blocking.is_empty() && warnings.is_empty() {
            return CheckResult::passed_with_detail(ID, &detail);
        }
        let mut evidence = blocking.clone();
        evidence.extend(warnings.iter().cloned());
        CheckResult::found_detailed(ID, !blocking.is_empty(), warnings.len() as i32, evidence, &detail, Vec::new())
    }
}

fn recorded(ctx: &ScanContext) -> std::io::Result<Vec<TestCaseResult>> {
    let mut results = Vec::new();
    for line in commands::evidence(ctx, "testes")? {
        let test = line.get("teste").and_then(|value| value.as_str()).unwrap_or("");
        if let Some(mark) = test.find('#') {
            results.push(TestCaseResult {
                kind: test[..mark].to_string(),
                name: test[mark + 1..].to_string(),
                status: line.get("situacao").and_then(|value| value.as_str()).unwrap_or("").to_string(),
            });
        }
    }
    Ok(results)
}

fn matches(wanted: &TestRef, actual: &TestCaseResult) -> bool {
    if !same_type(&wanted.kind, &actual.kind) {
        return false;
    }
    if if actual.name == "*" { actual.status == "falhou" } else { actual.name == wanted.name } {
        return true;
    }
    !wanted.literal && Regex::new(r"[(\[].*$").unwrap().replace(&actual.name, "").to_string() == wanted.name
}

fn same_type(wanted: &str, actual: &str) -> bool {
    let kind = actual.replace('$', ".").replace('\\', "/");
    let expected = wanted.replace('$', ".").replace('\\', "/");
    kind == expected || kind.ends_with(&format!(".{expected}")) || kind.ends_with(&format!("/{expected}"))
}

fn similar(wanted: &TestRef, results: &[TestCaseResult]) -> String {
    let mut names = Vec::new();
    for result in results {
        if same_type(&wanted.kind, &result.kind) && !names.iter().any(|name| name == &result.name) {
            names.push(result.name.clone());
        }
    }
    names.truncate(3);
    if names.is_empty() { String::new() } else { format!(" (nessa classe há: {})", names.join(", ")) }
}
