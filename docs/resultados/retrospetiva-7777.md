# Avaliação retrospetiva — Kianda Bank (fictício), em ambiente simulado

Fonte: `dados/exportacao-7777` · motor v1.0 (política 1.0-sandbox) · 5655 operações medidas, depois de 2759 operações de aquecimento (histórico).

| Indicador | Valor |
|---|---|
| Burlas com aviso ou revisão (≥WARN) | 66/108 (61.1%) |
| Burlas em revisão (REVIEW) | 21/108 (19.4%) |
| Precisão da revisão (REVIEW que era burla) | 39.6% |
| Fricção: legítimas com aviso (≥WARN) | 80/5547 (1.4%) |
| Legítimas avisadas por causa de uma denúncia | 0 |
| Contas estabelecidas com denúncias, enviadas ao analista | 17 |
| Legítimas em revisão | 32 (0.6%) |
| Valor das burlas que teria ido a revisão | 7.970.750 de 37.169.649 Kz |
| Latência do motor p50 / p95 (em memória) | <1 ms / <1 ms |

## Por tipo de burla

| Tipo | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| COMMERCE_SCAM | 20 | 0.0% | 0.0% |
| FAKE_APP_UPDATE | 26 | 96.2% | 76.9% |
| PAYMENT_REQUEST_SCAM | 11 | 45.5% | 0.0% |
| PHISHING | 14 | 92.9% | 7.1% |
| SOCIAL_ENGINEERING | 37 | 62.2% | 0.0% |

## Por tipo de conta recetora

| Conta | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| Conta-mula nova (burla) | 74 | 59.5% | 23.0% |
| Conta-mula antiga, reativada (burla) | 34 | 64.7% | 11.8% |
| Vendedor sazonal reativado (legítima) | 25 | 0.0% | 0.0% |

## Efeito de rede: deteção por ordem da vítima na mesma conta-mula

| Vítima nº | Operações | ≥WARN | REVIEW |
|---|---|---|---|
| 1 | 22 | 54.5% | 22.7% |
| 2 | 22 | 72.7% | 13.6% |
| 3 | 22 | 50.0% | 18.2% |
| 4+ | 42 | 64.3% | 21.4% |

## Fatores mais frequentes

| Fator | Em burlas | Em legítimas |
|---|---|---|
| NEW_RECIPIENT | 106 | 1674 |
| CUSTOMER_IN_CALL | 31 | 316 |
| THIRD_PARTY_PAYMENT_REQUEST | 10 | 245 |
| UNUSUAL_TRANSACTION_PATTERN | 56 | 130 |
| DEVICE_COMPROMISED | 20 | 74 |
| UNUSUAL_SENDER_BEHAVIOR | 59 | 0 |
| RECENT_ACCESS_CHANGE | 17 | 23 |
| RECEIVING_SPIKE | 15 | 1 |
| ATYPICAL_HOUR | 4 | 0 |

Nota: dados sintéticos, gerados para testar o método. Os números medem o pipeline, não o mundo real; com uma exportação real pseudonimizada, o mesmo comando dá a primeira medição honesta.
