# Entrega: CI, pre-commit, exceções e política

Esta página reúne o que protege a entrega: o gate no GitHub Actions, o pre-commit, as exceções registradas e a
proteção dos arquivos que decidem o que é verificado.

## 1. Gate no GitHub Actions

1. Copie [`templates/github-workflow.yml`](../templates/github-workflow.yml) para `.github/workflows/code-check.yml`.
2. O fluxo baixa o binário da release `v0.6.0` e confere o hash fixado em `plugin/checksums.sha256`. Sem linha para a plataforma, o job para com `Sem binário conferido para esta plataforma`. Não use um hash que venha solto no download.
3. O fluxo usa `fetch-depth: 0` e o Docker do runner, e roda `check --base origin/<branch de destino>`. O resumo vai para a página do job.
4. As Actions estão fixadas por SHA completo, com a versão em comentário. Atualize os dois juntos.

Com `--base`, o gate lê `.codecheck/config.json` e `.codecheck/excecoes.json` **da branch de destino**, não do pull
request. Assim, um PR que afrouxa a configuração ou cria exceção não vale para si mesmo.

O que **não** vem da base: `regras.md`, `memoria.md`, `.codecheck/semgrep/`, `.codecheck/frozen/`, os workflows e os
arquivos de ignorar. Um PR pode alterá-los e o gate usa a versão do PR. Para não passar despercebido, o resumo lista
tudo isso em "Mudanças na política" (inclusive regra confirmada removida ou alterada e anotações `@MaxQueries` e
`@PublicEndpoint` novas); quem revisa precisa olhar essa seção, e o CODEOWNERS abaixo exige o dono nesses arquivos.
Não conferimos se um teste citado por uma regra foi esvaziado.

Se a branch de destino ainda não tem `.codecheck`, o gate usa a política do PR e avisa que é a primeira adoção.
Referência inexistente (falta de `fetch-depth: 0`) é erro de configuração (saída 3); clone raso em que a referência
existe mas não há ancestral comum sai com 2. Nos dois casos o PR não é aprovado.

## 2. Proteção de branch e CODEOWNERS

O workflow sozinho **não** protege: um PR pode alterá-lo. Faça no GitHub:

- Proteção da branch principal exigindo o job `code-check` e pull request antes do merge.
- Um `CODEOWNERS` cobrindo a política, com revisão obrigatória do dono:

```
.codecheck/         @dono-do-projeto
.github/workflows/  @dono-do-projeto
.gitleaksignore     @dono-do-projeto
.semgrepignore      @dono-do-projeto
.trivyignore        @dono-do-projeto
```

## 3. Exceções registradas

Achado aceito de propósito vai em `.codecheck/excecoes.json` (modelo em `templates/excecoes.json`), nunca num arquivo
de ignorar escondido:

```json
{ "excecoes": [ {
  "verificacao": "trivy", "regra": "CVE-2025-0001", "arquivo": "pom.xml",
  "responsavel": "maria", "motivo": "o trecho vulnerável não é usado",
  "mitigacao": "atualizar na próxima sprint", "validade": "2027-03-01" } ] }
```

- Valem para `gitleaks`, `semgrep`, `trivy`, `padroes` e `consultas`; não para `testes` nem `regras`.
- Casam por verificação + regra + arquivo exatos (sem curinga; a linha é ignorada). Todos os campos são obrigatórios.
- Validade de no máximo 366 dias. Exceção vencida volta a barrar e o resumo diz de quem era.
- A exceção aplicada aparece no resumo; a que não casa com nenhum achado é apontada para ser removida.

## 4. Pre-commit

```
codecheck hook instalar --projeto <pasta>
```

Instala um hook (vale também nas worktrees do repositório, mas ali o commit é barrado com a mensagem "Pasta de worktree": nelas use `--no-verify` e deixe o CI conferir) que roda `check --modo preparados`: só segredos nos arquivos preparados (`git add`), rápido e
sem rede. Se já existe um hook que não é deste kit, o comando recusa e explica como encadear. O hook local pode ser
pulado com `git commit --no-verify`: ele ajuda, quem barra de verdade é o CI.

## 5. Confirmação ao mudar a política (plugin do Claude Code)

O plugin traz um hook que pede a sua confirmação antes de o Claude editar `.codecheck/`, `.github/workflows/`,
`.git/hooks/` e os arquivos `.gitleaksignore`, `.semgrepignore` e `.trivyignore`. Limites:

- Cobre qualquer subpasta da pasta aberta e arquivos fora dela.
- Edição feita por comando de shell (`sed`, redirecionamento) **não é detectada**.
- Sem o binário `codecheck` no plugin o hook não roda e nada o substitui.
- É uma confirmação, não uma barreira: o que garante a política é a revisão no CI.

## 6. O que quem trabalha sozinho não consegue garantir

Sem outra pessoa para revisar, o dono do repositório aprova a própria mudança de política: a proteção de branch
com revisão obrigatória não acrescenta nada além do próprio CI. O que ainda vale:

- O gate usa a configuração e as exceções da branch de destino, então o PR não afrouxa essas duas para si mesmo.
- Mudanças de política ficam visíveis no resumo e no histórico.
- Contas de administrador podem ignorar a proteção. Não há como o kit impedir isso.

Para ter uma segunda pessoa de verdade, convide alguém como dono no `CODEOWNERS`.
