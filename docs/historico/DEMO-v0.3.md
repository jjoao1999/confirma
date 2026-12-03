# Demo da API Confirma — Kianda Bank (fictício)

Saída real de `./demo.sh` com a API v0.3 a correr (30/11/2026). Todos os bancos, contas e clientes são fictícios.

Tempo de resposta medido em 200 avaliações locais: p50 ≈ 1 ms, p95 ≈ 3 ms (meta do contrato: p95 abaixo de 300 ms; num servidor real, com rede, será mais).

```text

### 1. A API está a funcionar?

{
    "versao": "0.3.0",
    "estado": "OK"
}

### 2. Um cliente recebe uma chamada de alguém que diz ser do Kianda Bank. Pergunta na app: é mesmo o meu banco?

{
    "resultado": "SEM_REGISTO",
    "mensagem_cliente": "Não encontrámos nenhum contacto do seu banco. Desligue e ligue para o número oficial."
}

### 3. O mesmo cliente recebe uma notificação a pedir para atualizar o Multicaixa Express

{
    "risco": "ALTO",
    "motivos": [
        "LINK_NAO_OFICIAL",
        "URGENCIA",
        "PEDIDO_ATUALIZACAO_APP"
    ],
    "mensagem_cliente": "O Multicaixa Express e o seu banco nunca pedem atualização por mensagem. Atualize só na Play Store ou na App Store."
}

### 4. Noutro banco (Banco Mulemba, fictício), a equipa de fraude confirma uma conta usada em burlas

{
    "denuncia_id": "den_1",
    "estado": "CONFIRMADA",
    "criada_em": "2026-11-30T14:10:58.377087561Z",
    "expira_em": null
}

### 5. O cliente do Kianda Bank, ao telefone, tenta transferir 80% do saldo para essa conta

{
    "avaliacao_id": "av_1",
    "decisao": "BLOQUEAR",
    "pontuacao": 100,
    "motivos": [
        {
            "codigo": "BENEFICIARIO_NOVO",
            "pontos": 10
        },
        {
            "codigo": "BENEFICIARIO_CONFIRMADO",
            "pontos": 40
        },
        {
            "codigo": "CLIENTE_EM_CHAMADA",
            "pontos": 15
        },
        {
            "codigo": "PERCENTAGEM_SALDO_ALTA",
            "pontos": 20
        },
        {
            "codigo": "MONTANTE_ACIMA_HABITUAL",
            "pontos": 15
        },
        {
            "codigo": "PADRAO_CHAMADA_FALSA",
            "pontos": 15
        }
    ],
    "regra_fixa_aplicada": null,
    "mensagem_cliente": "Está ao telefone? O seu banco nunca lhe pede para transferir dinheiro durante uma chamada.",
    "pausa_segundos": null,
    "versao_modelo": "regras-v0.3"
}

### 6. O cliente cancela a operação (registo para as métricas)

HTTP 204

### 7. Outro cliente instalou a falsa atualização: uma app de acesso remoto está a controlar o telemóvel

{
    "avaliacao_id": "av_2",
    "decisao": "BLOQUEAR",
    "pontuacao": 100,
    "motivos": [
        {
            "codigo": "BENEFICIARIO_NOVO",
            "pontos": 10
        },
        {
            "codigo": "PERCENTAGEM_SALDO_ALTA",
            "pontos": 20
        },
        {
            "codigo": "MONTANTE_ACIMA_HABITUAL",
            "pontos": 15
        },
        {
            "codigo": "ACESSO_REMOTO_ATIVO",
            "pontos": 40
        },
        {
            "codigo": "ECRA_SOBREPOSTO",
            "pontos": 30
        },
        {
            "codigo": "HORA_ATIPICA",
            "pontos": 5
        }
    ],
    "regra_fixa_aplicada": null,
    "mensagem_cliente": "Detetámos uma app a controlar o seu telemóvel. Por segurança, a operação foi retida.",
    "pausa_segundos": null,
    "versao_modelo": "regras-v0.3"
}

### 8. Uma operação normal do dia a dia (não deve incomodar)

{
    "avaliacao_id": "av_3",
    "decisao": "PERMITIR",
    "pontuacao": 0,
    "motivos": [],
    "regra_fixa_aplicada": null,
    "mensagem_cliente": null,
    "pausa_segundos": null,
    "versao_modelo": "regras-v0.3"
}
```
