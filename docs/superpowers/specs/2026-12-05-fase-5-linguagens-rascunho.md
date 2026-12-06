# Fase 5 — Outras linguagens (.NET e JavaScript) — rascunho de design

> Data: 2026-12-05 · Situação: **rascunho, aguardando respostas e aprovação**. Não é um plano de implementação.

## 1. Intenção

O segundo projeto a adotar o kit é em .NET e JavaScript. O kit precisa dar a esse projeto o que dá a um projeto Java: achar problemas reais antes da entrega, sem nunca dizer "passou" para o que não analisou.

## 2. O que o kit faz hoje num projeto .NET + JavaScript

Medido em 2026-12-05 num projeto de exemplo (um `.csproj` com `Newtonsoft.Json` 12.0.3 sem lockfile, um `.cs` e um `.js` com SQL concatenado e um `Dockerfile`):

| Verificação | Resultado | Avaliação |
|---|---|---|
| Segredos (Gitleaks) | passou | Funciona em qualquer linguagem |
| Padrões no código (Semgrep) | não rodou | Correto: o kit só tem regras Java |
| Dependências (Trivy) | achou só um aviso no `Dockerfile` | **Falha:** os pacotes .NET não foram analisados e nada avisou |
| Testes, padrões, N+1 | dependem da biblioteca Java | Não se aplicam |
| Regras de negócio | dependem da biblioteca Java | Não funcionam |
| Skills `regras`, `revisar`, `auditar` | leem qualquer linguagem | Funcionam como aviso; `configurar` presume Java |

A falha do Trivy contraria a regra principal do kit e já está na versão publicada. A correção é pequena e não depende desta fase: `.csproj` com pacotes e sem `packages.lock.json` passa a ser `não rodou`, como já ocorre com Gradle e npm.

## 3. Abordagens

| Abordagem | Ganha | Perde |
|---|---|---|
| **A. Em etapas, do genérico ao específico (recomendada)** | O projeto .NET/JS ganha valor logo; cada etapa é útil sozinha | Paridade com Java demora |
| B. Paridade completa em .NET primeiro | .NET fica no mesmo nível do Java | JavaScript espera; é a parte mais cara antes de qualquer entrega |
| C. Tudo de uma vez | Uma entrega só | Muito tempo sem nada utilizável e revisão difícil |

## 4. Etapas da abordagem A (proposta)

| Etapa | Entrega | Aceite |
|---|---|---|
| 5.1 Scanners | Cobertura exigida para NuGet (`packages.lock.json`) e npm; regras Semgrep próprias para C#, JavaScript e TypeScript; o gate reconhece o tipo de projeto | Dependência vulnerável e SQL concatenado em cada linguagem barram; falta de lockfile é `não rodou` |
| 5.2 Testes e regras de negócio | O gate lê resultados de teste em JUnit XML, que `dotnet test`, Jest e Vitest conseguem gerar; `testes` e `regras` valem em qualquer linguagem | Regra confirmada quebrada barra em .NET e em JavaScript; relatório antigo ou ausente não conta |
| 5.3 .NET | Pacote de testes: endpoint sem autorização, entidade exposta, N+1 via interceptador do Entity Framework Core | Cada regra com exemplo que falha e que passa |
| 5.4 JavaScript | Regras e contador de consultas para o framework e o acesso a dados usados no projeto | A definir com as respostas abaixo |
| 5.5 Skills | `configurar`, `checar` e `revisar` reconhecem as três linguagens | Um projeto .NET/JS é adotado só com o plugin |

O formato de `regras.md`, a política de exceções e a decisão do gate continuam os mesmos.

## 5. Decisões em aberto

1. **.NET:** é ASP.NET Core? Usa Entity Framework Core, Dapper ou SQL direto? Qual versão do .NET e qual ferramenta de teste (xUnit, NUnit, MSTest)?
2. **JavaScript:** é só a tela (React, Angular, Vue) ou há servidor em Node (Express, NestJS, Next)? JavaScript ou TypeScript? npm, pnpm ou Yarn? Jest ou Vitest?
3. Onde o projeto roda e é publicado, e se usa GitHub.
4. **(proposta)** O gate continua em Java. Quem usa .NET passa a precisar também do JDK 21. A alternativa é distribuir o gate como imagem Docker, o que complica executar os testes do projeto.

## 6. Ordem em relação à fase 4

A etapa 5.1 dá ao segundo projeto algo utilizável e não depende da fase 4. **(proposta)** Fazer a correção do .NET já, depois 5.1, e então a fase 4, que vale para todas as linguagens.
