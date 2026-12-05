# Code Check Kit

Verificações para quem vai colocar um projeto no ar: um gate decide, por código, se a entrega passa.

Situação: fase 1 pronta (gate com Gitleaks, Semgrep e Trivy). Padrões Java, N+1, regras de negócio e skills vêm nas próximas fases.

- Como usar: [docs/uso.md](docs/uso.md)
- Design: [docs/superpowers/specs](docs/superpowers/specs/)
- Plano da fase atual: [docs/superpowers/plans](docs/superpowers/plans/)

Nenhuma verificação garante ausência de falhas.

## Desenvolvimento

Requisitos: JDK 21 ou mais novo. Os testes de integração também precisam de Docker.

```powershell
.\mvnw.cmd test
```

```powershell
.\mvnw.cmd verify -Pit
```

Licença: Apache 2.0.
