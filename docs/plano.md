# Plano do protótipo M3 (dois incrementos)

A atribuição confirmada dos cinco elementos do grupo está registada em [tarefas.md](../tarefas.md), que prevalece sobre os nomes indicados na proposta inicial abaixo. O protótipo organiza-se em dois incrementos:

- **Incremento 1 — Horários planeados (Pipeline B, MSG01–MSG05):** valida o fluxo completo de `COMP01` a `COMP06` com o caso de `2026-06-15` (`186 → 16`, direta `14_1` e via `275` com `14_1` + `96_5`).
- **Incremento 2 — Reavaliação com GTFS Realtime (RF14 e RF15):** decisão nova do grupo para reproduzir localmente a captura `TripUpdates` de `2026-10-19` (`dados/realtime/trip_updates (2).pb`) e comparar o tempo de transbordo planeado com o tempo previsto, respondendo se a ligação continuava viável no instante da captura. `vehicle_positions (2).pb` é complemento opcional; a demonstração principal corre offline, sem mapa nem serviço externo. Os documentos do M2 mantêm o âmbito original.

Criar uma issue por entrega. Cada responsável implementa e testa o seu componente. Usar as colunas Por fazer, Em curso, Em revisão e Concluído.

| Issue e responsável | Primeira entrega | Critério de aceitação | Revisor |
|---|---|---|---|
| 01 · Ambiente, pedido e leitura `.pb` — Simão | Completar `compose.yaml`, `pom.xml` e `Dockerfile` com PostgreSQL, criar o modelo comum do envelope, publicar `MSG01` por `COMP01` e preparar o leitor/comando offline de `trip_updates (2).pb`. | Um colega arranca o ambiente a partir de um clone, envia o pedido e observa `MSG01` em `analise.pedido` com chave `analysisId`, e o leitor lê as 70 atualizações do `.pb`. | Bernardo |
| 02 · Oferta e seleção B1 — Pedro | Preparar a oferta de `COMP07` para `2026-06-15` com proveniência e calendário, implementar `COMP02` (`MSG01 → MSG02`) e validar calendário e correspondência de IDs para `2026-10-19`. | Seleciona `14_1` e `96_5` no exemplo de junho, exclui serviços inativos/excecionados e entrega a lista de viagens compatíveis de outubro para B2. | Miguel |
| 03 · Pesquisa de alternativas B2 — Miguel | Implementar `COMP03` (`MSG02 → MSG03`) para pesquisa direta e com um transbordo, e selecionar/confirmar o par de viagens real de outubro para B3/B4. | Encontra a ligação direta `14_1` e a combinação `14_1 + 96_5` via `275`; com `maxTransbordos=0` só devolve a direta; entrega o par confirmado de outubro a B3/B4. | Hugo |
| 04 · Avaliação B3 e classificação B4 — Hugo | Preparar `COMP08`/`COMP09` (incluindo percursos pedonais reais OSM), implementar `COMP04` (`MSG04`) e `COMP05` (`MSG05`) como etapas distintas e estender B3/B4 para a reavaliação Realtime (`RT01`–`RT03`). | Obtém 900 s disponíveis, mínimo 120 s, `VIAVEL` e `esperaProlongada=false`; lacuna pedonal produz `NAO_AVALIAVEL` com justificação; no Realtime calcula intervalos planeado/previsto (incluindo negativo) e preserva a análise planeada quando falta previsão. | Pedro |
| 05 · Resultados, estados e rejeitados — Bernardo | Implementar `COMP06`, esquema PostgreSQL, controlo de duplicados, registo técnico de `analise.rejeitados` e persistência dos resultados Realtime. Disponibilizar aos colegas de B1–B4 o contrato de estados, idempotência e expiração (`deadlineAt`). | Uma `MSG05` válida produz um resultado persistente; a repetição conserva-o; uma análise aberta expirada gera rejeição recuperável após reinício; no Realtime persiste horários, intervalos, classificações e instante da captura. | Simão |
| 06 · Demonstração integrada — Bernardo coordena, todos participam | Encadear as rotas do Incremento 1 (T01–T08) e executar a reprodução offline do Incremento 2 (`RT01`–`RT03`), recolhendo evidências com `analysisId` comum. | Repetir `docs/integracao.md` a partir de ambiente limpo e guardar evidências em `docs/evidencias/`. | Grupo |

## Sequência de trabalho

**Primeira sessão.** Simão e Bernardo fecham as versões, o serviço PostgreSQL e o contrato comum de estados/idempotência/expiração. Pedro confirma a oferta de junho e o calendário de outubro. Todos executam a verificação dos exemplos e seguem [tarefas.md](../tarefas.md).

**Trabalho em paralelo.** Pedro começa em `MSG01`, Miguel em `MSG02`, Hugo em `MSG03` e Bernardo em `MSG05`. Enquanto o ambiente completo é montado, cada um testa a sua etapa com os exemplos locais. Simão e Bernardo acordam antes da integração quando confirmar o consumo de uma mensagem.

**Integração.** Ligar primeiro o percurso nominal do Incremento 1 (`MSG01` → `MSG05`). Depois correr os testes de duplicação, expiração e recuperação (T01–T08) e, por fim, a reprodução offline de outubro do Incremento 2 (`RT01`–`RT03`). Nos pull requests registar comando, entrada, saída e decisão tomada sobre qualquer divergência. Guardar as evidências selecionadas em `docs/evidencias` com o identificador do cenário e da execução.
