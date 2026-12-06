use regex::Regex;

use crate::core::{CheckResult, Mode};
use crate::gate::{ScanContext, Scanner};
use crate::project_checks::commands::{self, TestRun};

const ID: &str = "testes";

pub struct ProjectTestsScanner<'a> {
    tests: &'a TestRun,
}

impl<'a> ProjectTestsScanner<'a> {
    pub fn new(tests: &'a TestRun) -> Self {
        Self { tests }
    }
}

impl Scanner for ProjectTestsScanner<'_> {
    fn id(&self) -> &str {
        ID
    }

    fn runs_in(&self, mode: Mode) -> bool {
        mode == Mode::Full
    }

    fn run(&self, ctx: &ScanContext) -> CheckResult {
        let execution = self.tests.execute(ctx);
        if let Some(failure) = execution.failure {
            return CheckResult::not_run(ID, &failure);
        }
        let recorded = match commands::evidence(ctx, "testes") {
            Ok(lines) => lines,
            Err(error) => return CheckResult::not_run(ID, &format!("Evidência de testes ilegível: {error}")),
        };
        let mut executed = execution.cases.iter().filter(|result| result.status != "pulado").count() as i64;
        let broken: Vec<_> = execution.cases.iter().filter(|result| result.status == "falhou").collect();
        let mut failed = broken.len() as i64;
        for line in &recorded {
            executed += line.get("executados").and_then(|value| value.as_i64()).unwrap_or(0);
            failed += line.get("falharam").and_then(|value| value.as_i64()).unwrap_or(0);
        }
        let names: Vec<_> = broken.iter().take(20).map(|result| format!("{} falhou", shortened(&format!("{}#{}", result.kind, result.name)))).collect();
        if execution.exit_code == 0 {
            if failed > 0 {
                let mut evidence = vec![format!("{failed} testes falharam, embora o build tenha saído com 0")];
                evidence.extend(names);
                return CheckResult::found(ID, true, 0, evidence);
            }
            if !execution.unproven.is_empty() {
                return CheckResult::not_run(ID, &execution.unproven.join(" "));
            }
            return if executed == 0 {
                CheckResult::not_run(ID, "Nenhum teste do projeto foi comprovadamente executado: confira se o comando não os pula e se a biblioteca do kit está no projeto (JUnit 5).")
            } else {
                CheckResult::passed_with_detail(ID, &format!("{executed} testes executados."))
            };
        }
        let log = format!("o comando de testes saiu com {}; veja .codecheck/out/testes.log", execution.exit_code);
        let patterns = commands::evidence(ctx, "padroes").unwrap_or_default();
        let queries = commands::evidence(ctx, "consultas").unwrap_or_default();
        let reached = !recorded.is_empty() || !execution.cases.is_empty() || !patterns.is_empty() || !queries.is_empty();
        if !reached {
            let mut parts = vec![log];
            parts.extend(execution.unproven);
            return CheckResult::not_run(ID, &parts.join(" "));
        }
        let mut evidence = vec![log];
        evidence.extend(names);
        CheckResult::found(ID, true, 0, evidence)
    }
}

fn shortened(name: &str) -> String {
    let line = Regex::new(r"\s+").unwrap().replace_all(name, " ").into_owned();
    if line.chars().count() > 200 {
        format!("{}…", line.chars().take(200).collect::<String>())
    } else {
        line
    }
}
