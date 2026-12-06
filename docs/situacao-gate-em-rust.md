# Gate em Rust

As etapas 6 e 7 do design foram concluídas com a publicação da `v0.6.0`. A tag aponta para `a3ad522`, que contém os hashes dos cinco binários publicados. [Release v0.6.0](https://github.com/joaog0liveira/code-check-kit/releases/tag/v0.6.0)

## Pronto

Etapas 0 a 5, no crate `gate-rs/`:

- Núcleo, configuração, processos, Git e o comando `check`.
- Gitleaks, Semgrep, Trivy e cobertura de dependências.
- Testes do projeto, padrões, consultas, regras de negócio e leitura de JUnit XML.
- Exceções com validade e política lida da base (`--base`).
- Memória do projeto, pre-commit (`codecheck hook instalar`) e hook do plugin (`hook-plugin`).
- Comparação Java × Rust dos cenários do design, no commit `ae7abde`. A repetição pedida antes de apagar o Java foi pulada a pedido.

## Etapa 6 — distribuição

- `.github/workflows/release.yml` compila cinco alvos. O job `publish` passa o repositório explicitamente ao `gh release create` e exige que a tag já exista no remoto.
- `plugin/skills/configurar/SKILL.md` e `templates/github-workflow.yml` só instalam o binário se a linha existir em `plugin/checksums.sha256`. Sem a linha, param com `Sem binário conferido para esta plataforma`.
- O hook do plugin chama `${CLAUDE_PLUGIN_ROOT}/bin/codecheck.exe` com o argumento `hook-plugin`. As skills `configurar` e `checar` usam o mesmo caminho no Windows, no Linux e no macOS.
- Os builds originais passaram nos cinco alvos. O job `publish` falhou porque `gh release create` precisava identificar o repositório. [Execução original](https://github.com/joaog0liveira/code-check-kit/actions/runs/47678849318)
- A fase manual `preparar` recuperou os cinco binários originais, reuniu os hashes gerados pelo CI e enviou os arquivos a um rascunho da release. [Preparação do rascunho](https://github.com/joaog0liveira/code-check-kit/actions/runs/47681030216)
- A fase `publicar` conferiu os cinco binários contra o `SHA256SUMS` e comparou o manifesto com `plugin/checksums.sha256` na tag. O `SHA256SUMS` baixado da release pública também foi comparado com o arquivo da tag e tinha as mesmas cinco linhas. [Publicação](https://github.com/joaog0liveira/code-check-kit/actions/runs/47681120433)
- O CI do commit da tag passou com as bibliotecas Java e os testes Rust no Ubuntu, no Windows e no macOS. [CI da tag](https://github.com/joaog0liveira/code-check-kit/actions/runs/47681107115)

## Etapa 7 — aposentadoria do gate Java

- O merge `1eb6c6f` removeu `gate/` e `tools/comparar.sh`. O `pom` mantém as bibliotecas `java/code-check-annotations` e `java/code-check-test`. [PR #1](https://github.com/joaog0liveira/code-check-kit/pull/1)
- O README e os guias descrevem o binário `codecheck`. O plugin está na versão `0.6.0`.
