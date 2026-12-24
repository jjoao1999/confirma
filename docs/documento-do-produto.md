> Documento do produto exportado a 03/12/2026. Tudo o que envolve bancos, contas e clientes é fictício (Kianda Bank e Banco Mulemba).
> Os resultados vêm de ambiente simulado. Este é um projeto de portfólio de Product Management, não um produto em produção.

# Confirma — Documento do produto

Nov 30, 2026 · @Josimar João

## Resumo

O Confirma é uma camada antiburla que os bancos angolanos ligam à sua app através de uma API e de um SDK. Avalia cada operação em milissegundos e só intervém quando há sinais de burla. A maior parte das burlas não ataca a tecnologia do banco: engana o cliente. Por isso o Confirma atua no momento em que o cliente decide.

**Questão central:** como impedir que uma pessoa seja burlada sem que precise de saber que está prestes a ser burlada? A resposta do Confirma: segurança em segundo plano por defeito, fricção só por exceção.

|  |  |
| --- | --- |
| Para quem | Bancos comerciais angolanos (quem paga) e os clientes da app e do Multicaixa Express (quem usa). Modelo B2B2C. |
| Forma | API + SDK móvel + painel do banco + rede de sinais entre bancos |
| Estado | API v1 a funcionar em Java, com 215 testes a passar e avaliada em simulação. Demo pública com o Kianda Bank (fictício), com 13 situações. |
| Objetivo do projeto | Caso prático da transição do Josimar João para Product Manager, construído em público no LinkedIn, do problema ao MVP testado. |
| Princípio | Proteger sem atrapalhar: o cliente legítimo não deve dar pela existência do Confirma. |

## Decisões de 01/12/2026

O Confirma passa a seguir o PRD v1.0 e a Risk Engine Specification v1.0, com quatro ajustes decididos pelo PM.

| # | Decisão | Porquê |
| --- | --- | --- |
| 1 | A linguagem continua a ser Java (não Python/FastAPI, como propunha o PRD) | É a mais pedida pelos bancos angolanos e a API v0.3 já está em Java |
| 2 | A falsa atualização do Multicaixa Express é P0: sinais do telemóvel e alerta em chamada sobem de P1 para P0 | É a burla com maiores perdas na pesquisa (300 mil a 1,3 milhões Kz por vítima) |
| 3 | Regra fixa acima da pontuação: telemóvel comprometido (acesso remoto, ecrã sobreposto ou app fora da loja oficial) → REVIEW, seja qual for a pontuação. Calibrada no mesmo dia (variante B): acesso remoto força sempre REVIEW; ecrã sobreposto ou app fora da loja só quando o destinatário é novo | Com o teto de 35 pontos do pilar de quem envia, esta burla ficaria só em WARN |
| 4 | Voltar a simular com o motor v1.0, com as mesmas sementes (2026 calibração, 7777 teste), e medir também os falsos positivos da especificação (comerciante, salários, telemóvel novo, compra de viatura) | Os resultados da v0.3 deixam de valer para o motor novo |
| 5 | Contratos e códigos da API em inglês, como nos documentos v1.0; mensagens ao cliente em português | Coerência com o PRD; o cliente lê sempre português |
| 6 | Âmbito em fatia fina: motor, API e demo do Kianda Bank primeiro; o Confirma Console vem depois | Uma jornada completa convence mais do que tudo a meio |

**Pressuposto da sandbox (fictício):** para efeitos de construção e teste, assume-se que o jurista do Kianda Bank (banco fictício) autorizou o tratamento de dados previsto na Database Architecture Specification v1.0, incluindo montantes exatos e histórico por conta. Não é uma validação real. Antes de qualquer conversa com um banco real, o modelo de dados é revisto com um jurista, à luz da Lei 22/11 e do sigilo bancário da Lei 14/21.

## O problema

As burlas dominantes em Angola são de engenharia social: alguém faz-se passar pelo banco ou pela EMIS e leva o cliente a dar códigos ou a fazer ele próprio a transferência. A vaga mais grave em novembro de 2026 é a falsa "atualização" do Multicaixa Express, com perdas de 300 mil a 1,3 milhões Kz por vítima.

| # | Burla | Impacto | Relatos |
| --- | --- | --- | --- |
| 1 | Falsa "atualização" / "compras pendentes" do MCX Express | Muito alto | R4, R6, provável R10, 8 comentários |
| 2 | Chamada falsa do banco ou da EMIS | Alto (esvazia a conta) | R1, R11 |
| 3 | Página falsa nas redes sociais ou link por SMS/WhatsApp | Alto | R5 |
| 4 | "Operações por autorizar": pagamento disfarçado de recebimento | Médio (vendedores) | R7, R8 |
| 5 | Fraude no comércio: pagamento antecipado ou pagamento falso | Médio | R9, R12 |
| 6 | "Transferência por engano" | Baixo a médio | R3, R13 |

Fora do âmbito: troca de cartão no Multicaixa (ATM), porque é física e não deixa sinais no canal digital.

**Autenticação não é intenção.** Há duas ameaças diferentes e o produto tem de as distinguir:

|  | Fraude não autorizada | Pagamento autorizado sob engano |
| --- | --- | --- |
| O que acontece | Um terceiro obtém acesso à conta | O titular autoriza porque foi manipulado |
| Pergunta certa | É o titular? | Compreende a operação que está a fazer? |

Mais biometria confirma a identidade, mas não impede uma vítima manipulada de pagar. A maioria das burlas da tabela acima é do segundo tipo.

**O que os dados mostram:**

- A EMIS registou 2.147 queixas em 2021; as do Multicaixa Express passaram de 14 (2020) para 447 (2021), segundo o Expansão.
- Em 2026 a ABANC lançou a campanha nacional "Parar, Confirmar e Proteger": o setor reconhece o problema, mas falta transformar o conselho num gesto dentro da app.
- Há clientes a desativar o MCX Express por medo. A burla custa clientes aos bancos.
- Depois da burla, a queixa é lenta e o dinheiro raramente volta.

**Pesquisa:** 13 relatos públicos no Facebook e 41 comentários, todos anonimizados (R1…R13). Os relatos não foram confirmados com as pessoas; as entrevistas da Descoberta continuam por fazer.

## A solução

O Confirma é um fornecedor do banco, não uma app nova para o cliente. O cliente continua a usar a app em que confia; o banco recebe uma decisão explicada e decide sempre o que fazer. Esta opção (API-first) foi decidida a 28/11/2026, depois de rejeitadas uma app própria (dados de todos sob a nossa responsabilidade, marca desconhecida) e software instalado em cada banco (sem efeito de rede, caro de manter).

| Componente | O que faz | Quem usa |
| --- | --- | --- |
| Motor de risco (API) | Recebe sinais da operação e do telemóvel e devolve uma decisão com motivos | Sistemas do banco |
| SDK móvel | Ecrãs de aviso, "É mesmo o meu banco?", análise de mensagens e denúncia, com a marca do banco | Cliente, dentro da app do banco |
| Painel do banco | Alertas, denúncias, campanhas e métricas; cada banco vê só os seus clientes | Equipa de fraude |
| Rede de sinais | Partilha entre bancos de contas, links e apps denunciados, sem identidades | Todos os bancos aderentes |

**Módulos do MVP**

1. **"É mesmo o meu banco?"** – o cliente confirma se a chamada, SMS ou WhatsApp que recebeu veio mesmo do banco. Despriorizado para fase posterior: os bancos angolanos raramente ligam aos clientes (observação a confirmar com os bancos); o alerta em chamada (módulo 7) cobre melhor a burla por chamada.
2. **Analisar mensagem** – o cliente cola uma mensagem ou link e recebe o risco (baixo, médio, alto) e o porquê.
3. **Avaliação da operação** – antes de cada transferência ou pagamento, o motor decide se a operação passa em silêncio ou leva um aviso.
4. **Denúncia em 1 toque** – o cliente denuncia conta, telemóvel, alcunha, link ou app; alimenta a rede.
5. **Painel do banco** – alertas, casos e campanhas.
6. **Telemóvel comprometido** – deteta acesso remoto, ecrã sobreposto ou app fora da loja oficial. Responde à falsa atualização: não conseguimos impedir o clique, mas conseguimos impedir que o dinheiro saia.

**Uma operação, passo a passo**

1. O cliente carrega em "Transferir" na app do banco.
2. O SDK verifica o telemóvel no próprio aparelho e envia só sim/não (por exemplo, "acesso remoto ativo: não").
3. O banco envia ao Confirma os sinais da operação: beneficiário novo ou conhecido, faixa do montante, percentagem do saldo, canal.
4. O Confirma junta o que sabe da rede (beneficiário denunciado? campanha em curso?) e calcula a decisão.
5. Em menos de 300 ms devolve a decisão, os motivos e a mensagem para o cliente.
6. O banco executa, mostra o aviso ou retém. Se o Confirma não responder a tempo, o banco segue o seu plano de contingência: as operações normais seguem; as críticas (por exemplo, SPTR) nunca são aprovadas automaticamente.

## Enquadramento legal

Nenhuma lei encontrada proíbe o Confirma, mas todas impõem condições. Regra do projeto: nenhum módulo avança sem base legal definida.

| Norma | O que exige | Como o Confirma cumpre |
| --- | --- | --- |
| Lei 22/11, art. 22 | Comunicar dados a terceiros exige consentimento expresso ou notificação à APD | Consentimento do cliente ao ativar a proteção |
| Lei 22/11, art. 23 | Subcontratado: contrato escrito, notificação à APD, sem uso próprio dos dados | Somos prestador de cada banco, com contrato modelo |
| Lei 22/11, art. 24 | Interconexão de dados entre entidades precisa de autorização da APD | A rede só funciona com autorização, idealmente gerida pela ABANC ou EMIS |
| Lei 22/11, art. 15 | Dados sobre suspeitos de ilícitos são sensíveis | A rede partilha sinais de risco, não listas de pessoas suspeitas |
| Lei 14/21, arts. 142–143 | Sigilo bancário, com exceção por autorização do cliente | Nunca recebemos nomes, saldos nem movimentos |
| Aviso BNA 2/22, art. 39 | Bancos devem detetar fraude em tempo real; pode ser terceirizado | É a porta de entrada do Confirma como fornecedor |

**Princípios de desenho:** sinais em vez de identidades; os sinais do telemóvel ficam no telemóvel e só sai sim/não; dados reais alojados em Angola. A demo usa apenas dados fictícios.

**A acompanhar:** a revisão da Lei 22/11 esteve em consulta pública (março–abril de 2025) e ainda não foi aprovada. Tudo tem de ser validado com um jurista e com a APD antes de qualquer piloto.

## Histórico: lógica do motor de risco v0.3

> **Apenas histórico.** Esta secção descreve o motor v0.3, que já não está em uso. A API e a demo usam o motor v1.0, com três pilares (quem envia, a operação e quem recebe) e quatro resultados: ALLOW, WARN, REVIEW e UNDETERMINED.

Cada sinal de burla vale pontos; a soma (máximo 100) dá a decisão. Regras fixas podem subir a decisão, nunca descer. Uma operação normal – beneficiário conhecido, telemóvel habitual, montante normal – soma 0 pontos e passa em silêncio.

**Regras de leitura (relatório v0.2):** os pontos são regras explicáveis, não probabilidades de fraude. Um sinal ausente significa desconhecido, não "não" – o motor v0.3 tratava-o como "não"; o motor v1.0 já o trata como desconhecido. Os pesos só ficam válidos depois de calibrados com resultados históricos autorizados de um banco.

**Sinais e pontos**

| Sinal | Origem | Pontos | Burla que apanha |
| --- | --- | --- | --- |
| Beneficiário confirmado como burla em 2 ou mais bancos | Rede | +50 (substitui os dois abaixo) | Contas-mula |
| Beneficiário denunciado e confirmado | Rede | +40 | Contas-mula |
| Beneficiário denunciado, ainda em análise | Rede | +20 | Contas-mula |
| App de acesso remoto ativa | SDK | +40 | Falsa atualização |
| App fora da loja oficial | SDK | +40 | Falsa atualização |
| Ecrã sobreposto à app | SDK | +30 | Falsa atualização |
| Autorização de pagamento pedida por terceiro | Banco | +25 | "Operações por autorizar" |
| Dispositivo novo (menos de 24 h) | Banco | +20 | Falsa atualização |
| Operação ≥ 80% do saldo | Banco | +20 | Esvaziar a conta |
| Cliente em chamada | SDK | +15 | Chamada falsa |
| Primeira operação depois da adesão | Banco | +15 | Adesão fraudulenta |
| Montante ≥ 3 vezes o habitual | Banco | +15 | Várias |
| Beneficiário novo para o cliente | Banco | +10 | Várias |
| Operação entre 50% e 80% do saldo | Banco | +10 | Esvaziar a conta |
| Campanha ativa no mesmo vetor (só com outro sinal ≥ 20) | Rede | +10 | Vagas de burla |
| Hora atípica (00h–05h) | Banco | +5 | Várias |

Combinações dão bónus de +15: chamada falsa (em chamada + beneficiário novo + montante ≥ 3×) e esvaziar a conta (dispositivo novo + ≥ 80% do saldo + beneficiário novo).

**Decisão (v0.3, histórico)**

| Pontos | Decisão | O que o cliente vê |
| --- | --- | --- |
| 0–29 | PERMITIR | Nada |
| 30–44 | AVISAR | Um aviso ligado ao motivo, sem pausa |
| 45–59 | PAUSAR | Pausa de 60 s e uma pergunta |
| 60–79 | CONFIRMAR | Confirmação noutro canal – em revisão (ver Experiência do cliente) |
| 80–100 | BLOQUEAR | Operação retida |

**Regras fixas**

1. App de acesso remoto ativa durante uma operação de saída → BLOQUEAR.
2. Beneficiário confirmado como burla em 2 ou mais bancos → no mínimo CONFIRMAR.
3. Montante ≥ Kz 50 milhões (SPTR) para beneficiário novo → no mínimo CONFIRMAR.
4. Autorização de pagamento pedida por terceiro a quem o cliente nunca pagou → no mínimo PAUSAR, com a mensagem "isto é um pagamento seu, não um recebimento".

**Mensagens ao cliente (exemplos)**

| Motivo | Mensagem |
| --- | --- |
| Cliente em chamada | Está ao telefone? O seu banco nunca lhe pede para transferir dinheiro durante uma chamada. |
| Beneficiário denunciado | Esta conta foi denunciada por outros clientes como usada em burlas. |
| Autorização por terceiro | Atenção: esta operação tira dinheiro da sua conta. Não é um recebimento. |
| Telemóvel comprometido | Detetámos uma app a controlar o seu telemóvel. Por segurança, a operação foi retida. |
| Esvaziar a conta | Vai transferir quase todo o seu saldo para alguém novo. Confirme que é mesmo isto que quer. |

## Rede de denúncias e privacidade

A rede deixa um banco saber, em tempo real, que uma conta já foi usada em burlas noutro banco – sem nunca partilhar quem é o titular. Contas, telemóveis e alcunhas KWiK chegam como pseudónimos (HMAC-SHA256 com a chave da rede); o montante chega em faixas e em percentagem do saldo, nunca o saldo.

**Ciclo de uma denúncia**

- **Estados:** RECEBIDA → EM\_ANALISE → CONFIRMADA ou REJEITADA.
- **Em análise:** quando 2 ou mais clientes diferentes denunciam o mesmo alvo.
- **Confirmada:** quando a equipa de fraude de um banco a valida.
- **Confirmada em vários bancos:** quando 2 ou mais bancos confirmam o mesmo alvo – o sinal mais forte do motor.
- **Expiração:** 12 meses se não for confirmada.
- **Contestação:** quem foi denunciado por engano pede revisão através do banco.
- **Campanha:** 10 ou mais denúncias do mesmo vetor em 6 horas geram um alerta para todos os bancos.

**Verificação de contacto:** o banco regista cada contacto oficial que faz (canal, cliente pseudónimo, hora). Quando o cliente pergunta "É mesmo o meu banco?", a API procura um registo nos últimos 30 minutos. A resposta é CONFIRMADO\_OFICIAL ou SEM\_REGISTO – nunca diz "é falso", diz "não encontrámos nenhum contacto do seu banco: desligue e ligue para o número oficial".

**Análise de mensagens:** regras simples antes de qualquer IA – link para domínio não oficial, domínio denunciado, pedido de código ou PIN, urgência, pedido de atualização da app, promessa de prémio ou crédito, contacto de apoio não oficial. O texto é analisado e apagado.

## Funcionalidades da API (v1)

**API v1.0 implementada (01/12/2026).** A API Specification v1.0 está implementada em Java sobre o motor v1.0, com contrato OpenAPI 3.1 validado (`confirma-api-v1.0.yaml`) e 44 testes de ponta a ponta a passar – os cenários API-T01 a API-T18, exceto o T13 (webhooks, fase 7). O exemplo TX-000841 da especificação dá exatamente 65 pontos (15/10/40) e REVIEW.

| Endpoint | Scope | Estado |
| --- | --- | --- |
| POST /v1/risk/evaluate | risk:evaluate | Implementado |
| GET /v1/assessments/{id} | risk:read | Implementado |
| GET /v1/recipients/{id}/risk | recipients:read | Implementado |
| POST /v1/transactions/outcomes | transactions:write | Implementado |
| POST /v1/payments/verify | payments:verify | Implementado (livro de pagamentos simulado) |
| POST e GET /v1/fraud/reports | fraud:write | Implementado |
| GET /v1/alerts | alerts:read | Implementado |
| GET /v1/health | – | Implementado |
| /v1/notifications, webhooks, /v1/console | – | Fase seguinte |

**Correções feitas à especificação:** framework Java em vez de FastAPI; bloco `context.device_signals` (in\_call, remote\_access, screen\_overlay, sideloaded\_app – true, false ou null) para a regra P0 da falsa atualização; `context.balance_ratio` (montante / saldo, sem enviar o saldo); nível `MODERATE` em vez de `MEDIUM`; `REVISION_CONFLICT` (409) quando o montante ou o destinatário mudam sem nova revisão.

**Comportamentos garantidos pelos testes:** a instituição vem sempre do token; motor indisponível devolve 503 e nunca ALLOW; só há CREDITED com confirmação bancária; uma denúncia fica UNVERIFIED e duas sobre a mesma conta só a marcam como FLAGGED; o histórico do cliente só muda quando o banco comunica a execução, por isso uma burla travada não torna o burlão "destinatário conhecido".

**API do Console (01/12/2026).** As rotas `/v1/console` estão implementadas e passam 25 testes: visão geral, alertas, perfil e rede do destinatário, casos (abrir, notas, estado, conclusão) e auditoria.

| Função | Pode |
| --- | --- |
| Analista | Consultar, gerir alertas, abrir casos, concluir como Inconclusiva ou Descartada |
| Gestor de risco | Tudo o que o analista faz, confirmar fraude e consultar a auditoria |
| Auditor | Consultar e ver a auditoria; não altera nada |

Regras garantidas pelos testes: uma conclusão exige fundamentação (20 caracteres ou mais); só o gestor confirma fraude (segunda aprovação); um caso encerrado não muda; cada banco só vê os seus dados; cada consulta e alteração fica na auditoria. **Ciclo de feedback:** uma fraude confirmada passa a pontuar nas avaliações seguintes dessa conta, e uma suspeita descartada deixa de pontuar – muda o estado da conta, nunca as regras do motor.

**Passagem para Spring Boot (01/12/2026).** O núcleo da API deixou de depender do servidor HTTP: o mesmo código corre sobre o servidor do JDK (sandbox e testes) e sobre o Spring Boot 3.3 com Java 21, através de um adaptador de poucas linhas. Todos os testes do núcleo continuam a passar depois da mudança. O projeto Spring Boot traz `pom.xml`, Dockerfile e testes de integração com Tomcat; ainda não foi compilado com Maven, porque o ambiente de construção não tem acesso ao repositório Maven – a primeira compilação faz-se no computador do PM.

**Webhooks e notificações (01/12/2026, v1.2).** Implementados e testados (18 testes), o que completa a API Specification v1.0 na sandbox, incluindo o API-T13.

| Peça | Como funciona |
| --- | --- |
| Transactional Outbox (ADR-012) | Cada evento fica registado com a mudança de estado e um worker entrega-o depois; nenhum evento se perde |
| Assinatura | HMAC-SHA256 sobre "timestamp.corpo" no cabeçalho X-Confirma-Signature |
| Reenvios | Espera crescente; após 6 tentativas falhadas o evento fica DEAD, guardado para reenvio manual |
| Lado do banco | Valida a assinatura, rejeita timestamps com mais de 5 minutos e ignora eventos repetidos |
| Eventos | risk.alert.created, recipient.risk.updated, fraud.report.updated, fraud.case.resolved, security.campaign.published, notification.ready |

**Smart Notifications** (`GET /v1/notifications`): o Confirma recomenda o texto e o banco aprova e entrega pelo seu canal autenticado.

- SECURITY\_ALERT para o cliente cujo telemóvel está comprometido.
- PAYMENT\_REQUEST em todos os pedidos de pagamento: "o dinheiro sai da sua conta: não é um recebimento".
- FRAUD\_CAMPAIGN quando chegam 10 denúncias do mesmo tipo em 6 horas – uma só campanha por tipo nesse período, com texto próprio (ex.: "O seu banco e o MCX Express nunca pedem atualizações por notificação ou link").

A tabela seguinte descreve a API v0.3 (em português), mantida como histórico.

O contrato está em OpenAPI 3.1 (versão 0.3.0, validado), em REST/JSON, com termos bancários angolanos: ordenante, beneficiário, canal, montante em AOA, IBAN, KWiK, SPTR.

| Método | Caminho | Para quê | Quem chama |
| --- | --- | --- | --- |
| POST | /v1/avaliacoes | Avaliar uma operação antes de a executar | Banco |
| POST | /v1/decisoes-cliente | Registar o que o cliente fez depois do aviso | Banco |
| POST | /v1/contactos-oficiais | O banco regista uma chamada, SMS ou WhatsApp que fez | Banco |
| POST | /v1/verificacoes-contacto | "É mesmo o meu banco?" | SDK |
| POST | /v1/analises-mensagem | Classificar uma mensagem ou link | SDK |
| POST | /v1/denuncias | Denunciar conta, telemóvel, alcunha, link ou app | SDK / banco |
| GET | /v1/denuncias/{id} | Estado de uma denúncia | SDK / banco |
| POST | /v1/contestacoes | Pedir revisão de uma denúncia feita por engano | Banco |
| GET | /v1/alertas | Alertas e campanhas em curso | Painel |
| GET | /v1/estado | Saúde da API | Monitorização |

**A acrescentar ao contrato (relatório v0.2)**

- Na resposta da avaliação: `expires_at` (a decisão vale só para aquela operação; se o montante ou o beneficiário mudar, avalia-se de novo), `policy_version` e `confidence` (só depois de calibrado com dados reais).
- Novo endpoint de resultados (`/v1/resultados`, equivalente ao *outcomes* do relatório): o banco regista o desfecho de cada operação e a classificação posterior – fraude confirmada, suspeita ou inconclusiva. É o que permite medir e aprender.

**Regras de funcionamento**

- Resposta da avaliação: meta p95 abaixo de 300 ms; o banco espera no máximo 500 ms. Medido localmente: p95 ≈ 3 ms.
- Sem resposta a tempo, o banco segue o seu plano de contingência e o pedido fica registado: operações normais seguem; operações críticas nunca são aprovadas automaticamente.
- O mesmo Idempotency-Key devolve sempre a mesma decisão.
- Segurança em produção: OAuth 2.0 + mTLS. Registos de auditoria guardados 12 meses.
- O Confirma recomenda; quem executa ou retém é sempre o banco.

## Simulação Kianda Bank (fictício)

No conjunto de teste, a v0.3 parou 65,0% das burlas com 4,5% de falsos alarmes, contra 73,3% e 14,2% da v0.2: trocámos 8 pontos de deteção por um terço dos falsos alarmes. Resultados em ambiente simulado.

**Motor v1.0 (01/12/2026), conjunto de teste (semente 7777), em ambiente simulado:** a falsa atualização do MCX Express fica em REVIEW em 87,5% das tentativas, e 96,6% das operações legítimas passam sem o cliente ver nada. Os resultados da v0.3 abaixo ficam só como histórico.

| Grupo (teste) | WARN ou mais | REVIEW |
| --- | --- | --- |
| Burlas (180) | 80,0% | 25,6% |
| Falsa atualização do MCX Express (40) | 97,5% | 87,5% |
| SMS/WhatsApp com link (30) | 93,3% | 20,0% |
| Chamada falsa (45) | 75,6% | 8,9% |
| Operações por autorizar (25) | 72,0% | 4,0% |
| Comércio / pagamento antecipado (25) | 68,0% | 0% |
| Transferência "por engano" (15) | 53,3% | 0% |
| Legítimas normais (5.000) | 3,4% | 0,8% |
| Legítimas atípicas (600) | 6,5% | 0% |

Nos falsos positivos da especificação: comerciante com muitos clientes 0%, nova conta 0%, salários 6%, campanha comercial 10%, telemóvel novo 11% e compra de viatura 12% (era 65%: ver calibração abaixo). Antes da calibração, a **compra de viatura 65% de avisos** – já corrigido. Nenhum caso legítimo atípico chegou a REVIEW. Os 19 cenários de aceitação (TS-001 a TS-009 e a regra P0) passam.

**Calibração da regra P0 (decisão 3):** com a versão estrita (qualquer sinal do telemóvel força REVIEW), 2,0% das operações legítimas iam para REVIEW, por causa de bolhas de chat e apps instaladas fora da loja. Escolhida a variante B: acesso remoto força sempre REVIEW; ecrã sobreposto ou app fora da loja só forçam REVIEW quando o dinheiro vai para alguém novo. Resultado: REVIEW em legítimas de 2,0% para 0,8%, com a falsa atualização de 90,0% para 87,5%.

**Calibração da compra de viatura (01/12/2026):** um montante alto pago a um comerciante estabelecido deixa de contar, por si só, como risco – o perfil de comerciante é o que o Confirma conhece, nunca o que o banco declara no pedido. Avisos na compra de viatura: de 65% para 12% (teste). As burlas ficaram iguais (80,0% com WARN ou mais) e a regra P0 continua a aplicar-se mesmo a comerciantes. Ponto de atenção: um burlão com conta de comerciante verificada escaparia a esta parte – é a validação do perfil que segura a regra.

Os dados continuam a ser fictícios e os cenários de burla foram construídos com os sinais que o motor procura: a deteção está otimista.

**Como foi feito:** 1.000 clientes fictícios do Kianda Bank, 5.000 operações legítimas e 180 tentativas de burla de 6 tipos. Os pesos foram afinados num conjunto (semente 2026) e medidos noutro que o motor nunca viu (semente 7777), para não enganar os números.

| Versão (conjunto de teste) | Burlas paradas | Falsos alarmes (pausa ou mais) | Só aviso |
| --- | --- | --- | --- |
| v0.1 | 73,3% | 17,8% | 0% |
| v0.2 | 73,3% | 14,2% | 0% |
| **v0.3 (escolhida)** | **65,0%** | **4,5%** | 6,2% |

**Por tipo de burla (v0.3, teste)**

| Burla | Tentativas | Intercetadas | Paradas |
| --- | --- | --- | --- |
| SMS/WhatsApp com link ou página falsa | 30 | 96,7% | 90,0% |
| Falsa atualização do MCX Express | 40 | 97,5% | 87,5% |
| Chamada falsa do banco/EMIS | 45 | 84,4% | 64,4% |
| "Transferência por engano" | 15 | 80,0% | 53,3% |
| "Operações por autorizar" | 25 | 88,0% | 48,0% |
| Comércio / pagamento antecipado | 25 | 56,0% | 24,0% |

"Intercetada" = o cliente viu pelo menos um aviso; "parada" = pausa ou mais forte. Das operações legítimas, 89,3% passaram sem o cliente ver nada.

**Limite honesto:** os cenários de burla foram construídos com os sinais que o motor procura, por isso a deteção está otimista. Só dados reais de um banco piloto dirão o valor verdadeiro.

**Demo:** [demo/index.html](../demo/index.html) – 13 situações clicáveis. O motor da demo é uma cópia em JavaScript do motor da API v1; o bloqueio das transferências (S13) é uma proposta que ainda só existe na demo.

## Experiência do cliente: modelo sem fricção (em revisão)

Decisão em discussão a 30/11/2026: o Confirma deve proteger sem atrapalhar. O dinheiro é do cliente, as apps bancárias já são instáveis, e nenhum banco aceita uma ferramenta que atrasa transferências. A fricção vai para o burlão; o cliente legítimo fica em silêncio.

**Porque mudar:** a decisão CONFIRMAR (confirmação noutro canal) depende de um call center 24 horas por dia, que os bancos angolanos não têm. Alternativas como reter a transferência algumas horas ou limites noturnos protegem, mas criam demasiada fricção.

**Proposta: 3 decisões em vez de 5**

| Decisão | Quando | O que o cliente vê |
| --- | --- | --- |
| PERMITIR | Quase tudo; beneficiários e telemóveis conhecidos nunca são tocados | Nada |
| AVISAR | Sinais de risco | Um ecrã, um toque: "Conhece esta pessoa? Sim, continuar" |
| BLOQUEAR | Só sinais inequívocos: acesso remoto ativo, conta confirmada como burla em 2 bancos | Operação retida com explicação |

O relatório v0.2 propõe 4 níveis que encaixam nestas decisões: **Continuar** (PERMITIR), **Contextualizar** (melhorar a informação no ecrã que já existe, sem cliques a mais), **Verificar** (AVISAR, quando vários sinais convergem) e **Proteger** (BLOQUEAR ou revisão pelo banco, se for legal e operacionalmente possível).

**Exemplo de Contextualizar – "Operações por autorizar":** em vez de "35.700 Kz – Deseja autorizar? \[Autorizar\]", o ecrã mostra "Vai pagar −35.700 Kz. O dinheiro sai da sua conta. \[Pagar 35.700 Kz\]". Fica claro que é um pagamento, sem acrescentar nenhum clique. Para comerciantes, o ecrã mostra o estado oficial do pagamento (pendente, concluído ou revertido) em vez de depender de uma fotografia do comprovativo.

**Mudar o alvo: proteger onde o dinheiro chega**

- **Contas-mula:** o banco que recebe vê uma conta a receber de muitas pessoas novas e a levantar logo, e congela essa conta – não a da vítima. Invisível para clientes legítimos.
- **Botão "Fui burlado":** a denúncia corre na rede em minutos e o banco que recebeu tenta congelar o dinheiro antes do levantamento.
- **Acesso remoto:** a app não deixa transferir enquanto houver controlo remoto ativo. Só quem está a ser burlado dá por isso.
- **Antes do pagamento:** "Analisar mensagem" e "É mesmo o meu banco?" ficam disponíveis, mas só se usam quando o cliente quer.
- **Nome do beneficiário:** segundo os relatos, a EMIS já o mostra desde novembro de 2026 (por confirmar com fonte independente); se for assim, o Confirma não repete o que existe.
- **Falha aberta:** se o Confirma falhar ou demorar, as operações normais seguem e o Confirma nunca é a causa de uma operação falhada. As operações críticas seguem o plano de contingência do banco e nunca são aprovadas automaticamente.

**Orçamento de fricção (metas de trabalho da simulação; as metas reais fixam-se com dados de um banco)**

- ≥ 97% das operações legítimas sem o cliente ver nada.
- ≤ 0,5% de operações legítimas bloqueadas.
- Menos de 50 ms acrescentados a cada operação.
- Taxa de transferências concluídas sem descida.

**Custo assumido:** a percentagem de burlas paradas no momento vai descer abaixo dos 65% atuais. Em troca entram duas métricas novas: dinheiro recuperado (congelamento de contas-mula) e burlas evitadas antes da transferência.

**Pergunta em aberto:** aprovar este modelo e recalibrar o motor na simulação.

## Alerta em chamada (módulo 7, proposta de 01/12/2026)

O Confirma avisa o cliente logo que ele abre a app do banco durante uma chamada, antes de qualquer transferência. É o momento em que o burlão guia a vítima; quem não está ao telefone nunca vê nada. Ideia de Josimar João, a validar nas conversas da Descoberta.

**Quem mostra o alerta é o SDK, não a API.** O telemóvel sabe que está em chamada e mostra o aviso sozinho:

- sem espera, porque não há pedido ao servidor;
- funciona mesmo que a API ou a rede falhem;
- o número de quem liga nunca é lido nem sai do telemóvel; à API só chega "em chamada: sim", e apenas se houver transferência (Lei 22/11).

**Três alertas, do mais leve ao mais forte**

| # | Momento | Alerta | Fricção |
| --- | --- | --- | --- |
| 1 | Abre a app durante uma chamada | Faixa discreta: "Está ao telefone? O banco nunca lhe pede códigos nem transferências por chamada." | Nenhuma, não bloqueia |
| 2 | Entra em Transferir ou "Operações por autorizar" | Cartão com o botão "É mesmo o meu banco? Verificar" | Um toque para fechar |
| 3 | Confirma uma transferência para um beneficiário novo | Aviso de um toque (o AVISAR do motor) | Um toque |

**Regras para não irritar**

- No máximo 3 alertas por chamada.
- O botão "Estou a falar com alguém que conheço" silencia os alertas até ao fim dessa chamada.
- Todos os alertas incluem: "Se alguém lhe disse para ignorar este aviso, é burla." O burlão costuma preparar a vítima para ignorar avisos.

**Cuidados técnicos (a validar em aparelhos reais)**

- Android e iOS permitem saber se há uma chamada ativa sem ler o número. No Android pode ser preciso pedir uma permissão ao cliente.
- Chamadas de WhatsApp, muito usadas pelos burlões: em princípio também se detetam, mas tem de ser testado antes de o prometer a um banco.

**Como medir**

| Métrica | O que mostra |
| --- | --- |
| % de alertas que levam a cancelar ou a carregar em "Verificar" | O alerta trava burlas |
| % de alertas fechados com "Estou a falar com alguém que conheço" | Quanto incomoda clientes legítimos |
| % de sessões da app com algum alerta | Orçamento de fricção |

**Próximo passo:** acrescentar o cenário "cliente abre a app durante uma chamada" à demo do Kianda Bank (fictício) e à simulação.

## Arquitetura técnica e stack

O banco fala com a API; a app do cliente só fala diretamente com o Confirma para "É mesmo o meu banco?" e "Analisar mensagem".

```mermaid
flowchart LR
  App["App do banco + SDK"] -->|operação + sinais do telemóvel| Banco["Backend do banco"]
  Banco -->|"POST /v1/risk/evaluate"| API["Confirma API"]
  API --> Motor["Motor de risco"]
  API --> Rede["Rede de destinatários e denúncias"]
  API -->|webhooks assinados| Banco
  Console["Console do analista"] --> API
  App -.->|"É mesmo o meu banco?"| API
```

O motor de risco não depende do servidor HTTP, por isso a passagem para Spring Boot não mexe na lógica.

| Peça | Escolha atual | Em produção |
| --- | --- | --- |
| Linguagem | Java (a mais pedida pela banca angolana) | Java |
| Servidor | HTTP do próprio JDK (o Maven estava bloqueado no ambiente de construção) | Spring Boot |
| Dados | Em memória | Base de dados alojada em Angola |
| Autenticação | Token de demonstração por banco | OAuth 2.0 + mTLS |
| Contrato | OpenAPI 3.1 v0.3.0 | Mesmo contrato, versionado em /v1 |
| Testes | 14 testes do motor + 28 de ponta a ponta | + testes de carga e de segurança |
| Demo | Página web com o motor portado para JavaScript | — |

### Technical Architecture Specification v1.0 (01/12/2026)

A arquitetura de referência é um monólito modular, com bases de dados separadas para o Kianda Bank (fictício) e o Confirma, regras de risco independentes do framework, Transactional Outbox para eventos e isolamento por instituição (PostgreSQL RLS). A especificação foi aceite com quatro correções.

**Stack em Java (corrige o ADR-002 e os §04, §07 e §27)**

| Proposto na especificação | Decisão (Java) |
| --- | --- |
| Python + FastAPI | Java + Spring Boot |
| Pydantic | Bean Validation (Jakarta) |
| SQLAlchemy | Spring Data JPA |
| Alembic | Flyway |
| Pytest / HTTPX | JUnit 5 / REST Assured |
| pyproject.toml | Maven |
| PostgreSQL, Testcontainers, Keycloak, OpenTelemetry, Docker | Sem alteração |

**Architecture Decision Records**

| ADR | Decisão | Estado |
| --- | --- | --- |
| ADR-001 | Monólito modular | Aceite |
| ADR-002 | Java + Spring Boot (não Python/FastAPI) | Aceite; projeto Spring Boot 3.3 criado (01/12/2026) |
| ADR-003 | PostgreSQL | Aceite |
| ADR-004 | Next.js no Console | Aceite, fase posterior |
| ADR-005 | React Native + Expo no Kianda | Aceite, fase posterior (a demo atual é web) |
| ADR-006 | Motor de regras antes de ML | Aceite, implementado |
| ADR-007 | Bases independentes (Kianda / Confirma) | Aceite, respeitado na API |
| ADR-008 | OAuth 2.0 | Aceite; na sandbox, tokens estáticos com scopes |
| ADR-009 | RLS multi-tenant | Aceite; na API em memória, isolamento por instituição testado |
| ADR-010 | Docker | Aceite |
| ADR-011 | PostgreSQL para redes | Aceite |
| ADR-012 | Transactional Outbox | Aceite, por implementar |
| ADR-013 | Dados sintéticos | Aceite |
| ADR-014 | Repositório Kianda independente | Aceite |
| ADR-015 | Fornecedor OIDC (Keycloak) | Aceite, fase posterior |

**Outras correções**

- §09 Regras do motor: a tabela v0.1 passa a incluir os sinais do telemóvel, o cliente em chamada e a regra P0 da falsa atualização (variante B), como implementado no motor v1.0.
- §28 Cenário S05 (falsa atualização): o resultado esperado passa de "SECURITY ALERT" para REVIEW, com alerta de segurança gerado para o banco (DEVICE\_COMPROMISE).
- §35 Estado: motor v1.0 e API v1.0 implementados em Java e testados (19 + 44 testes); falta o resto da arquitetura.

**Âmbito:** a arquitetura completa (8 serviços em Docker, 12 semanas) fica documentada como visão. Para o portefólio, constrói-se a fatia fina: motor, API e demo do Kianda Bank com os cenários da Sandbox.

## Processo de construção e estado atual

O Confirma segue as 10 etapas de um Product Builder; cada uma tem um artefacto e um critério de validação. O código, feito com IA, avançou em paralelo; o que falta é a validação com pessoas. Cada etapa vira um post da série no LinkedIn.

| # | Etapa | Critério para avançar | Estado a 30/11/2026 |
| --- | --- | --- | --- |
| 1 | Descoberta do problema | Padrões em ≥ 70% das entrevistas | Pesquisa secundária feita (13 relatos); entrevistas por fazer |
| 2 | Definição (PRD, North Star, RICE) | Âmbito aceite por 1–2 pessoas de banca | Por fazer |
| 3 | Validação legal e de dados | Base legal para cada dado | Enquadramento e mapa de dados feitos; falta jurista e APD |
| 4 | Prototipação da experiência | 5 utilizadores completam os fluxos sem ajuda | Demo Kianda Bank feita; testes com pessoas por fazer |
| 5 | Prototipação da API | Um técnico de banco percebe a integração só pela documentação | OpenAPI 3.1 v0.3.0 feito; revisão externa por fazer |
| 6 | Arquitetura e segurança (STRIDE, OWASP) | Nenhum risco alto sem mitigação | Por fazer |
| 7 | Construção do MVP com IA | Critérios de aceitação passam | API v0.3 em Java, 42 testes a passar |
| 8 | Testes e qualidade | Deteção e falsos alarmes dentro das metas | Simulação feita: metas da simulação cumpridas (≥ 60% paradas, ≤ 5% falsos alarmes); não são promessas a um banco |
| 9 | Validação com o mercado | 1 banco aceita conversa de piloto | Por fazer |
| 10 | Medição e iteração | Decisão documentada: continuar, ajustar ou parar | Por fazer |

**Decisões já tomadas:** nome Confirma; API-first (28/11); Java como linguagem, por ser a mais pedida pela banca; Kianda Bank e Banco Mulemba como bancos fictícios; troca de cartão no ATM fora do âmbito (30/11); módulo 6 acrescentado para a falsa atualização (30/11); v0.3 do motor escolhida na calibração (30/11).

**Regra:** se um critério falhar, volta-se à etapa anterior e documenta-se o porquê – também é conteúdo para a série.

## Ponte para um piloto com banco real (v1.3, 02/12/2026)

A pergunta de um banco antes de ligar o Confirma é simples: "funciona com os nossos dados, sem tocar nos nossos clientes, e quem controla as regras?". A v1.3 responde com quatro peças.

**1. Avaliação retrospetiva.** O banco exporta 30 a 90 dias de operações pseudonimizadas e as denúncias que recebeu depois. O Confirma reproduz tudo por ordem cronológica, como se já estivesse ligado: só sabe o que já tinha acontecido em cada instante, e os rótulos (burla ou legítima) servem apenas para medir. Os primeiros 15 dias só alimentam o histórico (arranque a frio). Testado com uma exportação sintética do Kianda Bank (fictício): 45 dias, 400 clientes, 16 contas-mula.

| Em ambiente simulado (sementes 2026 / 7777) | Resultado |
| --- | --- |
| Burlas com aviso ou revisão | 63,6% / 59,5% |
| Burlas em revisão | 20,8% / 23,0% |
| Falsa atualização do Multicaixa Express em revisão | 75,0% / 84,2% |
| Legítimas com aviso (fricção) | 2,1% / 1,4% |
| Precisão da revisão | 30,2% / 34,7% |
| Burlas de comércio detetadas | 0% / 0% |

Três aprendizagens:

- **A denúncia que chega amanhã não protege a vítima de hoje.** As contas-mula atuam num só dia e as denúncias chegam 2 a 48 horas depois, por isso a rede quase não ajuda as vítimas seguintes. No cenário "e se" com denúncias a chegar 15 minutos depois (ex.: botão Denunciar na app), a revisão da 4.ª vítima em diante sobe de 31% para 41% (semente 2026) e de 27% para 35% (7777). Velocidade da denúncia passa a ser um requisito de produto.
- **A burla de comércio não se vê na operação.** Quem paga a um falso vendedor faz tudo como numa compra normal. Esta burla precisa de outra resposta (verificação do vendedor, educação), não de mais regras.
- **Os números da simulação v1.0 eram otimistas.** Com histórico construído a partir das operações, e não dado pronto, a deteção baixa de 80% para cerca de 60%. É o número mais honesto que temos até haver dados reais.

**2. Modo sombra.** Com o cabeçalho `X-Confirma-Mode: SHADOW`, o banco envia tráfego real e o Confirma avalia e regista, mas não cria alertas, não envia notificações e não devolve mensagem ao cliente. É o primeiro passo de um piloto: medir sem risco para a experiência do cliente.

**3. Métricas operacionais.** `GET /v1/console/metrics` calcula deteção, recall e precisão da revisão, falsos alarmes, fricção e latência a partir da classificação que o banco comunica em cada resultado (CONFIRMED, SUSPECTED, LEGITIMATE, INCONCLUSIVE). Com menos de 30 burlas classificadas, o painel avisa que as taxas ainda não são estáveis, em vez de inventar uma.

**4. Governança da política de risco.** Limiares, pesos, variante do dispositivo e isenção de comerciante passam a ser uma política versionada por banco. O analista propõe com justificação e vê o impacto antes (reavaliação das operações já recebidas). Só um gestor de risco que não fez a proposta aprova (quatro olhos). A nova versão vale só para avaliações novas, e tudo fica na auditoria. Duas regras ficam fora de qualquer política: acesso remoto vai sempre a revisão, e um incidente confirmado nunca passa em silêncio.

Código: pacote `ao.confirma.retro`, `Policy`, contrato 1.3.0-sandbox (24 caminhos, validado), 35 novos testes (`TestesPilotoBanco`); todos os 186 testes passam.

## Botão "Denunciar" na app (v1.4, 02/12/2026)

A retrospetiva mostrou que a rede chega tarde: as contas-mula atuam num dia e as denúncias chegam no dia seguinte. A v1.4 põe a denúncia ao lado da própria operação, dentro da app do banco.

**Como funciona.** A cliente abre os movimentos, toca em "Denunciar esta operação" e escolhe o que aconteceu. O banco envia ao Confirma só o identificador da avaliação e o tipo de burla (`POST /v1/fraud/reports/in-app`). A conta denunciada vem da operação e nunca é escrita pela cliente, por isso ninguém denuncia uma conta qualquer por vingança. A denúncia fica "não verificada", e a cliente recebe uma notificação com os próximos passos e um lembrete para nunca partilhar códigos.

**Decisão de produto: uma denúncia sozinha não leva a revisão.** Criámos o fator LINKED\_APP\_REPORT (denúncia na app, ligada a um pagamento real, nas últimas 72 horas). Está desligado na política base e só entra por uma política aprovada pelo gestor de risco. Vale no máximo 15 pontos e nunca conta contra comerciantes nem contas arquivadas.

**O que a retrospetiva mostrou (em ambiente simulado, com 40 denúncias falsas incluídas):**

| Cenário | Burlas com aviso | Burlas em revisão | Fricção nas legítimas |
| --- | --- | --- | --- |
| Hoje: sem botão (sementes 2026 / 7777) | 63,6% / 59,5% | 20,8% / 23,0% | 2,2% / 1,9% |
| Botão usado em todas as denúncias, regra atual | 67,5% / 66,2% | 24,7% / 25,7% | 2,2% / 2,0% |
| Botão usado em todas as denúncias + política 1.1 (peso 10) | 74,0% / 71,6% | 29,9% / 27,0% | 2,2% / 2,0% |

- Só o botão, com metade dos clientes a usá-lo, quase não muda nada. A corroboração precisa de duas denúncias rápidas na mesma conta. **A adoção é a métrica que decide**, e o painel passa a medir o tempo até à denúncia por canal.
- Com a política 1.1, as burlas com aviso sobem 10 a 12 pontos sem fricção adicional mensurável.
- **Risco descoberto:** na semente 7777, duas denúncias falsas sobre uma conta popular corroboram-se e avisam 24 operações legítimas, já na regra atual. Fica como trabalho seguinte: um alerta para o analista quando uma conta com muitos clientes habituais é denunciada, e arquivar depressa quando não é burla.

Na demo, o cenário S12 mostra o fluxo completo e a vítima seguinte: 20 pontos (sem aviso) sem a denúncia, 30 pontos (aviso) com ela.

Código: `POST /v1/fraud/reports/in-app`, fator LINKED\_APP\_REPORT, `report_delay` nas métricas, contrato 1.4.0-sandbox (25 caminhos, validado), 202 testes a passar.

## Proteção contra denúncias falsas (v1.5, 02/12/2026)

**O problema.** Na retrospetiva, as denúncias falsas que causavam avisos indevidos caíam todas em comerciantes registados: compradores insatisfeitos ("comprei e não recebi") sobre lojas que recebem de dezenas de clientes. Duas denúncias bastavam para a loja ficar marcada, e cada cliente seguinte recebia um aviso.

**A decisão.** Uma conta com relação estabelecida não é marcada só por denúncias. Conta estabelecida é um comerciante registado, ou uma conta com 8 ou mais pagadores habituais e pagamentos executados há 14 dias ou mais. Nessas contas, as denúncias ficam "à espera do analista" e o Console recebe um alerta, um por conta. O analista abre um caso: se o gestor confirmar fraude, as denúncias passam a corroboradas e a conta fica com incidente confirmado; se arquivar, as denúncias deixam de contar e o alerta fecha. As contas novas, que é onde estão as contas-mula, continuam a ser marcadas com duas denúncias.

| Em ambiente simulado (sementes 2026 / 7777) | Sem proteção | Com proteção |
| --- | --- | --- |
| Burlas com aviso | 63,6% / 59,5% | 63,6% / 59,5% |
| Fricção nas legítimas | 2,2% / 1,9% | 2,1% / 1,4% |
| Legítimas avisadas por causa de denúncias | 5 / 24 | 0 / 0 |
| Contas enviadas ao analista em 30 dias | — | 4 / 5 |

Com o botão Denunciar e a política 1.1, o resultado combinado fica em 74,0% / 71,6% de burlas com aviso, com 2,1% / 1,4% de fricção e nenhuma operação legítima avisada por causa de denúncias.

**O limite, dito com clareza.** As contas-mula desta simulação são todas novas. Uma conta-mula "envelhecida", com pagadores habituais, só seria travada depois de o analista decidir. A proteção troca velocidade por justiça nessas contas, e o alerta existe para encurtar esse tempo. É uma das perguntas para as entrevistas com profissionais de banca: com que frequência os burlões usam contas antigas?

Código: alerta REPORTS\_ON\_ESTABLISHED\_ACCOUNT, estados PENDING\_ANALYST\_REVIEW e DISMISSED nas denúncias, contrato 1.5.0-sandbox, 211 testes a passar.

## Contas-mula antigas: o teste que disse "ainda não" (v1.6, 02/12/2026)

**A hipótese.** Nas entrevistas fictícias, um analista de fraude disse que muitas contas recetoras são antigas: alugadas, ou paradas durante meses e depois reativadas. Se for verdade, a proteção da v1.5 deixa essas contas escapar.

**O teste.** A exportação sintética ganhou 6 contas-mula antigas e 6 vendedores sazonais legítimos com o mesmo padrão (receberam de 8 a 12 pessoas no início, ficaram parados 30 dias ou mais e voltaram a receber). Os vendedores sazonais têm duas denúncias falsas cada. Criámos uma regra, "conta reativada", que tira a proteção a uma conta que volta a receber depois de 30 dias ou mais parada.

| Em ambiente simulado (sementes 2026 / 7777) | Contas-mula novas | Contas-mula antigas | Vendedores sazonais com aviso |
| --- | --- | --- | --- |
| v1.5, sem botão | 63,6% / 59,5% | 61,8% / 64,7% | 0% / 0% |
| Botão + política 1.1 | 74,0% / 71,6% | 61,8% / 64,7% | 0% / 0% |
| Botão + política 1.1 + conta reativada | 74,0% / 71,6% | 64,7% / 64,7% | 10,3% / 8,0% |

**O que aprendemos.**

- As contas antigas não escapam ao motor. Os sinais que travam a burla estão do lado da vítima (chamada em curso, telemóvel comprometido, valor fora do habitual), não do lado de quem recebe.
- O que as contas antigas perdem é o ganho do botão Denunciar, porque a proteção segura as denúncias.
- A regra "conta reativada" recupera 0 a 3 pontos e custa 2 a 3 avisos a vendedores legítimos.

**A decisão.** A regra fica implementada e testada, mas desligada, até haver dados reais sobre contas antigas. Uma regra que não mostra ganho não entra em produção só porque faz sentido no papel. A amostra é pequena (6 contas antigas por semente), e esta é a primeira pergunta para as entrevistas reais com profissionais de banca.

Nota: com as contas antigas incluídas, a deteção geral da retrospetiva passa a 63,1% / 61,1% sem botão. Os números das secções anteriores foram medidos antes desta mudança e continuam válidos para a exportação dessa altura. 215 testes a passar.

## Próximos passos, riscos e limites

**Próximos passos**

- [ ] Decidir o modelo sem fricção (3 decisões, contas-mula, falha aberta) e recalibrar o motor na simulação
- [ ] Atualizar API, contrato OpenAPI, testes e demo do Kianda Bank com o novo modelo
- [ ] Entrevistas com 5 vítimas e 5 comerciantes (o que gerou confiança, que operação pensavam fazer, como verificam pagamentos)
- [ ] Conversas com 3 profissionais da banca (sinais disponíveis antes da liquidação, contas-mula, se os bancos ligam aos clientes, falsos positivos e partilha de dados)
- [ ] Rever o enquadramento legal com um jurista
- [x] Migrar a API para Spring Boot
- [ ] Melhorar a deteção de "Operações por autorizar" e de fraude no comércio (as mais fracas na simulação)

**Sequência até um piloto (relatório v0.2)**

1. Inventário de dados com uma instituição.
2. Testes de compreensão da interface (por exemplo, o ecrã "Vai pagar").
3. Avaliação retrospetiva com dados autorizados e rotulados.
4. *Shadow mode*: o Confirma avalia operações reais sem intervir.
5. Piloto limitado, com monitorização e possibilidade de reversão.

Critério de avanço: benefício líquido demonstrado, limites de falsos positivos e abandono acordados com o banco, e viabilidade técnica e legal. Se os sinais não forem fiáveis, reduz-se o âmbito.

**Riscos**

| Risco | Mitigação |
| --- | --- |
| A APD não autoriza a interconexão entre bancos | Rede gerida por entidade do setor (ABANC ou EMIS); partilha só de sinais |
| Bancos recusam qualquer fricção | Modelo sem fricção e orçamento de fricção medido |
| Os resultados reais ficam abaixo da simulação | Piloto em sombra: o Confirma avalia sem agir e compara com as burlas reais |
| A falsa atualização acontece na app do MCX Express, que é da EMIS | A EMIS teria de integrar o SDK; até lá, proteção nas apps dos bancos |

**Limites atuais**

- Dados 100% fictícios; nenhum dado real de clientes.
- Armazenamento em memória e autenticação por token simples (em produção: base de dados, OAuth 2.0 + mTLS, alojamento em Angola).
- O passo a passo da falsa atualização ainda não está confirmado com vítimas.
- Kianda Bank e Banco Mulemba são fictícios; nenhum banco real está envolvido.

## Fontes

- Confirma – Lógica de produto e prevenção de burlas bancárias em Angola, relatório de estudo v0.2, Josimar João, 30/11/2026 (documento de estudo; hipóteses ainda não validadas com instituições financeiras).
- Confirma – Principais burlas bancárias em Angola, 30/11/2026 (13 relatos públicos e 41 comentários, anonimizados).
- Confirma – Projeto Anti-Burla, documento de construção (Plano, API – Lógica, Simulação Kianda Bank): (documento interno, não publicado).
- Demo: [demo/index.html](../demo/index.html).

**Documentos v1.0 (01/12/2026), de Josimar João:**

- Confirma – Actualização de produto, Relatório v0.3 (Engine, API e Console; Recipient Intelligence).
- Confirma – Product Requirements Document v1.0 (requisitos ENG, CON e KB; regras de negócio RN-001 a RN-016).
- Confirma – Risk Engine Specification v1.0 (três pilares, ALLOW / WARN / REVIEW / UNDETERMINED, cenários TS-001 a TS-014).
- Confirma – Database Architecture Specification v1.0 (PostgreSQL multi-tenant, Row-Level Security).
