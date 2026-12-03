#!/usr/bin/env bash
# Demo da API Confirma com o Kianda Bank (FICTÍCIO). Precisa da API a correr:
#   java -cp out ao.confirma.api.ServidorApi 8080
# Uso: ./demo.sh [url-base]   (por omissão http://127.0.0.1:8080/v1)
set -euo pipefail
B="${1:-http://127.0.0.1:8080/v1}"
K="Authorization: Bearer demo-kianda-bank"
M="Authorization: Bearer demo-banco-mulemba"
J="Content-Type: application/json"
# Pseudónimo (HMAC-SHA256) de uma conta usada em burlas — fictício
MULA="9f2c1e7d4b8a6c3e5f1a2b4d6c8e0f1a3b5c7d9e2f4a6b8c0d1e3f5a7b9c2d4e"
pp() { python3 -m json.tool --no-ensure-ascii 2>/dev/null || cat; }
passo() { echo; echo "### $1"; echo; }

passo "1. A API está a funcionar?"
curl -s "$B/estado" | pp

passo "2. Um cliente recebe uma chamada de alguém que diz ser do Kianda Bank. Pergunta na app: é mesmo o meu banco?"
curl -s -X POST "$B/verificacoes-contacto" -H "$K" -H "$J" \
  -d '{"cliente_id":"KB-0042","canal":"CHAMADA"}' | pp

passo "3. O mesmo cliente recebe uma notificação a pedir para atualizar o Multicaixa Express"
curl -s -X POST "$B/analises-mensagem" -H "$K" -H "$J" \
  -d '{"texto":"MULTICAIXA EXPRESS: a sua app será bloqueada hoje. Actualize já em mcx-express-update.xyz","canal":"NOTIFICACAO"}' | pp

passo "4. Noutro banco (Banco Mulemba, fictício), a equipa de fraude confirma uma conta usada em burlas"
curl -s -X POST "$B/denuncias" -H "$M" -H "$J" \
  -d "{\"tipo_alvo\":\"CONTA\",\"alvo_hash\":\"$MULA\",\"vetor\":\"CHAMADA_FALSA\",\"origem\":\"EQUIPA_FRAUDE_BANCO\",\"perdeu_dinheiro\":true}" | pp

passo "5. O cliente do Kianda Bank, ao telefone, tenta transferir 80% do saldo para essa conta"
curl -s -X POST "$B/avaliacoes" -H "$K" -H "$J" -H "Idempotency-Key: demo-op-001" -d "{
  \"referencia_operacao\":\"KB-2026-11-30-000123\",\"tipo_operacao\":\"TRANSFERENCIA\",\"canal\":\"MCX_EXPRESS\",
  \"ordenante\":{\"cliente_id\":\"KB-0042\"},
  \"beneficiario\":{\"tipo_identificador\":\"TELEMOVEL\",\"identificador_hash\":\"$MULA\",\"novo_para_cliente\":true},
  \"montante\":{\"faixa\":\"B\",\"moeda\":\"AOA\",\"percentagem_saldo\":\"MAIS_DE_80\",\"multiplo_do_habitual\":4.0},
  \"contexto_dispositivo\":{\"dispositivo_novo\":false,\"em_chamada\":true,\"app_oficial\":true,\"acesso_remoto_ativo\":false,\"ecra_sobreposto\":false},
  \"autorizacao_pedida_por_terceiro\":false,\"hora_local\":\"2026-11-30T14:10:00+01:00\"}" | pp

passo "6. O cliente cancela a operação (registo para as métricas)"
curl -s -o /dev/null -w "HTTP %{http_code}\n" -X POST "$B/decisoes-cliente" -H "$K" -H "$J" \
  -d '{"avaliacao_id":"av_1","escolha":"CANCELOU"}'

passo "7. Outro cliente instalou a falsa atualização: uma app de acesso remoto está a controlar o telemóvel"
curl -s -X POST "$B/avaliacoes" -H "$K" -H "$J" -H "Idempotency-Key: demo-op-002" -d '{
  "referencia_operacao":"KB-2026-11-30-000124","tipo_operacao":"TRANSFERENCIA","canal":"MCX_EXPRESS",
  "ordenante":{"cliente_id":"KB-0077"},
  "beneficiario":{"tipo_identificador":"IBAN","identificador_hash":"1111111111111111111111111111111111111111111111111111111111111111","novo_para_cliente":true},
  "montante":{"faixa":"C","moeda":"AOA","percentagem_saldo":"MAIS_DE_80","multiplo_do_habitual":6.0},
  "contexto_dispositivo":{"dispositivo_novo":false,"em_chamada":false,"app_oficial":true,"acesso_remoto_ativo":true,"ecra_sobreposto":true},
  "autorizacao_pedida_por_terceiro":false,"hora_local":"2026-11-30T02:40:00+01:00"}' | pp

passo "8. Uma operação normal do dia a dia (não deve incomodar)"
curl -s -X POST "$B/avaliacoes" -H "$K" -H "$J" -H "Idempotency-Key: demo-op-003" -d '{
  "referencia_operacao":"KB-2026-11-30-000125","tipo_operacao":"TRANSFERENCIA","canal":"APP_BANCO",
  "ordenante":{"cliente_id":"KB-0042"},
  "beneficiario":{"tipo_identificador":"IBAN","identificador_hash":"2222222222222222222222222222222222222222222222222222222222222222","novo_para_cliente":false},
  "montante":{"faixa":"A","moeda":"AOA","percentagem_saldo":"ATE_50","multiplo_do_habitual":0.8},
  "contexto_dispositivo":{"dispositivo_novo":false,"em_chamada":false,"app_oficial":true,"acesso_remoto_ativo":false,"ecra_sobreposto":false},
  "autorizacao_pedida_por_terceiro":false,"hora_local":"2026-11-30T12:30:00+01:00"}' | pp
