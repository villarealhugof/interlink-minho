# Divisão de tarefas — InterLink Minho M3

## Simão
- [ ] 01. Rever e completar `compose.yaml`, `pom.xml` e `Dockerfile` existentes, acrescentando o serviço PostgreSQL e as dependências de persistência, e confirmar que o ambiente arranca localmente com os seis tópicos `analise.*` criados e acessíveis.
- [ ] 02. Criar a estrutura base em `src/main/java` com o modelo do envelope comum das mensagens (`messageId`, `analysisId`, `timestamp`, `sequenceNumber`, `causationId`, `deadlineAt`, `schemaVersion`, `ofertaVersion`, `criteriosVersion`) e validar em testes unitários a leitura e escrita dos cinco ficheiros de `exemplos/186-16/`.
- [ ] 03. Implementar a submissão por linha de comandos de COMP01 a partir de `exemplos/186-16/MSG01.json` (gerando `analysisId`, `messageId`, `timestamp` e `deadlineAt` a 60 segundos por execução e validando parâmetros) e confirmar o registo inicial da análise no estado `Pendente`.
- [ ] 04. Publicar uma MSG01 em `analise.pedido` através de uma rota Camel, confirmar que a chave Kafka corresponde ao `analysisId` e verificar com o responsável de B1 que COMP02 recebe e interpreta corretamente a mensagem.

## Pedro
- [ ] 05. Verificar os ficheiros GTFS em `dados/map/` (`trips.txt`, `stop_times.txt`, `calendar.txt`, `calendar_dates.txt`, `stops.txt`, `routes.txt`), preparar `dados/amostra.json` (ou a fonte SQL de COMP07) para `2026-06-15` — incluindo `14_1`, `96_5` e um serviço inativo ou excecionado — e documentar a proveniência e a versão `TUB-2026-v1` em `dados/README.md`.
- [ ] 06. Implementar a seleção de serviços ativos de COMP02/B1 a partir de `exemplos/186-16/MSG01.json`, conservando `analysisId`, `deadlineAt` e versões e gerando um novo `messageId` com `causationId` igual ao da MSG01.
- [ ] 07. Escrever testes unitários para B1 que confirmem a seleção de `14_1` e `96_5` conforme `exemplos/186-16/MSG02.json`, a exclusão de viagens com serviço inativo ou exceção de calendário e o comportamento idempotente perante reentrega da MSG01.
- [ ] 08. Configurar a rota Camel de COMP02 entre `analise.pedido` e `analise.servicos-ativos` com chave `analysisId`, confirmar a publicação da MSG02 e validar com o responsável de B2 que COMP03 consome e processa a saída real.

## Miguel
- [ ] 09. Implementar a lógica de pesquisa de COMP03/B2 usando `exemplos/186-16/MSG02.json` como entrada inicial para encontrar ligações diretas e com transbordo até `maxTransbordos` e construir os `segmentos` e `transbordos` conforme `exemplos/186-16/MSG03.json`.
- [ ] 10. Assegurar no envelope da MSG03 a preservação de `analysisId`, `deadlineAt`, `ofertaVersion`, `criteriosVersion` e `payload.pedido`, a atribuição de `sequenceNumber=3`, novo `messageId` e `causationId` da MSG02, bem como o suporte a horários GTFS superiores a 24 horas.
- [ ] 11. Criar testes unitários para B2 que confirmem, no caso 186 → 16, a alternativa direta `14_1` (08:25:00–08:28:12), a alternativa composta `14_1` + `96_5` via paragem `275` (chegada às 08:46:00) e que com `maxTransbordos=0` permanece apenas a ligação direta, além da idempotência em reentrega da MSG02 (cenário T02).
- [ ] 12. Ligar a rota Camel de COMP03 entre `analise.servicos-ativos` e `analise.alternativas-candidatas` com chave `analysisId`, verificar o consumo real da MSG02 de B1 e confirmar com o responsável de B3/B4 que COMP04 processa a MSG03 publicada.

## Hugo
- [ ] 13. Preparar os dados versionados de COMP08 (informação geográfica e percursos pedonais entre paragens) e COMP09 (critérios `1.0`: mínimo de 120 s e limiar de espera prolongada de 1200 s) e documentar os valores e pressupostos em `dados/README.md`.
- [ ] 14. Implementar COMP04/B3 como etapa independente a partir de `exemplos/186-16/MSG03.json` para calcular `tempoDisponivelSeg`, `tempoMinimoSeg`, `tempoPedonalSeg`, `percursoVerificavel`, `lacunasDados`, `regrasAplicadas` (`RB02`, `RB03`) e `fontes`, produzindo o contrato de `exemplos/186-16/MSG04.json`.
- [ ] 15. Implementar COMP05/B4 como etapa independente a partir de `exemplos/186-16/MSG04.json` para classificar cada transbordo (`VIAVEL`, `INVIAVEL` ou `NAO_AVALIAVEL`), assinalar `esperaProlongada` (`RB04`) e gerar a `justificacao` conforme `exemplos/186-16/MSG05.json`.
- [ ] 16. Escrever testes unitários para B3 e B4 que confirmem 900 s disponíveis, mínimo de 120 s, `VIAVEL` e `esperaProlongada=false` no caso de referência, e um caso com lacuna de percurso pedonal que devolva `NAO_AVALIAVEL` com justificação seguindo o fluxo normal.
- [ ] 17. Ligar as rotas Camel distintas de COMP04 (`analise.alternativas-candidatas` → `analise.transbordos-avaliados`) e COMP05 (`analise.transbordos-avaliados` → `analise.resultados-classificados`) com chave `analysisId` e confirmar com o responsável de COMP06 a receção da MSG05 produzida.

## Bernardo
- [ ] 18. Criar o esquema de persistência em PostgreSQL (análises com estado e última etapa concluída, consumo idempotente por componente e `messageId`, resultados finais com unicidade por `analysisId`, ocorrências pendentes e registo de diagnóstico) e disponibilizar o contrato de atualização de estado aos responsáveis de B1–B4.
- [ ] 19. Implementar COMP06 a partir de `exemplos/186-16/MSG05.json` para validar `deadlineAt` e estado em transação única: gravar resultado e estado `Concluída` no caso válido, preservar o resultado perante MSG05 repetida após conclusão (T03) e marcar `Expirada` com ocorrência `PRAZO_EXPIRADO` pendente se o prazo terminar em `A persistir` (T05).
- [ ] 20. Implementar o publicador recuperável de ocorrências pendentes para `analise.rejeitados` (chave `analysisId`, ou `errorId` se o envelope estiver danificado) e o consumidor de diagnóstico idempotente por `errorId`, confirmando em teste a publicação pendente após interrupção e reinício.
- [ ] 21. Coordenar e executar com o grupo a demonstração integrada a partir de ambiente limpo segundo `docs/integracao.md` e os cenários T01–T08, confirmando um `analysisId` comum de MSG01 a MSG05 e guardando as evidências em `docs/evidencias/`.
