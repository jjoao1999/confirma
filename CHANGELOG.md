# Histórico de versões

Todas as versões foram construídas e testadas em ambiente simulado, com o Kianda Bank (fictício).

## v1.0 (01/12/2026) — Risk Engine Specification v1.0 + API Specification v1.0

- Motor: `ao.confirma.engine.RiskEngine` — três pilares (Sender 35 / Transaction 25 / Recipient 40),
  ALLOW / WARN / REVIEW / UNDETERMINED, sinal ausente = desconhecido, regra P0 da falsa atualização (variante B).
- API: `ao.confirma.apiv1.ConfirmaApiV1` — contrato `confirma-api.yaml` (OpenAPI 3.1, validado).
  Endpoints: /risk/evaluate, /assessments/{id}, /recipients/{id}/risk, /transactions/outcomes,
  /payments/verify, /fraud/reports, /fraud/reports/{id}, /alerts, /health.
- Arrancar: `java -cp out ao.confirma.apiv1.ConfirmaApiV1 8081` — token de sandbox: `Authorization: Bearer sandbox-kianda`.
- Testes: `TestesEngineV1` (22), `TestesApiV1` (44, API-T01 a T18 exceto T13 — webhooks ficam para a fase 7), `TestesConsoleApi` (25).
- Console: rotas `/v1/console` com funções ANALYST, RISK_MANAGER e AUDITOR (tokens de sandbox: console-analista, console-gestor, console-auditor).
- Simulação: `ao.confirma.simulacao.SimuladorV1 <semente>` — resultados em `resultados/v1.0-*`.
- Dados 100% fictícios (Kianda Bank e Banco Mulemba). Pressuposto da sandbox: jurista do Kianda Bank (fictício) autorizou o modelo de dados.

## v1.2 (01/12/2026) — Webhooks e Smart Notifications

- Transactional Outbox (`Outbox`): eventos registados com a mudança de estado e entregues por um worker, com assinatura
  HMAC-SHA256 (`X-Confirma-Signature`), reenvios com espera crescente e estado DEAD após 6 tentativas.
- Lado do banco: `WebhookVerifier` valida assinatura (tempo constante), timestamp (5 min) e event_id repetido.
- `GET /v1/notifications`: SECURITY_ALERT (telemóvel comprometido), PAYMENT_REQUEST ("não é um recebimento") e
  FRAUD_CAMPAIGN (10 denúncias do mesmo tipo em 6 h, uma campanha por tipo em cada 6 h). O banco aprova e entrega.
- Testes: `TestesWebhooks` (18). Contrato: `confirma-api.yaml` (OpenAPI 3.1, versão 1.2.0-sandbox, com `webhooks`).

## v1.3 (02/12/2026) — Ponte para um piloto com banco real

- **Avaliação retrospetiva** (`ao.confirma.retro`): `ExportacaoKianda` gera uma exportação sintética de 45 dias
  (15 de aquecimento + 30 medidos, 400 clientes, 16 contas-mula) no formato que se pediria a um banco;
  `AvaliacaoRetrospetiva` reproduz tudo por ordem cronológica no núcleo da API (denúncias entram na hora em que chegaram)
  e escreve `relatorio.md` + `avaliacoes.csv`. Cenário "e se": `-Dconfirma.atrasoDenunciaMin=15`.
- **Modo sombra**: cabeçalho `X-Confirma-Mode: SHADOW` — avalia e regista, sem alertas, notificações nem mensagem ao cliente.
- **Métricas operacionais**: `GET /v1/console/metrics?mode=LIVE|SHADOW|ALL`, a partir de `fraud_classification`
  em /transactions/outcomes (deteção, recall e precisão da revisão, falsos alarmes, fricção, latência, aviso de amostra).
- **Governança de políticas**: `ao.confirma.engine.Policy` (limiares, pesos, variante do dispositivo, isenção de comerciante),
  com guardrails fixos. Console: propor (com pré-visualização do impacto) → aprovar por um gestor que não propôs →
  vale só para avaliações novas → auditado. Uma política por instituição.
- Testes: `TestesPilotoBanco` (35). Contrato `confirma-api.yaml` 1.3.0-sandbox (24 caminhos, validado).

```bash
java -cp out ao.confirma.retro.ExportacaoKianda 7777 dados/exportacao-7777
java -cp out ao.confirma.retro.AvaliacaoRetrospetiva dados/exportacao-7777
java -cp out ao.confirma.apiv1.TestesPilotoBanco
```

## v1.4 (02/12/2026) — Botão "Denunciar" na app

- `POST /v1/fraud/reports/in-app`: o cliente denuncia a partir de uma operação sua; a conta e a operação vêm da avaliação,
  a denúncia fica UNVERIFIED, o cliente recebe `REPORT_RECEIVED`. Repetida → `ALREADY_REPORTED`; mais de 30 dias → 422.
- Novo fator `LINKED_APP_REPORT` (uma denúncia na app nas últimas 72 h, ligada a um pagamento real): peso 0 na política base,
  liga-se só por política aprovada, máximo 15 pontos, nunca contra comerciantes nem contas arquivadas.
- `/v1/console/metrics` passa a mostrar o tempo até à denúncia por canal (`report_delay`).
- Retrospetiva: `-Dconfirma.adocaoApp=0..1` (fração das denúncias feitas no botão, 15 min depois) e
  `-Dconfirma.pesoDenunciaApp=N` (política candidata). A exportação sintética inclui agora 40 denúncias falsas sobre operações legítimas.
  Resultados em `resultados/botao-denunciar.md`.
- Demo: cenário S12 "Botão Denunciar". Paridade JS/Java confirmada, incluindo a política 1.1-sandbox.
- Testes: `TestesPilotoBanco` (51). Contrato 1.4.0-sandbox (25 caminhos, validado).

## v1.5 (02/12/2026) — Proteção contra denúncias falsas

- Conta estabelecida = comerciante registado, ou 8+ pagadores habituais com pagamentos executados há 14+ dias.
  Nessas contas, 2+ denúncias não marcam a conta: ficam `PENDING_ANALYST_REVIEW` e cria-se um alerta
  `REPORTS_ON_ESTABLISHED_ACCOUNT` (um por conta). O caso decide: CONFIRMED_FRAUD → denúncias CORROBORATED e
  CONFIRMED_INCIDENT; DISMISSED → denúncias DISMISSED e o alerta fecha. O fator LINKED_APP_REPORT também não se aplica.
- Retrospetiva: `-Dconfirma.protecaoEstabelecida=false` para comparar. Legítimas avisadas por causa de denúncias: 24 → 0
  (semente 7777), sem perder deteção nas contas-mula simuladas (todas novas). Ver `resultados/botao-denunciar.md`.
- Testes: `TestesPilotoBanco` (60). Contrato 1.5.0-sandbox (validado).

## v1.6 (02/12/2026) — Contas-mula antigas: teste de uma hipótese

- A exportação sintética passa a ter 6 contas-mula antigas (paradas 30+ dias e reativadas) e 6 vendedores sazonais
  legítimos com o mesmo padrão (e 2 denúncias falsas cada). As linhas anteriores não mudam. O modelo de sinais das burlas
  passou para um só método (`burla`), usado pelas contas novas e antigas.
- O relatório da retrospetiva mostra a deteção por tipo de conta recetora.
- Regra experimental "conta reativada" (`-Dconfirma.contaReativada=true`): uma conta que volta a receber depois de 30+ dias
  parada deixa de contar como estabelecida. Resultado: +0 a 3 pontos nas contas antigas, 2 a 3 avisos a vendedores legítimos.
  **Fica desligada** até haver dados reais. Ver `resultados/botao-denunciar.md`.
- Testes: `TestesPilotoBanco` (64), 215 no total.
