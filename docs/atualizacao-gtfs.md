# Atualização dos horários TUB

O serviço web é o único publicador. O volume Docker `ofertas` guarda as entregas validadas e a ordem de publicação. B1 lê o volume em modo de leitura. Manter esse volume e a pasta original `dados/map` enquanto existirem análises que dependam deles. Não reutilizar o identificador TUB-2026-v1 para outros ficheiros.

## Configuração

O Compose principal consulta duas fontes para os horários do mesmo operador, o [ZIP oficial da TUB](https://tub.pt/developer/gtfs/feed/tub.zip) na página de [downloads](https://tub.pt/downloads/) e a [Rede de Transporte Público de Braga no MAP](https://map.mobility.ubiwhere.com/dataset/operador-de-sptp-de-braga). O serviço consulta a data HTTP `Last-Modified` da TUB e a data de modificação ou criação dos recursos ativos no catálogo CKAN. Testa as entregas por ordem decrescente de data e dá prioridade à TUB em caso de empate. Não mistura ficheiros dos dois ZIP. A primeira oferta válida elegível é publicada. Um calendário inteiramente anterior ao ativo é rejeitado. Uma entrega sem data não pode substituir uma versão distinta com publicação datada já aceite.

Se uma consulta falhar, uma segunda fonte elegível pode confirmar ou fornecer a oferta com aviso de verificação parcial. Se só restar uma publicação anterior à já aceite, a versão ativa é conservada com aviso. As análises anteriores mantêm a sua versão. O painel distingue o catálogo consultado da fonte selecionada e mostra as datas das duas fontes na hora de Lisboa. A data de publicação não garante cobertura para o dia pedido, que é verificada no calendário.

| Variável no Compose principal | Valor por omissão | Utilização |
|---|---|---|
| GTFS_TUB_URL | https://tub.pt/developer/gtfs/feed/tub.zip | Horários oficiais da TUB |
| GTFS_URL | map:operador-de-sptp-de-braga | Descoberta do ZIP no catálogo ou URL direta |
| GTFS_RT_URL | map:operador-de-sptp-de-braga | Descoberta do PB ou URL direta |
| GTFS_INTERVALO_SEG | 21600 | Intervalo de verificação dos horários |
| GTFS_RT_INTERVALO_SEG | 300 | Intervalo para o recurso publicado no MAP |
| GTFS_RT_MAX_IDADE_SEG | 90 | Idade máxima da captura operacional |

A opção TUB só se aplica aos horários. Os Trip Updates continuam a vir do MAP. Quando a TUB disponibilizar um endereço de Trip Updates protobuf completo, pode definir-se `GTFS_RT_URL` com o endereço oficial em substituição do MAP e recriar o serviço web. Nunca apontar esta variável ao ZIP dos horários. A idade das previsões é medida pelo timestamp da captura.

Para desativar uma das fontes definir a variável de URL como vazia. Em Java fora do Compose, a aquisição depende das variáveis de ambiente. Para uma fonte operacional contínua, ajustar o intervalo de Trip Updates à frequência autorizada, por exemplo 30 segundos. O intervalo de cinco minutos destina-se ao catálogo que disponibiliza capturas históricas. Não garante previsões contínuas.

Reconstruir a imagem e recriar a aplicação e os workers na primeira instalação. Depois, novas publicações são adquiridas sem reiniciar serviços. A verificação é feita no arranque, periodicamente, através de **Verificar agora** e antes de cada submissão web. As consultas externas precedem a criação da MSG01 e podem aumentar o tempo de espera. A aquisição da oferta é partilhada se já estiver em curso. Uma falha conserva os horários anteriores com aviso. Sem cobertura a submissão é recusada.

Usar um único operador e o formato do piloto. O ZIP deve conter na raiz ou numa única pasta de topo calendar.txt, calendar_dates.txt, trips.txt, stop_times.txt, stops.txt, routes.txt, agency.txt, fare_attributes.txt, fare_rules.txt e shapes.txt. Estes dez ficheiros correspondem ao perfil do piloto TUB. Outros conjuntos GTFS podem ter ficheiros opcionais diferentes. O leitor B1 requer CSV simples sem aspas nos quatro primeiros ficheiros. Limites de 32 MiB transferidos, 128 MiB extraídos e 100 entradas. O SHA-256 considera apenas os dez ficheiros com quebras de linha normalizadas, independentemente da compactação.

A API escolhe a publicação mais recente que inclua as duas paragens e cujo calendário abranja a data. A cobertura considera os intervalos de calendar.txt. As exceções alteram os serviços dentro desses intervalos. Uma falha de aquisição mantém a oferta anterior com aviso. Fora da cobertura a API rejeita o pedido antes de enviar MSG01. A disponibilidade de percursos é avaliada depois. Os cenários Realtime continuam a usar a captura histórica.

## Verificação isolada

Executar `mvn -Dtest=AtualizadorOfertaTest test` com Java 21. O teste serve um ZIP em HTTP local, altera temporariamente a validade até 31 de outubro de 2026 e verifica a seleção em B1, a deduplicação, o calendário inválido, a indisponibilidade da fonte e a recuperação do índice. O calendário prolongado é fictício. Não substitui os ficheiros da TUB.

Para integração completa usar Kafka e PostgreSQL de teste separados. O teste IntegracaoPostgresKafkaTest limpa tabelas da base configurada. IntegracaoPipelineCompletaB3B4Test também escreve análises ANA-E2E e resultados quando os serviços estão acessíveis. Para testar apenas esta atualização, usar a seleção explícita de AtualizadorOfertaTest indicada acima.

## Gestão, comparação e reavaliação

**Gestão de dados** apresenta fonte, publicação, última consulta, validade, contagens e as 50 últimas tentativas de atualização dos horários. O ficheiro `historico.jsonl` no volume de ofertas conserva o histórico completo. Os indicadores da última tentativa, validadores HTTP e previsões operacionais em memória reiniciam com o processo. A comparação usa identificadores de paragens, linhas e viagens. Nas viagens comuns compara a sequência de paragens e os horários. As datas apresentadas são os limites do calendário.

Em **Resultados** a aplicação verifica a compatibilidade da oferta ativa e atualiza as previsões enquanto a análise estiver aberta. **Reavaliar com a oferta atual** repete o pedido com os critérios originais e cria uma análise independente. A comparação de resultados é apresentada nessa vista. As duas análises mantêm os seus próprios identificadores. As alternativas diretas contam como viáveis. Nas restantes todos os transbordos têm de ser viáveis.

As previsões só são usadas para a data local da captura e uma análise da oferta ativa. Dados antigos, incompatíveis ou insuficientes não alteram a decisão planeada. O separador **Reavaliação** continua a usar a captura histórica. A API recebe capturas completas, não incrementais. Não há captura em tempo real garantida pelo MAP.

B2 utiliza os percursos dirigidos verificáveis de COMP08 e verifica se o tempo de marcha cabe entre chegada e partida. B3 e B4 continuam a aplicar as margens dos critérios. O exemplo de 15/06/2026, 08h–09h, de 186 para 16 com um transbordo no máximo, passa de 46 para 74 alternativas. As 28 adicionais incluem marcha entre paragens.

## Integridade e comparação dos dez ficheiros

Cada ficheiro tem uma assinatura SHA-256 em UTF-8 com terminações de linha normalizadas. A assinatura agregada inclui os dez valores por ordem fixa. Os registos são alinhados pelos nomes das colunas e pelas chaves apresentadas no painel. Por exemplo, em `stop_times.txt` a chave junta `trip_id` e `stop_sequence`. Uma mudança na ordem das linhas pode mudar a assinatura sem corresponder a registos modificados. A mesma linha alterada em várias colunas conta apenas uma vez no total. As chaves de `fare_rules.txt` incluem todas as cinco colunas de identificação do piloto.

O leitor limita cada ficheiro a 500 000 registos de uma linha, 128 colunas e 16 384 caracteres por linha. Verifica chaves repetidas, campos obrigatórios, datas, horas, coordenadas, referências e a identidade TUB. Estas verificações cobrem o formato do piloto. Uma descarga automática incompleta ou inválida preserva a oferta anterior. Um calendário inteiramente anterior ao ativo também é rejeitado. As datas internas do ZIP não comprovam a data de publicação e não autorizam a substituição de ficheiros isolados.

As versões históricas gravadas antes da comparação dos dez ficheiros conservam os identificadores originais. A ausência de ficheiros complementares nessas referências não prova que o operador os tenha adicionado recentemente. A primeira verificação após a mudança do esquema de assinatura pode gerar um identificador novo para uma oferta antiga que só guardava seis ficheiros.

## Demonstração independente

Na raiz do projeto executar `docker compose -f compose.demo.yaml up --build`. A configuração usa dois processos separados e o projeto Compose interlink-simulacao. A aplicação de teste usa o repositório em memória e uma pasta de versões interna ao contentor. Não liga à base de demonstração nem à rede Kafka. A página assinala a simulação.

1. Abrir a [aplicação de teste](http://localhost:8081) e o [seletor da fonte](http://localhost:8090).
2. Com V1, submeter o exemplo de junho e abrir os resultados. Depois clicar em **Verificar agora**. Espera-se «Sem alterações». O calendário termina em 12/10/2026.
3. Escolher V2 na fonte e verificar novamente na aplicação. A validade passa para 31/10/2026. A extensão é fictícia. Em Resultados, voltar à análise de junho e escolher **Reavaliar com a oferta atual**. Como a simulação só muda o fim do calendário, as quantidades de junho devem manter-se. Uma análise de 19/10/2026 passa a estar dentro do intervalo. Nenhum destes calendários cobre dezembro.
4. Escolher **Inválido** e depois **Offline**, verificando após cada mudança. O primeiro fornece um calendário invertido e o segundo devolve HTTP 503. A aplicação mantém V2 e mostra um aviso.
5. Voltar a V2 e verificar. A confirmação de que nada mudou elimina o aviso. Voltar a V1 permite demonstrar a troca inversa.
6. Encerrar com `docker compose -f compose.demo.yaml down`. Os dados desta simulação são descartáveis.

## Verificação manual e histórico

O botão chama `POST /api/gtfs/verificar` usando apenas a fonte configurada pelo operador. A resposta é 200 com ATUALIZADA ou SEM_ALTERACOES, 409 para verificação em curso, 503 sem fonte ou 502 para falha de aquisição ou validação. A ação manual não adia a próxima consulta automática. O serviço destina-se a execução local. Antes de o expor numa rede pública, restringir a operação a administradores.

O cliente segue redirecionamentos normais, sem descer de HTTPS para HTTP. Guarda em memória ETag e Last-Modified após aceitar a entrega. Uma resposta 304 confirma a última versão sem nova transferência. Sem validadores HTTP, a deduplicação continua a usar SHA-256. Os dez ficheiros têm de estar todos no mesmo nível e sem duplicados.

Quando o catálogo original não pode ser lido ao enriquecer uma análise histórica, a API inclui `avisoCatalogo` e mantém os identificadores originais. A interface mostra o aviso no diagnóstico e no detalhe. Esta recuperação não substitui a oferta exigida por B1.

## Seleção inteligente, mapa, alertas, exportação e testes isolados

- **Seleção inteligente e explicação automática (`SelecaoOferta`):** avalia cobertura temporal e serviços ativos na data pedida, cobertura geográfica das paragens, integridade dos 10 ficheiros do perfil TUB, compatibilidade com GTFS Realtime e proveniência (`TUB · Rede TUB`, `MAP · Braga`, `Oferta local`). Cada resultado em `POST /api/analises` e `GET /api/analises/{id}` inclui `explicacaoOferta` com o resumo da escolha, critérios avaliados e ofertas descartadas.
- **Mapa interativo (`GET /api/analises/{id}/mapa` + Leaflet/OpenStreetMap):** desenha traçados oficiais de `shapes.txt`, origem/destino, paragens intermédias, transbordos, percursos pedonais diferenciados e ligações inviáveis. Como `geografia_pedonal.json` armazena distância/tempo OSRM sem geometria de arruamento, o mapa assinala explicitamente que o percurso pedonal é aproximado.
- **Alertas de qualidade dos dados (`AlertasQualidadeDados`):** disponíveis em `/api/estado`, `/api/gtfs` e no painel **Gestão de dados**, cobrindo gravidade Crítica (`Calendário expirado`, `Ausência de cobertura temporal`), Aviso (`Previsões desatualizadas`, `Fonte indisponível`, `Alteração significativa do número de viagens`) e Informativa (`Nova oferta disponível`).
- **Exportação PDF e CSV:** disponível em **Resultados** (pedido, oferta escolhida, critérios, alternativas, classificações e justificações) e em **Gestão de dados** (fontes, alertas, comparação dos 10 ficheiros e histórico de verificações).
- **Infraestrutura isolada de testes e proteção da base principal (`compose.test.yaml` + `ProtecaoBaseDados`):** `RepositorioPipelinePostgres.limparTabelas()` recusa qualquer limpeza sobre a base principal `interlink`. Para executar a suite completa incluindo PostgreSQL 17 e Kafka 3.9.1 sem tocar na base de demonstração:

```bash
docker compose -f compose.test.yaml --profile runner run --rm testes
docker compose -f compose.test.yaml down -v
```
