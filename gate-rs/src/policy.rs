use std::collections::{BTreeMap, HashSet};
use std::path::Path;

use chrono::NaiveDate;

use crate::config::{Config, ConfigException};
use crate::gitinfo::GitRepo;
use crate::process::CommandRunner;
use crate::project_checks::rulebook;
use crate::waivers::Waivers;

const POLICY_FILES: &[&str] = &[
    ".codecheck/config.json",
    ".codecheck/excecoes.json",
    ".codecheck/regras.md",
    ".codecheck/memoria.md",
];
const POLICY_FOLDERS: &[&str] = &[".codecheck/semgrep/", ".codecheck/frozen/", ".github/workflows/"];
const IGNORE_FILES: &[&str] = &[".gitleaksignore", ".semgrepignore", ".trivyignore"];
const ANNOTATIONS: &[&str] = &["@MaxQueries", "@PublicEndpoint"];

#[derive(Debug)]
pub struct Policy {
    pub config: Config,
    pub waivers: Waivers,
    pub notes: Vec<String>,
}

pub enum PolicyFailure {
    Config(ConfigException),
    Io(std::io::Error),
}

pub fn local(project: &Path, today: NaiveDate) -> Result<Policy, ConfigException> {
    Ok(Policy {
        config: Config::load(project)?,
        waivers: Waivers::load(project, today)?,
        notes: Vec::new(),
    })
}

pub fn from_base(
    project: &Path,
    runner: &dyn CommandRunner,
    reference: &str,
    today: NaiveDate,
) -> Result<Policy, PolicyFailure> {
    let repo = GitRepo::new(project, runner);
    let exists = repo.is_repository() && repo.resolves(reference).map_err(PolicyFailure::Io)?;
    if !exists {
        return Err(PolicyFailure::Config(ConfigException::new(format!(
            "A base '{reference}' não existe neste clone. No GitHub Actions use 'fetch-depth: 0' e o nome completo, como origin/main."
        ))));
    }
    if repo.list_tracked(reference, ".codecheck").map_err(PolicyFailure::Io)?.is_empty() {
        let mut policy = local(project, today).map_err(PolicyFailure::Config)?;
        policy.notes.push(format!(
            "A base {reference} não tem .codecheck (primeira adoção do kit): valeu a política do próprio pull request."
        ));
        return Ok(policy);
    }
    let config = match read_base(&repo, reference, ".codecheck/config.json", Config::parse)? {
        Some(config) => config,
        None => Config::defaults(),
    };
    let waivers = match read_base(&repo, reference, ".codecheck/excecoes.json", |text| Waivers::parse(text, today))? {
        Some(waivers) => waivers,
        None => Waivers::none(),
    };
    let mut notes = vec![format!(
        "Configuração e exceções lidas da base {reference}; as do pull request não valem."
    )];
    let changes = since(project, &repo, reference).map_err(PolicyFailure::Io)?;
    if !changes.is_empty() {
        notes.push(format!(
            "Mudanças na política desde {reference} (revise antes de aprovar):\n- {}",
            changes.join("\n- ")
        ));
    }
    Ok(Policy { config, waivers, notes })
}

fn read_base<T>(
    repo: &GitRepo,
    reference: &str,
    path: &str,
    parse: impl FnOnce(&str) -> Result<T, ConfigException>,
) -> Result<Option<T>, PolicyFailure> {
    let Some(text) = repo.show(reference, path).map_err(PolicyFailure::Io)? else {
        return Ok(None);
    };
    parse(&text).map(Some).map_err(|error| {
        PolicyFailure::Config(ConfigException::new(format!("Política da base {reference}: {error}")))
    })
}

fn since(project: &Path, repo: &GitRepo, reference: &str) -> std::io::Result<Vec<String>> {
    let mut changes = Vec::new();
    for (path, status) in repo.changes(reference)? {
        let name = path.rsplit('/').next().unwrap_or(&path);
        if POLICY_FILES.contains(&path.as_str())
            || POLICY_FOLDERS.iter().any(|folder| path.starts_with(folder))
            || IGNORE_FILES.contains(&name)
        {
            changes.push(format!("{path} ({})", label(&status)));
        }
    }
    changes.extend(annotations(repo, reference)?);
    changes.extend(rules(project, repo, reference)?);
    changes.extend(lessons(project, repo, reference)?);
    Ok(changes)
}

fn label(status: &str) -> &'static str {
    match status {
        "A" => "adicionado",
        "D" => "removido",
        _ => "alterado",
    }
}

fn annotations(repo: &GitRepo, reference: &str) -> std::io::Result<Vec<String>> {
    let mut found = Vec::new();
    for (path, lines) in repo.added_lines(reference)? {
        if !path.ends_with(".java") {
            continue;
        }
        for annotation in ANNOTATIONS {
            if lines.iter().any(|line| line.contains(annotation)) {
                let note = format!("{annotation} acrescentada em {path}");
                if !found.contains(&note) {
                    found.push(note);
                }
            }
        }
    }
    Ok(found)
}

fn rules(project: &Path, repo: &GitRepo, reference: &str) -> std::io::Result<Vec<String>> {
    let mut changes = Vec::new();
    let Some(before) = repo.show(reference, ".codecheck/regras.md")? else {
        return Ok(changes);
    };
    match compare_rules(project, &before) {
        Ok(found) => changes.extend(found),
        Err(error) => changes.push(format!("regras.md não pôde ser comparado: {error}")),
    }
    Ok(changes)
}

fn compare_rules(project: &Path, before: &str) -> Result<Vec<String>, ConfigException> {
    let mut now = BTreeMap::new();
    if let Some(rules) = rulebook::read(project)? {
        for rule in rules {
            now.insert(rule.id.clone(), rule);
        }
    }
    let mut changes = Vec::new();
    for old in rulebook::parse(before)? {
        let current = now.get(&old.id);
        if old.confirmed && current.is_none_or(|rule| !rule.confirmed || rule.tests != old.tests) {
            let verb = if current.is_none() { "removida" } else { "alterada" };
            changes.push(format!("regra de negócio confirmada {verb}: {}", old.id));
        }
    }
    Ok(changes)
}

fn lessons(project: &Path, repo: &GitRepo, reference: &str) -> std::io::Result<Vec<String>> {
    let mut changes = Vec::new();
    let Some(before) = repo.show(reference, ".codecheck/memoria.md")? else {
        return Ok(changes);
    };
    match compare_lessons(project, &before) {
        Ok(found) => changes.extend(found),
        Err(error) => changes.push(format!("memoria.md não pôde ser comparado: {error}")),
    }
    Ok(changes)
}

fn compare_lessons(project: &Path, before: &str) -> Result<Vec<String>, ConfigException> {
    let file = project.join(".codecheck").join("memoria.md");
    let approved = if file.exists() {
        let text = std::fs::read_to_string(&file)
            .map_err(|error| ConfigException::new(format!("memoria.md: não foi possível ler ({error}).")))?;
        approved_ids(&text)?.into_iter().collect::<HashSet<_>>()
    } else {
        HashSet::new()
    };
    let mut changes = Vec::new();
    for id in approved_ids(before)? {
        if !approved.contains(&id) {
            changes.push(format!("lição aprovada removida ou voltou a proposta: {id}"));
        }
    }
    Ok(changes)
}

fn approved_ids(content: &str) -> Result<Vec<String>, ConfigException> {
    let text = content.trim_start_matches('\u{feff}');
    let mut approved = Vec::new();
    let mut current: Option<Draft> = None;
    for line in text.lines() {
        if let Some(id) = heading(line.trim_end()) {
            if let Some(draft) = current.take() {
                let id = draft.id.clone();
                if draft.finish()? {
                    approved.push(id);
                }
            }
            current = Some(Draft { id, tipo: None, situacao: None });
        } else if let Some(draft) = current.as_mut() {
            draft.read(line)?;
        }
    }
    if let Some(draft) = current {
        let id = draft.id.clone();
        if draft.finish()? {
            approved.push(id);
        }
    }
    Ok(approved)
}

struct Draft {
    id: String,
    tipo: Option<String>,
    situacao: Option<String>,
}

impl Draft {
    fn read(&mut self, line: &str) -> Result<(), ConfigException> {
        let Some(rest) = line.trim().strip_prefix('-') else {
            return Ok(());
        };
        let Some((key, value)) = rest.trim().split_once(':') else {
            return Ok(());
        };
        let key = rulebook::plain(key);
        let value = value.trim().to_string();
        match key.as_str() {
            "tipo" => self.tipo = Some(value),
            "situacao" => self.situacao = Some(value),
            "origem" | "evidencia" | "virou" => {}
            _ if !key.is_empty() => {
                return Err(ConfigException::new(format!("memoria.md, {}: item desconhecido '{key}'.", self.id)));
            }
            _ => {}
        }
        Ok(())
    }

    fn finish(&self) -> Result<bool, ConfigException> {
        let Some(tipo) = self.tipo.clone() else {
            return Err(ConfigException::new(format!("memoria.md, {}: falta o item 'tipo'.", self.id)));
        };
        if !matches!(rulebook::plain(&tipo).as_str(), "contexto" | "decisao" | "defeito" | "falso-alarme") {
            return Err(ConfigException::new(format!(
                "memoria.md, {}: tipo '{tipo}' não é contexto, decisao, defeito nem falso-alarme.",
                self.id
            )));
        }
        let Some(situacao) = self.situacao.clone() else {
            return Err(ConfigException::new(format!("memoria.md, {}: falta o item 'situacao'.", self.id)));
        };
        match rulebook::plain(&situacao).as_str() {
            "aprovada" => Ok(true),
            "proposta" => Ok(false),
            _ => Err(ConfigException::new(format!(
                "memoria.md, {}: situacao '{situacao}' não é 'proposta' nem 'aprovada'.",
                self.id
            ))),
        }
    }
}

fn heading(line: &str) -> Option<String> {
    let rest = line.trim_end().strip_prefix("##")?.trim_start();
    let rest = rest.strip_prefix("M-")?;
    let digits = rest.find(|character: char| !character.is_ascii_digit()).unwrap_or(rest.len());
    if digits == 0 {
        return None;
    }
    let title = rest[digits..].trim_start().strip_prefix(['—', '–', '-'])?.trim();
    if title.is_empty() { None } else { Some(format!("M-{}", &rest[..digits])) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::process::SystemCommandRunner;
    use std::process::Command;

    const TODAY: NaiveDate = NaiveDate::from_ymd_opt(2026, 12, 6).unwrap();
    const WAIVER: &str = "{\"excecoes\":[{\"verificacao\":\"trivy\",\"regra\":\"CVE-1\",\"arquivo\":\"pom.xml\",\"responsavel\":\"maria\",\"motivo\":\"x\",\"mitigacao\":\"y\",\"validade\":\"2027-03-01\"}]}";
    const RULES: &str = "## R-001 — Preço no servidor\n\n- situacao: confirmada\n- teste: PrecoTest#a\n\n## R-002 — Só o dono vê\n\n- situacao: confirmada\n- teste: DonoTest#b\n";

    fn git(dir: &Path, args: &[&str]) {
        static LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());
        let _guard = if args.first() == Some(&"init") { Some(LOCK.lock().unwrap()) } else { None };
        let status = Command::new("git")
            .args(args)
            .current_dir(dir)
            .env("GIT_AUTHOR_NAME", "Teste")
            .env("GIT_AUTHOR_EMAIL", "teste@example.com")
            .env("GIT_COMMITTER_NAME", "Teste")
            .env("GIT_COMMITTER_EMAIL", "teste@example.com")
            .status()
            .unwrap();
        assert!(status.success(), "git {args:?}");
    }

    fn write(dir: &Path, path: &str, content: &str) {
        let file = dir.join(path);
        std::fs::create_dir_all(file.parent().unwrap()).unwrap();
        std::fs::write(file, content).unwrap();
    }

    fn project() -> std::path::PathBuf {
        static NEXT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let n = NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let dir = std::env::temp_dir().join(format!("cck-policy-{}-{n}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        git(&dir, &["init", "-q"]);
        write(&dir, ".codecheck/config.json", "{\"consultas\":{\"maxRepetidas\":5}}");
        write(&dir, ".codecheck/regras.md", RULES);
        write(&dir, ".codecheck/memoria.md", "## M-001 — Algo\n- tipo: defeito\n- situacao: aprovada\n");
        write(&dir, "src/A.java", "class A {}\n");
        git(&dir, &["add", "."]);
        git(&dir, &["commit", "-q", "-m", "base"]);
        git(&dir, &["branch", "-M", "main"]);
        git(&dir, &["checkout", "-q", "-b", "pr"]);
        dir
    }

    fn loosen(dir: &Path) {
        write(dir, ".codecheck/config.json", "{\"naoSeAplica\":[{\"verificacao\":\"trivy\",\"motivo\":\"x\"}]}");
        write(dir, ".codecheck/excecoes.json", WAIVER);
        write(dir, ".codecheck/regras.md", "## R-001 — Preço no servidor\n\n- situacao: rascunho\n- teste: PrecoTest#a\n");
        write(dir, ".codecheck/memoria.md", "## M-001 — Algo\n- tipo: defeito\n- situacao: proposta\n");
        write(dir, ".semgrepignore", "src/\n");
        write(dir, ".github/workflows/ci.yml", "name: ci\n");
        write(dir, ".codecheck/semgrep/x.yaml", "rules: []\n");
        write(dir, "src/A.java", "class A {\n    @PublicEndpoint(\"x\") void f() {}\n    @MaxQueries(50) void g() {}\n}\n");
        write(dir, "src/B.java", "class B {\n    @PublicEndpoint(\"y\") void f() {}\n}\n");
        git(dir, &["add", "."]);
        git(dir, &["commit", "-q", "-m", "afrouxa"]);
    }

    fn base(dir: &Path, reference: &str) -> Result<Policy, PolicyFailure> {
        from_base(dir, &SystemCommandRunner, reference, TODAY)
    }

    #[test]
    fn configuracao_e_excecoes_do_pull_request_nao_valem() {
        let dir = project();
        loosen(&dir);
        let policy = base(&dir, "main").unwrap();
        assert!(policy.config.not_applicable().is_empty());
        assert!(policy.waivers.all().is_empty());
        assert!(policy.notes[0].contains("lidas da base main"));
        let own = local(&dir, TODAY).unwrap();
        assert!(own.config.not_applicable().contains_key("trivy"));
        assert_eq!(own.waivers.all().len(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn cada_tipo_de_afrouxamento_aparece_no_resumo() {
        let dir = project();
        loosen(&dir);
        let note = base(&dir, "main").unwrap().notes.into_iter().nth(1).unwrap();
        for piece in [
            "Mudanças na política desde main",
            ".codecheck/config.json (alterado)",
            ".codecheck/excecoes.json (adicionado)",
            ".codecheck/regras.md (alterado)",
            ".codecheck/memoria.md (alterado)",
            ".semgrepignore (adicionado)",
            ".github/workflows/ci.yml (adicionado)",
            ".codecheck/semgrep/x.yaml (adicionado)",
            "regra de negócio confirmada alterada: R-001",
            "regra de negócio confirmada removida: R-002",
            "lição aprovada removida ou voltou a proposta: M-001",
            "@PublicEndpoint acrescentada em src/A.java",
            "@MaxQueries acrescentada em src/A.java",
            "@PublicEndpoint acrescentada em src/B.java",
        ] {
            assert!(note.contains(piece), "falta {piece} em {note}");
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn sem_mudanca_na_politica_nao_ha_aviso() {
        let dir = project();
        write(&dir, "src/A.java", "class A { int x; }\n");
        git(&dir, &["add", "."]);
        git(&dir, &["commit", "-q", "-m", "codigo"]);
        assert_eq!(base(&dir, "main").unwrap().notes.len(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn teste_da_regra_trocado_aparece_como_alterada() {
        let dir = project();
        write(&dir, ".codecheck/regras.md", "## R-001 — Preço no servidor\n\n- situacao: confirmada\n- teste: Outro#a\n\n## R-002 — Só o dono vê\n\n- situacao: confirmada\n- teste: DonoTest#b\n");
        git(&dir, &["add", "."]);
        git(&dir, &["commit", "-q", "-m", "teste"]);
        let note = base(&dir, "main").unwrap().notes.into_iter().nth(1).unwrap();
        assert!(note.contains("regra de negócio confirmada alterada: R-001"), "{note}");
        assert!(!note.contains("R-002"));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn referencia_inexistente_ou_suspeita_e_erro() {
        let dir = project();
        for reference in ["naoexiste", "origin/main", "-x", "--upload-pack=x", "main; ls", ""] {
            let error = match base(&dir, reference) {
                Err(PolicyFailure::Config(error)) => error.to_string(),
                other => panic!("{reference}: {other:?}"),
            };
            assert!(error.contains("fetch-depth: 0"), "{reference} -> {error}");
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn base_sem_politica_usa_a_do_pull_request_e_avisa() {
        let dir = project();
        git(&dir, &["checkout", "-q", "--orphan", "vazia"]);
        git(&dir, &["rm", "-rf", "-q", "."]);
        write(&dir, "LEIAME.md", "x\n");
        git(&dir, &["add", "LEIAME.md"]);
        git(&dir, &["commit", "-q", "-m", "vazia"]);
        git(&dir, &["checkout", "-q", "pr"]);
        write(&dir, ".codecheck/config.json", "{\"naoSeAplica\":[{\"verificacao\":\"trivy\",\"motivo\":\"x\"}]}");
        let policy = base(&dir, "vazia").unwrap();
        assert!(policy.config.not_applicable().contains_key("trivy"));
        assert_eq!(policy.notes.len(), 1);
        assert!(policy.notes[0].contains("primeira adoção"));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn configuracao_invalida_na_base_e_erro_que_cita_a_base() {
        let dir = project();
        git(&dir, &["checkout", "-q", "main"]);
        write(&dir, ".codecheck/config.json", "{\"nada\":1}");
        git(&dir, &["add", "."]);
        git(&dir, &["commit", "-q", "-m", "ruim"]);
        git(&dir, &["checkout", "-q", "pr"]);
        let error = match base(&dir, "main") {
            Err(PolicyFailure::Config(error)) => error.to_string(),
            other => panic!("{other:?}"),
        };
        assert!(error.contains("Política da base main"), "{error}");
        let _ = std::fs::remove_dir_all(&dir);
    }
}

impl std::fmt::Debug for PolicyFailure {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Config(error) => write!(formatter, "{error}"),
            Self::Io(error) => write!(formatter, "{error}"),
        }
    }
}
