# Como usar

## Requisitos

- Git e Docker em execução. JDK 21 só entra se o projeto for Java e usar as bibliotecas de teste.
- O projeto analisado precisa ser um repositório Git completo (não pode ser clone raso nem worktree).

## O programa

O gate é o binário `codecheck` da release `v0.6.0`. Confira o hash em `plugin/checksums.sha256` antes de rodar. Sem linha para a plataforma, pare: `Sem binário conferido para esta plataforma`. Para desenvolver o próprio kit: `cargo build --manifest-path gate-rs/Cargo.toml`.

## Rodar

```powershell
codecheck check --projeto C:\caminho\do\projeto
```

- `--modo rapido`: segredos (Gitleaks) e padrões no código (Semgrep).
- `--modo completo` (padrão): inclui dependências e infraestrutura (Trivy), os testes do projeto, padrões Java e
  N+1. Veja [java.md](java.md).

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

## Exceções, política da base e pre-commit

- `check --base origin/main` lê a configuração e as exceções da branch de destino (para CI).
- `check --modo preparados` verifica só segredos nos arquivos preparados no Git.
- `hook instalar` coloca isso no pre-commit; `.codecheck/excecoes.json` registra exceções com dono e validade.

Detalhes e o modelo de GitHub Actions em [ci.md](ci.md).

## Limites desta versão

- `testes` e `regras` valem em qualquer linguagem que gere JUnit XML ([linguagens.md](linguagens.md)). `padroes` e
  `consultas` dependem da biblioteca Java; sem Java, declare-as em `naoSeAplica`.
- Sem `.codecheck/regras.md`, a verificação `regras` não roda: escreva as regras ou declare que não se aplica.
- Comentários e arquivos de ignorar das ferramentas não dispensam um achado. A dispensa fica em
  `.codecheck/excecoes.json`, com dono e validade. As regras Java podem ser desligadas ou congeladas.
- Dependências Maven `provided`, `system` e `optional` não são analisadas pelo Trivy; aparecem como aviso.
- O Trivy usa o cache Maven local (`~/.m2/repository`, somente leitura). Projeto cujas dependências nunca foram
  baixadas depende do Maven Central, que bloqueia temporariamente quem faz muitas consultas (erro 429). Nesse caso o
  resultado é `não rodou`: baixe as dependências antes com `mvn dependency:resolve`.
- Dependências: veja a tabela abaixo. O que não puder ser analisado deixa o Trivy como `não rodou`.
- Há regras de padrões para Java, C#, JavaScript, TypeScript, Python, Go e PHP. O resto aparece como aviso "código não
  analisado". Arquivos `*.min.js` ficam de fora.
- Arquivo de outra linguagem que o Semgrep não leia por inteiro, ou não termine a tempo, aparece como aviso. Se for
  um arquivo Java, ou se nenhum arquivo for lido por inteiro, a verificação `semgrep` fica `não rodou`.
- Ausência de alertas não garante que o projeto é seguro.

## Dependências por linguagem

| Projeto | O que precisa estar no repositório |
|---|---|
| Maven | `pom.xml` com as dependências já baixadas |
| Gradle | `gradle.lockfile` ao lado de cada `build.gradle` |
| .NET | `packages.lock.json` ao lado de cada projeto (`RestorePackagesWithLockFile`), ou `packages.config` |
| Node | `package-lock.json`, `yarn.lock`, `pnpm-lock.yaml` ou `bun.lock` |
| Python | `requirements.txt` com versões fixas (`==`), `poetry.lock`, `uv.lock` ou `Pipfile.lock` |
| Go | `go.mod` |
| Rust, PHP, Ruby, Dart | `Cargo.lock`, `composer.lock`, `Gemfile.lock`, `pubspec.lock` |
| Swift, CocoaPods, Elixir | `Package.resolved`, `Podfile.lock`, `mix.lock` |
| C/C++ (Conan), Scala, Julia | `conan.lock`, `build.sbt.lock`, `Manifest.toml` |

`vcpkg`, Deno, Perl, Haskell e R (`renv`) não são analisados: o resultado é `não rodou`. Um gerenciador fora desta
lista pode passar sem ser notado; confira no resumo e avise.

## Memória do projeto

O que o kit aprende sobre o projeto fica em `.codecheck/memoria.md` e pode virar regras de padrões em
`.codecheck/semgrep/`. Veja [memoria.md](memoria.md).

## Regras de negócio

Ficam em `.codecheck/regras.md` (modelo em `templates/regras.md`). Regra `confirmada` com `teste: Classe#metodo`
barra se o teste falhar, sumir ou for pulado; confirmada sem teste só avisa; `rascunho` não tem efeito.

## O kit analisado por ele mesmo

Em 2026-12-05 o resultado foi `BARRADO por achado (saída 1)`: Gitleaks e Trivy passaram, e o Semgrep apontou apenas os
dois defeitos propositais de `fixtures/semgrep/vulneravel/`. É o comportamento esperado enquanto não houver exceções.
