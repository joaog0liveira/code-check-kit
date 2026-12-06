#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Status {
    Passed,
    Found,
    NotRun,
    NotApplicable,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Finding {
    pub rule: String,
    pub file: String,
    pub line: i32,
    pub blocking: bool,
    pub message: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CheckResult {
    id: String,
    status: Status,
    blocking: bool,
    warnings: i32,
    evidence: Vec<String>,
    detail: String,
    findings: Vec<Finding>,
}

impl CheckResult {
    pub fn passed(id: &str, warnings: i32) -> Self {
        Self::new(id, Status::Passed, false, warnings, Vec::new(), "", Vec::new())
    }

    pub fn passed_with_detail(id: &str, detail: &str) -> Self {
        Self::new(id, Status::Passed, false, 0, Vec::new(), detail, Vec::new())
    }

    pub fn found(id: &str, blocking: bool, warnings: i32, evidence: Vec<String>) -> Self {
        Self::found_with(id, blocking, warnings, evidence, Vec::new())
    }

    pub fn found_with(
        id: &str,
        blocking: bool,
        warnings: i32,
        evidence: Vec<String>,
        findings: Vec<Finding>,
    ) -> Self {
        Self::new(id, Status::Found, blocking, warnings, evidence, "", findings)
    }

    pub fn found_detailed(
        id: &str,
        blocking: bool,
        warnings: i32,
        evidence: Vec<String>,
        detail: &str,
        findings: Vec<Finding>,
    ) -> Self {
        Self::new(id, Status::Found, blocking, warnings, evidence, detail, findings)
    }

    pub fn not_run(id: &str, detail: &str) -> Self {
        Self::new(id, Status::NotRun, true, 0, Vec::new(), detail, Vec::new())
    }

    pub fn not_run_with(id: &str, detail: &str, evidence: Vec<String>) -> Self {
        Self::new(id, Status::NotRun, true, 0, evidence, detail, Vec::new())
    }

    pub fn not_applicable(id: &str, reason: &str) -> Self {
        Self::new(id, Status::NotApplicable, false, 0, Vec::new(), reason, Vec::new())
    }

    pub(crate) fn from_parts(
        id: &str,
        status: Status,
        blocking: bool,
        warnings: i32,
        evidence: Vec<String>,
        detail: &str,
        findings: Vec<Finding>,
    ) -> Self {
        Self::new(id, status, blocking, warnings, evidence, detail, findings)
    }

    fn new(
        id: &str,
        status: Status,
        blocking: bool,
        warnings: i32,
        evidence: Vec<String>,
        detail: &str,
        findings: Vec<Finding>,
    ) -> Self {
        Self {
            id: id.to_string(),
            status,
            blocking,
            warnings,
            evidence,
            detail: detail.to_string(),
            findings,
        }
    }

    pub fn id(&self) -> &str {
        &self.id
    }

    pub fn status(&self) -> Status {
        self.status.clone()
    }

    pub fn blocking(&self) -> bool {
        self.blocking
    }

    pub fn warnings(&self) -> i32 {
        self.warnings
    }

    pub fn evidence(&self) -> &[String] {
        &self.evidence
    }

    pub fn detail(&self) -> &str {
        &self.detail
    }

    pub fn findings(&self) -> &[Finding] {
        &self.findings
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct GateDecision {
    pub exit_code: i32,
    pub results: Vec<CheckResult>,
}

impl GateDecision {
    pub const OK: i32 = 0;
    pub const BLOCKED_BY_FINDING: i32 = 1;
    pub const BLOCKED_NOT_RUN: i32 = 2;
    pub const CONFIG_ERROR: i32 = 3;

    pub fn of(results: Vec<CheckResult>) -> Self {
        let not_run = results.iter().any(|r| r.status == Status::NotRun);
        let nothing_verified = results.iter().all(|r| r.status == Status::NotApplicable);
        let blocked = results.iter().any(|r| r.status == Status::Found && r.blocking);
        let exit_code = if not_run || nothing_verified {
            Self::BLOCKED_NOT_RUN
        } else if blocked {
            Self::BLOCKED_BY_FINDING
        } else {
            Self::OK
        };
        Self { exit_code, results }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mode {
    Quick,
    Full,
    Staged,
}

impl Mode {
    pub fn label(self) -> &'static str {
        match self {
            Self::Quick => "rapido",
            Self::Full => "completo",
            Self::Staged => "preparados",
        }
    }

    pub fn parse(value: &str) -> Result<Self, crate::config::ConfigException> {
        match value {
            "rapido" => Ok(Self::Quick),
            "completo" => Ok(Self::Full),
            "preparados" => Ok(Self::Staged),
            _ => Err(crate::config::ConfigException::new(format!(
                "Modo desconhecido: '{value}'. Use 'rapido', 'completo' ou 'preparados'."
            ))),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sem_achados_estruturados_por_padrao() {
        assert!(CheckResult::passed("a", 0).findings().is_empty());
        assert!(CheckResult::found("a", true, 0, vec!["x".into()]).findings().is_empty());
        assert!(CheckResult::not_run("a", "x").findings().is_empty());
        assert!(CheckResult::not_applicable("a", "motivo").findings().is_empty());
    }

    #[test]
    fn achados_ficam_copiados() {
        let finding = Finding {
            rule: "regra".into(),
            file: "arquivo".into(),
            line: 2,
            blocking: true,
            message: "regra arquivo:2".into(),
        };
        let mut owned = vec![finding.clone()];
        let result = CheckResult::found_with("a", true, 0, vec!["regra arquivo:2".into()], owned.clone());
        owned.clear();
        assert_eq!(result.findings(), &[finding]);
    }

    #[test]
    fn decisao_nao_rodou_ou_nada_verificado_sai_dois() {
        let not_run = GateDecision::of(vec![CheckResult::not_run("a", "falhou")]);
        assert_eq!(not_run.exit_code, GateDecision::BLOCKED_NOT_RUN);
        let none = GateDecision::of(vec![CheckResult::not_applicable("a", "motivo")]);
        assert_eq!(none.exit_code, GateDecision::BLOCKED_NOT_RUN);
        let empty = GateDecision::of(vec![]);
        assert_eq!(empty.exit_code, GateDecision::BLOCKED_NOT_RUN);
        let mixed = GateDecision::of(vec![
            CheckResult::found("a", true, 0, vec!["x".into()]),
            CheckResult::not_run("b", "falhou"),
        ]);
        assert_eq!(mixed.exit_code, GateDecision::BLOCKED_NOT_RUN);
    }

    #[test]
    fn decisao_achado_bloqueante_sai_um() {
        let decision = GateDecision::of(vec![
            CheckResult::passed("a", 0),
            CheckResult::found("b", true, 0, vec!["x".into()]),
        ]);
        assert_eq!(decision.exit_code, GateDecision::BLOCKED_BY_FINDING);
    }

    #[test]
    fn decisao_so_avisos_ou_passou_sai_zero() {
        let warnings = GateDecision::of(vec![CheckResult::found("a", false, 1, vec!["x".into()])]);
        assert_eq!(warnings.exit_code, GateDecision::OK);
        let passed = GateDecision::of(vec![
            CheckResult::passed("a", 2),
            CheckResult::not_applicable("b", "motivo"),
        ]);
        assert_eq!(passed.exit_code, GateDecision::OK);
    }

    #[test]
    fn modo_preparados_e_rejeita_desconhecido() {
        assert_eq!(Mode::parse("preparados").unwrap().label(), "preparados");
        assert_eq!(Mode::parse("rapido").unwrap().label(), "rapido");
        assert_eq!(Mode::parse("completo").unwrap().label(), "completo");
        let error = Mode::parse("tudo").unwrap_err();
        assert_eq!(
            error.to_string(),
            "Modo desconhecido: 'tudo'. Use 'rapido', 'completo' ou 'preparados'."
        );
    }
}
