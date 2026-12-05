# Como usar (fase 1)

## Requisitos

- JDK 21 ou mais novo, Git e Docker em execução.
- O projeto analisado precisa ser um repositório Git completo (não pode ser clone raso nem worktree).

## Gerar o programa

```powershell
.\mvnw.cmd package
```

O resultado é `gate/target/codecheck.jar`.

## Rodar

```powershell
java -jar gate/target/codecheck.jar check --projeto C:\caminho\do\projeto
```

- `--modo rapido`: segredos (Gitleaks) e padrões no código (Semgrep).
- `--modo completo` (padrão): inclui dependências e infraestrutura (Trivy).

Na primeira execução o Docker baixa as imagens (cerca de 520 MB) e o Trivy baixa a base de vulnerabilidades.

## Saída

| Código | Significado |
|---|---|
| 0 | Liberado |
| 1 | Barrado por achado |
| 2 | Barrado porque alguma verificação não rodou |
| 3 | Erro de uso ou de configuração |

O resumo fica em `.codecheck/out/summary.md`, ao lado dos relatórios de cada ferramenta. A pasta é ignorada pelo Git.

## Declarar que uma verificação não se aplica

`.codecheck/config.json`:

```json
{ "naoSeAplica": [ { "verificacao": "trivy", "motivo": "projeto sem dependências nem infraestrutura" } ] }
```

## Limites desta versão

- Padrões Java, N+1 e regras de negócio ainda não são verificados.
- Não há exceções: comentários e arquivos de ignorar das ferramentas não valem, e um falso positivo continua barrando.
- Dependências Maven `provided`, `system` e `optional` não são analisadas pelo Trivy; aparecem como aviso.
- O Trivy usa o cache Maven local (`~/.m2/repository`, somente leitura). Projeto cujas dependências nunca foram
  baixadas depende do Maven Central, que bloqueia temporariamente quem faz muitas consultas (erro 429). Nesse caso o
  resultado é `não rodou`: baixe as dependências antes com `mvn dependency:resolve`.
- Gradle exige `gradle.lockfile` ao lado de cada `build.gradle`.
- Ausência de alertas não garante que o projeto é seguro.

## O kit analisado por ele mesmo

Em 2026-12-05 o resultado foi `BARRADO por achado (saída 1)`: Gitleaks e Trivy passaram, e o Semgrep apontou apenas os
dois defeitos propositais de `fixtures/semgrep/vulneravel/`. É o comportamento esperado enquanto não houver exceções.
