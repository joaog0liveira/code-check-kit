# Fase 4 — CI, pre-commit, exceções e proteção da política — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Repetir o gate fora da máquina da pessoa, permitir exceções com dono e validade e dificultar que a política seja afrouxada sem alguém ver.

**Architecture:** Os achados passam a ser estruturados, e o próprio gate aplica as exceções registradas sobre eles. No CI, a política vem da branch base. Um hook do plugin pede confirmação humana quando o agente tenta mexer na política.

**Tech Stack:** Java 21, Git, GitHub Actions, hooks do Claude Code.

**Spec:** `docs/superpowers/specs/2026-12-05-code-check-kit-design.md` (seção 11)

## Global Constraints

- Supressão nativa das ferramentas continua sem efeito; exceção só vale se estiver em `.codecheck/excecoes.json`.
- Toda exceção tem `verificacao`, `regra`, `arquivo`, `responsavel`, `motivo`, `mitigacao` e `validade` (data). Vencida ou incompleta: barra (incompleta é saída `3`).
- Exceção nunca vale para `testes`, `regras` nem para verificação que `não rodou`.
- Todo item suprimido aparece no resumo.
- O pre-commit só procura segredos nos arquivos preparados e nunca sobrescreve um hook existente.
- Actions e o kit fixados por SHA; imagens por digest.
- O hook do plugin pede confirmação (`ask`) e não substitui proteção de branch; os guias dizem isso.
- Nada de push, publicação ou mudança de configuração do GitHub sem autorização.

## Mudança em relação ao design

O design previa exceções pelo mecanismo de ignorar de cada ferramenta, conferido contra um registro. Aqui o gate aplica o próprio registro sobre os achados: uma regra só, com validade, igual para todas as verificações, sem reativar nenhum arquivo de ignorar.

## Review Focus

1. Exceção para um arquivo não pode suprimir o mesmo achado em outro, nem outro achado no mesmo arquivo (Tarefa 2).
2. PR que cria uma exceção para si mesmo: vale a da base (Tarefa 3).
3. Branch base inexistente ou clone sem ela: `não rodou`, nunca a política do PR (Tarefa 3).
4. Projeto que já tem `pre-commit` próprio: nada é perdido (Tarefa 4).
5. Hook do plugin com caminho em maiúsculas, `\` ou `..`: a proteção vale (Tarefa 5).

## Formato das exceções

```json
{ "excecoes": [ {
  "verificacao": "trivy", "regra": "CVE-2021-44228", "arquivo": "pom.xml",
  "responsavel": "maria", "motivo": "biblioteca não usada em execução",
  "mitigacao": "remover na próxima versão", "validade": "2027-03-01" } ] }
```

## Atualizações de 2026-12-06 (depois das fases 5 e da memória)

Decididas ao começar a execução; valem sobre o texto abaixo.

- **Achados:** `CheckResult` ganha uma lista opcional de `Finding`; os resultados antigos continuam iguais. Podem ter exceção: `gitleaks`, `semgrep` (inclusive `projeto:nome`), `trivy` (vulnerabilidades e configuração), `padroes` e `consultas`. Para `padroes` e `consultas`, o "arquivo" é o texto que identifica o achado (a violação ou a requisição).
- **Casamento:** `verificacao`, `regra` e `arquivo` iguais, sem curinga. A linha não conta; a mesma regra no mesmo arquivo em outra linha também é liberada.
- **Validade:** data de hoje até 366 dias à frente; além disso é erro de configuração (exceção sem fim não é exceção).
- **Política da base:** `--base <ref>` lê `config.json` e `excecoes.json` da base. Os demais arquivos de política (`regras.md`, `memoria.md`, `.codecheck/semgrep/`, `.codecheck/frozen/`, arquivos de ignorar, workflows) não são restaurados: aparecem na seção "Mudanças que afrouxam". Referência inexistente é erro de configuração (saída `3`). Base sem nenhuma política (primeira adoção) usa a do PR e o resumo avisa.
- **Pre-commit:** novo modo `preparados` (`check --modo preparados`), só Gitleaks sobre o que está preparado para o commit.
- **Hook do plugin:** protege também `.codecheck/memoria.md` e `.codecheck/semgrep/`. Edição por `Bash` não é detectada e a documentação diz isso.
- **CI do próprio kit:** o workflow é escrito e validado aqui, mas só vai ao GitHub com autorização, porque a primeira execução em Linux acontece lá.



**Files:** Create `core/Finding.java`; Modify `core/CheckResult.java`, os scanners, `report/SummaryWriter.java`
**Interfaces — Produces:** `record Finding(String rule, String file, int line, boolean blocking, String message)`; `CheckResult.findings()`; as evidências em texto passam a ser derivadas deles

- [ ] **Step 1:** Testes: cada scanner devolve regra e arquivo corretos (Gitleaks, Semgrep, Trivy, `padroes`, `consultas`, com a requisição no lugar do arquivo); o texto do resumo não muda.
- [ ] **Step 2:** FALHA → implementar → PASSA. Commit `refactor: achados estruturados`.

### Task 2: Exceções

**Files:** Create `exceptions/{Exceptions,Waiver}.java`, `templates/excecoes.json`; Modify `Gate.java`, `SummaryWriter.java`

- [ ] **Step 1:** Testes: exceção válida libera e aparece como suprimida; vencida barra citando o responsável; campo ausente, data inválida ou verificação proibida → saída `3`; só casa com verificação, regra e arquivo iguais; exceção sem achado correspondente vira aviso.
- [ ] **Step 2:** FALHA → implementar → PASSA. Commit `feat: exceções com responsável e validade`.

### Task 3: Política da branch base

**Files:** Create `policy/{PolicySource,Loosening}.java`; Modify `Main.java` (`--base <ref>`), `Gate.java`

Com `--base`, `config.json` e `excecoes.json` são lidos do ref, e `.codecheck/frozen/` é restaurado dele antes dos testes. O resumo ganha a seção "Mudanças que afrouxam": arquivos de política, arquivos de ignorar, workflows, regras confirmadas alteradas ou removidas, testes citados em regras alterados ou removidos, `@MaxQueries` e `@PublicEndpoint` acrescentados.

- [ ] **Step 1:** Testes com repositório temporário: exceção criada no PR não vale; desligar regra no PR não vale; ref inexistente → `não rodou`; cada tipo de afrouxamento aparece.
- [ ] **Step 2:** FALHA → implementar → PASSA. Commit `feat: política da branch base`.

### Task 4: Pre-commit

**Files:** Create `hooks/PreCommit.java`; Modify `Main.java` (`hook instalar`, `check --modo preparados`), `GitleaksScanner.java`

- [ ] **Step 1:** Testes: segredo preparado barra o commit; segredo só no disco não; hook existente não é sobrescrito e a mensagem diz como encadear; sem Docker, o commit é barrado com instrução.
- [ ] **Step 2:** FALHA → implementar (`gitleaks git --staged`) → PASSA. Commit `feat: pre-commit`.

### Task 5: Hook do plugin

**Files:** Create `plugin/hooks/hooks.json`, `plugin/hooks/ProtectPolicy.java`

- [ ] **Step 1:** Conferir na documentação do Claude Code o formato de `hooks` em plugin e a decisão `ask` em `PreToolUse`.
- [ ] **Step 2:** Testes: edição de `.codecheck/config.json`, `excecoes.json`, `regras.md`, `frozen/`, arquivos de ignorar e `.github/workflows/` pede confirmação, inclusive com `\`, `..` e maiúsculas; outro arquivo passa; entrada ilegível pede confirmação.
- [ ] **Step 3:** FALHA → implementar → PASSA; `claude plugin validate .`. Commit `feat: confirmação para mudar a política`.

### Task 6: CI e guias

**Files:** Create `templates/github-workflow.yml`, `.github/workflows/kit.yml`, `docs/ci.md`; Modify `plugin/skills/configurar/SKILL.md`, `.mvn/wrapper/maven-wrapper.properties` (`distributionSha256Sum`), `.claude-plugin/plugin.json` (versão `0.4.0`)

- [ ] **Step 1:** Modelo: `fetch-depth: 0`, JDK 21, kit baixado num SHA fixo e compilado, `check --base origin/<base>`, resumo publicado no job. Actions por SHA, com os avisos de segurança conferidos.
- [ ] **Step 2:** Testes: o modelo e o workflow do kit são YAML válido, sem Action por tag.
- [ ] **Step 3:** `docs/ci.md`: instalação, proteção de branch e CODEOWNERS, o que quem trabalha sozinho não consegue garantir.
- [ ] **Step 4:** Depois de autorização para publicar, conferir a primeira execução em Linux e corrigir o que falhar. Commit `ci: modelo de GitHub Actions`.
---

### Task 1: Achados estruturados