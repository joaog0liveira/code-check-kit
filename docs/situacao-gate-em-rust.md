# Gate em Rust — onde paramos

Pausa na **etapa 6** do design `docs/superpowers/specs/2026-12-06-gate-em-rust-design.md`.
O código já está em `master` (merge `1eb6c6f`, [PR #1](https://github.com/joaog0liveira/code-check-kit/pull/1)).
A etapa 6 não está fechada: o plugin ainda não tem o SHA-256 publicado pelo workflow.

## Pronto

Etapas 0 a 5, no crate `gate-rs/`:

- Núcleo, configuração, processos, Git e o comando `check`.
- Gitleaks, Semgrep, Trivy e cobertura de dependências.
- Testes do projeto, padrões, consultas, regras de negócio e leitura de JUnit XML.
- Exceções com validade e política lida da base (`--base`).
- Memória do projeto, pre-commit (`codecheck hook instalar`) e hook do plugin (`hook-plugin`).
- Comparação Java × Rust dos cenários do design, no commit `ae7abde`. A repetição pedida antes de apagar o Java foi pulada a pedido.

O que a etapa 6 já deixou no repositório:

- `.github/workflows/release.yml` compila cinco alvos e publica binários com nome único mais `SHA256SUMS`.
- `plugin/skills/configurar/SKILL.md` e `templates/github-workflow.yml` só instalam o binário se a linha existir em `plugin/checksums.sha256`. Sem a linha, param com `Sem binário conferido para esta plataforma`.
- O hook do plugin chama `${CLAUDE_PLUGIN_ROOT}/bin/codecheck` com o argumento `hook-plugin`.
- O CI do kit passou no PR: bibliotecas Java e `cargo test` em Ubuntu, Windows e macOS.

Dois ajustes entraram porque o CI do Ubuntu falhou: os testes de processo não chamam PowerShell no Linux, e os testes de configuração não compartilham a mesma pasta temporária.

## Falta para fechar a etapa 6

- `plugin/checksums.sha256` só tem comentário. Nenhuma linha de hash. A skill e o modelo de CI recusam instalar.
- O hash tem de ser copiado do `SHA256SUMS` que o workflow publicar. Não vale hash calculado na máquina local.
- A tag `v0.5.0` não existe. A versão no plugin já é `0.6.0`.
- A tag `v0.6.0` foi criada no merge e disparou o workflow de release, ainda em andamento: https://github.com/joaog0liveira/code-check-kit/actions/runs/47678849318. Esta pausa não espera o fim dessa run e não grava o `SHA256SUMS` dela no plugin.
- No Windows a skill grava `codecheck.exe`, e o `hooks.json` procura `bin/codecheck`.

## Etapa 7

O código da aposentadoria do Java já está no mesmo merge, mas a etapa não está fechada.

Já no `master`:

- `gate/` e `tools/comparar.sh` removidos.
- O `pom` ficou só com `java/code-check-annotations` e `java/code-check-test`.
- README, `docs/uso.md`, `docs/ci.md`, `docs/plugin.md`, `docs/java.md` e `docs/ferramentas.md` descrevem o binário `codecheck`.

Ainda aberto, porque depende da etapa 6:

- Conferir os cinco binários da release.
- Gravar no plugin o `SHA256SUMS` dessa release.
- A comparação Java × Rust não roda mais: o script saiu junto com o Java.
