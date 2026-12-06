#!/usr/bin/env bash
# Compara o gate Java e o gate Rust no que já foi portado.
# Some na etapa 7, junto com o gate Java.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) mvn=(./mvnw.cmd); bin="gate-rs/target/debug/codecheck.exe" ;;
  *) mvn=(./mvnw); bin="gate-rs/target/debug/codecheck" ;;
esac

"${mvn[@]}" -B -ntp -pl gate -am package -DskipTests
cargo build --manifest-path gate-rs/Cargo.toml

set +e
java -jar gate/target/codecheck.jar check --modo inexistente >/dev/null 2>&1
java_code=$?
"$bin" check --modo inexistente >/dev/null 2>&1
rust_code=$?
set -e

if [[ "$java_code" != "3" || "$rust_code" != "3" ]]; then
  echo "divergência no comando desconhecido: java=$java_code rust=$rust_code (esperado 3 nos dois)" >&2
  exit 1
fi

echo "comparação: comando desconhecido sai com 3 nos dois gates"
