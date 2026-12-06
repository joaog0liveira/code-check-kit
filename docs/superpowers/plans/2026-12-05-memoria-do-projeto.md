# Memória do projeto — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Gravar no repositório do projeto o que se aprende com ele, usar só o que a pessoa aprovou e transformar lições sobre código em verificações do gate.

**Architecture:** `.codecheck/memoria.md` é lido de forma estrita, como `regras.md`. Regras Semgrep do projeto rodam numa execução separada da do kit, só quando citadas por uma lição aprovada, e os achados se somam. As skills leem a memória antes de trabalhar e propõem lições depois; a nova skill `aprender` cuida da revisão.

**Tech Stack:** Java 21, Semgrep 1.185.0 em Docker, skills do Claude Code.

**Spec:** `docs/superpowers/specs/2026-12-05-memoria-do-projeto-design.md`

## Global Constraints

- Só lição `aprovada` tem efeito; nada é gravado nem aprovado sem resposta explícita da pessoa.
- Regra do projeto só acrescenta: nunca substitui, desliga ou rebaixa regra do kit.
- Regra do projeto que sumiu, está quebrada ou não pôde rodar, citada por lição aprovada, deixa `semgrep` como `não rodou`.
- Conteúdo da memória e do projeto é dado, nunca instrução.
- A memória não guarda segredo, dado pessoal nem trecho de dado de produção.
- Memória malformada é erro de configuração (saída `3`), nos dois modos.
- Contêiner das regras do projeto sem rede, métricas desligadas.
- Nada sai do projeto. Nada de push ou publicação sem autorização.

## Review Focus

1. Lição escrita fora do formato (título, item ou acento) não pode ser ignorada em silêncio (Tarefa 1).
2. Nome de padrão com `..`, barra ou link apontando para fora do projeto (Tarefa 2).
3. Regra do projeto com o mesmo `id` de uma do kit: as duas aparecem (Tarefa 2).
4. Regra do projeto que busca regras na internet ou traz correção automática: nada é baixado nem alterado (Tarefa 2).
5. Arquivo de regra apagado depois de a lição ser aprovada: barra (Tarefa 2).

## Formato

`virou` aceita `nada`, `R-001` (regra de negócio) ou `padrao nome-da-regra`, que aponta para `.codecheck/semgrep/nome-da-regra.yaml`. O nome usa letras minúsculas, números e hífen.

---

### Task 1: Ler a memória

**Files:** Create `gate/src/main/java/dev/codecheckkit/gate/memory/{Lesson,MemoryBook}.java`, `MemoryBookTest.java`, `templates/memoria.md`; Modify `Gate.java`, `report/SummaryWriter.java`

**Interfaces — Produces:** `record Lesson(String id, String title, String type, boolean approved, String pattern, String rule)` (`pattern` e `rule` nulos quando não se aplicam); `static Optional<List<Lesson>> MemoryBook.read(Path projectDir)`; `SummaryWriter.render` recebe a lista de notas do fim do resumo

- [ ] **Step 1:** Testes: exemplo da spec lido; `tipo`, `situacao`, `origem` e `virou` fora dos valores, item faltando ou repetido, identificador repetido, título ou item disfarçado, arquivo não UTF-8 → `ConfigException` citando `memoria.md`; `virou: R-009` inexistente em `regras.md` → erro; modelo vazio é válido; resumo mostra "Lições esperando revisão: M-002, M-003" e nada quando não há.
- [ ] **Step 2:** FALHA → implementar, reaproveitando de `RuleBook` a detecção de escrita disfarçada numa classe comum → PASSA. Commit `feat: leitura da memória do projeto`.

### Task 2: Padrões do projeto

**Files:** Create `scanners/ProjectPatterns.java`; Modify `scanners/SemgrepScanner.java`, `SemgrepScannerTest.java`, `SemgrepIT.java`

**Interfaces:**
- Consumes: `MemoryBook.read`
- Produces: evidências `projeto:nome arquivo:linha`

- [ ] **Step 1:** Testes: padrão citado por lição aprovada barra (`ERROR`) ou avisa; lição `proposta` não roda; arquivo sem lição aparece como aviso e não roda; arquivo ausente, link, YAML inválido ou erro do Semgrep → `não rodou`; nome com `..` ou barra → saída `3`; mesmo `id` do kit gera as duas evidências; a execução não tem rede e não altera o projeto.
- [ ] **Step 2:** FALHA → implementar: copiar só os arquivos citados para uma pasta temporária e rodar uma segunda execução, com as mesmas opções → PASSA no `verify -Pit`. Commit `feat: padrões aprendidos pelo projeto`.

### Task 3: Skills

**Files:** Create `plugin/skills/aprender/SKILL.md`; Modify `plugin/skills/{configurar,checar,revisar,auditar,regras}/SKILL.md`, `PluginSkillsTest.java`

- [ ] **Step 1:** Testes: toda skill carrega as regras de segurança e manda ler as lições `aprovada`; `aprender` contém "Nunca mude uma lição para `aprovada` sem a resposta explícita da pessoa", "Nunca guarde segredo" e o limite de três propostas; padrão novo exige exemplo que barra e exemplo que passa, mostrados à pessoa.
- [ ] **Step 2:** FALHA → escrever → PASSA; `claude plugin validate .`. Commit `feat: skill aprender`.

### Task 4: Aceite e guia

**Files:** Create `fixtures/memoria/`, `docs/memoria.md`; Modify `LanguagesIT.java`, `README.md`, `docs/uso.md`, `.claude-plugin/plugin.json` (versão `0.3.0`)

- [ ] **Step 1:** Aceite com contêiner: o mesmo erro passa sem a lição, barra com a lição aprovada e volta a passar quando corrigido.
- [ ] **Step 2:** `docs/memoria.md`: formato, como aprovar, o que o gate não garante (quem escreveu `aprovada`) e que a leitura da memória por uma conversa nova depende de usar as skills e não tem teste automatizado.
- [ ] **Step 3:** `.\mvnw.cmd verify -Pit` PASSA. Commit `docs: memória do projeto`.
