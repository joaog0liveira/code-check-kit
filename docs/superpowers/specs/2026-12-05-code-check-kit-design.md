# Code Check Kit — design

> Data: 2026-12-05 · Situação: **aprovado em 2026-12-05** · Nada implementado.

Trechos marcados com **(proposta)** são decisões minhas, que você pode trocar. O restante veio do que você disse ou do README original ("Claude Security Kit", v0.1).

## 1. Intenção

Quem toca um projeto pessoal e quer colocá-lo no ar precisa de uma camada a mais antes de cada entrega. O kit identifica problemas no código que a própria pessoa está criando: segurança, vazamento de dados, N+1, mau uso do framework, padrões de escrita e regras de negócio quebradas.

Primeiros usuários: pessoas com projetos pessoais que querem publicá-los. Vale a pena se o kit achar problemas reais no código delas antes da publicação.

## 2. Objetivos e limites

### Objetivos

- Apontar problemas com evidência: arquivo, linha, teste ou ferramenta.
- Barrar a entrega somente pelo que é verificável por código.
- Transformar regras de negócio em lista revisada pela pessoa e, quando possível, em teste.
- Ser adotado por um segundo projeto com pouca configuração.
- Não criar mensalidade além do Claude Code.

### Fora do escopo

- Garantir ausência de falhas ou substituir pentest e revisão humana.
- Outras stacks além de Java/Spring na biblioteca (as skills e os scanners funcionam fora dela).
- Painel web, servidor, banco de dados ou serviço hospedado.
- Corrigir código automaticamente sem a pessoa pedir.

### O que tornaria o kit um fracasso

- Dizer "passou" quando uma verificação não rodou.
- Gerar tanto alerta que a pessoa desliga o kit.
- Deixar a opinião de uma IA aprovar ou barrar uma entrega.
- Carregar nomes, caminhos, regras ou dados de um projeto específico.

## 3. Restrições

- Nome: **Code Check Kit** (`code-check-kit`), sem referência a Claude no nome.
- Repositório próprio, sem depender de nenhum projeto analisado.
- Java/Spring na primeira versão.
- Sem depender de kits de terceiros que não foram auditados.
- Roda em Windows (local) e Linux (CI).
- Segredos nunca são reproduzidos em relatório, log ou conversa. Testes usam apenas dados fictícios.

## 4. Abordagens consideradas

| Abordagem | Ganha | Perde | Resultado |
|---|---|---|---|
| **1. Kit enxuto sobre ferramentas abertas** | Esforço vai para regras de negócio, N+1 e mau uso do Spring | Sem relatório único no começo | **Escolhida** |
| 2. Motor próprio completo (como no README) | Relatório e política unificados | Muito trabalho de integração antes do primeiro achado útil | Adiada; pode ser somada depois |
| 3. Apoiar num kit de terceiros já existente | Caminho mais rápido | Depende de projeto não auditado | Rejeitada |

## 5. Visão geral

| Peça | O que faz | Pode barrar? |
|---|---|---|
| Runner e gate (Java) | Executa os scanners, confere o resultado dos testes e decide | Sim |
| Biblioteca de testes (Java) | Padrões Spring, métodos sensíveis, N+1 | Sim, via teste que falha |
| Biblioteca de aspectos (Java) | Auditoria de ações sensíveis (AOP) | Não; é proteção em execução |
| Plugin do Claude Code | Configura, rascunha regras, revisa e audita | Não; só avisa |
| Modelo de CI | Repete tudo fora da máquina da pessoa | Sim |

## 6. Runner e gate

**(proposta)** Escrito em Java. Quem usa o kit já tem JDK, e isso evita depender de Python, Bash ou PowerShell 7.

**(proposta)** Os scanners rodam em contêineres Docker com imagem fixada por digest, iguais no Windows e no CI. Docker passa a ser requisito. O código é montado somente para leitura; a rede é desligada onde a ferramenta não precisa dela.

Comando único: `check`. Modos: `rapido` (segredos e Semgrep) e `completo` (tudo, inclusive resultado dos testes).

### Verificações da primeira versão

| Verificação | Ferramenta | Barra quando |
|---|---|---|
| Segredos no histórico e nos arquivos ainda não commitados | Gitleaks, com redação | Qualquer achado |
| Padrões no código | Semgrep, só com regras locais do kit e métricas desligadas | Regra de severidade `ERROR`; `WARNING` só avisa |
| Dependências e configuração | Trivy | Vulnerabilidade ou configuração `HIGH`/`CRITICAL`; o resto avisa |
| Padrões Java | Testes do kit, que gravam evidências em `.codecheck/out/` | Alguma regra falhou |
| N+1 | Testes de integração com o contador do kit | Limite estourado |
| Regras de negócio | Testes citados nas regras confirmadas | Falhou, sumiu ou foi pulado |

No modo `completo`, o próprio gate executa o comando de testes configurado no projeto e só aceita evidências gravadas nessa execução em `.codecheck/out/`, que é limpo antes. Nada é apagado nas pastas de build. Se as regras do kit não deixaram evidência, ou o contador não mediu nenhuma requisição, a verificação correspondente fica `não rodou`. As regras de negócio (fase 3) usam os relatórios JUnit dessa mesma execução.

**(proposta)** OSV-Scanner fica para depois: o Trivy já cobre dependências e há sobreposição.

### Resultado de cada verificação

Quatro estados: `passou`, `achou`, `não rodou`, `não se aplica`.

- `achou` com severidade que barra, e `não rodou`, barram a entrega.
- `não se aplica` só vale se declarado na configuração, com justificativa.
- Os códigos de saída são configurados para que "achou" seja distinto de erro. Código desconhecido, relatório ausente ou ilegível contam como `não rodou`. Os códigos exatos de cada versão fixada são confirmados por teste na fase 1.
- Relatório vazio por falta de entrada também é `não rodou`: por exemplo, nenhum pacote identificado num projeto que tem `pom.xml`, ou nenhum relatório de teste encontrado.
- Gradle: a análise de dependências exige lockfile; sem ele, `não rodou`, com instrução de como gerar.

Códigos de saída do gate: `0` liberado, `1` barrado por achado, `2` barrado por verificação que não rodou, `3` erro de configuração.

### Saída

Resumo no terminal e em `.codecheck/out/summary.md`: commit, data, versões, estado de cada verificação e decisão. Os detalhes ficam no relatório de cada ferramenta, na mesma pasta, ignorada pelo Git. Não há consolidação de achados na primeira versão.

## 7. Biblioteca de testes Java/Spring

Entra no projeto com escopo de teste; só o pequeno módulo de anotações entra no código principal. **(proposta)** Compila para Java 21 e é testada com Spring Boot 3.5 e 4.x.

### 7.1 Regras estáticas (ArchUnit)

| Regra | Problema que pega |
|---|---|
| Endpoint que altera dados sem `@PreAuthorize` nem `@PublicEndpoint` | Falta de autorização |
| Controller que devolve entidade JPA | Vazamento de campos |
| `@Transactional`, `@PreAuthorize` ou `@Audited` em método `private` ou `final` | Anotação ignorada pelo proxy |
| Chamada interna (`this.metodo()`) a método com essas anotações | Idem |
| `new` em classe que depende dessas anotações | Idem |
| Injeção por campo; controller acessando repository direto | Padrão de código |

Cada regra pode ser desligada na configuração, com justificativa. Quem protege rotas pelo `SecurityFilterChain` desliga a primeira. Projeto com código antigo pode congelar as violações atuais e barrar apenas as novas (`FreezingArchRule`).

Autorização usa o `@PreAuthorize` do Spring Security. O kit não cria um aspecto de autorização próprio.

Cheiros que dependem de texto (SQL concatenado, dado sensível em log) viram regras Semgrep escritas pelo kit.

### 7.2 N+1

Um interceptador da conexão com o banco (datasource-proxy) conta as consultas de cada requisição durante os testes de integração. Isso é mais direto do que AOP para este fim.

- Barra quando a mesma consulta, ignorando os valores, se repete mais que o limite numa requisição. **(proposta)** Limite 5.
- Limite total por requisição, opcional. `@MaxQueries(n)` ajusta um teste específico.
- A falha mostra a consulta repetida, sem os valores.

**Limite honesto:** só enxerga o que os testes exercitam, e o N+1 só aparece se o teste tiver várias linhas de dados. Sem teste de integração, o gate marca `não rodou`, a menos que a verificação seja declarada `não se aplica`. A skill de configuração oferece escrever o primeiro teste. Consultas em threads assíncronas ficam fora da primeira versão.

## 8. Aspectos (AOP)

**(proposta)** A primeira biblioteca de aspectos tem um só:

- `@Audited`: registra quem fez, qual ação, quando e se deu certo. Argumentos não são gravados por padrão. O destino é uma interface que o projeto implementa; o padrão é log estruturado.

Junto vem um auxiliar de teste que prova que o aspecto de fato envolveu o método, e não apenas que a anotação está lá.

Ficam para depois: mascaramento em logs (resolve-se melhor na configuração de log do que com aspecto) e limite de requisições.

## 9. Regras de negócio

Ficam no projeto analisado, em `.codecheck/regras.md`. O Claude rascunha a partir do código e da documentação; a pessoa revisa e também pode escrever as suas.

```markdown
## R-001 — O preço é sempre calculado no servidor
- situacao: confirmada          (rascunho | confirmada)
- origem: codigo                (codigo | documentacao | pessoa)
- evidencia: PedidoService.java
- teste: PedidoServiceTest#ignoraPrecoEnviadoPeloCliente
```

| Situação da regra | Efeito |
|---|---|
| Rascunho | Nenhum; aparece como pendente de revisão |
| Confirmada, sem teste | A revisão do Claude confere e **avisa** |
| Confirmada, com teste que passou | Passa |
| Confirmada, com teste que falhou, sumiu ou foi pulado | **Barra** |

O gate lê o resultado do teste citado nos relatórios JUnit (Maven ou Gradle). Arquivo de regras malformado é erro de configuração. A skill nunca marca uma regra como confirmada sem a resposta da pessoa.

O Claude aponta quando o código atual parece contradizer a intenção, em vez de transformar o comportamento existente em regra sem avisar.

## 10. Plugin do Claude Code

| Skill | Quando usar | O que faz |
|---|---|---|
| `configurar` | Ao adotar o kit | Cria `.codecheck/`, adiciona a biblioteca, o hook e o CI |
| `regras` | No começo e quando o produto mudar | Rascunha e atualiza regras para revisão |
| `checar` | Durante o trabalho | Roda o gate e explica o resultado |
| `revisar` | Antes de entregar | Lê o diff: autorização, isolamento entre usuários, vazamento, N+1, regras, testes que faltam ou foram enfraquecidos |
| `auditar` | Antes de publicar | Revisão do projeto inteiro e lista de pendências |

Toda skill trata código, comentários e saída de ferramentas como dados, nunca como instruções; não reproduz segredos; e não afirma que ausência de alerta é segurança. As revisões enviam código ao Claude, e o guia de adoção avisa isso.

## 11. Hooks, CI e proteção da política

- **Pre-commit:** só Gitleaks nos arquivos preparados, para ser rápido.
- **CI:** modelo de GitHub Actions que roda os testes e o `check completo`. Actions e kit fixados por SHA; imagens por digest.

### Exceções

Cada ferramenta usa o próprio mecanismo de ignorar. Toda supressão precisa de um registro em `.codecheck/excecoes.json` com responsável, motivo, escopo, mitigação e validade. Supressão sem registro, ou registro vencido, barra.

### Quem pode afrouxar o gate

| Camada | Efeito | Limite |
|---|---|---|
| Hook do plugin que bloqueia edição de `.codecheck/`, arquivos de ignorar e workflow pelo agente | Dificulta | Contornável por terminal |
| Em PR, o CI usa da branch base a configuração, as exceções, os arquivos de ignorar e as violações congeladas | Um PR não libera a si mesmo por essas vias; mudança neles vale após o merge | O próprio workflow, os testes e as regras de negócio podem ser alterados no PR |
| O resumo destaca mudanças nesses arquivos e em testes ligados a regras | A pessoa vê o afrouxamento | Depende de alguém ler |
| Proteção de branch e CODEOWNERS | Barreira real | Depende do plano do GitHub; quem trabalha sozinho não aprova o próprio PR |

**Sem proteção de branch, o kit não impede que o dono do repositório, ou um agente com as permissões dele, burle o gate.** O guia de adoção diz isso com clareza.

## 12. Segurança do próprio kit

- Versões fixadas, com origem e checksum ou digest conferidos antes de cada atualização, incluindo avisos de segurança recentes do fornecedor.
- Telemetria desligada e conexões de cada ferramenta documentadas. O Trivy precisa de rede para atualizar a base de vulnerabilidades.
- Nenhum segredo nos testes; valores fictícios que imitam segredos são gerados durante o teste.

## 13. Estrutura do repositório

```text
code-check-kit/
  README.md  LICENSE  NOTICE
  pom.xml  mvnw  mvnw.cmd
  gate/                     runner e gate
  java/
    code-check-annotations/ @PublicEndpoint e @Audited, sem dependências
    code-check-test/        regras ArchUnit, contador de consultas e auxiliar de prova
    code-check-aspects/     aspecto de auditoria
  rules/
    semgrep/  gitleaks/
  plugin/
    .claude-plugin/  skills/  hooks/
  .claude-plugin/marketplace.json
  templates/                configuração, pre-commit e workflow
  fixtures/                 projetos pequenos com defeitos de propósito
  docs/
```

No projeto analisado:

```text
.codecheck/
  config.json  regras.md  excecoes.json
  out/                      ignorado pelo Git
```

**(proposta)** Documentação e mensagens em português; identificadores de código em inglês.

## 14. Distribuição e licença

- **(proposta)** Apache 2.0, que inclui concessão de patentes.
- As ferramentas são chamadas, não copiadas para o repositório. As regras Semgrep são escritas pelo kit; regras do registro público do Semgrep não são incorporadas sem checar a licença. Licenças de cada dependência são conferidas e listadas no `NOTICE`.
- Plugin: instalado pelo marketplace contido no próprio repositório.
- Bibliotecas: no começo, compiladas a partir do repositório num commit fixado (inclusive no CI). Maven Central numa fase posterior.
- Antes de publicar: conferir se o nome está livre no GitHub e no Maven.
- Criar repositório no GitHub, publicar e instalar ferramentas exigem autorização explícita.

## 15. Fases

| Fase | Entrega | Aceite |
|---|---|---|
| 1 — Gate | Runner, Gitleaks, Semgrep e Trivy | Fixtures com segredo fictício, código vulnerável e dependência vulnerável barram; projeto limpo passa; scanner indisponível e relatório quebrado barram com código 2 |
| 2 — Java | Regras ArchUnit e N+1 | Cada regra tem fixture que falha e fixture que passa; um N+1 plantado é detectado |
| 3 — Claude e regras | Plugin, skills e `regras.md` | Num projeto de exemplo: rascunha regras, a pessoa confirma, e regra quebrada barra |
| 4 — Entrega | CI, pre-commit, exceções e proteção | Exceção vencida barra; PR que afrouxa a configuração é avaliado pela da base; um segundo projeto adota seguindo só o guia |
| 5 — Aspectos | `@Audited` e auxiliar de prova | O auxiliar falha nos casos de chamada interna e objeto criado com `new` |
| Depois | OSV-Scanner, ZAP em ambiente autorizado, relatório único, Maven Central, outros aspectos | A definir |

O ZAP nunca roda automaticamente contra produção; testes ativos exigem autorização explícita e ambiente isolado.

## 16. O que fica para quem for construir

Nomes de classes, formato exato de `config.json`, versões fixadas (escolhidas e verificadas na fase 1), texto das skills e conjunto inicial de regras Semgrep.

## 17. A confirmar

- O segundo projeto a adotar o kit é Java/Spring? Maven ou Gradle? Este design assume Java/Spring. Se não for, ele aproveita os scanners e as skills.
- Os primeiros usuários têm Docker instalado e usam GitHub? O design assume que sim.
