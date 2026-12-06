use std::collections::{HashMap, HashSet};
use std::path::Path;

use regex::Regex;

use crate::config::ConfigException;
use crate::project_checks::rulebook::{self, disguise_heading, disguise_item, plain};

const KEYS: &[&str] = &["tipo", "situacao", "origem", "evidencia", "virou"];
const ALWAYS: &[&str] = &["situacao", "virou"];
const TYPES: &[&str] = &["contexto", "decisao", "defeito", "falso-alarme"];
const ORIGINS: &[&str] = &["codigo", "documentacao", "pessoa", "gate"];

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Lesson {
    pub id: String,
    pub title: String,
    pub kind: String,
    pub approved: bool,
    pub pattern: Option<String>,
    pub rule: Option<String>,
}

pub fn read(project: &Path) -> Result<Option<Vec<Lesson>>, ConfigException> {
    let file = project.join(".codecheck").join("memoria.md");
    if !file.exists() {
        return Ok(None);
    }
    let bytes = std::fs::read(&file).map_err(|error| {
        ConfigException::new(format!("memoria.md: não foi possível ler ({error})."))
    })?;
    let text = String::from_utf8(bytes).map_err(|_| ConfigException::new("memoria.md: salve o arquivo em UTF-8."))?;
    let lessons = parse_text(&text)?;
    check_rules(project, &lessons)?;
    Ok(Some(lessons))
}

pub fn parse_text(content: &str) -> Result<Vec<Lesson>, ConfigException> {
    let text = content.trim_start_matches('\u{feff}');
    let lines: Vec<&str> = text.lines().collect();
    let mut lessons = Vec::new();
    let mut ids = Vec::new();
    let mut current: Option<Draft> = None;
    for (index, line) in lines.iter().enumerate() {
        if let Some((id, title)) = heading(line.trim_end()) {
            if let Some(draft) = current.take() {
                lessons.push(draft.build()?);
            }
            if ids.iter().any(|seen| seen == &id) {
                return Err(ConfigException::new(format!("memoria.md: identificador repetido {id}.")));
            }
            ids.push(id.clone());
            current = Some(Draft { id, title, items: HashMap::new(), explaining: false });
        } else if looks_like_lesson(line)
            || line.starts_with("## ")
            || disguise_heading(line, lines.get(index + 1).copied().unwrap_or(""), "M")
        {
            return Err(ConfigException::new(format!(
                "memoria.md: título fora do formato '## M-001 — descrição': {}",
                line.trim()
            )));
        } else if let Some(draft) = current.as_mut() {
            draft.read(line)?;
        } else if looks_like_item(line) {
            return Err(ConfigException::new(format!(
                "memoria.md: item antes do primeiro título '## M-001 — descrição': {}",
                line.trim()
            )));
        }
    }
    if let Some(draft) = current {
        lessons.push(draft.build()?);
    }
    Ok(lessons)
}

fn check_rules(project: &Path, lessons: &[Lesson]) -> Result<(), ConfigException> {
    let cited: Vec<&str> = lessons.iter().filter(|lesson| lesson.approved).filter_map(|lesson| lesson.rule.as_deref()).collect();
    if cited.is_empty() {
        return Ok(());
    }
    let mut existing = HashSet::new();
    if let Some(rules) = rulebook::read(project)? {
        for rule in rules {
            existing.insert(rule.id);
        }
    }
    for rule in cited {
        if !existing.contains(rule) {
            return Err(ConfigException::new(format!(
                "memoria.md: a lição aprovada cita {rule}, que não existe em regras.md."
            )));
        }
    }
    Ok(())
}

struct Draft {
    id: String,
    title: String,
    items: HashMap<String, String>,
    explaining: bool,
}

impl Draft {
    fn read(&mut self, line: &str) -> Result<(), ConfigException> {
        let found = item_line(line);
        let key = found.as_ref().map(|(key, _)| plain(key)).unwrap_or_default();
        if self.explaining {
            if KEYS.contains(&key.as_str()) || disguise_item(line, KEYS, ALWAYS) {
                return Err(self.error(&format!(
                    "o item '{}' precisa ficar junto dos outros, logo abaixo do título, no formato '- chave: valor'",
                    line.trim()
                )));
            }
        } else if let Some((raw, value)) = found {
            if !KEYS.contains(&key.as_str()) {
                return Err(self.error(&format!("item desconhecido '{raw}'")));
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

    fn build(self) -> Result<Lesson, ConfigException> {
        let kind = self.required("tipo")?;
        if !TYPES.contains(&plain(&kind).as_str()) {
            return Err(self.error(&format!("tipo '{kind}' não é contexto, decisao, defeito nem falso-alarme")));
        }
        let status = self.required("situacao")?;
        let approved = match plain(&status).as_str() {
            "aprovada" => true,
            "proposta" => false,
            _ => return Err(self.error(&format!("situacao '{status}' não é 'proposta' nem 'aprovada'"))),
        };
        if let Some(origin) = self.items.get("origem") {
            if !ORIGINS.contains(&plain(origin).as_str()) {
                return Err(self.error(&format!("origem desconhecida '{origin}'")));
            }
        }
        let becomes = self.items.get("virou").map(|value| value.trim()).unwrap_or("nada");
        let rule_shape = Regex::new(r"^R-\d+$").unwrap();
        let pattern_shape = Regex::new(r"^padrao +([a-z0-9]+(?:-[a-z0-9]+)*)$").unwrap();
        let (pattern, rule) = if rule_shape.is_match(becomes) {
            (None, Some(becomes.to_string()))
        } else if pattern_shape.is_match(becomes) {
            (Some(becomes["padrao".len()..].trim().to_string()), None)
        } else if plain(becomes) == "nada" {
            (None, None)
        } else {
            return Err(self.error(&format!("virou '{becomes}' não é 'nada', 'R-001' nem 'padrao nome-da-regra'")));
        };
        Ok(Lesson { id: self.id, title: self.title, kind: plain(&kind), approved, pattern, rule })
    }

    fn required(&self, key: &str) -> Result<String, ConfigException> {
        self.items.get(key).cloned().ok_or_else(|| self.error(&format!("falta o item '{key}'")))
    }

    fn error(&self, problem: &str) -> ConfigException {
        ConfigException::new(format!("memoria.md, {}: {problem}.", self.id))
    }
}

fn heading(line: &str) -> Option<(String, String)> {
    let found = Regex::new(r"^## +(M-\d+) *[—–-] *(\S.*)$").unwrap().captures(line)?;
    Some((found[1].to_string(), found[2].trim().to_string()))
}

fn looks_like_lesson(line: &str) -> bool {
    Regex::new(r"^\s*#{1,6}\s*M-\d+.*$").unwrap().is_match(line)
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

#[cfg(test)]
mod tests {
    use super::*;

    const EXAMPLE: &str = "\
# Memória do projeto

Texto de apresentação, ignorado.

## M-001 — Preço sempre vem do servidor, já houve erro aqui
- tipo: defeito
- situacao: aprovada
- origem: pessoa
- evidencia: api/PedidoService.cs
- virou: R-004

Explicação livre.
- Atenção: vale para cupom também.

## M-002 - A API usa .NET 8 e Entity Framework
- tipo: contexto
- situação: proposta

## M-003 — Consulta montada com texto
- tipo: defeito
- situacao: aprovada
- virou: padrao sql-sem-parametro
";

    fn project(name: &str) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!("cck-mem-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(dir.join(".codecheck")).unwrap();
        dir
    }

    fn read_with(dir: &Path, content: &str) -> Result<Vec<Lesson>, ConfigException> {
        std::fs::write(dir.join(".codecheck/regras.md"), "## R-004 — Preço no servidor\n\n- situacao: rascunho\n").unwrap();
        std::fs::write(dir.join(".codecheck/memoria.md"), content).unwrap();
        read(dir)?.ok_or_else(|| ConfigException::new("vazio"))
    }

    #[test]
    fn sem_arquivo_devolve_vazio() {
        let dir = project("vazio");
        assert!(read(&dir).unwrap().is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn le_licoes_e_regras() {
        let dir = project("exemplo");
        let lessons = read_with(&dir, EXAMPLE).unwrap();
        assert_eq!(lessons, vec![
            Lesson { id: "M-001".into(), title: "Preço sempre vem do servidor, já houve erro aqui".into(), kind: "defeito".into(), approved: true, pattern: None, rule: Some("R-004".into()) },
            Lesson { id: "M-002".into(), title: "A API usa .NET 8 e Entity Framework".into(), kind: "contexto".into(), approved: false, pattern: None, rule: None },
            Lesson { id: "M-003".into(), title: "Consulta montada com texto".into(), kind: "defeito".into(), approved: true, pattern: Some("sql-sem-parametro".into()), rule: None },
        ]);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn modelo_vazio_e_valido() {
        let dir = project("modelo");
        let template = include_str!("../../templates/memoria.md");
        std::fs::write(dir.join(".codecheck/memoria.md"), template).unwrap();
        assert!(read(&dir).unwrap().unwrap().is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn laco_de_formato_e_erro() {
        let dir = project("laco");
        for items in [
            "- tipo: defeito\n- situacao: aprovda\n",
            "- tipo: sonho\n- situacao: proposta\n",
            "- tipo: defeito\n- situacao: proposta\n- origem: boato\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: padrao ../fora\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: padrao Maiuscula\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: padrao a/b\n",
            "- tipo: defeito\n- situacao: proposta\n- virou: tudo\n",
            "- tipo: defeito\n- situacao: aprovada\n- virou: R-009\n",
            "- situacao: proposta\n",
            "- tipo: defeito\n",
            "- tipo: defeito\n- tipo: defeito\n- situacao: proposta\n",
            "- tipo: defeito\n- cor: azul\n- situacao: proposta\n",
            "- tipo: defeito\nsituacao: aprovada\n",
            "- tipo: defeito\n- situacao: proposta\ntexto sem linha em branco\n",
            "- tipo: defeito\n- situacao: proposta\n\nexplicação\n- situacao: aprovada\n",
            "- tipo: defeito\n- situacao: proposta\n\nexplicação\n* **situacao**: aprovada\n",
            "- tipo: defeito\n- situacao: proposta\n\n> virou: padrao x\n",
        ] {
            let error = read_with(&dir, &format!("## M-001 — Algo\n{items}")).unwrap_err().to_string();
            assert!(error.contains("memoria.md"), "{items} -> {error}");
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn titulo_disfarçado_e_item_antes_sao_erro() {
        let dir = project("titulo");
        for content in [
            "### M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n",
            "**M-001 — Algo**\n- tipo: defeito\n- situacao: aprovada\n",
            "M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n",
            "- M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n",
            "M-001\n-----\n- tipo: defeito\n- situacao: aprovada\n",
            "## M-001 Algo sem travessão\n- tipo: defeito\n- situacao: aprovada\n",
            "## Preço sem identificador\n- tipo: defeito\n- situacao: aprovada\n",
        ] {
            let error = read_with(&dir, content).unwrap_err().to_string();
            assert!(error.contains("título fora do formato"), "{content} -> {error}");
        }
        for content in [
            "Lição M-001: sem exit\n- tipo: defeito\n- situacao: aprovada\n",
            "**Lição M-001 — sem exit**\n- situacao: aprovada\n- virou: padrao x\n",
            "<h2>M-001 — sem exit</h2>\n- tipo: defeito\n- situacao: aprovada\n",
            "Texto\n\n* **situacao**: aprovada\n",
            "situacao: aprovada\n",
        ] {
            let error = read_with(&dir, content).unwrap_err().to_string();
            assert!(error.contains("antes do primeiro título"), "{content} -> {error}");
        }
        let repeated = read_with(&dir, "## M-001 — Algo\n- tipo: defeito\n- situacao: proposta\n\n## M-001 — Algo\n- tipo: defeito\n- situacao: proposta\n").unwrap_err().to_string();
        assert!(repeated.contains("repetido"), "{repeated}");
        std::fs::write(dir.join(".codecheck/memoria.md"), [b'#', 0xE9, 0xFF, b'\n']).unwrap();
        let utf = read(&dir).unwrap_err().to_string();
        assert!(utf.contains("UTF-8"), "{utf}");
        let proposed = read_with(&dir, "## M-001 — Algo\n- tipo: defeito\n- situacao: proposta\n- virou: R-009\n").unwrap();
        assert_eq!(proposed.len(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
