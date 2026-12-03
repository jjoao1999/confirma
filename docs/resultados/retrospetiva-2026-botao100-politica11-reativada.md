# Avaliação retrospetiva — Kianda Bank (fictício), em ambiente simulado

Fonte: `dados/exportacao-2026` · motor v1.0 (política 1.0-sandbox) · 5562 operações medidas, depois de 2854 operações de aquecimento (histórico).

| Indicador | Valor |
|---|---|
| Burlas com aviso ou revisão (≥WARN) | 79/111 (71.2%) |
| Burlas em revisão (REVIEW) | 29/111 (26.1%) |
| Precisão da revisão (REVIEW que era burla) | 43.9% |
| Fricção: legítimas com aviso (≥WARN) | 115/5451 (2.1%) |
| Legítimas avisadas por causa de uma denúncia | 3 |
| Contas estabelecidas com denúncias, enviadas ao analista | 11 |
| Legítimas em revisão | 37 (0.7%) |
| Valor das burlas que teria ido a revisão | 13.689.078 de 40.374.091 Kz |
| Latência do motor p50 / p95 (em memória) | <1 ms / <1 ms |

## Por tipo de burla

| Tipo | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| COMMERCE_SCAM | 21 | 14.3% | 0.0% |
| FAKE_APP_UPDATE | 28 | 85.7% | 75.0% |
| PAYMENT_REQUEST_SCAM | 15 | 93.3% | 13.3% |
| PHISHING | 15 | 100.0% | 40.0% |
| SOCIAL_ENGINEERING | 32 | 71.9% | 0.0% |

## Por tipo de conta recetora

| Conta | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| Conta-mula nova (burla) | 77 | 74.0% | 29.9% |
| Conta-mula antiga, reativada (burla) | 34 | 64.7% | 17.6% |
| Vendedor sazonal reativado (legítima) | 29 | 10.3% | 0.0% |

## Efeito de rede: deteção por ordem da vítima na mesma conta-mula

| Vítima nº | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| 1 | 22 | 68.2% | 13.6% |
| 2 | 22 | 68.2% | 18.2% |
| 3 | 22 | 54.5% | 18.2% |
| 4+ | 45 | 82.2% | 40.0% |

## Fatores mais frequentes

| Fator | Em burlas | Em legítimas |
|---|---|---|
| NEW_RECIPIENT | 109 | 1581 |
| CUSTOMER_IN_CALL | 29 | 289 |
| THIRD_PARTY_PAYMENT_REQUEST | 14 | 238 |
| UNUSUAL_TRANSACTION_PATTERN | 56 | 127 |
| DEVICE_COMPROMISED | 21 | 87 |
| UNUSUAL_SENDER_BEHAVIOR | 63 | 0 |
| LINKED_APP_REPORT | 31 | 31 |
| CORROBORATED_FRAUD_REPORTS | 20 | 29 |
| RECENT_ACCESS_CHANGE | 17 | 29 |
| RECEIVING_SPIKE | 15 | 2 |
| ATYPICAL_HOUR | 7 | 0 |

Nota: dados sintéticos, gerados para testar o método. Os números medem o pipeline, não o mundo real; com uma exportação real pseudonimizada, o mesmo comando dá a primeira medição honesta.
