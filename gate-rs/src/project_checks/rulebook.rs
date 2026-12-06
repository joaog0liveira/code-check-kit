use std::collections::HashMap;
use std::path::Path;

use regex::Regex;
use unicode_normalization::UnicodeNormalization;

use crate::config::ConfigException;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TestRef {
    pub kind: String,
    pub name: String,
    pub literal: bool,
}

impl std::fmt::Display for TestRef {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let text = format!("{}#{}", self.kind, self.name);
        if self.literal {
            write!(formatter, "\"{text}\"")
        } else {
            write!(formatter, "{text}")
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BusinessRule {
    pub id: String,
    pub title: String,
    pub confirmed: bool,
    pub tests: Vec<TestRef>,
}

const KEYS: &[&str] = &["situacao", "origem", "evidencia", "teste"];
const ALWAYS: &[&str] = &["teste", "situacao"];
const ORIGINS: &[&str] = &["codigo", "documentacao", "pessoa"];

pub fn read(project: &Path) -> Result<Option<Vec<BusinessRule>>, ConfigException> {
    let file = project.join(".codecheck").join("regras.md");
    if !file.exists() {
        return Ok(None);
    }
    let bytes = std::fs::read(&file).map_err(|error| ConfigException::new(format!("regras.md: não foi possível ler ({error}).")))?;
    let text = String::from_utf8(bytes).map_err(|_| ConfigException::new("regras.md: salve o arquivo em UTF-8."))?;
    Ok(Some(parse(&text)?))
}

pub fn parse(content: &str) -> Result<Vec<BusinessRule>, ConfigException> {
    let text = content.trim_start_matches('\u{feff}');
    let lines: Vec<&str> = text.lines().collect();
    let mut rules = Vec::new();
    let mut ids = Vec::new();
    let mut current: Option<Draft> = None;
    for (index, line) in lines.iter().enumerate() {
        if let Some((id, title)) = heading(line.trim_end()) {
            if let Some(draft) = current.take() {
                rules.push(draft.build()?);
            }
            if ids.iter().any(|seen| seen == &id) {
                return Err(ConfigException::new(format!("regras.md: identificador repetido {id}.")));
            }
            ids.push(id.clone());
            current = Some(Draft { id, title, items: HashMap::new(), explaining: false });
        } else if looks_like_rule(line) || line.starts_with("## ") || disguise_heading(line, lines.get(index + 1).copied().unwrap_or(""), "R") {
            return Err(ConfigException::new(format!("regras.md: título fora do formato '## R-001 — descrição': {}", line.trim())));
        } else if let Some(draft) = current.as_mut() {
            draft.read(line)?;
        } else if looks_like_item(line) {
            return Err(ConfigException::new(format!(
                "regras.md: item antes do primeiro título '## R-001 — descrição': {}",
                line.trim()
            )));
        }
    }
    if let Some(draft) = current {
        rules.push(draft.build()?);
    }
    Ok(rules)
}

struct Draft {
    id: String,
    title: String,
    items: HashMap<String, String>,
    explaining: bool,
}

impl Draft {
    fn read(&mut self, line: &str) -> Result<(), ConfigException> {
        let parsed = item_line(line);
        let raw_key = parsed.as_ref().map(|(key, _)| key.clone()).unwrap_or_default();
        let key = plain(&raw_key);
        if self.explaining {
            if KEYS.contains(&key.as_str()) || disguise_item(line, KEYS, ALWAYS) {
                return Err(self.error(&format!(
                    "o item '{}' precisa ficar junto dos outros, logo abaixo do título, no formato '- chave: valor'",
                    line.trim()
                )));
            }
        } else if let Some((_, value)) = &parsed {
            if !KEYS.contains(&key.as_str()) {
                return Err(self.error(&format!("item desconhecido '{raw_key}'")));
            }
            if self.items.insert(key.clone(), value.trim().to_string()).is_some() {
                return Err(self.error(&format!("item repetido '{key}'")));
            }
        } else if line.trim().is_empty() {
            self.explaining = !self.items.is_empty();
        } else if disguise_item(line, KEYS, ALWAYS) {
            return Err(self.error(&format!("item fora do formato '- chave: valor': {}", line.trim())));
        } else if !self.items.is_empty() {
            return Err(self.error(&format!("deixe uma linha em branco antes da explicação: {}", line.trim())));
        } else {
            self.explaining = true;
        }
        Ok(())
    }

    fn build(self) -> Result<BusinessRule, ConfigException> {
        let Some(status) = self.items.get("situacao") else {
            return Err(self.error("falta o item 'situacao'"));
        };
        let confirmed = match plain(status).as_str() {
            "confirmada" => true,
            "rascunho" => false,
            _ => return Err(self.error(&format!("situacao '{status}' não é 'rascunho' nem 'confirmada'"))),
        };
        if let Some(origin) = self.items.get("origem") {
            if !ORIGINS.contains(&plain(origin).as_str()) {
                return Err(self.error(&format!("origem desconhecida '{origin}'")));
            }
        }
        let tests = if let Some(value) = self.items.get("teste") { self.tests(value)? } else { Vec::new() };
        Ok(BusinessRule { id: self.id, title: self.title, confirmed, tests })
    }

    fn tests(&self, value: &str) -> Result<Vec<TestRef>, ConfigException> {
        let entry = Regex::new(r#"\s*(?:"([^"]*)"\s*|([^,"]*))(,|$)"#).unwrap();
        let shape = Regex::new(r"^[\p{L}\p{N}_.$]+#[\p{L}\p{N}_$]+$").unwrap();
        let mut tests = Vec::new();
        let mut next = 0;
        loop {
            let Some(found) = entry.captures_at(value, next) else {
                return Err(self.invalid(&value[next..]));
            };
            if found.get(0).unwrap().start() != next {
                return Err(self.invalid(&value[next..]));
            }
            let quoted = found.get(1).map(|item| item.as_str());
            let text = if let Some(quoted) = quoted { quoted.to_string() } else { found.get(2).unwrap().as_str().trim().to_string() };
            let mark = text.find('#');
            let invalid = quoted.is_none() && !shape.is_match(&text)
                || mark.is_none_or(|index| text[..index].trim().is_empty() || text[index + 1..].trim().is_empty());
            if invalid {
                return Err(self.invalid(&text));
            }
            let mark = mark.unwrap();
            tests.push(TestRef { kind: text[..mark].to_string(), name: text[mark + 1..].to_string(), literal: quoted.is_some() });
            if found.get(3).unwrap().as_str().is_empty() {
                return Ok(tests);
            }
            next = found.get(0).unwrap().end();
        }
    }

    fn invalid(&self, test: &str) -> ConfigException {
        self.error(&format!("teste '{}' não está no formato Classe#metodo nem \"arquivo#nome do teste\"", test.trim()))
    }

    fn error(&self, problem: &str) -> ConfigException {
        ConfigException::new(format!("regras.md, {}: {problem}.", self.id))
    }
}

fn heading(line: &str) -> Option<(String, String)> {
    let found = Regex::new(r"^## +(R-\d+) *[—–-] *(\S.*)$").unwrap().captures(line)?;
    Some((found[1].to_string(), found[2].trim().to_string()))
}

fn looks_like_rule(line: &str) -> bool {
    Regex::new(r"^\s*#{1,6}\s*R-\d+.*$").unwrap().is_match(line)
}

fn item_line(line: &str) -> Option<(String, String)> {
    let found = Regex::new(r"^\s*- *(\p{L}+) *:(.*)$").unwrap().captures(line)?;
    Some((found[1].to_string(), found[2].to_string()))
}

fn looks_like_item(line: &str) -> bool {
    if let Some((key, _)) = item_line(line) {
        if KEYS.contains(&plain(&key).as_str()) {
            return true;
        }
    }
    disguise_item(line, KEYS, ALWAYS)
}

pub fn plain(text: &str) -> String {
    text.trim().to_lowercase().nfkd().filter(|character| !combining_mark(*character)).collect()
}

fn combining_mark(character: char) -> bool {
    let code = character as u32;
    (0x0300..=0x036F).contains(&code)
        || (0x1AB0..=0x1AFF).contains(&code)
        || (0x1DC0..=0x1DFF).contains(&code)
        || (0x20D0..=0x20FF).contains(&code)
        || (0xFE20..=0xFE2F).contains(&code)
}

pub(crate) fn disguise_heading(line: &str, next: &str, prefix: &str) -> bool {
    let decoration = Regex::new(r"^(?:[\s\p{Z}\u{200B}\u{200C}\u{200D}\u{FEFF}>*_+#＃-]|\d+[.)])+").unwrap();
    let bare = decoration.replace(line, "");
    let start = Regex::new(&format!(r"(?i)^{prefix}-\d+.*$")).unwrap().is_match(&bare);
    let title = Regex::new(&format!(r"(?i)^{prefix}-\d+[\s\p{{Z}}]*[—–:-].*$")).unwrap().is_match(&bare);
    let underline = Regex::new(r"^\s*(?:-{3,}|=+)\s*$").unwrap().is_match(next);
    start && (bare.len() < line.len() || title || underline)
}

pub(crate) fn disguise_item(line: &str, keys: &[&str], always: &[&str]) -> bool {
    let item = Regex::new(r"^[\s\p{Z}\u{200B}\u{FEFF}>]*((?:[-*+•]|\d+[.)])[\s\p{Z}\u{200B}]*)?([*_`]*)(\p{L}+)[*_`]*[\s\p{Z}]*:.*$").unwrap();
    let Some(found) = item.captures(line) else {
        return false;
    };
    let key = plain(&found[3]);
    let decorated = found.get(1).is_some() || !found.get(2).map(|part| part.as_str()).unwrap_or("").is_empty();
    always.contains(&key.as_str()) || decorated && keys.contains(&key.as_str())
}
