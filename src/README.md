# Implementação

O projeto Maven (`pom.xml`) está configurado na raiz com Java 21, Apache Camel 4.10.2, Jackson, Protobuf, PostgreSQL JDBC e JUnit 5, seguindo as convenções `src/main/java` e `src/test/java`.

O código organiza-se nos pacotes:
- `pt.interlink.mensagens` — envelope comum (`MSG01`–`MSG05`) e serialização JSON;
- `pt.interlink.pedido` — submissão de pedidos (`COMP01`);
- `pt.interlink.selecao` — seleção de serviços ativos (`B1` / `COMP02`);
- `pt.interlink.pesquisa` — pesquisa de alternativas diretas, com transbordos e percursos pedonais (`B2` / `COMP03`);
- `pt.interlink.avaliacao` e `pt.interlink.classificacao` — avaliação e classificação de transbordos planeados e Realtime (`B3` / `COMP04` e `B4` / `COMP05`);
- `pt.interlink.persistencia` e `pt.interlink.rejeitados` — contrato transacional de estado, persistência (`COMP06`), proteção da base de dados e gestão de rejeições;
- `pt.interlink.realtime` e `pt.interlink.suporte` — leitura GTFS-Realtime, critérios (`COMP09`), geografia pedonal (`COMP08`) e oferta GTFS (`COMP07`);
- `pt.interlink.web` — servidor HTTP leve, atualização de fontes GTFS/MAP, seleção inteligente, geometria para mapa e alertas de qualidade.
