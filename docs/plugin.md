# Plugin do Claude Code

## Requisitos

Git, Docker em execução e Claude Code. JDK 21 só se o projeto for Java e for usar as bibliotecas de teste.

## Instalar

Dentro do Claude Code:

```text
/plugin marketplace add joaog0liveira/code-check-kit
/plugin install code-check-kit@code-check-kit
```

Depois, no projeto que quer verificar, peça para configurar o kit. Na primeira vez a skill baixa o binário da release
e confere o hash fixado em `plugin/checksums.sha256`; pede autorização antes.

## Skills

| Skill | Para quê |
|---|---|
| `/code-check-kit:configurar` | Preparar um projeto |
| `/code-check-kit:regras` | Rascunhar e manter as regras de negócio |
| `/code-check-kit:checar` | Rodar o gate e explicar o resultado |
| `/code-check-kit:revisar` | Revisar o que mudou antes de entregar |
| `/code-check-kit:auditar` | Auditar o projeto antes de publicar |
| `/code-check-kit:aprender` | Registrar e revisar o que o kit aprendeu sobre o projeto |

## O que saber

- As skills de revisão e de regras **enviam código do seu projeto ao Claude**.
- Quem aprova ou barra é o programa. A opinião do Claude só avisa.
- O Claude só marca uma regra como confirmada com a sua resposta. Um hook do plugin pede a sua confirmação antes de
  o Claude editar `.codecheck/`, os workflows e os arquivos de ignorar (precisa do binário `codecheck`; edição por
  comando de shell não é detectada, veja [ci.md](ci.md)). Revise o diff de `.codecheck/` antes do commit.
