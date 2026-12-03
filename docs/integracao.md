# Guião de integração

| Cenário | Como executar após implementação | Evidência esperada |
|---|---|---|
| Percurso nominal | Submeter o pedido 186 → 16 com data de serviço 2026-06-15, das 08:00 às 09:00, com um transbordo permitido. | Um analysisId nos cinco tópicos, causationId ligado à mensagem anterior, estado Concluída e resultado persistido. Direta chega às 08:28:12. Via 275 chega às 08:46:00. |
| Duplicação | Reentregar exatamente a MSG05 já consumida, mantendo messageId e analysisId. | Um único resultado para a análise. Estado Concluída preservado. |
| Expiração | Numa nova análise em A persistir, atrasar a entrega de MSG05 até passar deadlineAt. | Estado Expirada, zero resultados dessa análise e ocorrência PRAZO_EXPIRADO em analise.rejeitados. |
| Recuperação | Interromper a aplicação após gravar a expiração e antes de enviar a ocorrência. Reiniciar. | A ocorrência pendente acaba publicada. O consumidor mantém um único registo por errorId. |

Comparar o conteúdo funcional com os exemplos JSON. IDs e instantes são gerados em cada execução. Guardar para cada teste a versão do código, a versão dos dados, o resultado esperado, o observado e a indicação Passou/Falhou. Os oito cenários completos T01–T08 estão na secção 4.8 do Word.

## Incremento 2 — Reavaliação com GTFS Realtime (captura de 2026-10-19)

A demonstração do segundo incremento reproduz localmente a captura real `dados/realtime/trip_updates (2).pb` (`2026-10-19T16:27:08Z`, 17:27:08 em `Europe/Lisbon`), sem mapa nem acesso a feeds externos.

| Cenário | Como executar após implementação | Evidência esperada |
|---|---|---|
| RT01 · Previsões disponíveis | Reproduzir a captura de 19/10/2026 sobre um par de viagens confirmado na mesma paragem (ex.: em `275`) com previsão de chegada da 1.ª viagem e de partida da 2.ª. | Resultado guarda horários planeados e previstos, ambos os intervalos (planeado e previsto), ambas as classificações com a mesma `criteriosVersion` e o instante da captura. |
| RT02 · Previsão em falta ou correspondência ambígua | Executar sobre uma ligação em que falte uma das previsões ou o `trip_id`/sequência não corresponda de forma inequívoca à oferta estática. | Preserva a análise planeada, não apresenta horários planeados como previsão e assinala falta de dados operacionais suficientes para a reavaliação. |
| RT03 · Intervalo insuficiente ou negativo | Executar sobre um par cuja previsão reduz o tempo disponível abaixo do mínimo (120 s) ou gera intervalo negativo (partida prevista anterior à chegada prevista); usar cenário sintético identificado se necessário. | B3 guarda o intervalo previsto (incluindo negativo), B4 classifica como `INVIAVEL` explicando a perda da ligação e a persistência conserva a comparação completa. |
