# Avaliação retrospetiva — Kianda Bank (fictício), em ambiente simulado

Fonte: `dados/exportacao-2026` · motor v1.0 (política 1.0-sandbox) · 5562 operações medidas, depois de 2854 operações de aquecimento (histórico).

| Indicador | Valor |
|---|---|
| Burlas com aviso ou revisão (≥WARN) | 70/111 (63.1%) |
| Burlas em revisão (REVIEW) | 22/111 (19.8%) |
| Precisão da revisão (REVIEW que era burla) | 37.3% |
| Fricção: legítimas com aviso (≥WARN) | 112/5451 (2.1%) |
| Legítimas avisadas por causa de uma denúncia | 0 |
| Contas estabelecidas com denúncias, enviadas ao analista | 15 |
| Legítimas em revisão | 37 (0.7%) |
| Valor das burlas que teria ido a revisão | 11.593.715 de 40.374.091 Kz |
| Latência do motor p50 / p95 (em memória) | <1 ms / <1 ms |

## Por tipo de burla

| Tipo | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| COMMERCE_SCAM | 21 | 0.0% | 0.0% |
| FAKE_APP_UPDATE | 28 | 85.7% | 75.0% |
| PAYMENT_REQUEST_SCAM | 15 | 60.0% | 0.0% |
| PHISHING | 15 | 100.0% | 6.7% |
| SOCIAL_ENGINEERING | 32 | 68.8% | 0.0% |

## Por tipo de conta recetora

| Conta | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| Conta-mula nova (burla) | 77 | 63.6% | 20.8% |
| Conta-mula antiga, reativada (burla) | 34 | 61.8% | 17.6% |
| Vendedor sazonal reativado (legítima) | 29 | 0.0% | 0.0% |

## Efeito de rede: deteção por ordem da vítima na mesma conta-mula

| Vítima nº | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| 1 | 22 | 68.2% | 13.6% |
| 2 | 22 | 54.5% | 13.6% |
| 3 | 22 | 54.5% | 13.6% |
| 4+ | 45 | 68.9% | 28.9% |

## Fatores mais frequentes

| Fator | Em burlas | Em legítimas |
|---|---|---|
| NEW_RECIPIENT | 109 | 1581 |
| CUSTOMER_IN_CALL | 29 | 289 |
| THIRD_PARTY_PAYMENT_REQUEST | 14 | 238 |
| UNUSUAL_TRANSACTION_PATTERN | 56 | 127 |
| DEVICE_COMPROMISED | 21 | 87 |
| UNUSUAL_SENDER_BEHAVIOR | 63 | 0 |
| RECENT_ACCESS_CHANGE | 17 | 29 |
| CORROBORATED_FRAUD_REPORTS | 0 | 18 |
| RECEIVING_SPIKE | 15 | 2 |
| ATYPICAL_HOUR | 7 | 0 |

Nota: dados sintéticos, gerados para testar o método. Os números medem o pipeline, não o mundo real; com uma exportação real pseudonimizada, o mesmo comando dá a primeira medição honesta.
