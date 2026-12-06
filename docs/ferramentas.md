# Ferramentas externas

Executadas em contêiner, nunca copiadas para este repositório. Versões e digests: `gate/src/main/resources/images.json`.
Escolhidas e conferidas em 2026-12-05.

| Ferramenta | Versão | Imagem (Docker Hub) | Licença | Rede na análise | Telemetria |
|---|---|---|---|---|---|
| Gitleaks | 8.30.1 | `zricethezav/gitleaks` | MIT | desligada | não tem opção de envio |
| Semgrep Community | 1.185.0 | `semgrep/semgrep` | LGPL-2.1 | desligada | `--metrics=off` |
| Trivy | 0.76.2 | `aquasec/trivy` | Apache-2.0 | ligada: base de vulnerabilidades, regras de configuração e Maven Central | `--disable-telemetry` |

Foram evitadas versões lançadas há poucos dias.

**Aviso de segurança que orienta a escolha:** em março de 2026 foram publicadas imagens e binários maliciosos do Trivy
(GHSA-69fq-xp46-6x23, CVE-2026-33634; versões 0.69.4 a 0.69.6 e a tag `latest`). Por isso o kit só aceita imagem fixada
por digest. Antes de trocar qualquer versão, leia os avisos de segurança do fornecedor.

## Comportamento confirmado nestas versões

| Situação | Resultado observado | Consequência no gate |
|---|---|---|
| Gitleaks encontra segredo | saída `10` (`--exit-code 10`), valor `REDACTED` no relatório | achado |
| Gitleaks numa pasta sem Git | saída `0`, relatório `[]`, linha `ERR` no stderr | qualquer `ERR` é `não rodou` |
| Semgrep acha algo com `--error` | saída `1` | achado |
| Semgrep com regra ausente | saída `7` | `não rodou` |
| Semgrep e arquivo que não interpreta por inteiro | `errors` com nível `warn` (`PartialParsing`) | `não rodou` |
| Semgrep e `.semgrepignore` do projeto | esconde pastas inteiras | `--x-ignore-semgrepignore-files` |
| Semgrep em repositório Git | analisa versionados e novos; pula os ignorados pelo Git | desejado |
| Trivy acha algo com `--exit-code 10` | saída `10` | severidade decidida pelo relatório |
| Trivy sem rede e sem base | saída `1` | `não rodou` |
| Trivy sem conseguir resolver um POM | saída normal, dependências indiretas somem em silêncio; só aparece no `--debug` (`[pom] Repository error`) | rodar com `--debug` e tratar como `não rodou` |
| Trivy e dependência sem versão resolvida | pacote listado sem `Version` | `não rodou` |
| Trivy e `.trivyignore` | desligado com `--ignorefile ""` | sem efeito |
| Trivy e comentário `#trivy:ignore:...` | **é obedecido e não há opção para desligar** | o gate procura esses comentários e barra |
| Trivy e manifesto sem lockfile (.NET, `pyproject.toml`, entre outros), `requirements.txt` sem `==` ou com outro nome | **ignora em silêncio** | o gate exige cada arquivo analisado no relatório; senão `não rodou` |
| Semgrep e linguagem sem regra | não analisa e não avisa | aviso "código não analisado" |
| Trivy e dependências `provided`, `system` ou `optional` | **não são analisadas** | aparecem como aviso no resultado |
