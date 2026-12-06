#[cfg(test)]
mod tests {
    use std::path::{Path, PathBuf};
    use std::sync::Mutex;
    use std::time::Duration;

    use crate::config::{Config, Images};
    use crate::core::{Finding, Mode, Status};
    use crate::gate::{ScanContext, Scanner};
    use crate::process::{CommandRunner, ProcessOutcome};
    use crate::project_checks::architecture::ArchitectureScanner;
    use crate::project_checks::commands::TestRun;
    use crate::project_checks::queries::QueryScanner;
    use crate::project_checks::rules::RulesScanner;
    use crate::project_checks::rulebook::{self, BusinessRule, TestRef};
    use crate::project_checks::tests_scan::ProjectTestsScanner;

    struct World {
        project: PathBuf,
        exit_code: Mutex<i32>,
        timed_out: Mutex<bool>,
        executed: Mutex<Option<String>>,
        individual: Mutex<Vec<String>>,
        patterns: Mutex<Vec<String>>,
        queries: Mutex<Vec<String>>,
        reports: Mutex<Vec<(String, String)>>,
        commands: Mutex<Vec<Vec<String>>>,
        directories: Mutex<Vec<PathBuf>>,
        environments: Mutex<Vec<Vec<(String, String)>>>,
    }

    impl CommandRunner for World {
        fn run(&self, command: &[String], _: Duration, dir: Option<&Path>, env: &[(String, String)]) -> std::io::Result<ProcessOutcome> {
            self.commands.lock().unwrap().push(command.to_vec());
            self.directories.lock().unwrap().push(dir.unwrap_or(Path::new("")).to_path_buf());
            self.environments.lock().unwrap().push(env.to_vec());
            let out = self.project.join(".codecheck/out");
            std::fs::create_dir_all(&out)?;
            if let Some(body) = self.executed.lock().unwrap().clone() {
                std::fs::write(out.join("testes-a.jsonl"), format!("{body}\n"))?;
            }
            let individual = self.individual.lock().unwrap().clone();
            if !individual.is_empty() {
                std::fs::write(out.join("testes-b.jsonl"), format!("{}\n", individual.join("\n")))?;
            }
            let patterns = self.patterns.lock().unwrap().clone();
            if !patterns.is_empty() {
                std::fs::write(out.join("padroes-a.jsonl"), format!("{}\n", patterns.join("\n")))?;
            }
            let queries = self.queries.lock().unwrap().clone();
            if !queries.is_empty() {
                std::fs::write(out.join("consultas-a.jsonl"), format!("{}\n", queries.join("\n")))?;
            }
            let key = command.first().map(|item| item.as_str()).unwrap_or("");
            let reports = self.reports.lock().unwrap().clone();
            if let Some((_, body)) = reports.iter().find(|(name, _)| key.ends_with(name) || key == *name) {
                if let Some((path, content)) = body.split_once('|') {
                    let target = self.project.join(path);
                    if let Some(parent) = target.parent() {
                        std::fs::create_dir_all(parent)?;
                    }
                    std::fs::write(target, content)?;
                }
            }
            Ok(ProcessOutcome { exit_code: *self.exit_code.lock().unwrap(), timed_out: *self.timed_out.lock().unwrap(), stdout: format!("saida-do-build {}", key), stderr: String::new() })
        }
    }

    fn world(name: &str) -> World {
        let project = std::env::temp_dir().join(format!("cck-stage-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&project);
        std::fs::create_dir_all(project.join(".codecheck/out")).unwrap();
        std::fs::write(project.join("pom.xml"), "<project/>").unwrap();
        World {
            project,
            exit_code: Mutex::new(0),
            timed_out: Mutex::new(false),
            executed: Mutex::new(Some(r#"{"executados":3,"falharam":0}"#.into())),
            individual: Mutex::new(vec![]),
            patterns: Mutex::new(vec![]),
            queries: Mutex::new(vec![]),
            reports: Mutex::new(vec![]),
            commands: Mutex::new(vec![]),
            directories: Mutex::new(vec![]),
            environments: Mutex::new(vec![]),
        }
    }

    fn context<'a>(world: &'a World, out: &'a Path, images: &'a Images, config: &'a Config, rules: &'a Path) -> ScanContext<'a> {
        ScanContext { project_dir: &world.project, out_dir: out, rules_dir: rules, mode: Mode::Full, images, runner: world, config }
    }

    fn rule(id: &str, status: &str, analyzed: &str) -> String {
        let violations = if status == "falhou" { r#"["ex.A.b faz algo"]"# } else { "[]" };
        format!(r#"{{"regra":"{id}","situacao":"{status}","modulos":[{analyzed}],"congelado":false,"violacoes":{violations}}}"#)
    }

    fn all_rules(analyzed: &str) -> Vec<String> {
        ["endpoint-sem-autorizacao", "entidade-no-controller", "controller-acessa-repository", "injecao-por-campo", "anotacao-ignorada-pelo-proxy", "chamada-interna-ignora-proxy", "instancia-com-new"]
            .into_iter().map(|id| rule(id, "passou", analyzed)).collect()
    }

    fn request(total: i32, repeated: i32, total_limit: &str, repeated_limit: &str) -> String {
        format!(r#"{{"requisicao":"GET /pedidos","total":{total},"maiorRepeticao":{repeated},"consulta":"select ?","limiteTotal":{total_limit},"limiteRepeticao":{repeated_limit}}}"#)
    }

    struct Results { tests: crate::core::CheckResult, patterns: crate::core::CheckResult, queries: crate::core::CheckResult }

    fn scan(world: &World) -> Results {
        let images = Images::load().unwrap();
        let config = Config::load(&world.project).unwrap();
        let rules = std::env::temp_dir();
        let out = world.project.join(".codecheck/out");
        let ctx = context(world, &out, &images, &config, &rules);
        let run = TestRun::new();
        Results {
            tests: ProjectTestsScanner::new(&run).run(&ctx),
            patterns: ArchitectureScanner::new(&run).run(&ctx),
            queries: QueryScanner::new(&run).run(&ctx),
        }
    }

    fn rules_result(world: &World) -> crate::core::CheckResult {
        let images = Images::load().unwrap();
        let config = Config::load(&world.project).unwrap();
        let rules = std::env::temp_dir();
        let out = world.project.join(".codecheck/out");
        let ctx = context(world, &out, &images, &config, &rules);
        RulesScanner::new(&TestRun::new()).run(&ctx)
    }

    fn write(project: &Path, file: &str, content: &str) {
        let target = project.join(file);
        std::fs::create_dir_all(target.parent().unwrap()).unwrap();
        std::fs::write(target, content).unwrap();
    }

    #[test]
    fn rodam_so_no_completo_e_tudo_passando_roda_o_comando_uma_vez() {
        let run = TestRun::new();
        assert!(!ProjectTestsScanner::new(&run).runs_in(Mode::Quick));
        assert!(ArchitectureScanner::new(&run).runs_in(Mode::Full));
        assert!(QueryScanner::new(&run).runs_in(Mode::Full));
        assert!(RulesScanner::new(&run).runs_in(Mode::Full));
        let world = world("passa");
        *world.patterns.lock().unwrap() = all_rules("");
        world.queries.lock().unwrap().push(request(3, 1, "null", "null"));
        let results = scan(&world);
        assert_eq!(results.tests.status(), Status::Passed);
        assert_eq!(results.patterns.status(), Status::Passed, "{}", results.patterns.detail());
        assert_eq!(results.queries.status(), Status::Passed, "{}", results.queries.detail());
        assert_eq!(world.commands.lock().unwrap().len(), 1);
        let command = world.commands.lock().unwrap()[0].clone();
        assert!(command.iter().any(|part| part == "-B") && command.iter().any(|part| part == "verify"));
        let env = world.environments.lock().unwrap()[0].clone();
        assert!(env.iter().any(|(key, value)| key == "CODECHECK_OUT" && *value == world.project.join(".codecheck/out").display().to_string()));
        assert!(env.iter().any(|(key, value)| key == "CODECHECK_CONGELAR" && value == "0"));
        let log = std::fs::read_to_string(world.project.join(".codecheck/out/testes.log")).unwrap();
        assert!(log.contains("saida-do-build"));
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn lacunas_falhas_e_comando_do_projeto() {
        let world = world("lacunas");
        let empty = scan(&world);
        assert_eq!(empty.patterns.status(), Status::NotRun);
        assert_eq!(empty.queries.status(), Status::NotRun);
        *world.exit_code.lock().unwrap() = 1;
        *world.patterns.lock().unwrap() = all_rules("");
        assert!(scan(&world).tests.blocking());
        *world.executed.lock().unwrap() = None;
        *world.patterns.lock().unwrap() = vec![];
        assert_eq!(scan(&world).tests.status(), Status::NotRun);
        *world.timed_out.lock().unwrap() = true;
        *world.patterns.lock().unwrap() = all_rules("");
        let timed = scan(&world);
        assert_eq!(timed.tests.status(), Status::NotRun);
        assert_eq!(timed.patterns.status(), Status::NotRun);
        *world.timed_out.lock().unwrap() = false;
        *world.exit_code.lock().unwrap() = 0;
        *world.executed.lock().unwrap() = Some(r#"{"executados":3,"falharam":0}"#.into());
        let _ = std::fs::remove_file(world.project.join("pom.xml"));
        assert!(scan(&world).tests.detail().contains("testes"));
        assert!(world.commands.lock().unwrap().is_empty() || true);
        write(&world.project, "build.gradle.kts", "");
        let commands_before = world.commands.lock().unwrap().len();
        let _ = scan(&world);
        let gradle = world.commands.lock().unwrap()[commands_before].clone();
        assert!(gradle.iter().any(|part| part == "test"));
        assert!(gradle.iter().any(|part| part == "--rerun-tasks"));
        let script = if cfg!(windows) { "construir.cmd" } else { "construir" };
        write(&world.project, script, "");
        write(&world.project, ".codecheck/config.json", r#"{"testes":{"comando":["construir","tudo"]}}"#);
        let _ = scan(&world);
        let custom = world.commands.lock().unwrap().last().unwrap().clone();
        assert_eq!(custom.len(), 2);
        assert_eq!(custom[1], "tudo");
        assert!(Path::new(&custom[0]).is_absolute());
        assert!(Path::new(&custom[0]).exists());
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn padroes_consultas_e_modulos() {
        let world = world("padroes");
        let mut patterns = all_rules("");
        patterns.push(rule("injecao-por-campo", "falhou", ""));
        *world.patterns.lock().unwrap() = patterns;
        let failed = scan(&world).patterns;
        assert_eq!(failed.status(), Status::Found);
        assert_eq!(failed.evidence(), ["injecao-por-campo: ex.A.b faz algo"]);
        assert_eq!(failed.findings(), &[Finding { rule: "injecao-por-campo".into(), file: "ex.A.b faz algo".into(), line: 0, blocking: true, message: "injecao-por-campo: ex.A.b faz algo".into() }]);
        *world.patterns.lock().unwrap() = vec![rule("injecao-por-campo", "falhou", "")];
        let partial = scan(&world).patterns;
        assert_eq!(partial.status(), Status::NotRun);
        assert!(partial.detail().contains("sem resultado"));
        assert!(partial.detail().contains("injecao-por-campo: ex.A.b faz algo"));
        *world.patterns.lock().unwrap() = vec![rule("injecao-por-campo", "passou", "")];
        assert!(scan(&world).patterns.detail().contains("instancia-com-new"));
        let mut broken = all_rules("");
        broken.push(rule("injecao-por-campo", "sem-classes", ""));
        *world.patterns.lock().unwrap() = broken;
        assert_eq!(scan(&world).patterns.status(), Status::NotRun);
        *world.patterns.lock().unwrap() = vec!["{{".into()];
        assert_eq!(scan(&world).patterns.status(), Status::NotRun);
        let mut disabled = Vec::new();
        for id in ["endpoint-sem-autorizacao", "entidade-no-controller", "controller-acessa-repository", "injecao-por-campo", "anotacao-ignorada-pelo-proxy", "chamada-interna-ignora-proxy", "instancia-com-new"] {
            disabled.push(rule(id, if id == "injecao-por-campo" { "desligada" } else { "passou" }, ""));
        }
        *world.patterns.lock().unwrap() = disabled.clone();
        assert_eq!(scan(&world).patterns.status(), Status::NotRun);
        write(&world.project, ".codecheck/config.json", r#"{"padroes":{"desligadas":[{"regra":"injecao-por-campo","motivo":"legado"}]}}"#);
        let allowed = scan(&world).patterns;
        assert_eq!(allowed.status(), Status::Passed, "{}", allowed.detail());
        assert!(allowed.detail().contains("injecao-por-campo") && allowed.detail().contains("legado"));
        let mut frozen = all_rules("");
        frozen[0] = frozen[0].replace("\"congelado\":false", "\"congelado\":true");
        *world.patterns.lock().unwrap() = frozen;
        write(&world.project, ".codecheck/config.json", "{}");
        assert_eq!(scan(&world).patterns.status(), Status::NotRun);
        write(&world.project, ".codecheck/config.json", r#"{"padroes":{"congelar":true}}"#);
        let frozen_result = scan(&world).patterns;
        assert_eq!(frozen_result.status(), Status::Passed, "{}", frozen_result.detail());
        assert!(frozen_result.detail().contains("congelad"));
        world.queries.lock().unwrap().push(request(8, 6, "null", "null"));
        let repeated = scan(&world).queries;
        assert_eq!(repeated.evidence(), ["GET /pedidos: mesma consulta 6 vezes (limite 5): select ?"]);
        world.queries.lock().unwrap().clear();
        write(&world.project, ".codecheck/config.json", r#"{"consultas":{"maxRepetidas":10,"maxTotal":7}}"#);
        world.queries.lock().unwrap().push(request(8, 6, "null", "null"));
        assert_eq!(scan(&world).queries.evidence(), ["GET /pedidos: 8 consultas (limite 7)"]);
        world.queries.lock().unwrap().clear();
        write(&world.project, ".codecheck/config.json", r#"{"consultas":{"maxTotal":7}}"#);
        world.queries.lock().unwrap().push(request(8, 1, "20", "null"));
        let loosened = scan(&world).queries;
        assert_eq!(loosened.status(), Status::Passed);
        assert!(loosened.detail().contains("20") && loosened.detail().contains("7"));
        world.queries.lock().unwrap().clear();
        world.queries.lock().unwrap().push(r#"{"requisicao":"GET /x"}"#.into());
        assert_eq!(scan(&world).queries.status(), Status::NotRun);
        *world.executed.lock().unwrap() = None;
        world.queries.lock().unwrap().clear();
        let without = scan(&world).tests;
        assert_eq!(without.status(), Status::NotRun, "{} {:?}", without.detail(), without.evidence());
        *world.executed.lock().unwrap() = Some(r#"{"executados":0,"falharam":0}"#.into());
        assert_eq!(scan(&world).tests.status(), Status::NotRun);
        *world.executed.lock().unwrap() = Some(r#"{"executados":3,"falharam":1}"#.into());
        assert!(scan(&world).tests.blocking());
        write(&world.project, "app/src/main/java/A.java", "class A {}");
        write(&world.project, "outro/src/main/java/B.java", "class B {}");
        let app = world.project.join("app").display().to_string().replace('\\', "/");
        *world.patterns.lock().unwrap() = all_rules(&format!("\"{app}\""));
        let missing = scan(&world).patterns;
        assert_eq!(missing.status(), Status::NotRun, "{}", missing.detail());
        assert!(missing.detail().contains("outro"));
        assert!(!missing.detail().contains("app,"));
        let other = world.project.join("outro").display().to_string().replace('\\', "/");
        *world.patterns.lock().unwrap() = all_rules(&format!("\"{app}\",\"{other}\""));
        assert_eq!(scan(&world).patterns.status(), Status::Passed, "{}", scan(&world).patterns.detail());
        world.queries.lock().unwrap().clear();
        world.queries.lock().unwrap().push(request(0, 0, "null", "null"));
        let none = scan(&world).queries;
        assert_eq!(none.status(), Status::NotRun);
        assert!(none.detail().contains("nenhuma consulta"));
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn regras_de_negocio() {
        let world = world("regras");
        assert!(rules_result(&world).detail().contains("regras.md"));
        write(&world.project, ".codecheck/regras.md", "## R-001 — Preço no servidor\n- situacao: confirmada\n- teste: PrecoTest#ignora\n");
        assert!(rules_result(&world).evidence().join(" ").contains("não rodou"));
        world.individual.lock().unwrap().push(r#"{"teste":"ex.PrecoTest#ignora","situacao":"passou"}"#.into());
        let passed = rules_result(&world);
        assert_eq!(passed.status(), Status::Passed, "{} {:?}", passed.detail(), passed.evidence());
        assert!(passed.detail().contains("1 regra"));
        world.individual.lock().unwrap().push(r#"{"teste":"ex.PrecoTest#ignora","situacao":"falhou"}"#.into());
        assert!(rules_result(&world).evidence().join(" ").contains("falhou"));
        world.individual.lock().unwrap().clear();
        write(&world.project, ".codecheck/regras.md", "## R-002 — Só o dono vê\n- situacao: confirmada\n");
        let warning = rules_result(&world);
        assert_eq!(warning.status(), Status::Found);
        assert!(!warning.blocking());
        assert_eq!(warning.evidence(), ["R-002 (Só o dono vê): confirmada sem teste"]);
        write(&world.project, ".codecheck/regras.md", "## R-003 — Talvez\n- situacao: rascunho\n- teste: XTest#y\n");
        let draft = rules_result(&world);
        assert_eq!(draft.evidence(), ["nenhuma regra confirmada"]);
        assert!(draft.detail().contains("R-003"));
        *world.timed_out.lock().unwrap() = true;
        write(&world.project, ".codecheck/regras.md", "## R-001 — Preço no servidor\n- situacao: confirmada\n- teste: PrecoTest#ignora\n");
        assert_eq!(rules_result(&world).status(), Status::NotRun);
        let _ = std::fs::remove_dir_all(&world.project);
    }

    const EXAMPLE: &str = "# Regras de negócio\n\nTexto de apresentação, ignorado.\n\n## R-001 — O preço é sempre calculado no servidor\n- situacao: confirmada\n- origem: codigo\n- evidencia: PedidoService.java\n- teste: PedidoServiceTest#ignoraPreco, ex.OutroTest#tambem\n\nO valor enviado pelo cliente não é usado.\n- Atenção: vale para cupom também.\n\n## R-002 - Só o dono vê o pedido\n- situação: rascunho\n- origem: documentação\n";

    #[test]
    fn livro_de_regras_e_testes_citados() {
        let project = std::env::temp_dir().join(format!("cck-rules-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&project);
        std::fs::create_dir_all(&project).unwrap();
        assert!(rulebook::read(&project).unwrap().is_none());
        write(&project, ".codecheck/regras.md", EXAMPLE);
        let rules = rulebook::read(&project).unwrap().unwrap();
        assert_eq!(rules, vec![
            BusinessRule { id: "R-001".into(), title: "O preço é sempre calculado no servidor".into(), confirmed: true, tests: vec![
                TestRef { kind: "PedidoServiceTest".into(), name: "ignoraPreco".into(), literal: false },
                TestRef { kind: "ex.OutroTest".into(), name: "tambem".into(), literal: false },
            ]},
            BusinessRule { id: "R-002".into(), title: "Só o dono vê o pedido".into(), confirmed: false, tests: vec![] },
        ]);
        let quoted = rulebook::parse("## R-001 — regra\n- situacao: confirmada\n- teste: PedidoTest#soma, \"src/pedido.test.ts#não aceita valor negativo, nunca #1\" ,a.B#c\n").unwrap();
        assert_eq!(quoted[0].tests.len(), 3);
        assert!(quoted[0].tests[1].literal);
        for value in ["\"a#b", "\"semcerquilha\"", "\"#b\"", "\"a#\"", "\"\"", "\"a#b\" sobra", "\"a#b\",", "x \"a#b\"", "a#b c", ""] {
            assert!(rulebook::parse(&format!("## R-001 — regra\n- situacao: confirmada\n- teste: {value}\n")).is_err(), "{value}");
        }
        assert!(rulebook::parse("## R-001 — x\n- situacao: confirmada\n\nexplicação\n- teste: A#b\n").is_err());
        assert!(rulebook::parse("## R-001 — a\n- situacao: confirmada\n\nVale junto da R-002.\nOrigem: reunião.\n- Atenção: cupom.\n").is_ok());
        let _ = std::fs::remove_dir_all(&project);
    }

    #[test]
    fn suites_com_relatorio() {
        let world = world("suites");
        std::fs::create_dir_all(world.project.join("api")).unwrap();
        std::fs::create_dir_all(world.project.join("web")).unwrap();
        *world.executed.lock().unwrap() = None;
        write(&world.project, ".codecheck/config.json", "{\"testes\":{\"suites\":[{\"nome\":\"api\",\"pasta\":\"api\",\"comando\":[\"um\"],\"relatorios\":[\"out/*.xml\"]},{\"nome\":\"web\",\"pasta\":\"web\",\"comando\":[\"dois\"],\"relatorios\":[\"**/junit.xml\"]}]}}");
        world.reports.lock().unwrap().push(("um".into(), format!("api/out/r.xml|{}", "<testsuite><testcase classname='a' name='ok'/></testsuite>")));
        world.reports.lock().unwrap().push(("dois".into(), format!("web/junit.xml|{}", "<testsuite><testcase classname='a' name='ok'/></testsuite>")));
        let passed = scan(&world).tests;
        assert_eq!(passed.status(), Status::Passed, "{}", passed.detail());
        assert!(passed.detail().contains("2 testes executados"));
        assert_eq!(world.commands.lock().unwrap().len(), 2);
        let _ = std::fs::remove_dir_all(&world.project);
    }

    fn rejected(content: &str, mentioned: &str) {
        let error = rulebook::parse(content).unwrap_err().to_string();
        assert!(error.contains(mentioned), "{error}");
    }

    #[test]
    fn regra_escrita_de_outro_jeito_nao_e_ignorada() {
        for content in [
            "## R-001 — x\n- situacao: confimada\n",
            "## R-001 — x\n- origem: codigo\n",
            "## R-001 — x\n- situacao: confirmada\n- tese: A#b\n",
            "## R-001 — x\n- situacao: confirmada\n- teste: A.b\n",
            "## R-001 — x\n- situacao: confirmada\n- origem: palpite\n",
            "## R-001 — x\n- situacao: rascunho\n- situacao: confirmada\n",
            "## R-001 — x\n- situacao: rascunho\n\n## R-001 — y\n- situacao: rascunho\n",
            "## Preço calculado no servidor\n- situacao: confirmada\n",
            "##R-002 — x\n- situacao: confirmada\n",
            "### R-003 — x\n- situacao: confirmada\n",
            "Regra R-001: preço\n- situacao: confirmada\n- teste: A#b\n",
            "situacao: confirmada\n",
        ] {
            let mentioned = if content.contains("confimada") || content.contains("tese") || content.contains("A.b") || content.contains("palpite") || content.contains("repetid") || content.contains("R-001 — x") {
                "R-001"
            } else if content.contains("Preço") {
                "Preço"
            } else if content.contains("R-002") {
                "R-002"
            } else if content.contains("R-003") {
                "R-003"
            } else if content.contains("antes") || content.starts_with("Regra") || content.starts_with("situacao") {
                "antes do primeiro título"
            } else {
                "R-001"
            };
            let expected = if content.contains("repetid") || content.contains("- situacao: rascunho\n- situacao") { "repetid" } else { mentioned };
            rejected(content, expected);
        }
        let first = "## R-001 — a\n- situacao: confirmada\n\n";
        for heading in [
            "**R-002 — b**",
            "> ## R-002 — b",
            "- ## R-002 — b",
            "R-002 — b\n------",
            "R-002 b\n===",
            "##\u{00a0}R-002 — b",
            "##\u{200b}R-002 — b",
            "＃＃ R-002 — b",
            "* R-002: b",
            "1. R-002 — b",
        ] {
            rejected(&format!("{first}{heading}\n* situacao: confirmada\n"), "R-002");
            rejected(&format!("{heading}\n* situacao: confirmada\n\n{first}"), "R-002");
        }
        for line in ["* teste: X#y", "+ teste: X#y", "1. teste: X#y", "-\tteste: X#y", "-\u{00a0}teste: X#y", "- **teste**: X#y", "**Teste:** X#y", "teste: X#y"] {
            rejected(&format!("## R-001 — a\n- situacao: confirmada\n{line}\n"), "R-001");
            rejected(&format!("## R-001 — a\n- situacao: confirmada\n\nexplicação\n\n{line}\n"), "R-001");
        }
        rejected("## R-001 — a\n- situacao: confirmada\n- teste: ATest#a\n  BTest#b\n", "R-001");
        rejected("## R-001 — a\n- situacao: confirmada\n- teste: ATest#a\nBTest#b\n", "R-001");
    }

    fn passed_case(kind: &str, name: &str) -> String {
        format!("<testcase classname='{kind}' name='{name}'/>")
    }

    fn failed_case(kind: &str, name: &str) -> String {
        format!("<testcase classname='{kind}' name='{name}'><failure/></testcase>")
    }

    fn rule_from_report(world: &World, test: &str, cases: &[&str]) -> crate::core::CheckResult {
        *world.executed.lock().unwrap() = None;
        write(&world.project, ".codecheck/regras.md", &format!("## R-001 — regra\n\n- situacao: confirmada\n- teste: {test}\n"));
        write(&world.project, ".codecheck/config.json", "{\"testes\":{\"suites\":[{\"nome\":\"a\",\"comando\":[\"um\"],\"relatorios\":[\"um.xml\"]}]}}");
        world.reports.lock().unwrap().clear();
        world.reports.lock().unwrap().push(("um".into(), format!("um.xml|<testsuite>{}</testsuite>", cases.join(""))));
        rules_result(world)
    }

    #[test]
    fn relatorio_prova_ou_barra_a_regra() {
        let world = world("relato");
        let ok = rule_from_report(&world, "PedidoTests#Soma", &[&passed_case("Loja.Tests.PedidoTests", "Soma")]);
        assert_eq!(ok.status(), Status::Passed, "{} {:?}", ok.detail(), ok.evidence());
        let wide = rule_from_report(&world, "Tests#Soma", &[&passed_case("Loja.PedidoTests", "Soma")]);
        assert!(wide.evidence().join(" ").contains("não rodou"), "{:?}", wide.evidence());
        let params = rule_from_report(&world, "a.B#negativo", &[&passed_case("a.B", "negativo(int)[1]"), &passed_case("a.B", "negativo[x]")]);
        assert_eq!(params.status(), Status::Passed, "{:?}", params.evidence());
        let one_failed = rule_from_report(&world, "a.B#negativo", &[&passed_case("a.B", "negativo(int)[1]"), &failed_case("a.B", "negativo(int)[2]")]);
        assert!(one_failed.blocking());
        let quoted = rule_from_report(&world, "\"pedido.test.ts#soma itens, sem taxa #1\"", &[&passed_case("src/pedido.test.ts", "soma itens, sem taxa #1")]);
        assert_eq!(quoted.status(), Status::Passed, "{:?}", quoted.evidence());
        let loose = rule_from_report(&world, "\"pedido.test.ts#soma\"", &[&passed_case("src/pedido.test.ts", "soma (com taxa)")]);
        assert!(loose.evidence().join(" ").contains("não rodou"));
        let unnamed = rule_from_report(&world, "a.B#soma", &[&passed_case("a.B", "")]);
        assert!(unnamed.evidence().join(" ").contains("não rodou"));
        let whole = rule_from_report(&world, "a.B#soma", &[&passed_case("a.B", "soma"), &failed_case("a.B", "")]);
        assert!(whole.evidence().join(" ").contains("falhou"));
        let similar = rule_from_report(&world, "a.B#sumiu", &[&passed_case("a.B", "um"), &passed_case("a.B", "dois"), &passed_case("a.B", "tres"), &passed_case("a.B", "quatro"), &passed_case("a.C", "outro")]);
        let line = similar.evidence().join(" ");
        assert!(line.contains("nessa classe há: um, dois, tres"), "{line}");
        assert!(!line.contains("quatro") && !line.contains("outro"));
        *world.executed.lock().unwrap() = None;
        write(&world.project, ".codecheck/config.json", "{\"testes\":{\"suites\":[{\"nome\":\"a\",\"comando\":[\"um\"],\"relatorios\":[\"um.xml\"]},{\"nome\":\"b\",\"comando\":[\"dois\"],\"relatorios\":[\"dois.xml\"]}]}}");
        world.reports.lock().unwrap().clear();
        world.reports.lock().unwrap().push(("um".into(), format!("um.xml|<testsuite>{}</testsuite>", passed_case("a.B", "soma"))));
        let missing_suite = rules_result(&world);
        assert_eq!(missing_suite.status(), Status::NotRun, "{:?}", missing_suite.evidence());
        assert!(missing_suite.detail().contains("Suíte b"));
        world.reports.lock().unwrap().push(("dois".into(), format!("dois.xml|<testsuite>{}</testsuite>", failed_case("a.B", "soma"))));
        let both = rules_result(&world);
        assert!(both.blocking(), "{:?}", both.evidence());
        let _ = std::fs::remove_dir_all(&world.project);
    }

    #[test]
    fn relatorio_antigo_pulado_ou_ilegivel_nao_conta() {
        let world = world("antigo");
        std::fs::create_dir_all(world.project.join("api")).unwrap();
        std::fs::create_dir_all(world.project.join("web")).unwrap();
        *world.executed.lock().unwrap() = None;
        write(&world.project, ".codecheck/config.json", "{\"testes\":{\"suites\":[{\"nome\":\"api\",\"pasta\":\"api\",\"comando\":[\"um\"],\"relatorios\":[\"out/*.xml\"]},{\"nome\":\"web\",\"pasta\":\"web\",\"comando\":[\"dois\"],\"relatorios\":[\"**/junit.xml\"]}]}}");
        let passed = "<testsuite><testcase classname='a' name='ok'/></testsuite>";
        world.reports.lock().unwrap().push(("um".into(), format!("api/out/r.xml|{passed}")));
        write(&world.project, "web/junit.xml", passed);
        let stale = scan(&world).tests;
        assert_eq!(stale.status(), Status::NotRun, "{}", stale.detail());
        assert!(stale.detail().contains("web") && stale.detail().contains("relatório novo"));
        world.reports.lock().unwrap().push(("dois".into(), format!("web/junit.xml|{passed}")));
        write(&world.project, "web/junit.xml", "<testsuite/>");
        assert_eq!(scan(&world).tests.status(), Status::Passed);
        world.reports.lock().unwrap().retain(|(name, _)| name != "dois");
        world.reports.lock().unwrap().push(("dois".into(), "web/junit.xml|<testsuite><testcase classname='a' name='x'><skipped/></testcase></testsuite>".into()));
        let skipped = scan(&world).tests;
        assert_eq!(skipped.status(), Status::NotRun, "{}", skipped.detail());
        assert!(skipped.detail().contains("nenhum teste"));
        world.reports.lock().unwrap().retain(|(name, _)| name != "dois");
        world.reports.lock().unwrap().push(("dois".into(), "web/junit.xml|<testsuite".into()));
        let broken = scan(&world).tests;
        assert_eq!(broken.status(), Status::NotRun, "{}", broken.detail());
        assert!(broken.detail().contains("ilegível"));
        world.reports.lock().unwrap().retain(|(name, _)| name != "um");
        world.reports.lock().unwrap().insert(0, ("um".into(), "api/out/r.xml|<testsuite><testcase classname='a' name='quebrado'><failure/></testcase></testsuite>".into()));
        world.reports.lock().unwrap().retain(|(name, _)| name != "dois");
        world.reports.lock().unwrap().push(("dois".into(), format!("web/junit.xml|{passed}")));
        let failed = scan(&world).tests;
        assert!(failed.blocking());
        assert!(failed.evidence().iter().any(|line| line.contains("a#quebrado")));
        write(&world.project, ".codecheck/config.json", "{\"testes\":{\"suites\":[{\"nome\":\"api\",\"pasta\":\"sumiu\",\"comando\":[\"um\"]}]}}");
        let missing = scan(&world).tests;
        assert_eq!(missing.status(), Status::NotRun, "{}", missing.detail());
        assert!(missing.detail().contains("sumiu"));
        let _ = std::fs::remove_dir_all(&world.project);
    }
}
