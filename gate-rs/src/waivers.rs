use std::collections::HashSet;
use std::path::Path;

use chrono::NaiveDate;
use serde_json::Value;

use crate::config::ConfigException;
use crate::core::{CheckResult, Finding, Status};

const ELIGIBLE: &[&str] = &["gitleaks", "semgrep", "trivy", "padroes", "consultas"];
const MAX_DAYS: i64 = 366;
const KEYS: &[&str] = &[
    "verificacao",
    "regra",
    "arquivo",
    "responsavel",
    "motivo",
    "mitigacao",
    "validade",
];

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Waiver {
    pub check: String,
    pub rule: String,
    pub file: String,
    pub owner: String,
    pub reason: String,
    pub mitigation: String,
    pub valid_until: NaiveDate,
}

impl Waiver {
    fn matches(&self, check: &str, finding: &Finding) -> bool {
        self.check == check && self.rule == finding.rule && self.file == finding.file
    }

    fn key(&self) -> String {
        format!("{} {} {}", self.check, self.rule, self.file)
    }
}

pub struct Applied {
    pub results: Vec<CheckResult>,
    pub notes: Vec<String>,
}

#[derive(Debug)]
pub struct Waivers {
    waivers: Vec<Waiver>,
}

impl Waivers {
    pub fn none() -> Self {
        Self { waivers: Vec::new() }
    }

    pub fn all(&self) -> &[Waiver] {
        &self.waivers
    }

    pub fn load(project: &Path, today: NaiveDate) -> Result<Self, ConfigException> {
        let file = project.join(".codecheck").join("excecoes.json");
        if !file.exists() {
            return Ok(Self::none());
        }
        let text = std::fs::read_to_string(&file).map_err(|error| {
            ConfigException::new(format!("excecoes.json: não foi possível ler ({error})."))
        })?;
        Self::parse(&text, today)
    }

    pub fn parse(json: &str, today: NaiveDate) -> Result<Self, ConfigException> {
        let value: Value = serde_json::from_str(json).map_err(|error| {
            ConfigException::new(format!("excecoes.json: não foi possível ler ({error})."))
        })?;
        let Some(object) = value.as_object() else {
            return Err(ConfigException::new(
                "excecoes.json: não foi possível ler (o arquivo precisa ser um objeto).",
            ));
        };
        if let Some(unknown) = object.keys().find(|key| *key != "excecoes") {
            return Err(ConfigException::new(format!(
                "excecoes.json: chave desconhecida '{unknown}'."
            )));
        }
        let Some(list) = object.get("excecoes").and_then(Value::as_array) else {
            return Err(ConfigException::new(
                "excecoes.json: o arquivo precisa ter a lista 'excecoes'.",
            ));
        };
        let mut waivers = Vec::new();
        let mut keys = HashSet::new();
        for item in list {
            if item.is_null() {
                return Err(ConfigException::new("excecoes.json: item vazio em 'excecoes'."));
            }
            let Some(fields) = item.as_object() else {
                return Err(ConfigException::new(
                    "excecoes.json: não foi possível ler (item de 'excecoes' precisa ser um objeto).",
                ));
            };
            if let Some(unknown) = fields.keys().find(|key| !KEYS.contains(&key.as_str())) {
                return Err(ConfigException::new(format!(
                    "excecoes.json: chave desconhecida '{unknown}'."
                )));
            }
            let waiver = Waiver {
                check: required(fields, "verificacao")?,
                rule: required(fields, "regra")?,
                file: required(fields, "arquivo")?,
                owner: required(fields, "responsavel")?,
                reason: required(fields, "motivo")?,
                mitigation: required(fields, "mitigacao")?,
                valid_until: date(&required(fields, "validade")?, today)?,
            };
            if !ELIGIBLE.contains(&waiver.check.as_str()) {
                return Err(ConfigException::new(format!(
                    "excecoes.json: exceção não vale para '{}'. Aceitas: gitleaks, semgrep, trivy, padroes e consultas.",
                    waiver.check
                )));
            }
            if !keys.insert(waiver.key()) {
                return Err(ConfigException::new(format!(
                    "excecoes.json: exceção repetida: {}.",
                    waiver.key()
                )));
            }
            waivers.push(waiver);
        }
        Ok(Self { waivers })
    }

    pub fn apply(&self, results: Vec<CheckResult>, today: NaiveDate) -> Applied {
        let mut used = HashSet::new();
        let mut applied = Vec::new();
        for result in &results {
            if result.status() == Status::Found && !result.findings().is_empty() {
                applied.push(self.apply_one(result, today, &mut used));
            } else {
                applied.push(result.clone());
            }
        }
        let mut notes = Vec::new();
        for waiver in &self.waivers {
            let ran = results.iter().any(|result| {
                result.id() == waiver.check && matches!(result.status(), Status::Passed | Status::Found)
            });
            if ran && !used.contains(&waiver.key()) {
                notes.push(format!(
                    "Exceção sem achado correspondente, pode ser removida: {} ({}, até {})",
                    waiver.key(),
                    waiver.owner,
                    waiver.valid_until
                ));
            }
        }
        Applied { results: applied, notes }
    }

    fn apply_one(&self, result: &CheckResult, today: NaiveDate, used: &mut HashSet<String>) -> CheckResult {
        let mut evidence = result.evidence().to_vec();
        let mut remaining = Vec::new();
        let mut details = Vec::new();
        let structured = result.findings().iter().filter(|finding| finding.blocking).count();
        let mut still_blocking = result.evidence().len().saturating_sub(result.warnings().max(0) as usize).saturating_sub(structured);
        for finding in result.findings() {
            if let Some(valid) = self.find(result.id(), finding, today, false) {
                if let Some(index) = evidence.iter().position(|line| line == &finding.message) {
                    evidence.remove(index);
                }
                used.insert(valid.key());
                details.push(format!(
                    "Exceção aplicada: {} — {}, até {}. Motivo: {}. Mitigação: {}.",
                    valid.key(),
                    valid.owner,
                    valid.valid_until,
                    valid.reason,
                    valid.mitigation
                ));
                continue;
            }
            remaining.push(finding.clone());
            if finding.blocking {
                still_blocking += 1;
            }
            if let Some(expired) = self.find(result.id(), finding, today, true) {
                used.insert(expired.key());
                evidence.push(format!(
                    "exceção vencida em {} ({}): {}",
                    expired.valid_until,
                    expired.owner,
                    expired.key()
                ));
            }
        }
        let mut detail = result.detail().to_string();
        if !details.is_empty() {
            if !detail.is_empty() {
                detail.push('\n');
            }
            detail.push_str(&details.join("\n"));
        }
        let status = if evidence.is_empty() { Status::Passed } else { Status::Found };
        let warnings = result.warnings().min(evidence.len() as i32).max(0);
        CheckResult::from_parts(
            result.id(),
            status,
            still_blocking > 0,
            warnings,
            evidence,
            &detail,
            remaining,
        )
    }

    fn find(&self, check: &str, finding: &Finding, today: NaiveDate, expired: bool) -> Option<&Waiver> {
        self.waivers.iter().find(|waiver| {
            waiver.matches(check, finding) && (waiver.valid_until < today) == expired
        })
    }
}

fn required(fields: &serde_json::Map<String, Value>, key: &str) -> Result<String, ConfigException> {
    let value = fields.get(key).and_then(Value::as_str).unwrap_or("");
    let trimmed = value.trim();
    if trimmed.is_empty() {
        let described = format!(
            "{} {} {}",
            text(fields, "verificacao"),
            text(fields, "regra"),
            text(fields, "arquivo")
        );
        return Err(ConfigException::new(format!(
            "excecoes.json: informe '{key}' em toda exceção ({described})."
        )));
    }
    Ok(trimmed.to_string())
}

fn text(fields: &serde_json::Map<String, Value>, key: &str) -> String {
    match fields.get(key) {
        Some(Value::String(value)) => value.clone(),
        Some(other) if !other.is_null() => other.to_string(),
        _ => "null".into(),
    }
}

fn date(value: &str, today: NaiveDate) -> Result<NaiveDate, ConfigException> {
    let parsed = NaiveDate::parse_from_str(value, "%Y-%m-%d").map_err(|_| {
        ConfigException::new(format!(
            "excecoes.json: validade '{value}' não é uma data AAAA-MM-DD."
        ))
    })?;
    if parsed.signed_duration_since(today).num_days() > MAX_DAYS {
        return Err(ConfigException::new(format!(
            "excecoes.json: validade {value} passa de um ano. Exceção precisa vencer."
        )));
    }
    Ok(parsed)
}

#[cfg(test)]
mod tests {
    use super::*;

    const TODAY: NaiveDate = NaiveDate::from_ymd_opt(2026, 12, 6).unwrap();

    fn waiver(check: &str, rule: &str, file: &str, until: &str) -> String {
        format!(
            "{{\"verificacao\":\"{check}\",\"regra\":\"{rule}\",\"arquivo\":\"{file}\",\"responsavel\":\"maria\",\"motivo\":\"não usada\",\"mitigacao\":\"remover\",\"validade\":\"{until}\"}}"
        )
    }

    fn waivers(items: &[&str]) -> Result<Waivers, ConfigException> {
        Waivers::parse(&format!("{{\"excecoes\":[{}]}}", items.join(",")), TODAY)
    }

    fn finding(rule: &str, file: &str) -> Finding {
        Finding {
            rule: rule.into(),
            file: file.into(),
            line: 3,
            blocking: true,
            message: format!("{rule} {file}:3"),
        }
    }

    fn found(check: &str, warnings: i32, evidence: Vec<&str>, findings: Vec<Finding>) -> CheckResult {
        CheckResult::found_detailed(
            check,
            true,
            warnings,
            evidence.into_iter().map(str::to_string).collect(),
            "",
            findings,
        )
    }

    #[test]
    fn sem_arquivo_nao_ha_excecoes() {
        let project = std::env::temp_dir().join(format!("cck-waiver-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&project);
        std::fs::create_dir_all(&project).unwrap();
        assert!(Waivers::load(&project, TODAY).unwrap().all().is_empty());
        let _ = std::fs::remove_dir_all(&project);
    }

    #[test]
    fn le_o_arquivo_do_projeto() {
        let project = std::env::temp_dir().join(format!("cck-waiver-file-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&project);
        std::fs::create_dir_all(project.join(".codecheck")).unwrap();
        std::fs::write(
            project.join(".codecheck/excecoes.json"),
            format!("{{\"excecoes\":[{}]}}", waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")),
        )
        .unwrap();
        assert_eq!(
            Waivers::load(&project, TODAY).unwrap().all(),
            &[Waiver {
                check: "trivy".into(),
                rule: "CVE-1".into(),
                file: "pom.xml".into(),
                owner: "maria".into(),
                reason: "não usada".into(),
                mitigation: "remover".into(),
                valid_until: NaiveDate::from_ymd_opt(2027, 3, 1).unwrap(),
            }]
        );
        let _ = std::fs::remove_dir_all(&project);
    }

    #[test]
    fn arquivo_invalido_e_erro() {
        for json in [
            "{}",
            "{\"excecoes\":null}",
            "[]",
            "{\"excecoes\":[null]}",
            "{\"excecoes\":[],\"outra\":1}",
            "",
            "{\"excecoes\":[{\"verificacao\":\"trivy\"}]}",
        ] {
            let error = Waivers::parse(json, TODAY).unwrap_err().to_string();
            assert!(error.contains("excecoes.json"), "{json} -> {error}");
        }
    }

    #[test]
    fn verificacao_sem_direito_a_excecao_e_erro() {
        for check in ["testes", "regras", "gitleak", "", "TRIVY"] {
            assert!(waivers(&[&waiver(check, "r", "a", "2027-01-01")]).is_err(), "{check}");
        }
    }

    #[test]
    fn validade_invalida_ou_longa_demais_e_erro() {
        for until in ["amanhã", "2027-13-01", "01/03/2027", "2028-12-06", "2027-12-08", ""] {
            let error = waivers(&[&waiver("trivy", "r", "a", until)]).unwrap_err().to_string();
            assert!(error.contains("validade"), "{until} -> {error}");
        }
    }

    #[test]
    fn validade_de_um_ano_exato_e_aceita() {
        assert_eq!(waivers(&[&waiver("trivy", "r", "a", "2027-12-07")]).unwrap().all().len(), 1);
    }

    #[test]
    fn campo_em_branco_ou_excecao_repetida_e_erro() {
        let blank = waivers(&[
            "{\"verificacao\":\"trivy\",\"regra\":\" \",\"arquivo\":\"a\",\"responsavel\":\"m\",\"motivo\":\"x\",\"mitigacao\":\"y\",\"validade\":\"2027-01-01\"}",
        ])
        .unwrap_err()
        .to_string();
        assert!(blank.contains("regra"), "{blank}");
        let repeated = waivers(&[
            &waiver("trivy", "r", "a", "2027-01-01"),
            &waiver("trivy", "r", "a", "2027-02-01"),
        ])
        .unwrap_err()
        .to_string();
        assert!(repeated.contains("repetida"), "{repeated}");
    }

    #[test]
    fn excecao_valida_libera_e_aparece_por_extenso() {
        let result = found("trivy", 0, vec!["CVE-1 pom.xml:3"], vec![finding("CVE-1", "pom.xml")]);
        let applied = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")])
            .unwrap()
            .apply(vec![result], TODAY);
        let after = &applied.results[0];
        assert_eq!(after.status(), Status::Passed);
        assert!(!after.blocking());
        assert!(after.evidence().is_empty());
        let detail = after.detail();
        assert!(detail.contains("Exceção aplicada: trivy CVE-1 pom.xml"));
        assert!(detail.contains("maria") && detail.contains("2027-03-01") && detail.contains("não usada") && detail.contains("remover"));
        assert!(applied.notes.is_empty());
    }

    #[test]
    fn so_libera_o_mesmo_achado_no_mesmo_arquivo() {
        let result = found(
            "trivy",
            0,
            vec!["CVE-1 a.xml:3", "CVE-1 b.xml:3", "CVE-2 a.xml:3"],
            vec![finding("CVE-1", "a.xml"), finding("CVE-1", "b.xml"), finding("CVE-2", "a.xml")],
        );
        let after = waivers(&[&waiver("trivy", "CVE-1", "a.xml", "2027-03-01")])
            .unwrap()
            .apply(vec![result], TODAY)
            .results
            .into_iter()
            .next()
            .unwrap();
        assert_eq!(after.status(), Status::Found);
        assert!(after.blocking());
        assert_eq!(after.evidence(), ["CVE-1 b.xml:3", "CVE-2 a.xml:3"]);
    }

    #[test]
    fn nao_vale_para_outra_verificacao() {
        let result = found("semgrep", 0, vec!["CVE-1 pom.xml:3"], vec![finding("CVE-1", "pom.xml")]);
        let applied = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")])
            .unwrap()
            .apply(vec![result], TODAY);
        assert!(applied.results[0].blocking());
    }

    #[test]
    fn excecao_vencida_continua_barrando_e_diz_quem_era_o_dono() {
        let result = found("trivy", 0, vec!["CVE-1 pom.xml:3"], vec![finding("CVE-1", "pom.xml")]);
        let after = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2026-12-05")])
            .unwrap()
            .apply(vec![result], TODAY)
            .results
            .into_iter()
            .next()
            .unwrap();
        assert!(after.blocking());
        assert_eq!(
            after.evidence(),
            ["CVE-1 pom.xml:3", "exceção vencida em 2026-12-05 (maria): trivy CVE-1 pom.xml"]
        );
        assert!(!after.detail().contains("Exceção aplicada"));
    }

    #[test]
    fn validade_de_hoje_ainda_vale() {
        let result = found("trivy", 0, vec!["CVE-1 pom.xml:3"], vec![finding("CVE-1", "pom.xml")]);
        let after = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2026-12-06")])
            .unwrap()
            .apply(vec![result], TODAY);
        assert!(!after.results[0].blocking());
    }

    #[test]
    fn avisos_e_evidencia_sem_achado_estruturado_ficam() {
        let result = found(
            "trivy",
            1,
            vec!["CVE-1 pom.xml:3", "supressão não aceita Dockerfile:2", "dependência não analisada: x"],
            vec![finding("CVE-1", "pom.xml")],
        );
        let after = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")])
            .unwrap()
            .apply(vec![result], TODAY)
            .results
            .into_iter()
            .next()
            .unwrap();
        assert!(after.blocking());
        assert_eq!(
            after.evidence(),
            ["supressão não aceita Dockerfile:2", "dependência não analisada: x"]
        );
        assert_eq!(after.warnings(), 1);
    }

    #[test]
    fn so_avisos_restantes_nao_barram() {
        let result = found(
            "trivy",
            1,
            vec!["CVE-1 pom.xml:3", "dependência não analisada: x"],
            vec![finding("CVE-1", "pom.xml")],
        );
        let after = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")])
            .unwrap()
            .apply(vec![result], TODAY)
            .results
            .into_iter()
            .next()
            .unwrap();
        assert_eq!(after.status(), Status::Found);
        assert!(!after.blocking());
    }

    #[test]
    fn nao_rodou_nunca_recebe_excecao() {
        let not_run = CheckResult::not_run("trivy", "Tempo esgotado.");
        let applied = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")])
            .unwrap()
            .apply(vec![not_run.clone()], TODAY);
        assert_eq!(applied.results, vec![not_run]);
        assert!(applied.notes.is_empty());
    }

    #[test]
    fn excecao_sem_achado_vira_aviso_mas_so_se_a_verificacao_rodou() {
        let waivers = waivers(&[&waiver("trivy", "CVE-1", "pom.xml", "2027-03-01")]).unwrap();
        let notes = waivers.apply(vec![CheckResult::passed("trivy", 0)], TODAY).notes;
        assert_eq!(
            notes,
            ["Exceção sem achado correspondente, pode ser removida: trivy CVE-1 pom.xml (maria, até 2027-03-01)"]
        );
        assert!(waivers
            .apply(vec![CheckResult::not_applicable("trivy", "x")], TODAY)
            .notes
            .is_empty());
    }
}
