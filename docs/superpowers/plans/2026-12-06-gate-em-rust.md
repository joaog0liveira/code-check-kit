# Gate em Rust — plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Trocar o gate Java por um binário Rust com o mesmo comportamento, provado por testes portados e por comparação direta, e publicar 0.5.0 (Rust como padrão) e 0.6.0 (sem o Java).

**Architecture:** Um crate `gate-rs/` (binário `codecheck`, biblioteca no mesmo crate) espelha os pacotes Java. Cada módulo entra com os testes JUnit portados para `cargo test`. O script `tools/comparar.sh` roda o jar e o binário nas mesmas fixtures e compara código de saída, estado, achados e `summary.md` (datas e caminhos absolutos normalizados). O script sai na etapa 7, junto com `gate/`.

**Tech Stack:** Rust stable (mínimo 1.85, edition 2021), `serde`/`serde_json`, `sha2`, `quick-xml`. Sem biblioteca de linha de comando: o parser de argumentos replica as mensagens do `Main` Java. Linux ligado estaticamente com musl. Subcomando do hook: `hook-plugin`.

**Spec:** `docs/superpowers/specs/2026-12-06-gate-em-rust-design.md`

## Global Constraints

- Estados: `passou`, `achou`, `não rodou`, `não se aplica`. Saídas: 0 liberado, 1 achado, 2 não rodou, 3 erro de configuração. O que não rodou nunca conta como aprovado.
- Formatos intactos: `.codecheck/config.json`, `excecoes.json`, `regras.md`, `memoria.md`, evidência JSON, JUnit. Mensagens não mudam nesta etapa.
- Documentação e mensagens em português; identificadores de código em inglês. Segredos fora de saída, log e arquivo versionado. Testes geram segredo fictício na hora.
- Imagens Docker fixadas por digest. Actions do GitHub por SHA completo, com a versão em comentário.
- Windows é plataforma de primeira classe: `\`, CRLF e stdout que não é UTF-8 em pipe.
- Nenhuma mudança de comportamento no gate Java, exceto correção de falha de segurança.
- Não pular nem enfraquecer teste, verificação ou hook. Não usar `--no-verify`.
- O módulo Rust das verificações de teste do projeto chama-se `project_checks` (a pasta `tests/` do Cargo é dos testes de integração).
- Versões: 0.5.0 no fim da etapa 6; 0.6.0 na etapa 7.

## Review Focus

- Caminho com vírgula no Windows não pode ir parar num `--mount` do Docker: a pessoa espera erro claro, nunca um comando que monta o lugar errado. Teste na tarefa 3.
- Stdout de processo em pipe que não é UTF-8 (byte inválido, típico de console Windows) é lido como UTF-8 com substituição, igual ao Java, e o código de saída continua o do processo. Teste na tarefa 3.
- Relatório vazio ou saída 0 sem trabalho feito não vira `passou` (Gitleaks incoerente, Semgrep sem arquivo analisado, testes com saída 0 e zero casos). Testes nas tarefas 7, 8 e 10.
- Exceção vencida continua barrando e cita o dono; `não rodou` nunca recebe exceção. Testes na tarefa 11.
- `--base` ignora configuração e exceções do pull request e aplica as da referência; afrouxar a política aparece no resumo. Teste na tarefa 12.

## Ledger

Atualize os checkboxes deste arquivo ao terminar cada tarefa. O ledger de execução fica em `.superpowers/sdd/` (git-ignorado).

---

### Task 0: Esqueleto, CI e comparação

**Files:**
- Create: `gate-rs/Cargo.toml`, `gate-rs/src/lib.rs`, `gate-rs/src/main.rs`, `tools/comparar.sh`
- Modify: `.github/workflows/kit.yml`
- Test: `gate-rs/src/lib.rs` (teste de versão), `tools/comparar.sh`

**Interfaces:**
- Consumes: nada
- Produces: binário `codecheck`; `pub fn run(args: &[String], stdout: &mut dyn Write, stderr: &mut dyn Write) -> i32` em `main.rs` (reexportado pela lib se os testes de integração precisarem — a lib expõe `pub use crate::cli::run`). Pacote da lib: `codecheck`.

- [ ] **Step 1: Teste que falha**

`cargo test` ainda não existe. Crie o teste em `gate-rs/src/cli.rs`:

```rust
#[test]
fn sem_argumentos_sai_com_tres() {
    let mut out = Vec::new();
    let mut err = Vec::new();
    let code = run(&[], &mut out, &mut err);
    assert_eq!(code, 3);
    let text = String::from_utf8(err).unwrap();
    assert!(text.contains("Uso:"));
    assert!(text.contains("check"));
}
```

- [ ] **Step 2: Rodar e ver falhar** — `cargo test sem_argumentos` falha porque `run` não existe.
- [ ] **Step 3: Implementar** `fn run` que, sem `check` nem `hook`, escreve no stderr a mesma linha de uso do Java (`Uso: codecheck check ...` no lugar de `java -jar codecheck.jar`) e devolve 3. O restante dos subcomandos fica para as tarefas 6, 14 e 15; até lá, `check` e `hook` também devolvem 3 com a mensagem de uso, para a comparação da etapa 0 só cobrir “comando desconhecido”.
- [ ] **Step 4: `cargo test` verde.**
- [ ] **Step 5: CI** — job `rust` em matriz `ubuntu-latest`, `windows-latest`, `macos-latest`, action `dtolnay/rust-toolchain` fixada por SHA completo (comentário com a versão), `cargo test --locked`. O job Java atual permanece.
- [ ] **Step 6: `tools/comparar.sh`** — recebe a pasta do kit, constrói o jar (`./mvnw -B -ntp -pl gate -am package -DskipTests`) e o binário (`cargo build --manifest-path gate-rs/Cargo.toml`), roda os dois em `check --modo inexistente` e compara o código 3. Datas e caminhos ainda não entram. Falha se divergir.
- [ ] **Step 7: Commit** `esqueleto do gate em Rust e script de comparação`

### Task 1: Núcleo (`core`)

**Files:**
- Create: `gate-rs/src/core.rs`
- Test: `gate-rs/src/core.rs`

**Interfaces:**
- Consumes: nada
- Produces:

```rust
pub enum Status { Passed, Found, NotRun, NotApplicable }
pub struct Finding { pub rule: String, pub file: String, pub line: i32, pub blocking: bool, pub message: String }
pub struct CheckResult { /* campos privados, construtores abaixo */ }
impl CheckResult {
    pub fn passed(id: &str, warnings: i32) -> Self;
    pub fn found(id: &str, blocking: bool, warnings: i32, evidence: Vec<String>) -> Self;
    pub fn found_with(id: &str, blocking: bool, warnings: i32, evidence: Vec<String>, findings: Vec<Finding>) -> Self;
    pub fn not_run(id: &str, detail: &str) -> Self;
    pub fn not_applicable(id: &str, reason: &str) -> Self;
    pub fn id(&self) -> &str;
    pub fn status(&self) -> Status;
    pub fn blocking(&self) -> bool;
    pub fn warnings(&self) -> i32;
    pub fn evidence(&self) -> &[String];
    pub fn detail(&self) -> &str;
    pub fn findings(&self) -> &[Finding];
}
pub struct GateDecision { pub exit_code: i32, pub results: Vec<CheckResult> }
impl GateDecision {
    pub const OK: i32 = 0;
    pub const BLOCKED_BY_FINDING: i32 = 1;
    pub const BLOCKED_NOT_RUN: i32 = 2;
    pub const CONFIG_ERROR: i32 = 3;
    pub fn of(results: Vec<CheckResult>) -> Self;
}
pub enum Mode { Quick, Full, Staged }
impl Mode {
    pub fn label(&self) -> &'static str; // rapido, completo, preparados
    pub fn parse(value: &str) -> Result<Self, ConfigException>;
}
```

`ConfigException` mora em `config` (tarefa 2). Nesta tarefa, `Mode::parse` devolve `Result<Self, String>` com a mensagem exata, e a tarefa 2 troca para `ConfigException` sem mudar o texto: `Modo desconhecido: 'tudo'. Use 'rapido', 'completo' ou 'preparados'.`

- [ ] **Step 1: Testes que falham**, portados de `CheckResultTest`, `ModeTest` (só o parse; o filtro de scanners entra na tarefa 6) e a regra de `GateDecision.of`:
  - `not_run` ou todos `not_applicable` → saída 2
  - algum `found` bloqueante, sem `not_run` → saída 1
  - só `passed` e `not_applicable` misturado com pelo menos um `passed` → saída 0
  - `found` não bloqueante sozinho → saída 0
  - listas de evidência e achados não são compartilhadas com o caller (clonadas na construção)
- [ ] **Step 2: Ver falhar.**
- [ ] **Step 3: Implementar o mínimo.**
- [ ] **Step 4: `cargo test` verde.**
- [ ] **Step 5: Commit** `núcleo de estados e decisão do gate`

### Task 2: Configuração

**Files:**
- Create: `gate-rs/src/config.rs`
- Modify: `gate-rs/src/core.rs` (`Mode::parse` passa a usar `ConfigException`)
- Test: `gate-rs/src/config.rs` — porte `ConfigTest`, `SuiteConfigTest` e o teste de `Images` que rejeita referência sem `@sha256:` de 64 hex.

**Interfaces:**
- Consumes: nada do core além de mensagens
- Produces:

```rust
pub struct ConfigException { /* Display = mensagem do Java, sem causa */ }
pub struct Images { /* gitleaks, semgrep, trivy; Images::load() lê images.json embutido */ }
pub struct Suite { pub name: String, pub folder: String, pub command: Vec<String>, pub reports: Vec<String> }
pub struct Config { /* not_applicable, suites, disabled_rules, freeze, max_repeated, max_total */ }
impl Config {
    pub fn load(project: &Path) -> Result<Self, ConfigException>;
    pub fn defaults() -> Self; // max_repeated = 5, max_total = None
    pub fn parse(content: &str) -> Result<Self, ConfigException>;
}
```

`images.json` atual é copiado para `gate-rs/images.json` e embutido com `include_str!`. O arquivo do Java não muda.

- [ ] **Step 1: Um teste por mensagem de erro já coberta no JUnit** (chave desconhecida, verificação desconhecida, motivo vazio, suíte repetida, glob que escapa da pasta, `maxRepetidas` não positivo, JSON inválido, arquivo ausente vira padrão). Nomes em snake_case equivalentes aos métodos Java.
- [ ] **Step 2: Ver falhar.**
- [ ] **Step 3: Implementar** com `serde_json` em modo estrito: rejeitar chave desconhecida, token sobrando e chave duplicada. A mensagem pode diferir do Jackson no miolo técnico entre parênteses; o prefixo estável (`config.json: chave desconhecida 'x'.`) tem de ser idêntico. Onde o Java cita `e.getMessage()` do Jackson, grave a mensagem do `serde` e registre no ledger se a comparação da tarefa 16 precisar normalizar só o trecho entre parênteses — o comportamento (saída 3, não analisa) não muda.
- [ ] **Step 4: `cargo test` verde.**
- [ ] **Step 5: Commit** `leitura da configuração do projeto`

### Task 3: Processos

**Files:**
- Create: `gate-rs/src/process.rs`
- Test: `gate-rs/src/process.rs`

**Interfaces:**
- Produces:

```rust
pub struct ProcessOutcome { pub exit_code: i32, pub timed_out: bool, pub stdout: String, pub stderr: String }
pub trait CommandRunner {
    fn run(&self, command: &[String], timeout: Duration, working_dir: Option<&Path>, env: &[(String, String)]) -> std::io::Result<ProcessOutcome>;
}
pub struct SystemCommandRunner;
pub struct DockerCommand { /* image(), read_only, writable, volume, env, network, args, build */ }
```

- [ ] **Step 1: Testes**
  - `docker_sem_rede_por_padrao` — `build()` começa com `docker run --rm --network none`.
  - `caminho_com_virgula_nao_entra_no_docker` — `read_only` de um caminho com vírgula retorna erro e não produz comando.
  - `stdout_em_pipe_e_lido_como_utf8` — processo que escreve o byte `0xE1` sozinho: `timed_out == false`, código de saída preservado, stdout contém o caractere de substituição UTF-8, não um erro do gate. No Windows, o teste usa um programa que escreve bytes crus (por exemplo `python` se existir, senão um binário minúsculo gerado no teste, senão `cmd /c` com escape). O Java decodifica com UTF-8; o Rust faz o mesmo (`from_utf8_lossy`).
  - `estouro_de_tempo_devolve_timed_out` — comando que dorme além do prazo: `timed_out == true`, `exit_code == -1`, saídas vazias.
- [ ] **Step 2: Ver falhar.**
- [ ] **Step 3: Implementar** sem shell. No Windows, não passar pela página de código do console.
- [ ] **Step 4: `cargo test` verde.**
- [ ] **Step 5: Commit** `execução de processos e montagem do Docker`

### Task 4: Git

**Files:**
- Create: `gate-rs/src/gitinfo.rs` (o módulo não se chama `git` para não colidir com o binário mental; o tipo é `GitRepo`)
- Test: porte os comportamentos que `GitRepo` expõe e que os testes de Gitleaks/PreCommit/Policy já exigem. Leia `GitRepo.java` e cubra: não é repositório, worktree (arquivo `.git`), clone raso, submódulo, repositório aninhado, `rev-parse`, mostrar arquivos preparados, `rev-parse --verify` de uma ref.

**Interfaces:**
- Consumes: `CommandRunner`
- Produces: `pub struct GitRepo` com os mesmos métodos públicos do Java, recebendo `&dyn CommandRunner`.

- [ ] **Step 1: Testes com um `CommandRunner` falso** (não chama git de verdade), um caso por método.
- [ ] **Step 2–4: RED, implementação mínima, verde.**
- [ ] **Step 5: Commit** `consultas ao git do projeto`

### Task 5: Resumo

**Files:**
- Create: `gate-rs/src/report.rs`
- Test: porte a forma de `SummaryWriter` a partir de `GateTest.resumoMostraDecisaoEvidenciasELimites` e de um teste unitário novo que fixe os rótulos.

**Interfaces:**
- Consumes: `GateDecision`, `Mode`, `Images`
- Produces: `pub fn render(decision: &GateDecision, mode: Mode, commit: &str, when: DateTime<FixedOffset>, images: &Images, notes: &[String]) -> String`

Rótulos exatos: `passou`, `achou (barra)`, `achou (só avisos)`, `não rodou (barra)`, `não se aplica`, sufixo `, N aviso(s)`, decisão `LIBERADO (saída 0)`, `BARRADO por achado (saída 1)`, `BARRADO porque nem tudo foi verificado (saída 2)`. No máximo 20 evidências, depois `- e mais N (veja o relatório)`. Data em ISO-8601 com offset, truncada no segundo.

- [ ] **Step 1–5: TDD e commit** `resumo do gate no mesmo texto do Java`

### Task 6: Orquestração e linha de comando `check`

**Files:**
- Create: `gate-rs/src/gate.rs`, `gate-rs/src/bundle.rs`
- Modify: `gate-rs/src/cli.rs`
- Test: porte `GateTest` (exceto memória, exceções e regras malformadas, que entram quando esses módulos existirem — até lá o gate aceita a ausência deles como o Java quando o arquivo não existe). Scanners entram por injeção, como no Java.

**Interfaces:**
- Consumes: `Config`, `CommandRunner`, `CheckResult`, `Mode`, `GateDecision`, `render`
- Produces:

```rust
pub trait Scanner {
    fn id(&self) -> &str;
    fn runs_in(&self, mode: Mode) -> bool;
    fn run(&self, ctx: &ScanContext) -> CheckResult;
}
pub struct ScanContext<'a> { pub project_dir: &'a Path, pub out_dir: &'a Path, pub rules_dir: &'a Path, pub mode: Mode, pub images: &'a Images, pub runner: &'a dyn CommandRunner, pub config: &'a Config }
pub struct Gate { /* scanners: Vec<Box<dyn Scanner>>, runner, clock */ }
impl Gate { pub fn check(&self, project: &Path, mode: Mode, base: Option<&str>) -> Result<GateDecision, ConfigException>; }
```

`RulesBundle::extract()` grava `rules/` embutido (`include_dir` ou arquivos listados de `../rules`) numa pasta temporária e apaga no drop. `.codecheck` e `.codecheck/out` que sejam link ou junção são erro de configuração (`precisa ser uma pasta comum, não um link.`). Falha de um scanner vira `não rodou` e os outros seguem. Relatório anterior em `out/` é apagado antes. `base` ainda devolve erro de configuração “ainda não disponível” até a tarefa 12 — não: o Java já aceita `--base`. Até a tarefa 12, `check` com `--base` chama `PolicySource` só se o módulo existir; nesta tarefa, rejeitar `--base` mudaria o comportamento. Implemente a leitura local agora e deixe `base: Some` retornar o mesmo erro do Java quando a ref não existe, delegando a política à tarefa 12. Se a tarefa 12 ainda não existe, `Gate::check` com `base` lê a política local e isso estaria errado. Portanto nesta tarefa `Gate::check` exige `base == None` no tipo usado pelos testes de `GateTest`, e `cli::run` com `--base` chama um gancho `fn policy(...)` que a tarefa 12 substitui. Até lá, `--base` produz saída 3 com a mensagem do Java para ref inexistente apenas quando o git não resolve; quando resolve, a tarefa 12 é obrigatória antes de a comparação incluir `--base`. Não inclua `--base` na comparação antes da tarefa 12.

Uso na CLI (texto):

```
Uso: codecheck check [--modo rapido|completo] [--projeto <pasta>] [--base <ref>]
       codecheck hook instalar [--projeto <pasta>]
```

Erros: `Falta o valor de <opção>. `, `Opção desconhecida: `, `A pasta do projeto não existe: `, `O gate não conseguiu terminar: `.

- [ ] **Step 1–4: TDD portando os testes de orquestração de `GateTest` que não dependem de memória, exceção ou regras.**
- [ ] **Step 5: Estender `tools/comparar.sh`** com um projeto vazio temporário: os dois gates saem 3 por falta de uso, e `check --modo rapido` num projeto mínimo sem docker real ainda não é comparado scanner a scanner.
- [ ] **Step 6: Commit** `orquestração do check`

### Task 7: Gitleaks

**Files:**
- Create: `gate-rs/src/scanners/gitleaks.rs`
- Test: porte `GitleaksScannerTest` inteiro, com `CommandRunner` falso. Inclua `saida_e_relatorio_incoerentes_nao_contam` (Review Focus): saída 0 com relatório que não é o JSON esperado → `não rodou`, nunca `passou`.

**Interfaces:**
- Produces: `pub struct GitleaksScanner`; `id() == "gitleaks"`; `runs_in` verdadeiro nos três modos. No modo `preparados`, só o que está no índice.

- [ ] **Step 1–4: TDD.** Segredo fictício só na memória do teste; a evidência cita arquivo e regra, nunca o valor.
- [ ] **Step 5: Comparação** — fixture sem achado (relatório vazio forçado pelo falso não serve no script). O script ganha um cenário que só roda se `docker info` funcionar: projeto git minúsculo sem segredo, modo `rapido`. Se o Docker não responder, o cenário espera `não rodou` dos dois lados, não pula.
- [ ] **Step 6: Commit** `scanner Gitleaks`

### Task 8: Semgrep, linguagens sem regra e padrões do projeto

**Files:**
- Create: `gate-rs/src/scanners/semgrep.rs`, `gate-rs/src/scanners/uncovered.rs`, `gate-rs/src/scanners/patterns.rs`
- Test: porte `SemgrepScannerTest` e `ProjectPatternsTest`.

**Interfaces:**
- `SemgrepScanner` id `semgrep`, roda em `rapido` e `completo`, não em `preparados`.
- `ProjectPatterns` não é scanner separado no Java (fica dentro do Semgrep). Mantenha assim: o resultado de padrões do projeto compõe o resultado `semgrep` ou o id que o Java usa hoje. Leia `SemgrepScanner.java` e replique os ids reais (`semgrep` e, se existir, `padroes`).

Review Focus: `nada_analisado_ou_sem_relatorio_nao_conta` → `não rodou`.

- [ ] **Step 1–5: TDD, comparação com Docker para um projeto sem achado e um com regra do kit que dispara (segredo fictício ou padrão já coberto pela fixture do repositório), commit** `scanner Semgrep e padrões do projeto`

### Task 9: Trivy e cobertura de dependências

**Files:**
- Create: `gate-rs/src/scanners/trivy.rs`, `gate-rs/src/scanners/coverage.rs`, `gate-rs/src/scanners/pom.rs`
- Test: porte `TrivyScannerTest`. XML do `pom.xml` com `quick-xml`.

**Interfaces:**
- `TrivyScanner` id `trivy`, só `completo`. Achado alto ou crítico barra; médio só avisa. Lockfile ausente onde o ecossistema exige → `não rodou`.

- [ ] **Step 1–5: TDD e commit** `scanner Trivy e cobertura de dependências`

### Task 10: Testes do projeto, padrões de arquitetura, consultas e regras

**Files:**
- Create: `gate-rs/src/project_checks/` (`junit.rs`, `commands.rs`, `architecture.rs`, `queries.rs`, `rules.rs`, `rulebook.rs`)
- Test: porte `TestStageTest`, `TestSuitesTest`, `JUnitReportsTest`, `RulesReportsTest`, `RuleBookTest`, `TestRefTest`.

**Interfaces:**
- Scanners com os ids do Java (`testes`, `padroes`, `consultas`, `regras`), só no modo `completo`.
- Evidência ilegível, linha de consulta incompleta, saída 0 sem caso executado e módulo sem análise → `não rodou` (Review Focus).

- [ ] **Step 1–5: TDD. Comparação: projeto sem `regras.md` (os dois dizem `não rodou` na verificação de regras, no modo completo) e um relatório JUnit ilegível. Commit** `testes, consultas e regras de negócio`

### Task 11: Exceções

**Files:**
- Create: `gate-rs/src/waivers.rs`
- Modify: `gate-rs/src/gate.rs` para aplicar exceções como `Waivers.apply`
- Test: porte `WaiversTest` e os testes de exceção de `GateTest`.

**Interfaces:**

```rust
pub struct Waivers;
impl Waivers {
    pub fn load(project: &Path, today: NaiveDate) -> Result<Self, ConfigException>;
    pub fn apply(&self, results: Vec<CheckResult>, today: NaiveDate) -> Applied;
}
```

Review Focus: `excecao_vencida_continua_barrando_e_diz_quem_era_o_dono`; `nao_rodou_nunca_recebe_excecao`.

- [ ] **Step 1–5: TDD. Comparação com exceção válida (achado coberto → saída do caso que o Java libera) e exceção vencida (continua saída 1, resumo cita o responsável). Commit** `exceções com validade`

### Task 12: Política da base e `--base`

**Files:**
- Create: `gate-rs/src/policy.rs`
- Modify: `gate-rs/src/cli.rs`, `gate-rs/src/gate.rs`
- Test: porte `PolicySourceTest` e `BasePolicyTest`.

**Interfaces:**

```rust
pub struct Policy { pub config: Config, pub waivers: Waivers, pub notes: Vec<String> }
pub fn local(project: &Path, today: NaiveDate) -> Result<Policy, ConfigException>;
pub fn from_base(project: &Path, runner: &dyn CommandRunner, base: &str, today: NaiveDate) -> Result<Policy, ConfigException>;
```

Review Focus: `configuracao_e_excecoes_do_pull_request_nao_valem` — com `--base`, desligar o Trivy ou abrir exceção só no PR não afrouxa o gate; o resumo lista o afrouxamento.

- [ ] **Step 1–5: TDD. Comparação do cenário `--base` com política alterada na PR. Commit** `política da base`

### Task 13: Memória

**Files:**
- Create: `gate-rs/src/memory.rs`
- Modify: `gate-rs/src/gate.rs` (notas de lições propostas, erro se `memoria.md` for inválido)
- Test: porte `MemoryBookTest` e os testes de memória de `GateTest`.

- [ ] **Step 1–5: TDD e commit** `memória do projeto`

### Task 14: Pre-commit

**Files:**
- Create: `gate-rs/src/hooks.rs`
- Modify: `gate-rs/src/cli.rs` (`hook instalar`)
- Test: porte `PreCommitTest` e `PreCommitIT` no que for hermético (o IT que precisa de git de verdade roda no `cargo test` com um repositório temporário).

O hook instalado chama o próprio binário `codecheck check --modo preparados`, não `java -jar`. O Java exige que o caminho seja um jar; o Rust exige que o caminho do programa não tenha caractere perigoso para o script do hook e aponta para o executável. Mensagens de “já existe” e de repositório ausente permanecem as do Java, trocando só `codecheck.jar` por o nome do executável onde a frase ficaria mentira. Registre no ledger cada frase que teve de mudar e confira na comparação que a diferença é só essa.

- [ ] **Step 1–5: TDD e commit** `hook de pre-commit`

### Task 15: Hook do plugin

**Files:**
- Create: lógica em `gate-rs/src/hooks.rs` (`pub fn decide(input: &str, project_dir: Option<&str>) -> Option<String>`)
- Modify: `gate-rs/src/cli.rs` (subcomando `hook-plugin`, lê stdin, escreve o JSON ASCII com `\uXXXX` quando precisar escapar)
- Modify: `plugin/hooks/hooks.json` para chamar `codecheck hook-plugin` — só na tarefa 17, quando o binário for o padrão. Nesta tarefa o Java do hook continua no `hooks.json`; o teste do Rust cobre `decide`. A troca do `hooks.json` é a tarefa 17, para o plugin não quebrar antes da release.
- Test: porte `PluginHookTest` (caminhos `..`, barra invertida, entrada ilegível pede confirmação, arquivo fora da política passa).

- [ ] **Step 1–5: TDD e commit** `hook de política do plugin`

### Task 16: Comparação completa

**Files:**
- Modify: `tools/comparar.sh`
- Modify: `.github/workflows/kit.yml` para rodar o script no Ubuntu, com Docker.

Cenários obrigatórios, cada um com código, estado por verificação, achados e `summary.md` normalizados (data, caminho absoluto, duração):

1. Tudo passando (projeto mínimo sem achado; Docker presente).
2. Achado de cada scanner (Gitleaks, Semgrep, Trivy) com segredo ou CVE fictícios já usados nos testes Java, se houver fixture; senão monte a fixture no script sem gravar segredo no git (gere na hora).
3. `não rodou` com Docker ausente — simule apontando `PATH` sem `docker` para os dois processos.
4. Ferramenta que falha — imagem inexistente não serve (o digest é fixo). Force falha com um runner não dá no binário fechado: use um projeto que faz o scanner devolver `não rodou` de forma determinística (relatório que o próprio scanner considera incoerente não é controlável de fora). Cenário externo: `docker` no PATH é um script falso que sai com código 2. Os dois gates devem dizer `não rodou`.
5. Exceção válida e exceção vencida.
6. `--base` com política alterada na PR.
7. Modo `preparados`.
8. Projeto sem `regras.md`.
9. Evidência ilegível (JUnit truncado).

- [ ] **Step 1: Escreva o cenário que ainda falta e rode.** Divergência é falha do Rust, não do script, salvo normalização de data e caminho documentada no script.
- [ ] **Step 2: Commit** `comparação direta cobre os cenários do design`

### Task 17: Release 0.5.0, SHA-256, skill e modelo de CI

**Files:**
- Create: `.github/workflows/release.yml`
- Modify: `plugin/skills/configurar/SKILL.md`, `templates/github-workflow.yml`, `plugin/hooks/hooks.json`, `.claude-plugin/plugin.json` (versão `0.5.0`), `README.md`, `docs/uso.md`, `docs/ci.md`, `docs/plugin.md`, `docs/java.md` (o gate não exige JDK; as bibliotecas de teste Java continuam)
- Test: estenda `WorkflowTemplatesTest` / o equivalente que o Java ainda roda, e um teste Rust `gate-rs/tests/distribution.rs` que lê o workflow e a skill: action por SHA, cinco alvos (`x86_64-pc-windows-msvc`, `x86_64-unknown-linux-musl`, `aarch64-unknown-linux-musl`, `aarch64-apple-darwin`, `x86_64-apple-darwin`), arquivo `SHA256SUMS` na release, skill e modelo de CI baixam o binário e conferem o hash fixado no plugin (`plugin/checksums.sha256`), nunca o hash que vier solto no download. Sem binário para a plataforma ou hash diferente: parar com mensagem clara.

O workflow de release dispara em tag `v*`, compila nos runners nativos, publica os binários e `SHA256SUMS` com `softprops/action-gh-release` ou `gh` fixado por SHA. Permissão `contents: write` só nesse workflow.

- [ ] **Step 1–4: TDD dos testes de distribuição, docs, versão 0.5.0.**
- [ ] **Step 5: Revisão da branch, correções críticas com teste que falhava, push, PR, CI verde, merge, tag `v0.5.0`.** A etapa só fecha quando a release real tem os cinco binários, os SHA-256 conferidos, e a skill mais o modelo de CI apontam para essa release (hash gravado a partir do `SHA256SUMS` publicado). Se o hash só existe depois da release, o fluxo é: release gera `SHA256SUMS`; um commit seguinte grava `plugin/checksums.sha256` e sobe patch apenas se o design permitir. O design pede o hash fixado no plugin da versão que baixa o binário. Faça a tag `v0.5.0` gerar os binários; grave os hashes no plugin no mesmo commit da tag se o workflow de release puder ser disparado em `workflow_dispatch` antes da tag para obter os hashes, e então tagueie. Não publique hash que você calculou na máquina local como se fosse o do CI: use o artefato do workflow.

- [ ] **Step 6: Commit(s) e publicação** conforme a autorização do dono.

### Task 18: Aposentar o Java (0.6.0)

- [ ] **Step 1: Rodar `tools/comparar.sh` mais uma vez.** Qualquer divergência: corrigir o Rust, repetir. Não apagar o Java.
- [ ] **Step 2: Remover `gate/` e o que só o gate Java usa** (o módulo no `pom` pai, o job Java do CI, `tools/comparar.sh`). Manter `java/code-check-annotations` e `java/code-check-test`.
- [ ] **Step 3: Atualizar `README.md` e `docs/`.** Versão `0.6.0`.
- [ ] **Step 4: Testes que citavam o jar passam a citar o binário, ou saem se só existiam para o Java.**
- [ ] **Step 5: Revisão, PR, CI verde, merge, tag `v0.6.0` com binários do workflow.**

---

## Self-review

- Etapas 0–7 do design têm tarefa (0; 1 = tarefas 1–6; 2 = 7–9; 3 = 10; 4 = 11–12; 5 = 13–15; 6 = 17; 7 = 18). A tarefa 16 é a prova da abordagem B.
- Review Focus tem teste na tarefa dona do código.
- `Gate::check` não aplica `--base` de mentira na tarefa 6; a comparação desse cenário espera a tarefa 12.
- O hook do plugin só troca o `hooks.json` na tarefa 17, quando existe binário publicado.
