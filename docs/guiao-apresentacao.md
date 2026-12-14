# Guião Detalhado de Apresentação — InterLink Minho (Protótipo M3)

**Unidade Curricular:** ACSI 2026/2027 · **Grupo 7** (Simão, Pedro, Miguel, Hugo, Bernardo)  
**Organização / Identidade:** Pentágono Urbano · **Âmbito:** Pipeline B (Análise de Transbordos Multimodais sobre rede TUB)  
**Endereço da demonstração local:** `http://localhost:8080`

---

## 1. Preparação 5 minutos antes da apresentação

1. **Arrancar com base de dados limpa** (opcional, recomendado para não mostrar testes antigos):
   ```bash
   docker compose down -v
   docker compose up -d --build
   ```
   *(Se a imagem já estiver compilada e não houve alterações de código, basta `docker compose up -d` — arranca em ~15 segundos.)*
2. **Confirmar contentores ativos:**
   ```bash
   docker compose ps
   ```
   Devem estar `Up` / `healthy`: `kafka`, `postgres`, `b1`, `b2`, `b3`, `b4`, `persistencia`, `publicador-rejeitados`, `diagnostico-rejeitados` e `web`.
   Os serviços de inicialização (`kafka-init`, `topicos`, `postgres-init`) devem apresentar `Exited (0)`.
3. **Abrir o navegador em `http://localhost:8080`** e verificar no canto superior direito o indicador verde **`API disponível`**.

---

## 2. Mensagem de abertura e arquitetura (1 minuto)

> **O que explicar antes de clicar:**
> - Implementámos o **Pipeline B** segundo o estilo arquitetural **Pipes and Filters** sobre **Apache Kafka 3.9.1** (6 tópicos `analise.*`) e **PostgreSQL 17** (controlo de estado transacional, idempotência e outbox recuperável).
> - Cada componente corre no seu **próprio contentor Docker independente** (`b1`, `b2`, `b3`, `b4`, `persistencia`, `publicador-rejeitados`, `diagnostico-rejeitados` e `web`), comunicando apenas por envelopes JSON versionados (`MSG01` a `MSG05`, `schemaVersion 1.0`) particionados por `analysisId`.
> - Abrir no rodapé da barra lateral o painel **Dados técnicos** para mostrar as versões ativas recebidas da API:
>   - Transporte: `KAFKA`
>   - Oferta planeada (`COMP07`): `TUB-2026-v1` (`1 999` paragens catalogadas)
>   - Critérios (`COMP09`): `1.0` (mínimo `120 s`, limiar de espera prolongada `1200 s`)
>   - Prazo global (`deadlineAt`): `60 s`

**Distribuição de componentes pelo grupo:**
| Elemento | Responsabilidade principal |
|---|---|
| **Simão** | Infraestrutura base, envelope `MSG01`–`MSG05`, `COMP01` (submissão CLI e rota Kafka `analise.pedido`), leitor GTFS-Realtime `.pb` e reprodução offline de `2026-10-19`. |
| **Pedro** | Oferta estática GTFS (`COMP07`, `dados/map/`, `dados/amostra.json`, `dados/amostra_2026-10-19.json`), filtro `COMP02/B1` (seleção de serviços ativos) e validação de compatibilidade `.pb`. |
| **Miguel** | Filtro `COMP03/B2` (pesquisa de ligações diretas e com transbordo até `maxTransbordos`, horários GTFS `> 24h`, seleção de pares reais de outubro). |
| **Hugo** | Dados versionados `COMP08` (geografia pedonal) e `COMP09` (critérios `1.0`), filtros `COMP04/B3` (avaliação temporal + Realtime) e `COMP05/B4` (classificação + explicação + `RB09`), API HTTP e interface web Vue.js (`COMP01`/`COMP06`). |
| **Bernardo** | Esquema PostgreSQL, `ContratoEstadoPipeline`, `COMP06` (persistência transacional, idempotência, `T03`/`T05`), publicador de outbox e consumidor de diagnóstico `analise.rejeitados`, persistência Realtime (`resultados_realtime`) e coordenação dos testes integrados. |

---

## 3. Guião da demonstração ao vivo (4 separadores)

### Etapa 1 — Separador **Nova análise** (`COMP01` → Kafka → `B1`–`B4` → `COMP06`)

**Objetivo:** provar a execução assíncrona real fim-a-fim do **Incremento 1** sobre o caso de referência oficial `186 → 16` (`15/06/2026`, `08:00` às `09:00`).

1. **Mostrar a usabilidade e `RNF05` (nomes legíveis):**
   - No campo **Origem**, escrever `conde agrolongo` (pesquisa tolerante a acentos por nome ou código) e mostrar que apresenta **`CONDE AGROLONGO I (186)`**; no campo **Destino**, escrever `irmaos roby` → **`IRMÃOS ROBY (16)`**.
   - Se quiseres, clicar no botão de inversão (`Inverter origem e destino`) e reverter.
2. **Teste A — Restrição `maxTransbordos = 0` (apenas ligações diretas):**
   - Clicar no atalho **`Só ligações diretas`** (preenche `186 → 16`, `15/06/2026`, `08:00`–`09:00`, `0 — Só ligações diretas`).
   - Clicar em **`Analisar percurso`**.
   - Apontar para o painel **Progresso**: a análise entra como `Pendente` em PostgreSQL, percorre os 5 tópicos Kafka pelos contentores `b1` → `b2` → `b3` → `b4` → `persistencia` e chega a **`Concluída`** dentro do prazo de `60 s`.
   - Clicar em **`Ver resultado`** → confirmar que aparecem **apenas ligações diretas** (incluindo `Direto · Linha 14 · Viagem 14_1`, `08:25:00`–`08:28:12`, duração `3 min 12 s`, estado **`Sem transbordo`**) e zero ligações com transbordo.
3. **Teste B — Caso completo com transbordo (`maxTransbordos = 1`):**
   - Voltar a **Nova análise**, clicar em **`Exemplo com transbordo`** (`186 → 16`, `15/06/2026`, `08:00`–`09:00`, `Até 1 transbordo`) e clicar em **`Analisar percurso`**.
   - Expandir **`Ver detalhes técnicos`** no painel **Progresso** para mostrar ao docente:
     - `analysisId` único gerado por execução;
     - `Última etapa concluída: COMP06 (seq. 5)`;
     - `deadlineAt` (`+60 s` sobre a submissão);
     - envelope **`MSG01`** completo publicado em `analise.pedido`.
   - Clicar em **`Ver resultado`**.

---

### Etapa 2 — Separador **Resultados** (`COMP04/B3`, `COMP05/B4`, `COMP06` — `RB02` a `RB07`)

**Objetivo:** demonstrar clareza para o passageiro + rastreabilidade auditável completa da decisão planeada.

1. **Comparação imediata de alternativas:**
   - Mostrar que a vista abre diretamente na lista de alternativas (ordem preservada do backend, sem reordenar nem recalcular regras no browser).
   - Apontar para a ligação direta `14_1` (`08:25:00` → `08:28:12`, `3 min 12 s`, `Sem transbordo`).
2. **Decomposição do caso de referência via paragem `275` (`CARMO (MERCADO)`):**
   - Abrir a linha **`Via CARMO (MERCADO)` · `Viagens Linha 14 (14_1) e Linha 96 (96_5)`** (`08:25:00` → `08:46:00`, `21 min`, `1 transbordo`, **`Viável`**).
   - Percorrer a linha vertical do percurso:
     - Partida `08:25:00` em `CONDE AGROLONGO I (Paragem 186)` na `Linha 14 · Viagem 14_1`.
     - Transbordo em `CARMO (MERCADO) · Paragem 275 (mesma paragem)`:
       - `Chegada às 08:25:48. Partida às 08:40:48.`
       - `Há 15 minutos para mudar de autocarro. O mínimo é de 2 minutos e não é necessário caminhar.`
       - Métricas: **Tempo disponível `15 min (900 s)`**, **Tempo mínimo `2 min (120 s)` (`RB02`)**, **Deslocação pedonal `0 s` (`RB03`)**, **Percurso verificável `Sim` (`COMP08`)**, **Espera prolongada `Não` (`RB04`, limiar `1200 s`)**.
     - Chegada `08:46:00` em `IRMÃOS ROBY (Paragem 16)` na `Linha 96 · Viagem 96_5`.
   - Expandir **`Justificação original, regras e fontes`** → mostrar o texto literal gerado por `B4`, `regrasAplicadas` (`RB02`, `RB03`, `RB04`), `fontes` (`TUB-2026-v1`, `CRITERIOS-1.0`) e `Nenhuma lacuna identificada`.
3. **Selo de oferta planeada (`RB06`) e proveniência (`RB07`):**
   - No topo, apontar para a etiqueta **`Oferta planeada`** e expandir **`Origem e versões da decisão`** (`ofertaVersion: TUB-2026-v1`, `criteriosVersion: 1.0`, `fontes`, `analysisId`, `persistidoEm`).
   - No fundo, expandir brevemente **`Envelope MSG05 (JSON)`** para comprovar que o resultado apresentado é lido diretamente do documento `msg05_json` persistido em PostgreSQL.

---

### Etapa 3 — Separador **Reavaliação** (Incremento 2 — GTFS-Realtime Offline)

**Objetivo:** provar a reavaliação operacional offline sobre a captura real TUB de `2026-10-19`, mantendo rigorosamente a mesma `criteriosVersion` (`1.0`) e a salvaguarda **`RB09`**.

1. **Destacar o enquadramento offline:**
   - Apontar para a faixa permanente no topo: **`Reprodução offline · Captura TUB de 19/10/2026 às 17:27:08 WEST`** (`70 atualizações em trip_updates (2).pb · sem ligação externa`).
   - Explicar que `vehicle_positions (2).pb` é tratado apenas como complemento opcional fora do cálculo temporal.
2. **Executar os 5 cenários (ou mostrar os já persistidos em PostgreSQL):**
   - Clicar em **`Executar todos`** (executa `AvaliadorRealtimeB3` → `ClassificadorRealtimeB4` → `PersistenciaRealtimeComp06` e grava em `resultados_realtime`).
   - Explicar que clicar num cenário na lista à esquerda **apenas seleciona para consulta** (não dispara execuções acidentais).
3. **Percorrer os três comportamentos exigidos (`RT01`, `RT02` e `RT03`):**
   - **`RT01` — Previsões disponíveis (`19_79 → 87_534`, paragem `275`):**
     - Planeado: `17:29:18` → `17:37:50` (`+512 s`, `Viável`).
     - Previsto: `17:30:09` → `17:40:13` (`+604 s`, `Viável`). Decisão mantida.
   - **`RT02a` — Partida prevista em falta (`19_79 → 87_534`) e `RT02b` — Correspondência ambígua (`24_172 → 87_534`):**
     - Mostrar o aviso **`Salvaguarda RB09`**.
     - Na coluna **Previsto**, `Partida` surge como **`Em falta`**, `Tempo disponível` como **`Não calculado (RB09)`** e `Classificação` como **`Não reavaliável (RB09)`** — comprovando que **nunca se substitui uma previsão ausente por `0` nem pela hora planeada**, mantendo intacta a avaliação planeada (`Viável`).
     - Em `RT02b`, expandir **`Ver detalhes técnicos`** para mostrar o motivo real da captura: `CORRESPONDENCIA_OFERTA_AMBIGUA` (divergência real de `stop_sequence` em `24_172` face a `dados/map/`).
   - **`RT03a` — Tempo previsto insuficiente (`95_32 → 40_130`):**
     - Planeado: `+1237 s` (`Viável (espera prolongada)` pois `> 1200 s`) → Previsto: **`+88 s`** (`< 120 s`) → muda para **`Inviável`**.
   - **`RT03b` — Perda de ligação / intervalo negativo (`85_27 → 90_260`, par real gerado por B2):**
     - Planeado: `+207 s` (`Viável`) → Previsto: **`-13 min 53 s (-833 s)`** → muda para **`Inviável`** porque a 2.ª viagem parte antes da chegada prevista da 1.ª.

---

### Etapa 4 — Separador **Diagnóstico** (`COMP06`, PostgreSQL e `analise.rejeitados`)

**Objetivo:** comprovar persistência real, idempotência (`T03`), expiração de prazo (`T05`), isolamento de falhas (`T08`) e canal `analise.rejeitados` via outbox recuperável.

1. **Separador local `Análises guardadas`:**
   - Mostrar as análises submetidas na Etapa 1 gravadas na tabela `analises` do PostgreSQL, testar o filtro de estado (`Concluída`) e expandir **`Detalhes`** (datas, `deadlineAt`, retenção de 7 dias).
2. **Simulação `Mensagem repetida (T03)`:**
   - No painel **Simular ocorrência**, clicar em **`Mensagem repetida (T03)`**.
   - Mostrar o retorno: **`DUPLICADA_PRESERVADA`**, estado mantido em `Concluída` e **`Registos em resultados_analise: 1`** — provando que mesmo uma reentrega tardia de `MSG05` após o prazo não duplica nem altera uma análise já concluída.
3. **Simulação `Prazo expirado (T05)`:**
   - Clicar em **`Prazo expirado (T05)`** (cria uma análise em `A persistir` cujo `deadlineAt` já expirou há 5 s e entrega a `MSG05`).
   - Mostrar o retorno: **`EXPIRADA_REJEITADA`**, código **`PRAZO_EXPIRADO`**, **`0` registos em `resultados_analise`** (nenhum resultado parcial/expirado é exposto).
   - Mudar para o separador local **`Rejeições`** (~2 segundos depois) e mostrar que a ocorrência saiu de **`Pendentes na outbox`** (`0`), foi publicada pelo contentor `publicador-rejeitados` no tópico Kafka `analise.rejeitados` e consolidada pelo contentor `diagnostico-rejeitados` na tabela `diagnostico_rejeitados` (retenção de 30 dias)!
   - Expandir **`Detalhes`** da ocorrência para mostrar `errorId`, `analysisId`, `componentId: COMP06`, partição/offset de origem e JSON completo.
4. **Simulação `Envelope danificado (T08)` (opcional se houver tempo):**
   - Clicar em **`Envelope danificado (T08)`** → devolve **`ENVELOPE_DANIFICADO_REJEITADO`** (`CONTRATO_INVALIDO`) com **`Chave por errorId`** (por não existir `analysisId` legível), sem interromper a pipeline nem afetar análises concluídas anteriores.

---

## 4. Limites de âmbito (o que NÃO prometer / o que dizer se perguntarem)

| Pergunta provável do docente | Resposta rigorosa e honesta |
|---|---|
| *«Os dados Realtime vêm da API da TUB em direto?»* | Não. Por desenho do protótipo M3, o Incremento 2 reproduz **offline** uma captura real GTFS-Realtime da TUB (`2026-10-19 17:27:08 WEST`, `dados/realtime/trip_updates (2).pb`), garantindo reprodutibilidade integral sem dependência de rede externa. |
| *«Onde está o `vehicle_positions (2).pb`?»* | Como definido no plano, é tratado apenas como complemento opcional e não entra no cálculo temporal de viabilidade dos transbordos. |
| *«Porque é que não dá para editar o mínimo de 120 s ou criar utilizadores na interface?»* | Autenticação/admin, edição de critérios na UI, exportação PDF e mapa interativo ficaram explicitamente fora do âmbito da interface de demonstração M3. Os critérios `1.0` são governados de forma versionada em `COMP09` (`dados/criterios.json`) para garantir auditabilidade. |
| *«Como provam o caso `NAO_AVALIAVEL` por lacuna pedonal (`RB03`)?»* | Está validado em testes unitários e integrados de `B3`/`B4` (`AvaliadorEClassificadorTest` e `RotasCamelB3B4Test`, onde uma ligação entre paragens sem percurso pedonal em `COMP08` devolve `percursoVerificavel=false`, `lacunasDados` preenchido e classificação `NAO_AVALIAVEL` no fluxo normal, sem ir para `analise.rejeitados`). |
| *«Como provam os restantes cenários de integração `T01`–`T08` (ex. `T02` duplicação em B2, `T04` atraso dentro do prazo, `T06` fora de ordem, `T07` concorrência)?»* | Todos os cenários `T01`–`T08` e `RT01`–`RT03` estão cobertos por testes automatizados JUnit 5 (139 testes offline + 5 testes de integração contra PostgreSQL 17 e Kafka 3.9.1) e documentados em `docs/integracao.md` e `docs/evidencias/`. |
| *«A tarefa 26 mencionava HTML/CSS/JS puro, porque usaram Vue 3 + Vite?»* | Optámos por Vue 3 + Vite leve (sem framework CSS pesada nem backend adicional) para estruturar os 4 separadores e componentes reutilizáveis (`StopCombobox`, `StatusBadge`, `TechnicalDetails`). O build estático fica pré-compilado em `src/main/resources/web/` e é servido diretamente pelo `HttpServer` nativo do JDK 21, mantendo o arranque totalmente integrado em Docker. |

---

## 5. Comandos de apoio durante a defesa (se o docente pedir terminal)

- **Ver os 6 tópicos Kafka criados:**
  ```bash
  docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --list
  ```
- **Inspecionar diretamente as tabelas em PostgreSQL:**
  ```bash
  docker compose exec postgres psql -U interlink -d interlink -c "SELECT analysis_id, estado, ultima_etapa_concluida, criado_em FROM analises ORDER BY criado_em DESC LIMIT 10;"
  docker compose exec postgres psql -U interlink -d interlink -c "SELECT error_id, analysis_id, component_id, code, registado_em FROM diagnostico_rejeitados ORDER BY registado_em DESC LIMIT 10;"
  docker compose exec postgres psql -U interlink -d interlink -c "SELECT reavaliacao_id, trip_chegada_id, trip_partida_id, tempo_planeado_seg, tempo_previsto_seg, classificacao_planeada, classificacao_prevista FROM resultados_realtime ORDER BY persistido_em DESC LIMIT 10;"
  ```
- **Submeter uma `MSG01` pela CLI de `COMP01` (além da interface web):**
  ```bash
  docker compose --profile cli run --rm pedido
  ```
- **Ver logs de um filtro em tempo real (ex.: `b3` ou `persistencia`):**
  ```bash
  docker compose logs -f b1 b2 b3 b4 persistencia
  ```
