use chrono::{DateTime, FixedOffset};

use crate::config::Images;
use crate::core::{CheckResult, GateDecision, Mode, Status};

const MAX_EVIDENCE: usize = 20;

pub fn render(
    decision: &GateDecision,
    mode: Mode,
    commit: &str,
    when: DateTime<FixedOffset>,
    images: &Images,
    notes: &[String],
) -> String {
    let mut text = String::from("# Code Check Kit\n\n");
    text.push_str(&format!("- Commit: {commit}\n"));
    text.push_str(&format!("- Data: {}\n", when.format("%Y-%m-%dT%H:%M:%S%:z")));
    text.push_str(&format!("- Modo: {}\n", mode.label()));
    for image in [images.gitleaks(), images.semgrep(), images.trivy()] {
        text.push_str(&format!("- Imagem: {image}\n"));
    }
    for result in &decision.results {
        text.push_str(&format!("\n## {}: {}\n", result.id(), label(result)));
        if !result.detail().is_empty() {
            text.push_str(result.detail());
            text.push('\n');
        }
        for line in result.evidence().iter().take(MAX_EVIDENCE) {
            text.push_str(&format!("- {line}\n"));
        }
        if result.evidence().len() > MAX_EVIDENCE {
            text.push_str(&format!(
                "- e mais {} (veja o relatório)\n",
                result.evidence().len() - MAX_EVIDENCE
            ));
        }
    }
    for note in notes {
        text.push('\n');
        text.push_str(note);
        text.push('\n');
    }
    text.push_str("\nRelatórios das ferramentas: .codecheck/out/\n");
    text.push_str("Ausência de alertas não garante que o projeto é seguro.\n");
    text.push_str(&format!("\n**Decisão: {}**\n", decision_label(decision.exit_code)));
    text
}

fn label(result: &CheckResult) -> String {
    match result.status() {
        Status::Passed => format!("passou{}", warnings(result.warnings())),
        Status::Found => format!(
            "achou ({}){}",
            if result.blocking() { "barra" } else { "só avisos" },
            warnings(result.warnings())
        ),
        Status::NotRun => "não rodou (barra)".into(),
        Status::NotApplicable => "não se aplica".into(),
    }
}

fn warnings(count: i32) -> String {
    if count == 0 {
        String::new()
    } else if count == 1 {
        ", 1 aviso".into()
    } else {
        format!(", {count} avisos")
    }
}

fn decision_label(exit_code: i32) -> &'static str {
    match exit_code {
        GateDecision::OK => "LIBERADO (saída 0)",
        GateDecision::BLOCKED_BY_FINDING => "BARRADO por achado (saída 1)",
        _ => "BARRADO porque nem tudo foi verificado (saída 2)",
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::TimeZone;

    #[test]
    fn rotulos_limite_de_evidencia_e_decisao() {
        let images = Images::load().unwrap();
        let evidence: Vec<String> = (0..22).map(|i| format!("linha {i}")).collect();
        let decision = GateDecision::of(vec![
            CheckResult::passed("gitleaks", 1),
            CheckResult::found("semgrep", true, 2, evidence),
            CheckResult::not_run("trivy", "docker ausente"),
            CheckResult::not_applicable("regras", "sem regras"),
            CheckResult::found("consultas", false, 0, vec!["aviso".into()]),
        ]);
        let when = FixedOffset::west_opt(3 * 3600).unwrap().with_ymd_and_hms(2026, 12, 6, 11, 4, 0).unwrap();
        let text = render(&decision, Mode::Full, "abc", when, &images, &["nota".into()]);
        assert!(text.contains("- Data: 2026-12-06T11:04:00-03:00\n"));
        assert!(text.contains("- Modo: completo\n"));
        assert!(text.contains("## gitleaks: passou, 1 aviso\n"));
        assert!(text.contains("## semgrep: achou (barra), 2 avisos\n"));
        assert!(text.contains("- linha 19\n"));
        assert!(!text.contains("- linha 20\n"));
        assert!(text.contains("- e mais 2 (veja o relatório)\n"));
        assert!(text.contains("## trivy: não rodou (barra)\ndocker ausente\n"));
        assert!(text.contains("## regras: não se aplica\nsem regras\n"));
        assert!(text.contains("## consultas: achou (só avisos)\n"));
        assert!(text.contains("\nnota\n"));
        assert!(text.ends_with("**Decisão: BARRADO porque nem tudo foi verificado (saída 2)**\n"));
    }
}
