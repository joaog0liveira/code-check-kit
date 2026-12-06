use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Component, Path, PathBuf};

use chrono::{DateTime, NaiveDate, TimeZone, Utc};

use crate::bundle::{delete_tree, RulesBundle};
use crate::config::{Config, ConfigException, Images};
use crate::core::{CheckResult, GateDecision, Mode};
use crate::gitinfo::GitRepo;
use crate::memory;
use crate::policy::{self, PolicyFailure};
use crate::project_checks::rulebook;
use crate::process::CommandRunner;
use crate::report::render;
use crate::waivers::Waivers;

pub struct ScanContext<'a> {
    pub project_dir: &'a Path,
    pub out_dir: &'a Path,
    pub rules_dir: &'a Path,
    pub mode: Mode,
    pub images: &'a Images,
    pub runner: &'a dyn CommandRunner,
    pub config: &'a Config,
}

pub trait Scanner {
    fn id(&self) -> &str;
    fn runs_in(&self, mode: Mode) -> bool;
    fn run(&self, ctx: &ScanContext) -> CheckResult;
}

pub struct Gate<'a> {
    scanners: Vec<Box<dyn Scanner + 'a>>,
    runner: &'a dyn CommandRunner,
}

impl<'a> Gate<'a> {
    pub fn new(scanners: Vec<Box<dyn Scanner + 'a>>, runner: &'a dyn CommandRunner) -> Self {
        Self { scanners, runner }
    }

    pub fn check(&self, project: &Path, mode: Mode, base: Option<&str>) -> Result<GateDecision, GateFailure> {
        self.check_on(project, mode, base, local_today())
    }

    pub(crate) fn check_on(
        &self,
        project: &Path,
        mode: Mode,
        base: Option<&str>,
        today: NaiveDate,
    ) -> Result<GateDecision, GateFailure> {
        let project = normalize(project);
        require_plain(&project.join(".codecheck"))?;
        require_plain(&project.join(".codecheck").join("out"))?;
        let (config, waivers, policy_notes) = if let Some(reference) = base {
            match policy::from_base(&project, self.runner, reference, today) {
                Ok(loaded) => (loaded.config, loaded.waivers, loaded.notes),
                Err(PolicyFailure::Config(error)) => return Err(GateFailure::Config(error)),
                Err(PolicyFailure::Io(error)) => return Err(GateFailure::Io(error)),
            }
        } else {
            (
                Config::load(&project).map_err(GateFailure::Config)?,
                Waivers::load(&project, today).map_err(GateFailure::Config)?,
                Vec::new(),
            )
        };
        if mode == Mode::Full && !config.not_applicable().contains_key("regras") {
            rulebook::read(&project).map_err(GateFailure::Config)?;
        }
        let mut notes = if mode == Mode::Staged {
            Vec::new()
        } else {
            pending_lessons(&project).map_err(GateFailure::Config)?
        };
        notes.extend(policy_notes);
        let images = Images::load().map_err(GateFailure::Config)?;
        let out = project.join(".codecheck").join("out");
        delete_tree(&out).map_err(GateFailure::Io)?;
        std::fs::create_dir_all(&out).map_err(GateFailure::Io)?;
        std::fs::write(out.join(".gitignore"), "*\n").map_err(GateFailure::Io)?;
        let bundle = RulesBundle::extract().map_err(GateFailure::Io)?;
        let context = ScanContext {
            project_dir: &project,
            out_dir: &out,
            rules_dir: bundle.directory(),
            mode,
            images: &images,
            runner: self.runner,
            config: &config,
        };
        let mut results = Vec::new();
        for scanner in &self.scanners {
            if !scanner.runs_in(mode) {
                continue;
            }
            if let Some(reason) = config.not_applicable().get(scanner.id()) {
                results.push(CheckResult::not_applicable(scanner.id(), reason));
                continue;
            }
            results.push(run_scanner(scanner.as_ref(), &context));
        }
        let applied = waivers.apply(results, today);
        notes.extend(applied.notes);
        let decision = GateDecision::of(applied.results);
        let commit = GitRepo::new(&project, self.runner).head().unwrap_or_else(|_| "desconhecido".into());
        let when = Utc
            .timestamp_opt(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0), 0)
            .single()
            .unwrap_or_else(|| DateTime::<Utc>::from_timestamp(0, 0).unwrap())
            .fixed_offset();
        let text = render(&decision, mode, &commit, when, &images, &notes);
        std::fs::write(out.join("summary.md"), &text).map_err(GateFailure::Io)?;
        Ok(decision)
    }
}

fn pending_lessons(project: &Path) -> Result<Vec<String>, ConfigException> {
    let Some(lessons) = memory::read(project)? else {
        return Ok(Vec::new());
    };
    let ids = lessons.into_iter().filter(|lesson| !lesson.approved).map(|lesson| lesson.id).collect::<Vec<_>>();
    if ids.is_empty() {
        Ok(Vec::new())
    } else {
        Ok(vec![format!("Lições esperando revisão: {}", ids.join(", "))])
    }
}

fn run_scanner(scanner: &dyn Scanner, ctx: &ScanContext) -> CheckResult {
    let id = scanner.id().to_string();
    match catch_unwind(AssertUnwindSafe(|| scanner.run(ctx))) {
        Ok(result) => result,
        Err(payload) => {
            let message = payload
                .downcast_ref::<String>()
                .cloned()
                .or_else(|| payload.downcast_ref::<&str>().map(|s| (*s).to_string()))
                .unwrap_or_else(|| "falha desconhecida".into());
            CheckResult::not_run(&id, &message)
        }
    }
}

fn require_plain(folder: &Path) -> Result<(), GateFailure> {
    let meta = match std::fs::symlink_metadata(folder) {
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(GateFailure::Io(error)),
        Ok(meta) => meta,
    };
    let link = meta.file_type().is_symlink() || reparse_point(&meta);
    if !meta.is_dir() || link {
        return Err(GateFailure::Config(ConfigException::new(format!(
            "{} precisa ser uma pasta comum, não um link.",
            folder.display()
        ))));
    }
    Ok(())
}

fn reparse_point(meta: &std::fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const FILE_ATTRIBUTE_REPARSE_POINT: u32 = 0x400;
        return meta.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0;
    }
    #[cfg(not(windows))]
    {
        let _ = meta;
        false
    }
}

fn local_today() -> NaiveDate {
    #[cfg(windows)]
    {
        #[repr(C)]
        struct SystemTime {
            year: u16,
            month: u16,
            day_of_week: u16,
            day: u16,
            hour: u16,
            minute: u16,
            second: u16,
            millis: u16,
        }
        extern "system" {
            fn GetLocalTime(time: *mut SystemTime);
        }
        let mut time = SystemTime { year: 1970, month: 1, day_of_week: 0, day: 1, hour: 0, minute: 0, second: 0, millis: 0 };
        unsafe { GetLocalTime(&mut time) };
        if let Some(date) = NaiveDate::from_ymd_opt(time.year as i32, time.month as u32, time.day as u32) {
            return date;
        }
    }
    #[cfg(unix)]
    {
        extern "C" {
            fn time(tloc: *mut i64) -> i64;
            fn localtime_r(t: *const i64, tm: *mut u8) -> *mut u8;
        }
        let mut now = 0i64;
        let mut buf = [0u8; 128];
        unsafe {
            time(&mut now);
            localtime_r(&now, buf.as_mut_ptr());
            let fields = &*(buf.as_ptr() as *const [i32; 9]);
            if let Some(date) = NaiveDate::from_ymd_opt(fields[5] + 1900, (fields[4] + 1) as u32, fields[3] as u32) {
                return date;
            }
        }
    }
    let secs = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
    NaiveDate::from_ymd_opt(1970, 1, 1).unwrap() + chrono::Duration::days((secs / 86_400) as i64)
}

fn normalize(path: &Path) -> PathBuf {
    let absolute = std::path::absolute(path).unwrap_or_else(|_| path.to_path_buf());
    let mut out = PathBuf::new();
    for component in absolute.components() {
        match component {
            Component::ParentDir => {
                out.pop();
            }
            Component::CurDir => {}
            other => out.push(other),
        }
    }
    out
}

#[derive(Debug)]
pub enum GateFailure {
    Config(ConfigException),
    Io(std::io::Error),
}

impl std::fmt::Display for GateFailure {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Config(error) => write!(f, "{error}"),
            Self::Io(error) => write!(f, "{error}"),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::process::ProcessOutcome;
    use std::fs;
    use std::sync::Mutex;
    use std::time::Duration;

    struct Fake;

    impl CommandRunner for Fake {
        fn run(&self, _: &[String], _: Duration, _: Option<&Path>, _: &[(String, String)]) -> std::io::Result<ProcessOutcome> {
            Ok(ProcessOutcome { exit_code: 0, timed_out: false, stdout: "abc123\n".into(), stderr: String::new() })
        }
    }

    struct Scripted {
        id: &'static str,
        quick: bool,
        called: &'static Mutex<Vec<String>>,
        panic: bool,
    }

    impl Scanner for Scripted {
        fn id(&self) -> &str {
            self.id
        }
        fn runs_in(&self, mode: Mode) -> bool {
            self.quick || mode == Mode::Full
        }
        fn run(&self, _: &ScanContext) -> CheckResult {
            self.called.lock().unwrap().push(self.id.into());
            if self.panic {
                panic!("quebrou");
            }
            CheckResult::passed(self.id, 0)
        }
    }

    fn project(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("cck-gate-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn modo_rapido_nao_chama_o_que_e_so_do_completo() {
        static CALLED: Mutex<Vec<String>> = Mutex::new(Vec::new());
        CALLED.lock().unwrap().clear();
        let dir = project("rapido");
        let runner = Fake;
        let gate = Gate::new(
            vec![
                Box::new(Scripted { id: "semgrep", quick: true, called: &CALLED, panic: false }),
                Box::new(Scripted { id: "trivy", quick: false, called: &CALLED, panic: false }),
            ],
            &runner,
        );
        gate.check(&dir, Mode::Quick, None).unwrap();
        assert_eq!(CALLED.lock().unwrap().as_slice(), ["semgrep"]);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn falha_de_um_scanner_vira_nao_rodou_e_os_outros_continuam() {
        static CALLED: Mutex<Vec<String>> = Mutex::new(Vec::new());
        CALLED.lock().unwrap().clear();
        let dir = project("falha");
        let runner = Fake;
        let gate = Gate::new(
            vec![
                Box::new(Scripted { id: "gitleaks", quick: true, called: &CALLED, panic: true }),
                Box::new(Scripted { id: "semgrep", quick: true, called: &CALLED, panic: false }),
            ],
            &runner,
        );
        let decision = gate.check(&dir, Mode::Full, None).unwrap();
        assert_eq!(decision.exit_code, 2);
        assert_eq!(decision.results[0].status(), crate::core::Status::NotRun);
        assert_eq!(CALLED.lock().unwrap().as_slice(), ["gitleaks", "semgrep"]);
        let summary = fs::read_to_string(dir.join(".codecheck/out/summary.md")).unwrap();
        assert!(summary.contains("não rodou") && summary.contains("quebrou"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn declarado_nao_aplicavel_nao_executa() {
        static CALLED: Mutex<Vec<String>> = Mutex::new(Vec::new());
        CALLED.lock().unwrap().clear();
        let dir = project("na");
        fs::create_dir_all(dir.join(".codecheck")).unwrap();
        fs::write(
            dir.join(".codecheck/config.json"),
            r#"{"naoSeAplica":[{"verificacao":"trivy","motivo":"sem dependências"}]}"#,
        )
        .unwrap();
        let runner = Fake;
        let gate = Gate::new(
            vec![
                Box::new(Scripted { id: "semgrep", quick: true, called: &CALLED, panic: false }),
                Box::new(Scripted { id: "trivy", quick: false, called: &CALLED, panic: false }),
            ],
            &runner,
        );
        let decision = gate.check(&dir, Mode::Full, None).unwrap();
        assert_eq!(CALLED.lock().unwrap().as_slice(), ["semgrep"]);
        assert_eq!(decision.exit_code, 0);
        let summary = fs::read_to_string(dir.join(".codecheck/out/summary.md")).unwrap();
        assert!(summary.contains("não se aplica") && summary.contains("sem dependências"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn memoria_no_resumo_e_erro_quando_invalida() {
        static CALLED: Mutex<Vec<String>> = Mutex::new(Vec::new());
        CALLED.lock().unwrap().clear();
        let dir = project("memoria");
        fs::create_dir_all(dir.join(".codecheck")).unwrap();
        fs::write(dir.join(".codecheck/memoria.md"), "## M-001 — A\n- tipo: contexto\n- situacao: aprovada\n\n## M-002 — B\n- tipo: contexto\n- situacao: proposta\n\n## M-003 — C\n- tipo: decisao\n- situacao: proposta\n").unwrap();
        let runner = Fake;
        let gate = Gate::new(vec![Box::new(Scripted { id: "a", quick: true, called: &CALLED, panic: false })], &runner);
        gate.check(&dir, Mode::Quick, None).unwrap();
        let summary = fs::read_to_string(dir.join(".codecheck/out/summary.md")).unwrap();
        assert!(summary.contains("Lições esperando revisão: M-002, M-003"), "{summary}");
        fs::write(dir.join(".codecheck/memoria.md"), "## M-001 — A\n- tipo: contexto\n- situacao: aprovada\n").unwrap();
        let quiet = fs::read_to_string({
            gate.check(&dir, Mode::Quick, None).unwrap();
            dir.join(".codecheck/out/summary.md")
        }).unwrap();
        assert!(!quiet.contains("esperando revisão"));
        fs::write(dir.join(".codecheck/memoria.md"), "## M-001 — A\n- tipo: contexto\n- situacao: talvez\n").unwrap();
        CALLED.lock().unwrap().clear();
        let error = gate.check(&dir, Mode::Quick, None).unwrap_err().to_string();
        assert!(error.contains("memoria.md"), "{error}");
        let full = gate.check(&dir, Mode::Full, None).unwrap_err().to_string();
        assert!(full.contains("memoria.md"), "{full}");
        assert!(CALLED.lock().unwrap().is_empty());
        gate.check(&dir, Mode::Staged, None).unwrap();
        assert_eq!(CALLED.lock().unwrap().as_slice(), ["a"]);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn relatorio_anterior_e_apagado() {
        let dir = project("antigo");
        fs::create_dir_all(dir.join(".codecheck/out")).unwrap();
        fs::write(dir.join(".codecheck/out/semgrep.json"), "{\"results\":[]}").unwrap();
        let runner = Fake;
        let gate = Gate::new(vec![], &runner);
        gate.check(&dir, Mode::Quick, None).unwrap();
        assert!(!dir.join(".codecheck/out/semgrep.json").exists());
        assert_eq!(fs::read_to_string(dir.join(".codecheck/out/.gitignore")).unwrap(), "*\n");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn base_inexistente_e_erro_de_configuracao() {
        let dir = project("base");
        let runner = Fake;
        let gate = Gate::new(vec![], &runner);
        let error = gate.check(&dir, Mode::Full, Some("--nope")).unwrap_err();
        assert!(error.to_string().contains("não existe neste clone"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn com_base_o_gate_ainda_executa_o_que_o_pull_request_desligou() {
        let dir = project("base-liga");
        let status = std::process::Command::new("git")
            .args(["init", "-q"])
            .current_dir(&dir)
            .env("GIT_AUTHOR_NAME", "Teste")
            .env("GIT_AUTHOR_EMAIL", "teste@example.com")
            .env("GIT_COMMITTER_NAME", "Teste")
            .env("GIT_COMMITTER_EMAIL", "teste@example.com")
            .status()
            .unwrap();
        assert!(status.success());
        fs::create_dir_all(dir.join(".codecheck")).unwrap();
        fs::write(dir.join("LEIAME.md"), "x\n").unwrap();
        fs::write(dir.join(".codecheck/config.json"), "{}\n").unwrap();
        let commit = |args: &[&str]| {
            assert!(std::process::Command::new("git")
                .args(args)
                .current_dir(&dir)
                .env("GIT_AUTHOR_NAME", "Teste")
                .env("GIT_AUTHOR_EMAIL", "teste@example.com")
                .env("GIT_COMMITTER_NAME", "Teste")
                .env("GIT_COMMITTER_EMAIL", "teste@example.com")
                .status()
                .unwrap()
                .success());
        };
        commit(&["add", "."]);
        commit(&["commit", "-q", "-m", "base"]);
        commit(&["branch", "-M", "main"]);
        commit(&["checkout", "-q", "-b", "pr"]);
        fs::write(
            dir.join(".codecheck/config.json"),
            r#"{"naoSeAplica":[{"verificacao":"trivy","motivo":"sem dependências"}]}"#,
        )
        .unwrap();
        commit(&["add", "."]);
        commit(&["commit", "-q", "-m", "desliga"]);
        static CALLED: Mutex<Vec<String>> = Mutex::new(Vec::new());
        CALLED.lock().unwrap().clear();
        let runner = Fake;
        let gate = Gate::new(vec![Box::new(Scripted { id: "trivy", quick: true, called: &CALLED, panic: false })], &runner);
        let without = gate.check(&dir, Mode::Quick, None).unwrap();
        assert!(CALLED.lock().unwrap().is_empty(), "sem base a trivy desligada não roda");
        assert_eq!(without.exit_code, 2);
        CALLED.lock().unwrap().clear();
        let runner = crate::process::SystemCommandRunner;
        let gate = Gate::new(vec![Box::new(Scripted { id: "trivy", quick: true, called: &CALLED, panic: false })], &runner);
        let decision = gate.check(&dir, Mode::Quick, Some("main")).unwrap();
        assert_eq!(CALLED.lock().unwrap().as_slice(), ["trivy"]);
        assert_eq!(decision.exit_code, 0);
        let summary = fs::read_to_string(dir.join(".codecheck/out/summary.md")).unwrap();
        assert!(summary.contains("lidas da base main") && summary.contains(".codecheck/config.json (alterado)"), "{summary}");
        let _ = fs::remove_dir_all(&dir);
    }

    struct WithFinding {
        id: &'static str,
        called: &'static Mutex<Vec<String>>,
        not_run: bool,
    }

    impl Scanner for WithFinding {
        fn id(&self) -> &str {
            self.id
        }
        fn runs_in(&self, _: Mode) -> bool {
            true
        }
        fn run(&self, _: &ScanContext) -> CheckResult {
            self.called.lock().unwrap().push(self.id.into());
            if self.not_run {
                return CheckResult::not_run(self.id, "Tempo esgotado.");
            }
            CheckResult::found_detailed(
                self.id,
                true,
                0,
                vec!["CVE-1 pom.xml:3".into()],
                "",
                vec![crate::core::Finding {
                    rule: "CVE-1".into(),
                    file: "pom.xml".into(),
                    line: 3,
                    blocking: true,
                    message: "CVE-1 pom.xml:3".into(),
                }],
            )
        }
    }

    fn write_waiver(dir: &Path, check: &str, until: &str) {
        fs::create_dir_all(dir.join(".codecheck")).unwrap();
        fs::write(
            dir.join(".codecheck/excecoes.json"),
            format!(
                "{{\"excecoes\":[{{\"verificacao\":\"{check}\",\"regra\":\"CVE-1\",\"arquivo\":\"pom.xml\",\"responsavel\":\"maria\",\"motivo\":\"não usada\",\"mitigacao\":\"remover\",\"validade\":\"{until}\"}}]}}"
            ),
        )
        .unwrap();
    }

    #[test]
    fn excecao_no_gate_libera_vence_ou_recusa() {
        static CALLED: Mutex<Vec<String>> = Mutex::new(Vec::new());
        let today = chrono::NaiveDate::from_ymd_opt(2026, 12, 6).unwrap();
        let runner = Fake;
        let dir = project("excecao");
        write_waiver(&dir, "trivy", "2027-03-01");
        CALLED.lock().unwrap().clear();
        let gate = Gate::new(vec![Box::new(WithFinding { id: "trivy", called: &CALLED, not_run: false })], &runner);
        let decision = gate.check_on(&dir, Mode::Quick, None, today).unwrap();
        assert_eq!(decision.exit_code, 0);
        let summary = fs::read_to_string(dir.join(".codecheck/out/summary.md")).unwrap();
        assert!(summary.contains("## trivy: passou"));
        assert!(summary.contains("Exceção aplicada: trivy CVE-1 pom.xml") && summary.contains("maria") && summary.contains("2027-03-01"));

        write_waiver(&dir, "trivy", "2026-12-05");
        let expired = gate.check_on(&dir, Mode::Quick, None, today).unwrap();
        assert_eq!(expired.exit_code, 1);
        let expired_summary = fs::read_to_string(dir.join(".codecheck/out/summary.md")).unwrap();
        assert!(expired_summary.contains("exceção vencida em 2026-12-05 (maria)"));

        write_waiver(&dir, "semgrep", "2027-03-01");
        let other = gate.check_on(&dir, Mode::Quick, None, today).unwrap();
        assert_eq!(other.exit_code, 1);

        let passing = Gate::new(vec![Box::new(Scripted { id: "trivy", quick: true, called: &CALLED, panic: false })], &runner);
        write_waiver(&dir, "trivy", "2027-03-01");
        passing.check_on(&dir, Mode::Quick, None, today).unwrap();
        let unused = fs::read_to_string(dir.join(".codecheck/out/summary.md")).unwrap();
        assert!(unused.contains("Exceção sem achado correspondente, pode ser removida: trivy CVE-1 pom.xml"));

        write_waiver(&dir, "testes", "2027-03-01");
        CALLED.lock().unwrap().clear();
        let broken = Gate::new(vec![Box::new(Scripted { id: "a", quick: true, called: &CALLED, panic: false })], &runner);
        let error = broken.check_on(&dir, Mode::Quick, None, today).unwrap_err().to_string();
        assert!(error.contains("excecoes.json"), "{error}");
        assert!(CALLED.lock().unwrap().is_empty());

        write_waiver(&dir, "trivy", "2027-03-01");
        let not_run = Gate::new(vec![Box::new(WithFinding { id: "trivy", called: &CALLED, not_run: true })], &runner);
        let skipped = not_run.check_on(&dir, Mode::Quick, None, today).unwrap();
        assert_eq!(skipped.exit_code, 2);
        let _ = fs::remove_dir_all(&dir);
    }
}
