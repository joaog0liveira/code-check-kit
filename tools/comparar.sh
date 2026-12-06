#!/usr/bin/env bash
# Compara o gate Java e o gate Rust. Some na etapa 7, junto com o gate Java.
# Normalização documentada: a linha "Data" vira DATA, o commit vira COMMIT e o
# caminho absoluto do projeto (com / ou \) vira PROJETO. O resto do resumo tem de coincidir.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) mvn=(./mvnw.cmd); bin="gate-rs/target/debug/codecheck.exe" ;;
  *) mvn=(./mvnw); bin="gate-rs/target/debug/codecheck" ;;
esac

if [[ "${COMPARAR_PULAR_BUILD:-}" != "1" ]]; then
  "${mvn[@]}" -B -ntp -pl gate -am package -DskipTests
  cargo build --manifest-path gate-rs/Cargo.toml
fi

java=(java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -jar gate/target/codecheck.jar)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

git_id() {
  git -C "$1" init -q
  git -C "$1" add .
  git -C "$1" -c user.name=Teste -c user.email=teste@example.com commit -q -m base
}

normalize() {
  local file=$1 project=$2
  local slash back
  slash=${project//\\//}
  back=${slash//\//\\}
  sed -E \
    -e "s#$(printf '%s' "$slash" | sed 's/[.[\*^$()+?{|]/\\&/g')#PROJETO#g" \
    -e "s#$(printf '%s' "$back" | sed 's/[.[\*^$()+?{|\\]/\\&/g')#PROJETO#g" \
    -e 's/^- Data: .*/- Data: DATA/' \
    -e 's/^- Commit: .*/- Commit: COMMIT/' \
    "$file"
}

compare() {
  local name=$1 project=$2
  shift 2
  local jout=$work/java.txt rout=$work/rust.txt
  set +e
  "${java[@]}" check --projeto "$project" "$@" >"$jout" 2>"$work/java.err"
  local jcode=$?
  "$bin" check --projeto "$project" "$@" >"$rout" 2>"$work/rust.err"
  local rcode=$?
  set -e
  local jnorm rnorm
  jnorm=$(normalize "$jout" "$project")
  rnorm=$(normalize "$rout" "$project")
  if [[ "$jcode" != "$rcode" || "$jnorm" != "$rnorm" ]]; then
    echo "divergência em $name: java=$jcode rust=$rcode" >&2
    diff -u <(printf '%s\n' "$jnorm") <(printf '%s\n' "$rnorm") >&2 || true
    echo "--- stderr java ---" >&2
    cat "$work/java.err" >&2 || true
    echo "--- stderr rust ---" >&2
    cat "$work/rust.err" >&2 || true
    exit 1
  fi
  echo "comparação: $name (saída $jcode)"
}

unknown() {
  set +e
  "${java[@]}" check --modo inexistente >/dev/null 2>&1
  local jcode=$?
  "$bin" check --modo inexistente >/dev/null 2>&1
  local rcode=$?
  set -e
  if [[ "$jcode" != "3" || "$rcode" != "3" ]]; then
    echo "divergência no comando desconhecido: java=$jcode rust=$rcode" >&2
    exit 1
  fi
  echo "comparação: comando desconhecido sai com 3 nos dois gates"
}

sem_regras() {
  local project=$work/sem-regras
  mkdir -p "$project/src"
  printf 'class A {}\n' >"$project/src/A.java"
  git_id "$project"
  compare "projeto sem regras.md" "$project" --modo completo
}

junit_ilegivel() {
  local project=$work/junit
  mkdir -p "$project/.codecheck"
  printf '%s\n' '{"testes":{"comando":["true"],"relatorios":["saida.xml"]}}' >"$project/.codecheck/config.json"
  printf '%s\n' '## R-001 — Preço' '- situacao: confirmada' '- teste: A#b' >"$project/.codecheck/regras.md"
  printf '<testsuite' >"$project/saida.xml"
  git_id "$project"
  compare "junit ilegível" "$project" --modo completo
}

excecoes() {
  local today=$1 until=$2 name=$3
  local project=$work/$name
  mkdir -p "$project/.codecheck" "$project/src"
  printf 'class A {}\n' >"$project/src/A.java"
  cat >"$project/.codecheck/excecoes.json" <<EOF
{"excecoes":[{"verificacao":"trivy","regra":"CVE-2024-1","arquivo":"pom.xml","responsavel":"maria","motivo":"não usada","mitigacao":"remover","validade":"$until"}]}
EOF
  git_id "$project"
  compare "$name" "$project" --modo completo
}

base_policy() {
  local project=$work/base
  mkdir -p "$project/.codecheck"
  printf '%s\n' '{}' >"$project/.codecheck/config.json"
  printf 'ok\n' >"$project/LEIAME.md"
  git_id "$project"
  git -C "$project" branch -M main
  git -C "$project" checkout -q -b pr
  printf '%s\n' '{"naoSeAplica":[{"verificacao":"trivy","motivo":"sem dependências"}]}' >"$project/.codecheck/config.json"
  git -C "$project" add .
  git -C "$project" -c user.name=Teste -c user.email=teste@example.com commit -q -m afrouxa
  compare "política da base" "$project" --modo rapido --base main
}

preparados() {
  local project=$work/preparados
  mkdir -p "$project"
  printf 'ok\n' >"$project/LEIAME.md"
  git_id "$project"
  compare "modo preparados" "$project" --modo preparados
}

copy_fixture() {
  local name=$1 target=$2
  local src="$root/fixtures/$name"
  local file rel
  while IFS= read -r file; do
    rel=${file#"$src/"}
    rel=${rel%.fixture}
    mkdir -p "$target/$(dirname "$rel")"
    cp "$file" "$target/$rel"
  done < <(find "$src" -type f)
}

sem_docker() {
  mkdir -p "$project/.codecheck"
  cat >"$project/.codecheck/config.json" <<'EOF'
{ "naoSeAplica": [
  { "verificacao": "testes", "motivo": "exemplo sem testes" },
  { "verificacao": "padroes", "motivo": "exemplo sem testes" },
  { "verificacao": "consultas", "motivo": "exemplo sem testes" },
  { "verificacao": "regras", "motivo": "exemplo sem testes" } ] }
EOF
}

limpo() {
  local project=$work/limpo
  copy_fixture trivy/limpo "$project"
  copy_fixture semgrep/limpo "$project/src"
  sem_docker
  git_id "$project"
  compare "projeto limpo" "$project" --modo completo
}

achado_segredo() {
  local project=$work/segredo
  copy_fixture trivy/limpo "$project"
  copy_fixture semgrep/limpo "$project/src"
  sem_docker
  local token
  token=$(printf 'ghp_%s' "$(head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 36)")
  printf 'class Chave { String t = "%s"; }\n' "$token" >"$project/src/Chave.java"
  git_id "$project"
  compare "segredo" "$project" --modo completo
  if grep -q "$token" "$work/java.txt" "$work/rust.txt"; then
    echo "o segredo apareceu na saída" >&2
    exit 1
  fi
}

achado_codigo() {
  local project=$work/codigo
  copy_fixture trivy/limpo "$project"
  copy_fixture semgrep/vulneravel "$project/vulneravel"
  sem_docker
  git_id "$project"
  compare "código vulnerável" "$project" --modo completo
}

achado_dependencia() {
  local project=$work/dependencia
  copy_fixture trivy/vulneravel "$project"
  copy_fixture semgrep/limpo "$project/src"
  sem_docker
  git_id "$project"
  compare "dependência vulnerável" "$project" --modo completo
}

docker_falso() {
  local project=$work/docker-falso
  mkdir -p "$project/src" "$work/bin"
  printf 'class A {}\n' >"$project/src/A.java"
  printf '#!/bin/sh\nexit 2\n' >"$work/bin/docker"
  printf '@exit /b 2\n' >"$work/bin/docker.cmd"
  chmod +x "$work/bin/docker"
  git_id "$project"
  PATH="$work/bin:$PATH" compare "docker que falha" "$project" --modo rapido
}

unknown
sem_regras
junit_ilegivel
preparados
base_policy
excecoes "" "2027-03-01" "excecao-valida"
excecoes "" "2026-12-05" "excecao-vencida"
docker_falso
limpo
achado_segredo
achado_codigo
achado_dependencia
echo "comparação direta terminou"
