# Fase 5 — Qualquer linguagem — design

> Data: 2026-12-05 · Situação: **aprovado em 2026-12-05**. Os itens marcados como proposta foram aprovados junto. Cada etapa tem o próprio plano.

## 1. Intenção

O kit precisa servir a qualquer projeto que chegar, sem saber a linguagem de antemão. O segundo projeto a adotá-lo é em .NET e JavaScript, sem mais detalhes conhecidos. O kit deve achar problemas reais onde souber analisar e dizer claramente onde não soube.

## 2. O que existe hoje fora do Java

Medido em 2026-12-05. A versão 0.1.1 corrigiu a falha encontrada: pacotes .NET, `requirements.txt` sem versão fixa e outros manifestos eram ignorados sem aviso.

| Verificação | Fora do Java |
|---|---|
| Segredos | Funciona em qualquer linguagem |
| Dependências | .NET, Node, Python, Go, Rust, PHP, Ruby e outros; o que não puder ser analisado é `não rodou` |
| Infraestrutura (Docker, Terraform, YAML) | Funciona em qualquer projeto |
| Padrões no código | Só há regras Java; o resto aparece como "código não analisado" |
| Testes, regras de negócio, padrões, N+1 | Dependem da biblioteca Java |
| Skills `regras`, `revisar`, `auditar` | Leem qualquer linguagem, só avisam; `configurar` presume Java |

## 3. Princípio: três níveis

"Preparado para tudo" não pode significar profundidade igual em toda linguagem. Significa:

| Nível | Vale para | Como |
|---|---|---|
| **Universal** | Qualquer projeto | Segredos, dependências, infraestrutura, revisão pelo Claude, e honestidade sobre o que ficou de fora |
| **Por formato padrão** | Qualquer linguagem com ferramenta própria | Testes e regras de negócio por JUnit XML; analisadores do projeto por SARIF |
| **Adaptador** | Linguagens com pacote do kit | Autorização em endpoint, entidade exposta e N+1: exigem conhecer o framework |

Uma linguagem nova ganha os dois primeiros níveis sem mudança no kit. O terceiro se escreve quando houver um projeto que precise.

## 4. Abordagens

| Abordagem | Ganha | Perde |
|---|---|---|
| **A. Formatos padrão primeiro, adaptadores depois (recomendada)** | Cada etapa serve a várias linguagens de uma vez | A profundidade em .NET demora |
| B. Paridade completa em .NET primeiro | .NET fica no nível do Java | Não ajuda nas outras linguagens |
| C. Um adaptador por linguagem popular | Profundidade em muitas | Muito trabalho antes de qualquer entrega e para manter |

## 5. Etapas da abordagem A (proposta)

| Etapa | Entrega | Aceite |
|---|---|---|
| 5.1 Padrões | Regras Semgrep próprias (SQL concatenado, dado sensível em log) para C#, JavaScript/TypeScript e Python; depois Go e PHP | Cada linguagem com exemplo que barra e que passa |
| 5.2 Testes e regras | O gate roda o comando de teste configurado e lê JUnit XML (`dotnet test`, Jest, Vitest, pytest, PHPUnit, Go) | Regra confirmada quebrada barra; relatório antigo, ausente ou sem teste executado não conta |
| 5.3 Analisadores do projeto | O gate lê SARIF de comandos configurados (Roslyn, ESLint e outros) na verificação `padroes` | Comando que não roda ou não gera relatório é `não rodou` |
| 5.4 Contrato público | Formato dos arquivos de evidência documentado, para qualquer linguagem alimentar `padroes` e `consultas` | Um exemplo fora do Java passa pelo gate |
| 5.5 Adaptador .NET | Endpoint sem autorização, entidade exposta, N+1 no Entity Framework Core | Cada regra com exemplo que falha e que passa |
| 5.6 Adaptador Node | O mesmo, para o framework que o projeto usar | Definido quando o framework for conhecido |
| 5.7 Skills | `configurar` reconhece as linguagens do projeto e monta a configuração | Um projeto desconhecido é adotado só com o plugin |

O formato de `regras.md`, as exceções da fase 4 e a decisão do gate continuam os mesmos.

## 6. Limites que continuam

- Um gerenciador de dependências que o kit não conhece pode passar sem aviso.
- Autorização e N+1 sem adaptador só são vistos pela revisão do Claude, que não barra.
- **(proposta)** O gate continua em Java: quem usa outra linguagem precisa também do JDK 21. Distribuir o gate como imagem Docker complicaria rodar os testes do projeto.

## 7. Ordem em relação à fase 4

**(proposta)** 5.1 e 5.2 primeiro, porque dão cobertura a qualquer projeto; depois a fase 4, que vale para todas as linguagens; depois 5.3 em diante.
