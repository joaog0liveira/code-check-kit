use serde_json::Value;

use crate::core::{CheckResult, Finding, Mode};
use crate::gate::{ScanContext, Scanner};
use crate::project_checks::commands::TestRun;

const ID: &str = "consultas";

pub struct QueryScanner<'a> {
    tests: &'a TestRun,
}

impl<'a> QueryScanner<'a> {
    pub fn new(tests: &'a TestRun) -> Self {
        Self { tests }
    }
}

impl Scanner for QueryScanner<'_> {
    fn id(&self) -> &str { ID }
    fn runs_in(&self, mode: Mode) -> bool { mode == Mode::Full }

    fn run(&self, ctx: &ScanContext) -> CheckResult {
        let execution = self.tests.execute(ctx);
        if let Some(failure) = execution.failure {
            return CheckResult::not_run(ID, &failure);
        }
        let requests = match crate::project_checks::commands::evidence(ctx, "consultas") {
            Ok(lines) => lines,
            Err(error) => return CheckResult::not_run(ID, &format!("Evidência de consultas ilegível: {error}")),
        };
        if requests.is_empty() {
            return CheckResult::not_run(ID, "Nenhuma requisição foi medida: é preciso um teste de integração que faça requisições, com a biblioteca do kit no projeto.");
        }
        let mut violations = Vec::new();
        let mut findings = Vec::new();
        let mut loosened = Vec::new();
        let mut seen = 0i64;
        for request in &requests {
            if !request.get("requisicao").map(Value::is_string).unwrap_or(false)
                || !request.get("total").map(Value::is_i64).unwrap_or(false)
                || !request.get("maiorRepeticao").map(Value::is_i64).unwrap_or(false)
            {
                return CheckResult::not_run(ID, "Medição incompleta na evidência de consultas.");
            }
            let name = request["requisicao"].as_str().unwrap_or("");
            let project_repeated = ctx.config.max_repeated();
            let repeated_limit = project_repeated.min(integer(request, "limiteRepeticao").unwrap_or(project_repeated));
            if let (Some(project_total), Some(test_total)) = (ctx.config.max_total(), integer(request, "limiteTotal")) {
                if test_total > project_total {
                    loosened.push(format!("Limite total afrouxado por teste em {name}: {test_total} (projeto: {project_total})"));
                }
            }
            let total_limit = integer(request, "limiteTotal").or_else(|| ctx.config.max_total());
            let repeated = request["maiorRepeticao"].as_i64().unwrap_or(0);
            let total = request["total"].as_i64().unwrap_or(0);
            seen += total;
            if repeated > repeated_limit as i64 {
                let text = format!("{name}: mesma consulta {repeated} vezes (limite {repeated_limit}): {}", request.get("consulta").and_then(Value::as_str).unwrap_or(""));
                push(&mut violations, text.clone());
                findings.push(Finding { rule: "consulta-repetida".into(), file: name.into(), line: 0, blocking: true, message: text });
            }
            if let Some(limit) = total_limit {
                if total > limit as i64 {
                    let text = format!("{name}: {total} consultas (limite {limit})");
                    push(&mut violations, text.clone());
                    findings.push(Finding { rule: "total-de-consultas".into(), file: name.into(), line: 0, blocking: true, message: text });
                }
            }
        }
        if violations.is_empty() && seen == 0 {
            return CheckResult::not_run(ID, "Requisições foram medidas, mas nenhuma consulta foi vista: o DataSource não passou pelo contador, ou os testes substituem o acesso ao banco.");
        }
        if violations.is_empty() {
            CheckResult::passed_with_detail(ID, &loosened.join("\n"))
        } else {
            CheckResult::found_detailed(ID, true, 0, violations, &loosened.join("\n"), findings)
        }
    }
}

fn integer(value: &Value, key: &str) -> Option<i32> {
    value.get(key).and_then(Value::as_i64).map(|number| number as i32)
}

fn push(list: &mut Vec<String>, value: String) {
    if !list.iter().any(|item| item == &value) {
        list.push(value);
    }
}
