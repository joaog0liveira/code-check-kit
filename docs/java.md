# Projetos Java/Spring

O modo `completo` roda os testes do seu projeto e confere duas coisas que a biblioteca do kit grava durante eles:
padrões do Spring e consultas por requisição (N+1). Testado com Spring Boot 3.5.16 e 4.2.0.

## 1. Instalar as bibliotecas

O gate não exige JDK. Estas bibliotecas, sim. Ainda não estão no Maven Central: compile os módulos Java, num commit escolhido por você, para o repositório Maven local.

```powershell
.\mvnw.cmd install -DskipTests
```

## 2. Adicionar ao projeto

```xml
<dependency>
  <groupId>dev.codecheckkit</groupId>
  <artifactId>code-check-annotations</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency>
  <groupId>dev.codecheckkit</groupId>
  <artifactId>code-check-test</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <scope>test</scope>
</dependency>
```

## 3. A classe de arquitetura

```java
import dev.codecheckkit.test.CodeCheckArchitectureTest;

class ArquiteturaTest extends CodeCheckArchitectureTest {
    @Override
    protected String[] packages() {
        return new String[] {"com.exemplo"};
    }
}
```

| Regra | O que barra |
|---|---|
| `endpoint-sem-autorizacao` | Endpoint que altera dados sem `@PreAuthorize` nem `@PublicEndpoint("motivo")` |
| `entidade-no-controller` | Controller que devolve entidade JPA |
| `controller-acessa-repository` | Controller com repository em campo ou construtor |
| `injecao-por-campo` | `@Autowired` ou `@Inject` em campo |
| `anotacao-ignorada-pelo-proxy` | `@Transactional`, `@PreAuthorize` ou `@Audited` em método `private`, `final` ou `static` |
| `chamada-interna-ignora-proxy` | `this.metodo()` para método anotado |
| `instancia-com-new` | `new` em classe que depende dessas anotações |

## 4. Um teste de integração

O contador liga sozinho em testes que sobem o Spring. Ele precisa de um teste que **faça a requisição com várias
linhas de dados**: com uma linha só, um N+1 não aparece. Barra quando a mesma consulta roda mais de 5 vezes numa
requisição. `@MaxQueries(n)` define o total de um teste; se passar do `maxTotal` do projeto, o resumo avisa.
A repetição um teste só consegue apertar, nunca afrouxar.

## 5. Configuração (opcional)

`.codecheck/config.json`, na raiz do projeto:

```json
{
  "testes":    { "comando": ["mvnw", "-B", "verify"] },
  "padroes":   { "desligadas": [ { "regra": "endpoint-sem-autorizacao", "motivo": "rotas no SecurityFilterChain" } ] },
  "consultas": { "maxRepetidas": 5, "maxTotal": null }
}
```

Sem `testes.comando`, o gate usa `mvnw -B verify` (ou `mvn`), ou `gradlew test --rerun-tasks --no-daemon`.
Configure sempre na raiz: um `.codecheck` dentro de um módulo não pode desligar nem congelar regras.

## 6. Projeto antigo: congelar violações

1. Ponha `"padroes": { "congelar": true }` na configuração.
2. Rode os testes uma vez com a variável `CODECHECK_CONGELAR=1`:

```powershell
$env:CODECHECK_CONGELAR = '1'; .\mvnw.cmd test; $env:CODECHECK_CONGELAR = '0'
```

3. Revise e faça commit de `.codecheck/frozen/`. Daí em diante só violação nova barra. O gate nunca cria nem altera
   esses arquivos. Violação resolvida continua listada até você apagar o arquivo e recriar.

## Limites

- A verificação `testes` só passa quando a biblioteca viu testes do projeto rodarem (JUnit 5 ou Vintage). Sem a
  biblioteca, ou com testes pulados, o resultado é `não rodou`.
- Em projeto multimódulo, todo módulo com `src/main/java` precisa ser alcançado por uma classe de arquitetura:
  uma por módulo, ou uma num módulo que dependa dos demais.
- Se nenhuma requisição medida fizer consulta, `consultas` é `não rodou`.
- Uma consulta cujo texto não dá para separar dos valores com segurança aparece como `<consulta não normalizável>`.
- `@Secured`, `@RolesAllowed` e `@PostAuthorize` não contam como autorização nesta versão: desligue a regra se o
  projeto usa só esses.
- Mapeadores MapStruct com `componentModel = "spring"` e `uses` geram injeção por campo: use
  `injectionStrategy = InjectionStrategy.CONSTRUCTOR`.
- Só é medido o que os testes exercitam. Consultas em threads assíncronas ficam fora.
- `@MaxQueries` vale quando a requisição roda na thread do teste (`MockMvc`). Com servidor real, vale o limite do projeto.
- Com servidor real, o teste vê uma resposta quebrada quando o limite estoura; a explicação está na seção `consultas`.
- `MockMvc` montado à mão precisa receber o filtro `RequestQueryFilter`; com `@AutoConfigureMockMvc` é automático.
- O gate **executa os testes do projeto na sua máquina**, fora do Docker: só rode em código em que você confia.
