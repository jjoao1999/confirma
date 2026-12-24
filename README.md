# Confirma

**Uma camada antiburla para bancos angolanos.** O banco liga-se por API, o Confirma avalia cada operação em milissegundos e só intervém quando há sinais de burla. O objetivo é travar a fraude sem estragar a experiência dos outros clientes.

> Projeto de portfólio de Product Management de **Josimar João**. Não é um produto em produção e não tem ligação a bancos reais nem à EMIS.
> O banco do sandbox, **Kianda Bank**, é fictício, tal como o Banco Mulemba, as contas, os clientes e os valores. Todos os resultados vêm de **ambiente simulado**.

**Demo interativa:** [jjoao1999.github.io/confirma/demo](https://jjoao1999.github.io/confirma/demo/)

*English summary at the end.*

---

## O problema

A maioria das burlas bancárias em Angola não ataca a tecnologia do banco. Engana o cliente: uma chamada de um falso gestor, uma falsa "atualização" do Multicaixa Express, um pedido de pagamento disfarçado de recebimento. O PIN está certo, a biometria passa, e o dinheiro sai na mesma.

**Autenticação não é intenção.** Mais segurança no login confirma que é o titular. Não impede um titular manipulado de pagar.

## A solução

```mermaid
flowchart LR
  App["App do banco + SDK"] -->|operação + sinais do telemóvel| Banco["Backend do banco"]
  Banco -->|"POST /v1/risk/evaluate"| API["Confirma API"]
  API --> Motor["Motor de risco (3 pilares)"]
  API --> Rede["Rede de destinatários e denúncias"]
  API -->|webhooks assinados| Banco
  Console["Console do analista"] --> API
  App -.->|"Denunciar esta operação"| Banco
```

1. O banco envia a operação e os sinais do telemóvel (chamada em curso, acesso remoto, app instalada fora da loja).
2. O motor avalia três pilares: **quem envia**, **a operação** e **quem recebe**.
3. A resposta é uma de quatro recomendações, sempre com os motivos em português:

| Recomendação | O que o cliente vê |
|---|---|
| `ALLOW` | Nada. A operação segue. |
| `WARN` | Um aviso de um toque, com o motivo. |
| `REVIEW` | A operação fica para revisão do banco. |
| `UNDETERMINED` | Faltam dados essenciais; o banco aplica as regras habituais (nunca um "ALLOW" artificial). |

**O Confirma recomenda; o banco decide.** Nenhuma conta é bloqueada por um algoritmo.

## O que está construído

- **Motor de risco explicável** (v1.0): três pilares com pontuação limitada, regras de precedência para telemóveis comprometidos e incidentes confirmados, e exceções para comerciantes registados.
- **API v1** com 25 caminhos: avaliação de risco, verificação de pagamentos na fonte bancária, denúncias, alertas, notificações e a consola do analista. O contrato está em [`api/confirma-api.yaml`](api/confirma-api.yaml) (OpenAPI 3.1).
- **Consola do analista**: fila de alertas, casos com justificação obrigatória, segunda aprovação para confirmar fraude e um registo de auditoria que só acrescenta.
- **Webhooks fiáveis**: Transactional Outbox, assinatura HMAC-SHA256, novas tentativas com espera crescente.
- **Botão "Denunciar" na app**: a denúncia parte da própria operação. A conta denunciada vem do pagamento, nunca é escrita pelo cliente.
- **Proteção contra denúncias falsas**: lojas e contas com muitos clientes habituais não são marcadas só por denúncias; vão para um analista.
- **Governança de políticas**: o analista propõe, vê o impacto antes, e só um gestor que não propôs aprova. A mudança vale apenas para avaliações novas. Duas regras de segurança nenhuma política desliga.
- **Modo sombra e métricas de piloto**: o banco pode ligar o Confirma ao tráfego real sem mostrar nada ao cliente, e medir deteção, falsos alarmes, fricção e tempo até à denúncia.
- **Avaliação retrospetiva**: reproduz um histórico bancário por ordem cronológica, como se o Confirma já estivesse ligado. É o primeiro teste que se faria com dados reais de um banco.
- **Demo interativa**: [`demo/index.html`](demo/index.html), com 13 situações. O motor da demo é uma cópia em JavaScript e dá os mesmos resultados que o Java. O bloqueio das transferências (S13) é uma proposta que ainda só existe na demo.

## Resultados (ambiente simulado)

| Teste | Burlas com aviso | Burlas em revisão | Clientes legítimos com aviso |
|---|---|---|---|
| Simulação v1.0 (semente 7777) | 80,0% | 25,6% | 3,4% |
| Falsa atualização do MCX Express (simulação) | 97,5% | 87,5% | — |
| Retrospetiva, 45 dias (sementes 2026 / 7777) | 63,1% / 61,1% | 19,8% / 19,4% | 2,1% / 1,4% |
| Retrospetiva com botão Denunciar e política 1.1 | 70,3% / 69,4% | 26,1% / 22,2% | 2,1% / 1,4% |

A retrospetiva é mais dura do que a simulação: o histórico de cada cliente é construído a partir das operações, as denúncias chegam na hora em que chegaram, e há denúncias falsas pelo meio. É o número mais honesto que existe até haver dados reais. Detalhes em [`docs/resultados`](docs/resultados).

**O que os testes ensinaram:**

- A denúncia que chega amanhã não protege a vítima de hoje. Por isso existe o botão Denunciar.
- A burla de comércio (pagar a um falso vendedor) não se vê na operação. Precisa de outra resposta, não de mais regras.
- Uma regra para contas-mula antigas parecia óbvia. Os testes mostraram pouco ganho e avisos a vendedores honestos, por isso está escrita, testada e desligada.

## Decisões de produto

- **Sem fricção para a maioria.** Os bancos não têm call centers 24 horas, por isso não há pausas nem chamadas de confirmação: só avisos de um toque e revisão nos casos graves.
- **Sinais, nunca identidades.** O Confirma não guarda nomes nem conversas.
- **Uma denúncia não é uma prova.** Fica "não verificada" até ser corroborada.
- **Explicável.** Cada decisão traz os fatores e os pontos, em português. Não há caixa preta.
- **Medir antes de lançar.** Modo sombra primeiro, e cada regra nova passa pela retrospetiva antes de ser ligada.

O raciocínio completo está no [documento do produto](docs/documento-do-produto.md).

## Como correr

Precisa de Java 21. O núcleo não tem dependências externas.

```bash
# Todos os testes do núcleo (215)
scripts/testes.sh

# Avaliação retrospetiva com a exportação sintética do Kianda Bank
scripts/retrospetiva.sh 7777

# Cenário: botão Denunciar usado em todas as denúncias + política 1.1
JAVA_OPTS="-Dconfirma.adocaoApp=1 -Dconfirma.pesoDenunciaApp=10" scripts/retrospetiva.sh 7777

# API em Spring Boot (porta 8081)
mvn -q install -DskipTests && mvn -pl spring spring-boot:run

# API sem Maven, só com o JDK (depois de scripts/testes.sh)
java -cp core/out ao.confirma.apiv1.ConfirmaApiV1 8081

# Ou com Docker
docker build -t confirma . && docker run -p 8081:8081 confirma
```

Exemplo, com o token de sandbox do Kianda Bank:

```bash
curl -s -X POST http://localhost:8081/v1/risk/evaluate \
  -H "Authorization: Bearer sandbox-kianda" -H "Content-Type: application/json" \
  -d '{"transaction_id":"TX-000841","transaction_revision":1,"sender_id":"ACC-001","recipient_id":"ACC-2048",
       "amount":250000,"currency":"AOA","channel":"MOBILE_BANKING","transaction_type":"TRANSFER",
       "initiation_type":"CUSTOMER_INITIATED","timestamp":"2026-12-01T09:30:00+01:00",
       "context":{"device_reference":"DEV-001","balance_ratio":0.9,
       "device_signals":{"in_call":false,"remote_access":false,"screen_overlay":false,"sideloaded_app":false}}}'
# → risk_score 65, recommendation REVIEW, com os fatores e a mensagem para o cliente
```

A demo abre diretamente no navegador (`demo/index.html`), sem servidor.

## Estrutura

```
api/        Contrato OpenAPI 3.1 (versão 1.5.0-sandbox)
core/       Motor de risco, núcleo da API v1, avaliação retrospetiva e simulações (só JDK)
spring/     Camada HTTP em Spring Boot sobre o núcleo
demo/       Demo interativa do Kianda Bank (um único ficheiro HTML)
docs/       Documento do produto, resultados e versões anteriores
scripts/    Testes e avaliação retrospetiva
```

O núcleo não depende do servidor HTTP. O mesmo código passa os testes com o servidor do JDK e corre dentro do Spring Boot.

No núcleo também ficam os pacotes `motor` e `api` da v0.x, com os seus testes, para mostrar a evolução do projeto.

## Limites

- Todos os dados são sintéticos ou fictícios. Nenhum número aqui mede o mundo real.
- As regras do motor são uma política de sandbox, inventada para o banco fictício. Um banco real calibraria as suas.
- As entrevistas de descoberta com vítimas, comerciantes e profissionais de banca ainda estão por fazer.

## Autor

**Josimar João**, Estratégia Digital · Marketing · Produto, Luanda.
Portfólio: [josimarantoniojoao.netlify.app](https://josimarantoniojoao.netlify.app/)

© 2026 Josimar João. Todos os direitos reservados.

---

## English summary

**Confirma** is a product-management portfolio project: an anti-scam layer that Angolan banks would plug into via API. Most bank fraud in Angola is social engineering (fake bank calls, fake app updates, disguised payment requests), so the customer authenticates correctly and still loses the money. Confirma scores each transaction across three pillars (sender, transaction, recipient) and returns an explainable `ALLOW` / `WARN` / `REVIEW` / `UNDETERMINED` recommendation; the bank always makes the final call.

The repo contains the risk engine, a 25-path API (OpenAPI 3.1), an analyst console with four-eyes approvals and an audit log, signed webhooks with a transactional outbox, an in-app "report this payment" flow, protection against false reports, versioned risk policies, shadow mode, and a retrospective evaluation harness that replays a bank's history in time order. All data and banks are fictional and all results come from simulation. Java 21; the core uses only the JDK, and a thin Spring Boot layer serves it over HTTP.
