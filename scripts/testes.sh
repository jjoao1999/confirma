#!/usr/bin/env bash
# Compila o núcleo e corre todos os testes (Java 21+, sem dependências externas).
set -euo pipefail
cd "$(dirname "$0")/../core"
rm -rf out && mkdir out
javac -encoding UTF-8 -d out $(find src -name '*.java')
falhou=0
for t in ao.confirma.engine.TestesEngineV1 ao.confirma.apiv1.TestesApiV1 ao.confirma.apiv1.TestesConsoleApi \
         ao.confirma.apiv1.TestesWebhooks ao.confirma.apiv1.TestesPilotoBanco ao.confirma.motor.TestesMotor ao.confirma.api.TestesApi; do
  if ! java -Dstdout.encoding=UTF-8 -cp out "$t" > "out/$t.log" 2>&1; then
    echo "FALHOU: $t"; tail -20 "out/$t.log"; falhou=1
  else
    echo "$(tail -1 "out/$t.log")"
  fi
done
exit $falhou
