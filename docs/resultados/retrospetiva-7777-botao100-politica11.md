# Avaliação retrospetiva — Kianda Bank (fictício), em ambiente simulado

Fonte: `dados/exportacao-7777` · motor v1.0 (política 1.0-sandbox) · 5655 operações medidas, depois de 2759 operações de aquecimento (histórico).

| Indicador | Valor |
|---|---|
| Burlas com aviso ou revisão (≥WARN) | 75/108 (69.4%) |
| Burlas em revisão (REVIEW) | 24/108 (22.2%) |
| Precisão da revisão (REVIEW que era burla) | 42.9% |
| Fricção: legítimas com aviso (≥WARN) | 80/5547 (1.4%) |
| Legítimas avisadas por causa de uma denúncia | 0 |
| Contas estabelecidas com denúncias, enviadas ao analista | 17 |
| Legítimas em revisão | 32 (0.6%) |
| Valor das burlas que teria ido a revisão | 8.723.085 de 37.169.649 Kz |
| Latência do motor p50 / p95 (em memória) | <1 ms / <1 ms |

## Por tipo de burla

| Tipo | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| COMMERCE_SCAM | 20 | 10.0% | 0.0% |
| FAKE_APP_UPDATE | 26 | 96.2% | 76.9% |
| PAYMENT_REQUEST_SCAM | 11 | 63.6% | 0.0% |
| PHISHING | 14 | 92.9% | 14.3% |
| SOCIAL_ENGINEERING | 37 | 75.7% | 5.4% |

## Por tipo de conta recetora

| Conta | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| Conta-mula nova (burla) | 74 | 71.6% | 27.0% |
| Conta-mula antiga, reativada (burla) | 34 | 64.7% | 11.8% |
| Vendedor sazonal reativado (legítima) | 25 | 0.0% | 0.0% |

## Efeito de rede: deteção por ordem da vítima na mesma conta-mula

| Vítima nº | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| 1 | 22 | 54.5% | 22.7% |
| 2 | 22 | 72.7% | 13.6% |
| 3 | 22 | 68.2% | 22.7% |
| 4+ | 42 | 76.2% | 26.2% |

## Fatores mais frequentes

| Fator | Em burlas | Em legítimas |
|---|---|---|
| NEW_RECIPIENT | 106 | 1674 |
| CUSTOMER_IN_CALL | 31 | 316 |
| THIRD_PARTY_PAYMENT_REQUEST | 10 | 245 |
| UNUSUAL_TRANSACTION_PATTERN | 56 | 130 |
| DEVICE_COMPROMISED | 20 | 74 |
| UNUSUAL_SENDER_BEHAVIOR | 59 | 0 |
| LINKED_APP_REPORT | 23 | 18 |
| RECENT_ACCESS_CHANGE | 17 | 23 |
| CORROBORATED_FRAUD_REPORTS | 26 | 0 |
| RECEIVING_SPIKE | 15 | 1 |
| ATYPICAL_HOUR | 4 | 0 |

Nota: dados sintéticos, gerados para testar o método. Os números medem o pipeline, não o mundo real; com uma exportação real pseudonimizada, o mesmo comando dá a primeira medição honesta.
