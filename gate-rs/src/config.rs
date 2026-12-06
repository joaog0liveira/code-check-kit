use std::collections::BTreeMap;
use std::fs;
use std::path::Path;

use serde::Deserialize;
use serde_json::Value;

const CHECKS: &[&str] = &["gitleaks", "semgrep", "trivy", "testes", "padroes", "consultas", "regras"];
const RULES: &[&str] = &[
    "endpoint-sem-autorizacao",
    "entidade-no-controller",
    "controller-acessa-repository",
    "injecao-por-campo",
    "anotacao-ignorada-pelo-proxy",
    "chamada-interna-ignora-proxy",
    "instancia-com-new",
];
const DEFAULT_MAX_REPEATED: i32 = 5;

#[derive(Debug)]
pub struct ConfigException {
    message: String,
}

impl ConfigException {
    pub fn new(message: impl Into<String>) -> Self {
        Self { message: message.into() }
    }
}

impl std::fmt::Display for ConfigException {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for ConfigException {}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Suite {
    pub name: String,
    pub folder: String,
    pub command: Vec<String>,
    pub reports: Vec<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Images {
    gitleaks: String,
    semgrep: String,
    trivy: String,
}

impl Images {
    pub fn new(gitleaks: String, semgrep: String, trivy: String) -> Result<Self, ConfigException> {
        require_pinned(&gitleaks)?;
        require_pinned(&semgrep)?;
        require_pinned(&trivy)?;
        Ok(Self { gitleaks, semgrep, trivy })
    }

    pub fn load() -> Result<Self, ConfigException> {
        let text = include_str!("../images.json");
        let value: Value = serde_json::from_str(text).map_err(|e| ConfigException::new(format!("images.json: {e}")))?;
        let obj = value.as_object().ok_or_else(|| ConfigException::new("images.json: objeto esperado."))?;
        Self::new(
            text_field(obj, "gitleaks")?,
            text_field(obj, "semgrep")?,
            text_field(obj, "trivy")?,
        )
    }

    pub fn gitleaks(&self) -> &str {
        &self.gitleaks
    }
    pub fn semgrep(&self) -> &str {
        &self.semgrep
    }
    pub fn trivy(&self) -> &str {
        &self.trivy
    }
}

fn text_field(obj: &serde_json::Map<String, Value>, key: &str) -> Result<String, ConfigException> {
    obj.get(key)
        .and_then(Value::as_str)
        .map(str::to_string)
        .ok_or_else(|| ConfigException::new(format!("images.json: falta {key}.")))
}

fn require_pinned(reference: &str) -> Result<(), ConfigException> {
    let ok = reference.split_once("@sha256:").is_some_and(|(left, digest)| {
        left.contains(':')
            && !left.ends_with(':')
            && digest.len() == 64
            && digest.chars().all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase())
    });
    if ok {
        Ok(())
    } else {
        Err(ConfigException::new(format!("Imagem sem versão e digest fixados: {reference}")))
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Config {
    not_applicable: BTreeMap<String, String>,
    suites: Vec<Suite>,
    disabled_rules: BTreeMap<String, String>,
    freeze: bool,
    max_repeated: i32,
    max_total: Option<i32>,
}

impl Config {
    pub fn defaults() -> Self {
        Self {
            not_applicable: BTreeMap::new(),
            suites: Vec::new(),
            disabled_rules: BTreeMap::new(),
            freeze: false,
            max_repeated: DEFAULT_MAX_REPEATED,
            max_total: None,
        }
    }

    pub fn load(project: &Path) -> Result<Self, ConfigException> {
        let file = project.join(".codecheck").join("config.json");
        if !file.exists() {
            return Ok(Self::defaults());
        }
        let content = fs::read_to_string(&file).map_err(|e| {
            ConfigException::new(format!("config.json: não foi possível ler ({e})."))
        })?;
        Self::parse(&content)
    }

    pub fn parse(content: &str) -> Result<Self, ConfigException> {
        let mut de = serde_json::Deserializer::from_str(content);
        let value = Value::deserialize(&mut de).map_err(|e| {
            ConfigException::new(format!("config.json: não foi possível ler ({e})."))
        })?;
        de.end().map_err(|e| ConfigException::new(format!("config.json: não foi possível ler ({e}).")))?;
        if value.is_null() || !value.is_object() {
            return Err(ConfigException::new("config.json: o arquivo precisa conter um objeto JSON."));
        }
        let root = value.as_object().unwrap();
        allow(root, &["naoSeAplica", "testes", "padroes", "consultas"])?;
        let not_applicable = exemptions(root.get("naoSeAplica"))?;
        let suites = suites(root.get("testes"))?;
        let (disabled_rules, freeze) = patterns(root.get("padroes"))?;
        let (max_repeated, max_total) = queries(root.get("consultas"))?;
        Ok(Self {
            not_applicable,
            suites,
            disabled_rules,
            freeze,
            max_repeated,
            max_total,
        })
    }

    pub fn not_applicable(&self) -> &BTreeMap<String, String> {
        &self.not_applicable
    }
    pub fn suites(&self) -> &[Suite] {
        &self.suites
    }
    pub fn disabled_rules(&self) -> &BTreeMap<String, String> {
        &self.disabled_rules
    }
    pub fn freeze(&self) -> bool {
        self.freeze
    }
    pub fn max_repeated(&self) -> i32 {
        self.max_repeated
    }
    pub fn max_total(&self) -> Option<i32> {
        self.max_total
    }
}

fn allow(obj: &serde_json::Map<String, Value>, keys: &[&str]) -> Result<(), ConfigException> {
    for key in obj.keys() {
        if !keys.contains(&key.as_str()) {
            return Err(ConfigException::new(format!("config.json: chave desconhecida '{key}'.")));
        }
    }
    Ok(())
}

fn exemptions(value: Option<&Value>) -> Result<BTreeMap<String, String>, ConfigException> {
    let Some(value) = value else {
        return Ok(BTreeMap::new());
    };
    let items = value.as_array().ok_or_else(|| ConfigException::new("config.json: não foi possível ler (naoSeAplica)."))?;
    let mut map = BTreeMap::new();
    for item in items {
        if item.is_null() {
            return Err(ConfigException::new("config.json: item vazio em 'naoSeAplica'."));
        }
        let obj = item.as_object().ok_or_else(|| ConfigException::new("config.json: item vazio em 'naoSeAplica'."))?;
        allow(obj, &["verificacao", "motivo"])?;
        let check = obj.get("verificacao").and_then(Value::as_str).unwrap_or("null");
        if !CHECKS.contains(&check) {
            return Err(ConfigException::new(format!("config.json: verificação desconhecida '{check}'.")));
        }
        let reason = obj.get("motivo").and_then(Value::as_str).unwrap_or("");
        if reason.trim().is_empty() {
            return Err(ConfigException::new(format!("config.json: informe o motivo para '{check}'.")));
        }
        map.insert(check.to_string(), reason.trim().to_string());
    }
    Ok(map)
}

fn suites(value: Option<&Value>) -> Result<Vec<Suite>, ConfigException> {
    let Some(value) = value else {
        return Ok(Vec::new());
    };
    let obj = value.as_object().ok_or_else(|| ConfigException::new("config.json: não foi possível ler (testes)."))?;
    allow(obj, &["comando", "relatorios", "suites"])?;
    if let Some(list) = obj.get("suites") {
        if obj.get("comando").is_some() || obj.get("relatorios").is_some() || list.as_array().is_some_and(|a| a.is_empty())
        {
            return Err(ConfigException::new(
                "config.json: use 'testes.comando' ou uma lista 'testes.suites' com itens.",
            ));
        }
        let items = list.as_array().ok_or_else(|| {
            ConfigException::new("config.json: use 'testes.comando' ou uma lista 'testes.suites' com itens.")
        })?;
        let mut suites = Vec::new();
        for item in items {
            if item.is_null() {
                return Err(ConfigException::new("config.json: cada suíte precisa de 'nome'."));
            }
            let suite = item.as_object().ok_or_else(|| ConfigException::new("config.json: cada suíte precisa de 'nome'."))?;
            allow(suite, &["nome", "pasta", "comando", "relatorios"])?;
            let name = suite.get("nome").and_then(Value::as_str).unwrap_or("").trim().to_string();
            if name.is_empty() {
                return Err(ConfigException::new("config.json: cada suíte precisa de 'nome'."));
            }
            let folder = match suite.get("pasta") {
                None => String::new(),
                Some(value) => inside(value.as_str(), "pasta")?,
            };
            let built = one_suite(&name, folder, suite.get("comando"), suite.get("relatorios"), &format!("testes.suites '{name}'"))?;
            if suites.iter().any(|s: &Suite| s.name == built.name) {
                return Err(ConfigException::new(format!("config.json: suíte repetida '{name}'.")));
            }
            suites.push(built);
        }
        return Ok(suites);
    }
    Ok(vec![one_suite(
        "projeto",
        String::new(),
        obj.get("comando"),
        obj.get("relatorios"),
        "testes",
    )?])
}

fn one_suite(
    name: &str,
    folder: String,
    command: Option<&Value>,
    reports: Option<&Value>,
    where_: &str,
) -> Result<Suite, ConfigException> {
    let command = string_list(command).unwrap_or_default();
    if command.is_empty() || command.iter().any(|part| part.trim().is_empty()) {
        return Err(ConfigException::new(format!(
            "config.json: '{where_}.comando' precisa ser uma lista sem itens vazios."
        )));
    }
    let reports = match reports {
        None => Vec::new(),
        Some(value) => {
            let list = string_list(Some(value)).ok_or_else(|| {
                ConfigException::new(format!("config.json: '{where_}.relatorios' não pode ser uma lista vazia."))
            })?;
            if list.is_empty() {
                return Err(ConfigException::new(format!(
                    "config.json: '{where_}.relatorios' não pode ser uma lista vazia."
                )));
            }
            let mut globs = Vec::new();
            for pattern in list {
                globs.push(glob(&pattern, where_)?);
            }
            globs
        }
    };
    Ok(Suite { name: name.to_string(), folder, command, reports })
}

fn string_list(value: Option<&Value>) -> Option<Vec<String>> {
    let array = value?.as_array()?;
    let mut items = Vec::new();
    for item in array {
        if item.is_null() {
            return None;
        }
        items.push(item.as_str().unwrap_or("").to_string());
    }
    Some(items)
}

fn glob(pattern: &str, where_: &str) -> Result<String, ConfigException> {
    let relative = inside(Some(pattern), &format!("{where_}.relatorios"))?;
    if relative.is_empty() {
        return Err(ConfigException::new(format!("config.json: '{where_}.relatorios' tem um item vazio.")));
    }
    if !valid_glob(&relative) {
        return Err(ConfigException::new(format!("config.json: padrão inválido '{pattern}'.")));
    }
    Ok(relative)
}

fn valid_glob(pattern: &str) -> bool {
    let chars: Vec<char> = pattern.chars().collect();
    let mut i = 0;
    let mut class = false;
    let mut group = 0i32;
    while i < chars.len() {
        match chars[i] {
            '\\' => i += 1,
            '[' if !class => class = true,
            ']' if class => class = false,
            '{' if !class => group += 1,
            '}' if !class => {
                if group == 0 {
                    return false;
                }
                group -= 1;
            }
            _ => {}
        }
        i += 1;
    }
    !class && group == 0
}

fn inside(path: Option<&str>, where_: &str) -> Result<String, ConfigException> {
    let Some(path) = path else {
        return Err(ConfigException::new(format!("config.json: '{where_}' tem um item vazio.")));
    };
    let relative = path.trim().replace('\\', "/");
    if relative.starts_with('/') || relative.contains(':') || relative.split('/').any(|part| part == "..") {
        return Err(ConfigException::new(format!(
            "config.json: '{where_}' precisa ser relativo e ficar dentro do projeto: {path}"
        )));
    }
    Ok(relative)
}

fn patterns(value: Option<&Value>) -> Result<(BTreeMap<String, String>, bool), ConfigException> {
    let Some(value) = value else {
        return Ok((BTreeMap::new(), false));
    };
    let obj = value.as_object().ok_or_else(|| ConfigException::new("config.json: não foi possível ler (padroes)."))?;
    allow(obj, &["desligadas", "congelar"])?;
    let freeze = obj.get("congelar").and_then(Value::as_bool).unwrap_or(false);
    let mut disabled = BTreeMap::new();
    if let Some(list) = obj.get("desligadas") {
        let items = list.as_array().ok_or_else(|| ConfigException::new("config.json: item vazio em 'padroes.desligadas'."))?;
        for item in items {
            if item.is_null() {
                return Err(ConfigException::new("config.json: item vazio em 'padroes.desligadas'."));
            }
            let rule = item.as_object().ok_or_else(|| ConfigException::new("config.json: item vazio em 'padroes.desligadas'."))?;
            allow(rule, &["regra", "motivo"])?;
            let id = rule.get("regra").and_then(Value::as_str).unwrap_or("null");
            if !RULES.contains(&id) {
                return Err(ConfigException::new(format!("config.json: regra desconhecida '{id}'.")));
            }
            let reason = rule.get("motivo").and_then(Value::as_str).unwrap_or("");
            if reason.trim().is_empty() {
                return Err(ConfigException::new(format!("config.json: informe o motivo para desligar '{id}'.")));
            }
            disabled.insert(id.to_string(), reason.trim().to_string());
        }
    }
    Ok((disabled, freeze))
}

fn queries(value: Option<&Value>) -> Result<(i32, Option<i32>), ConfigException> {
    let Some(value) = value else {
        return Ok((DEFAULT_MAX_REPEATED, None));
    };
    let obj = value.as_object().ok_or_else(|| ConfigException::new("config.json: não foi possível ler (consultas)."))?;
    allow(obj, &["maxRepetidas", "maxTotal"])?;
    let max_repeated = positive(obj.get("maxRepetidas"), "maxRepetidas")?.unwrap_or(DEFAULT_MAX_REPEATED);
    let max_total = positive(obj.get("maxTotal"), "maxTotal")?;
    Ok((max_repeated, max_total))
}

fn positive(value: Option<&Value>, key: &str) -> Result<Option<i32>, ConfigException> {
    let Some(value) = value else {
        return Ok(None);
    };
    let number = value.as_i64().ok_or_else(|| ConfigException::new(format!("config.json: '{key}' precisa ser maior que zero.")))?;
    if number < 1 || number > i32::MAX as i64 {
        return Err(ConfigException::new(format!("config.json: '{key}' precisa ser maior que zero.")));
    }
    Ok(Some(number as i32))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::core::Mode;
    use std::fs;
    use std::path::Path;

    fn load_with(project: &Path, json: &str) -> Result<Config, ConfigException> {
        fs::create_dir_all(project.join(".codecheck")).unwrap();
        fs::write(project.join(".codecheck/config.json"), json).unwrap();
        Config::load(project)
    }

    fn rejected(json: &str, mentioned: &str) {
        static NEXT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let n = NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let project = std::env::temp_dir().join(format!("cck-config-{}-{n}", std::process::id()));
        let _ = fs::remove_dir_all(&project);
        fs::create_dir_all(&project).unwrap();
        let error = load_with(&project, json).expect_err("deveria rejeitar");
        assert!(
            error.to_string().contains(mentioned),
            "mensagem {:?} não cita {mentioned}",
            error.to_string()
        );
        let _ = fs::remove_dir_all(&project);
    }

    #[test]
    fn sem_arquivo_usa_padroes() {
        let project = std::env::temp_dir().join(format!("cck-vazio-{}", std::process::id()));
        let _ = fs::remove_dir_all(&project);
        fs::create_dir_all(&project).unwrap();
        assert!(Config::load(&project).unwrap().not_applicable().is_empty());
        let _ = fs::remove_dir_all(&project);
    }

    #[test]
    fn le_verificacao_nao_aplicavel() {
        let project = std::env::temp_dir().join(format!("cck-na-{}", std::process::id()));
        let _ = fs::remove_dir_all(&project);
        fs::create_dir_all(&project).unwrap();
        let config = load_with(
            &project,
            r#"{ "naoSeAplica": [ { "verificacao": "trivy", "motivo": "projeto sem dependências nem infraestrutura" } ] }"#,
        )
        .unwrap();
        assert_eq!(
            config.not_applicable().get("trivy").map(String::as_str),
            Some("projeto sem dependências nem infraestrutura")
        );
        let _ = fs::remove_dir_all(&project);
    }

    #[test]
    fn rejeita_json_quebrado_chave_desconhecida_e_motivo() {
        rejected("{{", "config.json");
        rejected(r#"{ "ignorar": true }"#, "ignorar");
        rejected(
            r#"{ "naoSeAplica": [ { "verificacao": "trivi", "motivo": "x" } ] }"#,
            "trivi",
        );
        rejected(
            r#"{ "naoSeAplica": [ { "verificacao": "trivy", "motivo": "  " } ] }"#,
            "motivo",
        );
        rejected(r#"{ "naoSeAplica": [ null ] }"#, "naoSeAplica");
        rejected("null", "config.json");
    }

    #[test]
    fn le_as_secoes_de_testes_padroes_e_consultas() {
        let project = std::env::temp_dir().join(format!("cck-full-{}", std::process::id()));
        let _ = fs::remove_dir_all(&project);
        fs::create_dir_all(&project).unwrap();
        let config = load_with(
            &project,
            r#"{ "testes": { "comando": ["mvnw", "verify"] },
                  "padroes": { "desligadas": [ { "regra": "injecao-por-campo", "motivo": "legado" } ], "congelar": true },
                  "consultas": { "maxRepetidas": 3, "maxTotal": 30 },
                  "naoSeAplica": [ { "verificacao": "consultas", "motivo": "sem banco" } ] }"#,
        )
        .unwrap();
        assert_eq!(
            config.suites(),
            &[Suite {
                name: "projeto".into(),
                folder: "".into(),
                command: vec!["mvnw".into(), "verify".into()],
                reports: vec![],
            }]
        );
        assert_eq!(
            config.disabled_rules().get("injecao-por-campo").map(String::as_str),
            Some("legado")
        );
        assert!(config.freeze());
        assert_eq!(config.max_repeated(), 3);
        assert_eq!(config.max_total(), Some(30));
        assert!(config.not_applicable().contains_key("consultas"));
        let defaults = load_with(&project, "{}").unwrap();
        assert!(defaults.suites().is_empty());
        assert_eq!(defaults.max_repeated(), 5);
        assert_eq!(defaults.max_total(), None);
        let _ = fs::remove_dir_all(&project);
    }

    #[test]
    fn rejeita_regra_comando_ou_limite_invalidos() {
        rejected(
            r#"{"padroes":{"desligadas":[{"regra":"nao-existe","motivo":"x"}]}}"#,
            "nao-existe",
        );
        rejected(
            r#"{"padroes":{"desligadas":[{"regra":"injecao-por-campo"}]}}"#,
            "motivo",
        );
        rejected(r#"{"testes":{"comando":[]}}"#, "comando");
        rejected(r#"{"testes":{"comando":[" "]}}"#, "comando");
        rejected(r#"{"consultas":{"maxRepetidas":0}}"#, "maxRepetidas");
        rejected(r#"{"consultas":{"maxTotal":-1}}"#, "maxTotal");
    }

    #[test]
    fn modo_parse_usa_excecao_de_configuracao() {
        let error = Mode::parse("tudo").unwrap_err();
        assert!(error.to_string().contains("tudo"));
    }

    #[test]
    fn varias_suites_e_formato_antigo() {
        let project = std::env::temp_dir().join(format!("cck-suites-{}", std::process::id()));
        let _ = fs::remove_dir_all(&project);
        fs::create_dir_all(&project).unwrap();
        let config = load_with(
            &project,
            r#"{"testes":{"suites":[{"nome":"api","pasta":"api","comando":["dotnet","test"],"relatorios":["r/*.xml"]},{"nome":"java","comando":["mvn","verify"]}]}}"#,
        )
        .unwrap();
        assert_eq!(config.suites()[0].name, "api");
        assert_eq!(config.suites()[0].folder, "api");
        assert_eq!(config.suites()[0].reports, vec!["r/*.xml".to_string()]);
        assert_eq!(config.suites()[1].folder, "");
        let old = load_with(
            &project,
            r#"{"testes":{"comando":["npm","test"],"relatorios":["junit.xml"]}}"#,
        )
        .unwrap();
        assert_eq!(old.suites()[0].name, "projeto");
        assert_eq!(old.suites()[0].reports, vec!["junit.xml".to_string()]);
        let _ = fs::remove_dir_all(&project);
    }

    #[test]
    fn suites_invalidas_sao_erro() {
        for tests in [
            "{}",
            r#"{"suites":[]}"#,
            r#"{"comando":["x"],"suites":[{"nome":"a","comando":["x"]}]}"#,
            r#"{"suites":[null]}"#,
            r#"{"suites":[{"comando":["x"]}]}"#,
            r#"{"suites":[{"nome":" ","comando":["x"]}]}"#,
            r#"{"suites":[{"nome":"a"}]}"#,
            r#"{"suites":[{"nome":"a","comando":["x"]},{"nome":"a","comando":["y"]}]}"#,
            r#"{"suites":[{"nome":"a","pasta":"..","comando":["x"]}]}"#,
            r#"{"suites":[{"nome":"a","pasta":"/etc","comando":["x"]}]}"#,
            r#"{"suites":[{"nome":"a","pasta":"C:/fora","comando":["x"]}]}"#,
            r#"{"comando":["x"],"relatorios":[]}"#,
            r#"{"comando":["x"],"relatorios":[""]}"#,
            r#"{"comando":["x"],"relatorios":["../fora.xml"]}"#,
            r#"{"comando":["x"],"relatorios":["["]}"#,
        ] {
            let project = std::env::temp_dir().join(format!("cck-bad-{}", std::process::id()));
            let _ = fs::remove_dir_all(&project);
            fs::create_dir_all(&project).unwrap();
            let json = format!(r#"{{"testes":{tests}}}"#);
            let error = load_with(&project, &json).expect_err(tests);
            assert!(error.to_string().contains("config.json"), "{tests} -> {error}");
            let _ = fs::remove_dir_all(&project);
        }
    }

    #[test]
    fn imagens_fixadas_por_digest() {
        let pinned = format!("repo/img:1.0@sha256:{}", "a".repeat(64));
        let images = Images::new(pinned.clone(), pinned.clone(), pinned.clone()).unwrap();
        assert_eq!(images.gitleaks(), pinned);
        assert!(Images::new(pinned.clone(), "repo/img:latest".into(), pinned.clone()).is_err());
        assert!(Images::new(pinned.clone(), pinned, "repo/img@sha256:abc".into()).is_err());
        let loaded = Images::load().unwrap();
        assert!(loaded.gitleaks().contains("gitleaks"));
        assert!(loaded.semgrep().contains("semgrep"));
        assert!(loaded.trivy().contains("trivy"));
    }
}
