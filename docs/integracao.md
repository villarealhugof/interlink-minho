# Guião de integração

| Cenário | Como executar após implementação | Evidência esperada |
|---|---|---|
| Percurso nominal | Submeter o pedido 186 → 16 com data de serviço 2026-06-15, das 08:00 às 09:00, com um transbordo permitido. | Um analysisId nos cinco tópicos, causationId ligado à mensagem anterior, estado Concluída e resultado persistido. Direta chega às 08:28:12. Via 275 chega às 08:46:00. |
| Duplicação | Reentregar exatamente a MSG05 já consumida, mantendo messageId e analysisId. | Um único resultado para a análise. Estado Concluída preservado. |
| Expiração | Numa nova análise em A persistir, atrasar a entrega de MSG05 até passar deadlineAt. | Estado Expirada, zero resultados dessa análise e ocorrência PRAZO_EXPIRADO em analise.rejeitados. |
| Recuperação | Interromper a aplicação após gravar a expiração e antes de enviar a ocorrência. Reiniciar. | A ocorrência pendente acaba publicada. O consumidor mantém um único registo por errorId. |

Comparar o conteúdo funcional com os exemplos JSON. IDs e instantes são gerados em cada execução. Guardar para cada teste a versão do código, a versão dos dados, o resultado esperado, o observado e a indicação Passou/Falhou. Os oito cenários completos T01–T08 estão na secção 4.8 do Word.
