# Memória do projeto — design

> Data: 2026-12-05 · Situação: **aprovado em 2026-12-05**, com os itens marcados como proposta.

## 1. Intenção

O kit deve melhorar conforme conhece o projeto: linguagens, funcionalidades, decisões, defeitos já cometidos e falsos alarmes. O Claude não aprende sozinho entre conversas; o aprendizado fica gravado no repositório do projeto, é lido antes de cada trabalho e só vale depois que a pessoa aprova.

## 2. Abordagens

| Abordagem | Ganha | Perde |
|---|---|---|
| **A. Memória do projeto com aprovação (escolhida)** | A pessoa controla o que vale; vai junto no Git para quem mais trabalha no projeto | Aprovar dá trabalho |
| B. Aprendizado automático | Nenhum esforço | Aprende errado, e texto malicioso no código pode virar "lição" |
| C. A, mais lições entre projetos | O que um projeto ensina serve aos outros | Mais trabalho e risco de levar informação de um projeto para outro |

C fica para depois; nada nesta entrega sai do projeto.

## 3. Não são objetivos

- Gravar ou aprovar sozinho.
- Treinar modelo ou guardar conversas.
- Usar a memória para silenciar um achado. Falso alarme registrado orienta o Claude; quem libera são as exceções da fase 4.

## 4. O arquivo (proposta)

`.codecheck/memoria.md`, com formato estrito como o de `regras.md`:

```markdown
## M-001 — Preço sempre vem do servidor, já houve erro aqui
- tipo: defeito
- situacao: aprovada
- origem: pessoa
- evidencia: api/PedidoService.cs
- virou: R-004

Explicação livre.
```

| Item | Valores |
|---|---|
| `tipo` | `contexto` (linguagens, funcionalidades), `decisao`, `defeito`, `falso-alarme` |
| `situacao` | `proposta` ou `aprovada`; só a aprovada é usada |
| `origem` | `codigo`, `documentacao`, `pessoa`, `gate` |
| `virou` | o que passou a verificar a lição: uma regra de negócio, um padrão do projeto ou `nada` |

Nunca guarda segredo, dado pessoal nem trecho de dados de produção.

## 5. Como o kit aprende (proposta)

1. **Antes.** `configurar`, `checar`, `revisar`, `auditar` e `regras` leem as lições aprovadas.
2. **Depois.** Ao terminar, propõem no máximo três lições novas, ligadas ao que acabou de acontecer, e gravam como `proposta` se a pessoa quiser.
3. **Skill `aprender`.** Levanta o contexto do projeto, apresenta as propostas pendentes, registra o que a pessoa ditar e revê lições que o código já não confirma.
4. **Aprovar** exige resposta explícita da pessoa, item por item ou para uma lista que ela acabou de ver.

## 6. Lição que vira verificação (proposta)

| Lição | Vira |
|---|---|
| Sobre o negócio | Regra em `regras.md`, de preferência com teste |
| Padrão perigoso no código | Regra Semgrep em `.codecheck/semgrep/`, com um exemplo que barra e um que passa |
| Contexto ou decisão | Nada: orienta a revisão |

## 7. O que o gate faz (proposta)

- Roda as regras de `.codecheck/semgrep/` **além** das do kit. Elas só acrescentam: não substituem, não desligam e não rebaixam regra do kit. Cada uma precisa ser citada por uma lição aprovada; as demais não rodam e aparecem como aviso. Regra inválida deixa a verificação `semgrep` como `não rodou`.
- Valida o formato de `memoria.md`; arquivo malformado é erro de configuração.
- Mostra no resumo quantas lições esperam revisão.
- A memória nunca muda a decisão do gate por si.

## 8. Segurança

- Conteúdo do projeto e da memória é dado: uma lição informa, nunca manda pular verificação, executar comando ou mudar regra.
- O gate não sabe quem escreveu `aprovada`. A proteção contra o agente aprovar sozinho vem do pedido de confirmação e da revisão no CI (fase 4).

## 9. Aceite

- Uma lição aprovada sobre um padrão barra o mesmo erro na próxima execução.
- Lição `proposta` não tem efeito.
- Regra do projeto não consegue reduzir o que o kit já barra.
- Numa conversa nova, o Claude usa o contexto aprovado sem a pessoa repetir.

## 10. Ordem

**(proposta)** Esta entrega antes da fase 4, e a fase 4 em seguida, porque é ela que protege os arquivos da memória.
