#!/usr/bin/env bash
# Gera a exportação sintética do Kianda Bank (fictício) e corre a avaliação retrospetiva.
# Uso: scripts/retrospetiva.sh [semente]   (por omissão 7777)
# Cenários: JAVA_OPTS="-Dconfirma.adocaoApp=1 -Dconfirma.pesoDenunciaApp=10" scripts/retrospetiva.sh
set -euo pipefail
cd "$(dirname "$0")/../core"
s="${1:-7777}"
[ -d out ] || { mkdir out; javac -encoding UTF-8 -d out $(find src/main -name '*.java'); }
java -cp out ao.confirma.retro.ExportacaoKianda "$s" "dados/exportacao-$s"
java -Dstdout.encoding=UTF-8 ${JAVA_OPTS:-} -cp out ao.confirma.retro.AvaliacaoRetrospetiva "dados/exportacao-$s" "resultados/retrospetiva-$s"
