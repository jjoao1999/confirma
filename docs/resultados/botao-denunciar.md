# Botão "Denunciar" na app — avaliação retrospetiva (ambiente simulado, Kianda Bank fictício)

Exportação sintética de 45 dias (15 de aquecimento), 16 contas-mula, cerca de 55% das vítimas denunciam,
e 40 denúncias falsas ou erradas sobre operações legítimas. Cenários: % das denúncias feitas no botão
(15 minutos depois da operação) e peso do fator LINKED_APP_REPORT (0 = desligado, política base).

| Semente | Adoção | Peso | Burlas ≥WARN | Burlas REVIEW | 4.ª vítima+ REVIEW | Fricção legítimas | Legítimas avisadas por denúncia |
|---|---|---|---|---|---|---|---|
| 2026 | 0% | 0 | 63,6% | 20,8% | 31,0% | 2,2% | 5 |
| 2026 | 50% | 0 | 64,9% | 20,8% | 31,0% | 2,2% | 6 |
| 2026 | 100% | 0 | 67,5% | 24,7% | 41,4% | 2,2% | 8 |
| 2026 | 50% | 10 | 68,8% | 22,1% | 34,5% | 2,2% | 6 |
| 2026 | 100% | 10 | 74,0% | 29,9% | 48,3% | 2,2% | 8 |
| 7777 | 0% | 0 | 59,5% | 23,0% | 26,9% | 1,9% | 24 |
| 7777 | 50% | 0 | 60,8% | 23,0% | 26,9% | 1,9% | 27 |
| 7777 | 100% | 0 | 66,2% | 25,7% | 34,6% | 2,0% | 29 |
| 7777 | 50% | 10 | 68,9% | 25,7% | 34,6% | 1,9% | 27 |
| 7777 | 100% | 10 | 71,6% | 27,0% | 34,6% | 2,0% | 29 |

Leitura:
1. Só o botão, com a regra atual (duas denúncias corroboradas), quase nada muda com metade dos clientes a usá-lo:
   a corroboração precisa de duas denúncias rápidas na mesma conta.
2. O botão com a política 1.1 (uma denúncia ligada a um pagamento real soma 10 pontos, nunca leva sozinha a revisão)
   sobe as burlas com aviso em 5 a 10 pontos, sem fricção adicional mensurável.
3. Risco descoberto: na semente 7777, duas denúncias falsas sobre uma conta popular corroboram-se e avisam 24 operações
   legítimas, já na regra atual. Arquivar depressa (DISMISSED) e alertar o analista para contas muito populares é trabalho seguinte.

## v1.5 — Proteção de contas estabelecidas

Contas com relação estabelecida (comerciante registado, ou 8 ou mais pagadores habituais com pagamentos executados há 14 dias ou mais)
deixam de ser marcadas só por denúncias: as denúncias ficam PENDING_ANALYST_REVIEW e o analista recebe um alerta.

| Semente | Proteção | Burlas ≥WARN | Burlas REVIEW | Fricção legítimas | Legítimas avisadas por denúncia | Contas para o analista |
|---|---|---|---|---|---|---|
| 2026 | não | 63,6% | 20,8% | 2,2% | 5 | — |
| 2026 | sim | 63,6% | 20,8% | 2,1% | 0 | 4 |
| 7777 | não | 59,5% | 23,0% | 1,9% | 24 | — |
| 7777 | sim | 59,5% | 23,0% | 1,4% | 0 | 5 |

Com botão a 100% e política 1.1: 74,0% / 71,6% de burlas com aviso, fricção 2,1% / 1,4%, zero legítimas avisadas por denúncia.
Limite: as contas-mula desta simulação são todas novas. Uma conta-mula "envelhecida" (com pagadores habituais) só seria
travada depois de o analista decidir: a proteção troca velocidade por justiça nessas contas, e o alerta existe para encurtar esse tempo.

## v1.6 — Contas-mula antigas (teste da hipótese das entrevistas fictícias)

A exportação passou a ter 6 contas-mula antigas (receberam de 8 a 12 pessoas nos primeiros dias, ficaram paradas 30+ dias e
"acordaram" para receber de vítimas) e 6 vendedores sazonais legítimos com o mesmo padrão e 2 denúncias falsas cada.
As operações anteriores ficaram iguais. As burlas das contas antigas usam o mesmo modelo de sinais das contas novas.

| Semente | Cenário | Contas-mula novas ≥WARN | Contas-mula antigas ≥WARN | Sazonais legítimos com aviso |
|---|---|---|---|---|
| 2026 | v1.5, sem botão | 63,6% | 61,8% | 0% |
| 2026 | botão 100% + política 1.1 | 74,0% | 61,8% | 0% |
| 2026 | idem + regra "conta reativada" | 74,0% | 64,7% | 10,3% (3 operações) |
| 7777 | v1.5, sem botão | 59,5% | 64,7% | 0% |
| 7777 | botão 100% + política 1.1 | 71,6% | 64,7% | 0% |
| 7777 | idem + regra "conta reativada" | 71,6% | 64,7% | 8,0% (2 operações) |

Leitura: as contas antigas não escapam ao motor, porque os sinais que travam a burla estão do lado da vítima (chamada,
telemóvel comprometido, valor fora do habitual). O que perdem é o ganho do botão: a proteção de contas estabelecidas
segura as denúncias. A regra "conta reativada" recupera 0 a 3 pontos e custa avisos a vendedores legítimos.
Decisão: a regra fica implementada mas desligada (`-Dconfirma.contaReativada=true` para testar), até haver dados reais.
Amostra pequena: 6 contas antigas por semente.
