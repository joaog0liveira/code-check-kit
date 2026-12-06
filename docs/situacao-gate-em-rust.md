# Gate em Rust

As etapas 6 e 7 do design foram concluídas com a publicação da `v0.6.0`. A tag aponta para `a3ad522`, que contém os hashes dos cinco binários publicados. [Release v0.6.0](https://github.com/joaog0liveira/code-check-kit/releases/tag/v0.6.0)

A `v0.6.1` foi a primeira versão publicada com o workflow reutilizável. A tag aponta para `82b7604` e contém o `SHA256SUMS` dos cinco binários publicados. [Release v0.6.1](https://github.com/joaog0liveira/code-check-kit/releases/tag/v0.6.1) · [Preparação](https://github.com/joaog0liveira/code-check-kit/actions/runs/47683677223) · [Publicação](https://github.com/joaog0liveira/code-check-kit/actions/runs/47683902585) · [CI da tag](https://github.com/joaog0liveira/code-check-kit/actions/runs/47683902134)

A instalação da `v0.6.1` foi validada no Windows em um projeto descartável. O Claude Code instalou o plugin pelo marketplace. A skill `configurar` conferiu o binário publicado, criou `.codecheck/` e executou o gate rápido. Gitleaks e Semgrep passaram, com saída `0`.

## Pronto

Etapas 0 a 5, no crate `gate-rs/`:

- Núcleo, configuração, processos, Git e o comando `check`.
- Gitleaks, Semgrep, Trivy e cobertura de dependências.
- Testes do projeto, padrões, consultas, regras de negócio e leitura de JUnit XML.
- Exceções com validade e política lida da base (`--base`).
- Memória do projeto, pre-commit (`codecheck hook instalar`) e hook do plugin (`hook-plugin`).
- Comparação Java × Rust dos cenários do design, no commit `ae7abde`. A repetição pedida antes de apagar o Java foi pulada a pedido.

## Etapa 6 — distribuição

- `.github/workflows/release.yml` compila cinco alvos. A preparação cria um rascunho no repositório do kit. A publicação exige a tag com os hashes no remoto.
- `plugin/skills/configurar/SKILL.md` e `templates/github-workflow.yml` só instalam o binário se a linha existir em `plugin/checksums.sha256`. Sem a linha, param com `Sem binário conferido para esta plataforma`.
- O hook do plugin chama `${CLAUDE_PLUGIN_ROOT}/bin/codecheck.exe` com o argumento `hook-plugin`. As skills `configurar` e `checar` usam o mesmo caminho no Windows, no Linux e no macOS.
- Os builds originais passaram nos cinco alvos. O job `publish` falhou porque `gh release create` precisava identificar o repositório. [Execução original](https://github.com/joaog0liveira/code-check-kit/actions/runs/47678849318)
- A fase manual `preparar` recuperou os cinco binários originais, reuniu os hashes gerados pelo CI e enviou os arquivos a um rascunho da release. [Preparação do rascunho](https://github.com/joaog0liveira/code-check-kit/actions/runs/47681030216)
- A fase `publicar` conferiu os cinco binários contra o `SHA256SUMS` e comparou o manifesto com `plugin/checksums.sha256` na tag. O `SHA256SUMS` baixado da release pública também foi comparado com o arquivo da tag e tinha as mesmas cinco linhas. [Publicação](https://github.com/joaog0liveira/code-check-kit/actions/runs/47681120433)
- O CI do commit da tag passou com as bibliotecas Java e os testes Rust no Ubuntu, no Windows e no macOS. [CI da tag](https://github.com/joaog0liveira/code-check-kit/actions/runs/47681107115)

## Etapa 7 — aposentadoria do gate Java

- O merge `1eb6c6f` removeu `gate/` e `tools/comparar.sh`. O `pom` mantém as bibliotecas `java/code-check-annotations` e `java/code-check-test`. [PR #1](https://github.com/joaog0liveira/code-check-kit/pull/1)
- O README e os guias descrevem o binário `codecheck`, distribuído com o plugin a partir da `v0.6.0`.

## Preparar e publicar uma nova versão

1. Antes de compilar, alinhe a versão em `gate-rs/Cargo.toml`, `gate-rs/Cargo.lock` e `.claude-plugin/plugin.json`. Atualize `KIT_TAG` em `templates/github-workflow.yml` e as referências à versão em `docs/ci.md` e `docs/uso.md`. Coloque o código da versão em `master` com a autorização do João.
2. No Actions, execute o workflow **release** em `master` com a tag da versão (`vX.Y.Z`) e a fase `preparar`. O workflow compila os cinco alvos e anexa os binários e `SHA256SUMS` a um rascunho vinculado ao commit do build.
3. Baixe `SHA256SUMS` do rascunho e copie o arquivo para `plugin/checksums.sha256`. Com autorização, publique um commit contendo só essa alteração sobre o commit do build e envie a tag da versão apontando para ele. O workflow exige que os demais arquivos da tag correspondam aos do build.
4. Com autorização, execute **release** de novo com a mesma tag e a fase `publicar`. O workflow confere o manifesto da tag e os cinco binários do rascunho antes de publicar os mesmos arquivos. Depois, confira os arquivos e o `SHA256SUMS` na release publicada.
