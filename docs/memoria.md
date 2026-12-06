# Memória do projeto

O Claude não guarda nada entre conversas. O que o kit aprende sobre o seu projeto fica num arquivo do próprio repositório, `.codecheck/memoria.md`, e vai junto no Git para quem mais trabalha nele.

## Como funciona

1. As skills do kit leem as lições **aprovadas** antes de trabalhar.
2. Ao terminar, propõem no máximo três lições novas, como `proposta`.
3. Você revisa com `/code-check-kit:aprender`: aprova, edita ou descarta. Só a lição aprovada é usada.
4. Quando a lição é sobre código, ela pode virar uma verificação que o gate roda a cada execução.

## O arquivo

```markdown
## M-001 — Serviço nunca encerra o programa
- tipo: defeito
- situacao: aprovada
- origem: pessoa
- evidencia: api/PedidoService.cs
- virou: padrao sem-exit

Explicação livre, depois de uma linha em branco.
```

| Item | Valores |
|---|---|
| `tipo` | `contexto`, `decisao`, `defeito`, `falso-alarme` |
| `situacao` | `proposta` ou `aprovada` |
| `origem` | `codigo`, `documentacao`, `pessoa`, `gate` |
| `virou` | `nada`, uma regra de negócio (`R-004`, que precisa existir em `regras.md`) ou `padrao nome-da-regra` |

O formato é estrito: título ou item que o programa não consiga ler é erro de configuração (saída `3`), e não é ignorado. Nunca guarde segredo, dado pessoal nem dado de produção.

## Lição que vira verificação

`virou: padrao sem-exit` aponta para `.codecheck/semgrep/sem-exit.yaml`, uma regra [Semgrep](https://semgrep.dev/docs/writing-rules/overview) comum. O gate:

- roda a regra **à parte** das do kit; ela só acrescenta e nunca substitui, desliga ou rebaixa uma regra do kit;
- só a roda se a lição estiver `aprovada`; arquivo sem lição aprovada aparece como aviso e não roda;
- trata como `não rodou` uma regra citada que sumiu, que é um link ou que está quebrada, para a proteção não desaparecer sem ninguém ver;
- roda sem rede e sem alterar o projeto (a correção automática `fix` é ignorada);
- avisa se as regras do projeto não analisarem nenhum arquivo (por exemplo, uma regra de Python num projeto só de Java);
- se a execução das regras do projeto falhar, o resultado é `não rodou`, mas os achados do kit continuam no resumo.

Evidências aparecem como `projeto:nome-da-regra src/Servico.java:3`, com o `id` da regra, que deve ser igual ao nome do arquivo. Um arquivo pode ter várias regras, e aprovar a lição aprova todas. `severity: ERROR`, `HIGH` ou `CRITICAL` barra; as outras só avisam.

Exemplo completo em [fixtures/memoria](../fixtures/memoria/projeto).

## O que não está garantido

- O programa não sabe quem escreveu `aprovada`. Quem protege contra o Claude aprovar sozinho são as regras das skills e a sua revisão do Git. Pedido de confirmação ao mudar `.codecheck/` e revisão no CI vêm na fase 4.
- Falso alarme registrado ajuda a explicar um achado, mas não o libera.
- Que uma conversa nova use a memória depende de o Claude usar as skills do kit. Isso não tem teste automatizado.
