# Outras linguagens

## O que o kit faz em cada projeto

| Verificação | Cobertura |
|---|---|
| Segredos, dependências, infraestrutura | Qualquer projeto; veja os lockfiles exigidos em [uso.md](uso.md) |
| Padrões no código | Java, C#, JavaScript, TypeScript, Python, Go e PHP: SQL concatenado (barra) e dado sensível em log (avisa) |
| Testes e regras de negócio | Qualquer linguagem que gere JUnit XML |
| Autorização, entidade exposta e N+1 | Só Java/Spring, pela [biblioteca do kit](java.md) |

Código em outra linguagem aparece como "código não analisado". Em projeto sem Java, declare `padroes` e `consultas`
em `naoSeAplica`.

## Testes

Em `.codecheck/config.json`, diga o comando e onde fica o relatório:

```json
{ "testes": { "comando": ["npx", "vitest", "run", "--reporter=junit", "--outputFile=junit.xml"],
              "relatorios": ["junit.xml"] } }
```

Com várias partes, uma suíte por parte:

```json
{ "testes": { "suites": [
  { "nome": "api", "pasta": "api", "comando": ["dotnet", "test", "--logger", "junit;LogFilePath=TestResults/{assembly}.xml"],
    "relatorios": ["**/TestResults/*.xml"] },
  { "nome": "web", "pasta": "web", "comando": ["npx", "vitest", "run", "--reporter=junit", "--outputFile=junit.xml"],
    "relatorios": ["junit.xml"] } ] } }
```

- O relatório só vale se for criado ou alterado nesta execução. O kit não apaga nada.
- Cada suíte precisa executar ao menos um teste.
- Caminhos são relativos e ficam dentro do projeto. Coloque os relatórios no `.gitignore`.
- Suíte sem `relatorios` é provada pela biblioteca Java.

| Ferramenta | Comando | Situação |
|---|---|---|
| Node (`node --test`) | `node --test --test-reporter=junit --test-reporter-destination=junit.xml` | Testado com Node 22 no Windows |
| .NET | `dotnet test --logger "junit;LogFilePath=TestResults/{assembly}.xml"`, com o pacote `JunitXml.TestLogger` | Não executado |
| Vitest | `npx vitest run --reporter=junit --outputFile=junit.xml` | Não executado |
| Jest | `npx jest --reporters=default --reporters=jest-junit`, com o pacote `jest-junit` | Não executado |
| pytest | `pytest --junitxml=junit.xml` | Não executado |
| Go | `gotestsum --junitfile junit.xml ./...` | Não executado |
| PHPUnit | `vendor/bin/phpunit --log-junit junit.xml` | Não executado |

"Não executado" significa que o kit lê um exemplo escrito no formato da ferramenta, mas o comando não foi rodado de
verdade. Confira no primeiro uso.

## Regras de negócio

`teste: Classe#metodo` serve quando os nomes não têm espaço; a classe pode vir sem o pacote. Quando têm, copie do
relatório o `classname` e o `name`, entre aspas:

```markdown
## R-001 — Preço negativo nunca é aceito

- situacao: confirmada
- origem: pessoa
- teste: "test#recusa preço negativo, sempre"
```

No executor do Node o `classname` é sempre `test`; por isso, use nomes de teste que não se repitam. Se o teste citado
não aparecer, o resumo mostra nomes que existem na mesma classe.

## Limites

- Arquivo de outra linguagem que o Semgrep não leia por inteiro, ou não termine a tempo, aparece como aviso "não
  lido por inteiro": um problema nele pode passar. Em Java, ou se nenhum arquivo for lido por inteiro, a verificação
  `semgrep` fica `não rodou`. Arquivos `*.min.js` ficam de fora; pastas geradas devem estar no `.gitignore`.
- C#: o Semgrep usado não lê por inteiro o construtor primário (`class Servico(IDb db)`), `ref readonly` em
  parâmetros, `using` com apelido para tupla, `$$"""..."""` e padrões de lista com `var`. Pode haver outras
  construções. Registros (`record`) são lidos normalmente.
- `sql-concatenado` não considera variável uma constante em MAIÚSCULAS, um nome com `placeholders` nem `$wpdb->`.
  Constante com outro estilo de nome (como `Tabela` em C#) ainda barra.
- As regras de padrões são duas. Não substituem analisadores da própria linguagem.
