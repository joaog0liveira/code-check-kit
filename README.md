# Code Check Kit

Verificações para quem vai colocar um projeto no ar: um gate decide, por código, se a entrega passa.

Situação: fases 1 e 2 prontas (Gitleaks, Semgrep, Trivy, padrões Java/Spring e N+1). Regras de negócio e skills vêm nas próximas fases.

- Como usar: [docs/uso.md](docs/uso.md)
- Projetos Java/Spring: [docs/java.md](docs/java.md)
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
