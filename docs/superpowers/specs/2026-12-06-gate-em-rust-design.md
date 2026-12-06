# Gate em Rust — design

Data: 2026-12-06. Estado: aguardando aprovação.

## Intenção

O kit deve funcionar em qualquer projeto, de qualquer linguagem. Hoje o gate é um `codecheck.jar`: quem não tem Java
(por exemplo, um projeto .NET + JavaScript) precisa instalar o JDK 21 só para rodar o kit, e o plugin ainda compila o
programa com Maven na primeira vez. O gate passa a ser um executável Rust único, sem JDK e sem Maven. As bibliotecas
de teste Java continuam, mas só nos projetos Java, que já têm JDK.

## Objetivos

- Um binário por plataforma (Windows x64, Linux x64 e arm64, macOS arm64 e x64), sem dependência de runtime.
- O mesmo comportamento do gate Java: verificações, estados (`passou`, `achou`, `não rodou`, `não se aplica`), códigos
  de saída (0, 1, 2, 3), modos (`rapido`, `completo`, `preparados`), exceções, política da base, memória, pre-commit.
- Os formatos de arquivo não mudam: `.codecheck/config.json`, `excecoes.json`, `regras.md`, `memoria.md`, o JSON de
  evidência e os relatórios JUnit. Nenhum projeto já configurado precisa mudar nada.
- O hook do plugin (`ProtectPolicy`) também deixa de depender de Java.
- Prova de equivalência por comparação direta com o gate Java antes de ele sair.

## Não objetivos

- Reescrever as bibliotecas `code-check-annotations` e `code-check-test` (N+1, regras de arquitetura): são Java por
  natureza e ficam como estão.
- Eliminar o Docker: Gitleaks, Semgrep e Trivy continuam rodando nas imagens fixadas por digest.
- Mudar regras, mensagens ou o formato do resumo. Melhorias de comportamento ficam para depois da migração.
- Novas verificações ou novas linguagens nesta etapa.

## Antiobjetivos (o que seria falha mesmo funcionando)

- O Rust dizer `passou` onde o Java dizia `não rodou` ou `achou`. A regra central do kit vale ao pé da letra.
- Exigir que o usuário instale Rust, Cargo ou qualquer compilador.
- Baixar ou executar um binário sem conferir o SHA-256 fixado.
- Perder, sem aviso, uma exceção, uma regra de política da base ou uma proteção do hook.

## Restrições

- Valem as regras de `CLAUDE.md`: documentação e mensagens em português, identificadores em inglês, nenhum segredo em
  saída ou log, imagens fixadas por digest, nada instalado ou publicado sem autorização.
- Actions do GitHub fixadas por SHA completo (como já é hoje).
- O Java continua válido até o Rust passar na comparação; só então é removido.
- Windows é plataforma de primeira classe: caminhos com `\`, CRLF e stdout que não é UTF-8 quando em pipe já causaram
  bugs e devem estar em testes.

## Abordagens consideradas

- **A. Portar módulo a módulo com os testes portados.** Simples, mas pode deixar passar uma diferença sutil que nenhum
  teste portado cobre.
- **B. Portar com o Java como referência (teste diferencial).** Escolhida pelo usuário. É a A mais um script que roda o
  gate Java e o Rust sobre as mesmas fixtures e compara código de saída, estado de cada verificação e `summary.md`.
- **C. Reescrever do zero a partir da documentação.** Descartada: perde as regras sutis de `não rodou` e de exceções.

## Design

### Estrutura

Um crate Rust em `gate-rs/` (binário `codecheck`), com módulos espelhando os pacotes Java para facilitar a revisão
lado a lado: `config`, `core`, `git`, `process`, `scanners` (gitleaks, semgrep, trivy, cobertura de dependências),
`tests` (testes do projeto, padrões, consultas, regras), `exceptions` (exceções), `policy` (política da base), `memory`,
`hooks` (pre-commit e o hook do plugin), `report`. O `Main` vira a interface de linha de comando com os mesmos
subcomandos e opções (`check`, `hook instalar`, …) mais um subcomando novo para o hook do plugin (ver abaixo).

### Dependências

Poucas e comuns: `serde` + `serde_json` (lugar do Jackson), uma biblioteca de linha de comando, `sha2` (conferir
binários e digests), uma biblioteca de XML para `pom.xml` e relatórios JUnit. O conjunto exato fica com quem
implementa, com a regra de manter a árvore de dependências pequena e revisada. O código do gate Java não usa
lookahead/lookbehind nem retrovisores em expressões regulares (conferido), então o motor de regex padrão do Rust basta.

### Regras empacotadas

`RulesBundle` hoje embute `rules/` no jar. No Rust, as regras de Gitleaks e Semgrep vão embutidas no binário em tempo
de compilação e gravadas numa pasta temporária no uso, como hoje.

### Hook do plugin

`plugin/hooks/hooks.json` passa a chamar o binário (`codecheck hook-plugin`, nome final a definir) em vez de
`java ProtectPolicy.java`. A lógica é a mesma, incluindo saída em ASCII com `\uXXXX`, caminhos em qualquer
profundidade, `.`/`..`, barras invertidas e entrada ilegível que pergunta.

### Distribuição

- Um workflow do próprio kit compila os binários em runners nativos das cinco plataformas e publica na release,
  com um arquivo de SHA-256.
- O plugin e a skill `configurar` deixam de compilar com Maven: pedem autorização, baixam o binário da release da
  versão do plugin e conferem o SHA-256 que está fixado no próprio plugin (não o que vier junto do download).
- Sem binário para a plataforma ou com SHA diferente: pára com mensagem clara, nunca segue.
- O CI modelo dos projetos (`templates/github-workflow.yml`) também baixa o binário por SHA, no lugar de compilar o
  kit com JDK.

### Comparação direta (B)

Um script (`tools/comparar.*`, local e no CI do kit) roda gate Java e gate Rust sobre cada fixture e cenário e
compara: código de saída, estado de cada verificação, achados e `summary.md` (normalizando datas e caminhos
absolutos). Divergência falha o script. Os cenários cobrem pelo menos: tudo passando, achado de cada scanner,
`não rodou` por Docker ausente, ferramenta que falha, exceção válida e vencida, `--base` com política alterada na PR,
modo `preparados`, projeto sem `regras.md`, evidência ilegível. Os testes de unidade do Java são portados para
`cargo test` junto com cada módulo. A comparação existe só até o Java sair.

## Etapas

0. Esqueleto do crate, CI de build e teste nas três famílias de sistema, script de comparação (ainda só com o Java).
1. `core`, `config`, `process`, `git`: base e leitura de configuração com os mesmos erros (saída 3).
2. Scanners externos (Gitleaks, Semgrep, Trivy, cobertura de dependências) e relatórios.
3. Testes do projeto, padrões, consultas, regras de negócio e leitura da evidência.
4. Exceções, política da base e `--base`.
5. Memória, pre-commit e hook do plugin.
6. Pipeline de release, SHA-256 fixado no plugin, skill `configurar` e modelo de CI baixando o binário.
7. Aposentadoria do Java: remover `gate/` e o script de comparação, ajustar `docs/` e `README.md`, nova versão.

Cada etapa só termina com `cargo test` verde e a comparação passando para o que já foi portado.

## Deixado para quem implementa (decisões minhas, marcadas)

- Nome do subcomando do hook do plugin; escolha das bibliotecas; versão mínima do Rust; ligação estática no Linux
  (musl) — minha sugestão, para o binário rodar em qualquer distribuição.
- Numeração da versão: sugestão 0.5.0 com o Rust como padrão ao fim da etapa 6, e 0.6.0 sem o Java. Publicar exige
  autorização do usuário em cada passo, como sempre.

## Riscos

- Diferenças de plataforma (caminhos, CRLF, codificação do stdout, processos no Windows): cobertas por testes e pelo
  CI em Windows.
- Confiança no binário baixado: mitigada por SHA-256 fixado no plugin, release gerada só pelo workflow do kit.
- Comparação cara de manter: limitada no tempo, removida na etapa 7.
- O Java e o Rust divergirem durante a migração: nenhuma mudança de comportamento no Java depois de aprovado este
  design, exceto correção de falha de segurança.
