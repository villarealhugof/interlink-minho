# Plano do protótipo M3 (dois incrementos)

A atribuição confirmada dos cinco elementos do grupo está registada em [tarefas.md](../tarefas.md), que prevalece sobre os nomes indicados na proposta inicial abaixo. O protótipo organiza-se em dois incrementos:

- **Incremento 1 — Horários planeados (Pipeline B, MSG01–MSG05):** valida o fluxo completo de `COMP01` a `COMP06` com o caso de `2026-06-15` (`186 → 16`, direta `14_1` e via `275` com `14_1` + `96_5`).
- **Incremento 2 — Reavaliação com GTFS Realtime (RF14 e RF15):** decisão nova do grupo para reproduzir localmente a captura `TripUpdates` de `2026-10-19` (`dados/realtime/trip_updates (2).pb`) e comparar o tempo de transbordo planeado com o tempo previsto, respondendo se a ligação continuava viável no instante da captura. `vehicle_positions (2).pb` é complemento opcional; a demonstração principal corre offline, sem mapa nem serviço externo. Os documentos do M2 mantêm o âmbito original.

Criar uma issue por entrega. Cada responsável implementa e testa o seu componente. Usar as colunas Por fazer, Em curso, Em revisão e Concluído.

| Issue e responsável | Primeira entrega | Critério de aceitação | Revisor |
|---|---|---|---|
| 01 · Ambiente, pedido e integração — Hugo | Criar projeto Java/Maven com Camel, fixar versões, preparar Docker Compose para Kafka e a base de dados acordada, criar os seis tópicos e publicar MSG01 por COMP01. Registar como arrancar e parar o ambiente. | Um colega arranca o ambiente a partir de um clone, envia o pedido e observa MSG01 em analise.pedido com chave analysisId. | Bernardo |
| 02 · Oferta e seleção B1 — Simão | Preparar a oferta de COMP07 com proveniência e calendário. COMP02 recebe MSG01 e publica MSG02 em analise.servicos-ativos. | Seleciona 14_1 e 96_5 no exemplo. Num teste com serviço inativo, exclui a viagem e respeita as exceções de calendário. | Miguel |
| 03 · Pesquisa de alternativas B2 — Miguel | COMP03 recebe MSG02 e publica MSG03 em analise.alternativas-candidatas. Implementar pesquisa direta e com um transbordo para o piloto. | Encontra a ligação direta 14_1 e a combinação 14_1 + 96_5 via 275. Com maxTransbordos=0 só devolve a direta. | Pedro |
| 04 · Avaliação B3 e classificação B4 — Pedro | Implementar COMP04 e COMP05 como etapas distintas, com apoio de COMP08/09. Publicar MSG04 em analise.transbordos-avaliados e MSG05 em analise.resultados-classificados. | Obtém 900 s disponíveis, mínimo 120 s, VIAVEL e esperaProlongada=false. Um caso com percurso necessário mas desconhecido produz NAO_AVALIAVEL e explica a lacuna. | Simão |
| 05 · Resultados, estados e rejeitados — Bernardo | Implementar COMP06, persistência, controlo de duplicados e registo técnico de analise.rejeitados. Acordar com Hugo a atualização de estado por etapa e disponibilizar esse contrato aos colegas. | Uma MSG05 válida produz um resultado persistente. A repetição conserva esse resultado. Uma análise aberta expirada gera rejeição recuperável após reinício. | Hugo |
| 06 · Demonstração integrada — Hugo coordena, todos participam | Encadear as rotas e recolher evidências com um analysisId comum. Cada elemento explica a sua etapa e executa um teste. | Repetir o guião de integração a partir de ambiente limpo e anexar os resultados observados ao relatório. | Grupo |

## Sequência de trabalho

**Primeira sessão.** Hugo e Bernardo escolhem e registam as versões e o motor de persistência (PostgreSQL é uma proposta). Simão confirma a disponibilidade da oferta. Todos executam a verificação dos exemplos. Fixar no quadro o responsável por cada issue e a data da primeira integração.

**Trabalho em paralelo.** Simão começa em MSG01, Miguel em MSG02, Pedro em MSG03 e Bernardo em MSG05. Enquanto o ambiente é montado, cada um consegue testar a transformação com ficheiros locais. Hugo e Bernardo acordam antes da integração quando confirmar o consumo de uma mensagem.

**Integração.** Ligar primeiro o percurso nominal. Depois correr os testes de duplicação, expiração e recuperação. Nos pull requests registar comando, entrada, saída e decisão tomada sobre qualquer divergência. Guardar as evidências selecionadas em docs/evidencias com o identificador do cenário e da execução.
