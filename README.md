# Code Check Kit

Verificações para quem vai colocar um projeto no ar: um gate decide, por código, se a entrega passa.

Situação: em construção (fase 1). Nada publicado.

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
