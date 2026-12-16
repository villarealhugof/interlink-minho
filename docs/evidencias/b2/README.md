
# Evidências de implementação — COMP03 / B2

Responsável: Miguel Gomes — Grupo 07
Data de validação: 11/12/2026

## Implementação

COMP03/B2 recebe MSG02 e produz MSG03, pesquisando
alternativas diretas e com transbordos até ao limite
maxTransbordos indicado no pedido.

A implementação preserva o envelope das mensagens,
suporta horários GTFS superiores a 24 horas e
assegura o tratamento de reentregas.

A avaliação e classificação dos transbordos permanecem
sob responsabilidade de COMP04/B3 e COMP05/B4.

## Integração Kafka

- Entrada: analise.servicos-ativos
- Saída: analise.alternativas-candidatas
- Chave Kafka: analysisId
- Sequência de entrada: 2
- Sequência de saída: 3

A integração real B1 -> B2 -> B3 foi validada com
Apache Kafka 3.9.1 e Apache Camel 4.10.2.

O teste utiliza o repositório de estado em memória
e simula o registo da conclusão de B1 no contrato
comum de persistência.

## Caso de referência: 186 -> 16

- Data de análise: 2026-06-15
- Intervalo: 08:00:00–09:00:00
- Alternativa direta: 14_1
- Alternativa composta: 14_1 -> 96_5
- Transbordo: paragem 275
- Intervalo disponível: 900 segundos
- Intervalo mínimo: 120 segundos

## Incremento 2 — Captura de 19/10/2026

Oferta: TUB-2026-v1-amostra-20261019

Captura: dados/realtime/trip_updates (2).pb

Instante: 2026-10-19T16:27:08Z

A oferta utiliza uma extensão de calendário documentada
para efeitos de teste. A captura operacional é histórica.

### Cenário RT01

- Origem: 1423
- Destino: 1829
- Primeira viagem: 19_79
- Segunda viagem: 87_534
- Paragem de transbordo: 275
- Sequência de chegada: 12
- Sequência de partida: 11
- Partida da origem: 17:28:00
- Chegada ao destino: 17:39:37
- Chegada planeada ao transbordo: 17:29:18
- Partida planeada do transbordo: 17:37:50
- Chegada prevista: 17:30:09
- Partida prevista: 17:40:13
- Intervalo planeado: 512 s
- Intervalo previsto: 604 s
- Classificação esperada em B4: VIAVEL

### Cenário RT03

- Origem: 12
- Destino: 15
- Primeira viagem: 85_27
- Segunda viagem: 90_260
- Paragem de transbordo: 275
- Sequência de chegada: 19
- Sequência de partida: 22
- Partida da origem: 17:33:24
- Chegada ao destino: 17:41:27
- Chegada planeada ao transbordo: 17:35:42
- Partida planeada do transbordo: 17:39:09
- Chegada prevista: 18:00:26
- Partida prevista: 17:46:33
- Intervalo planeado: 207 s
- Intervalo previsto: -833 s
- Classificação esperada em B4: INVIAVEL

Ambos os pares foram encontrados e validados
automaticamente pelos testes de B2.

## Resultados dos testes

| Teste | Aprovados |
|---|---:|
| PesquisadorAlternativasB2Test | 13 |
| RotaPesquisaB2Test | 7 |
| IntegracaoB1B2B3Test | 1 |
| IntegracaoKafkaB2Test | 1 |
| PesquisaOutubroB2Test | 2 |
| Total B2 | 24 |

Regressão no marco individual de B2 (11/12/2026): 121 testes contabilizados,
116 aprovados, 5 ignorados, 0 falhas e 0 erros. Para a regressão global final
do projeto (**182 testes**, 181 a passar, 0 falhas, 0 erros, 1 ignorado), ver
[`docs/evidencias/matriz-evidencia-m3.md`](../matriz-evidencia-m3.md).

O teste Kafka de B2 foi aprovado separadamente.

## Evidências

- 01_integracao_kafka.txt
- 02_testes_outubro.txt
- 03_testes_regressao.txt

## Reprodução dos testes

Testes gerais:

    mvn test

Teste de integração Kafka (Windows CMD):

    docker compose up -d kafka topicos
    set INTERLINK_B2_KAFKA=true
    mvn test -Dtest=IntegracaoKafkaB2Test
    set INTERLINK_B2_KAFKA=

Teste de outubro:

    mvn test -Dtest=PesquisaOutubroB2Test

## Estado

Concluído e integrado. A integração ponta a ponta e a receção dos cenários de
outubro (`RT01` e `RT03`) foram confirmadas por `B3`, `B4` e `COMP06`
(ver [`docs/evidencias/b3-b4/README.md`](../b3-b4/README.md) e
[`docs/evidencias/matriz-evidencia-m3.md`](../matriz-evidencia-m3.md)).
