# Code Check Kit

Verificações para quem vai colocar um projeto no ar: um gate decide, por código, se a entrega passa.

Situação: fases 1 a 3 e etapas 5.1 e 5.2 prontas (Gitleaks, Semgrep, Trivy, padrões em sete linguagens, testes e
regras de negócio por JUnit XML, N+1 em Java/Spring, memória do projeto e plugin do Claude Code). Fase 4 (entrega): modelo de CI, pre-commit, exceções
registradas e confirmação ao mudar a política — veja [docs/ci.md](docs/ci.md).

## Instalar no Claude Code

```text
/plugin marketplace add joaog0liveira/code-check-kit
/plugin install code-check-kit@code-check-kit
```

- Plugin do Claude Code: [docs/plugin.md](docs/plugin.md)
- Como usar: [docs/uso.md](docs/uso.md)
- Projetos Java/Spring: [docs/java.md](docs/java.md)
- Outras linguagens: [docs/linguagens.md](docs/linguagens.md)
- Memória do projeto: [docs/memoria.md](docs/memoria.md)
- Design: [docs/superpowers/specs](docs/superpowers/specs/)
- Plano da fase atual: [docs/superpowers/plans](docs/superpowers/plans/)
- Gate em Rust e procedimento de release: [docs/situacao-gate-em-rust.md](docs/situacao-gate-em-rust.md)

Nenhuma verificação garante ausência de falhas.

## Desenvolvimento

O gate é o programa em Rust, em `gate-rs/`. As bibliotecas de teste Java continuam em `java/`.

```powershell
cargo test --manifest-path gate-rs/Cargo.toml
.\mvnw.cmd test
```

Docker entra quando o gate roda Gitleaks, Semgrep ou Trivy.

Licença: Apache 2.0.
