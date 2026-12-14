# Guião de Apresentação — InterLink Minho (6 a 7 minutos)

> **Como usar este guião:** lê o texto entre aspas com as tuas palavras (não precisa de ser decorado) e segue apenas as indicações `[Ação]` no ecrã em `http://localhost:8080`.  
> **Antes de entrar:** confirmar que os contentores estão de pé (`docker compose up -d`) e que `http://localhost:8080` mostra **`API disponível`** no canto superior direito.

---

## 0:00 – 0:45 · Abertura (no separador **Nova análise**)

`[Ação: estar na página inicial http://localhost:8080 e abrir rapidamente "Dados técnicos" no fundo da barra lateral]`

> «Bom dia/boa tarde. O que vamos mostrar hoje é o protótipo funcional do **InterLink Minho**, focado no **Pipeline B** — o motor que avalia se um passageiro consegue mesmo fazer transbordo nos transportes públicos da TUB e explica o porquê da decisão.
>
> Por trás desta interface não há um monolito: temos uma arquitetura **Pipes and Filters** real, onde cada etapa (`B1` a `B4`, persistência e rejeições) corre no seu próprio contentor Docker, a comunicar de forma assíncrona por **Apache Kafka** e com controlo de estado e persistência em **PostgreSQL**.
>
> Aqui em baixo nos *Dados técnicos* conseguimos confirmar que estamos ligados via Kafka, com a oferta planeada `TUB-2026-v1` (quase duas mil paragens), critérios versão `1.0` — mínimo de 2 minutos e espera prolongada acima de 20 minutos — e prazo global de 60 segundos por análise.»

`[Ação: fechar "Dados técnicos"]`

---

## 0:45 – 2:30 · Incremento 1 ao vivo (**Nova análise**)

### 1. Mostrar a pesquisa legível e o caso só com diretas
`[Ação: escrever "conde agrolongo" em Origem e "irmaos roby" em Destino para mostrar a pesquisa por nome; depois clicar em "Só ligações diretas" e em "Analisar percurso"]`

> «Começamos pelo caso de referência entre **Conde Agrolongo I (186)** e **Irmãos Roby (16)**, a 15 de junho entre as 8h e as 9h. Repare que o utilizador pesquisa pelo nome real das paragens sem ter de saber códigos técnicos de cor.
>
> Primeiro vou pedir **só ligações diretas** (`máximo de 0 transbordos`) para confirmar que a restrição é respeitada. Ao clicar em *Analisar percurso*, o pedido fica `Pendente` em PostgreSQL, entra no tópico `analise.pedido` e atravessa toda a cadeia até `Concluída`.»

`[Ação: assim que ficar "Concluída", clicar em "Ver resultado"]`

> «Como esperado, aparecem apenas as ligações diretas — incluindo a viagem `14_1`, de 3 minutos e 12 segundos — assinaladas como **Sem transbordo**, sem inventar classificações de transbordo onde não há mudança de autocarro.»

### 2. Submeter o caso completo com transbordo
`[Ação: clicar em "Nova análise" → clicar em "Exemplo com transbordo" → clicar em "Analisar percurso"]`

> «Agora vamos submeter exatamente o mesmo percurso permitindo **até 1 transbordo**. O sistema gera um novo `analysisId` único e um prazo de 60 segundos, e o painel de progresso acompanha os estados reais gravados na base de dados até ficar concluído.»

`[Ação: opcionalmente abrir 2 segundos "Ver detalhes técnicos" para apontar o analysisId e o envelope MSG01; depois clicar em "Ver resultado"]`

---

## 2:30 – 4:00 · Explicação e rastreabilidade (**Resultados**)

`[Ação: na lista de alternativas, apontar primeiro para a viagem direta 14_1 e depois abrir a linha "Via CARMO (MERCADO) · Viagens Linha 14 (14_1) e Linha 96 (96_5)"]`

> «Em **Resultados**, o passageiro vê logo as alternativas alinhadas para comparar horas e duração, pela ordem exata devolvida pelo backend.
>
> Temos a ligação direta (`14_1`, 3 minutos e 12 segundos), mas se abrirmos o caso de referência **via Carmo (Mercado)** — viagens `14_1` e `96_5` — vemos o percurso passo a passo: sai de Conde Agrolongo às 08:25:00, chega ao Carmo às 08:25:48 e o segundo autocarro parte às 08:40:48.
>
> Junto à paragem de transbordo está a explicação clara: há **15 minutos (900 segundos)** disponíveis, o mínimo é **2 minutos (120 segundos)**, é na mesma paragem logo são **0 segundos a pé**, e não ultrapassa os 20 minutos de espera prolongada — portanto o transbordo é **Viável**.»

`[Ação: expandir "Justificação original, regras e fontes" e depois no topo expandir "Origem e versões da decisão"]`

> «Para quem audita a decisão, não há caixas pretas: temos a justificação original gerada por `B4`, as regras aplicadas (`RB02`, `RB03`, `RB04`), a confirmação de que não há lacunas de dados, e no topo o selo de **Oferta planeada** (`RB06`) com a versão da oferta, critérios e fontes (`RB07`). Se for preciso, o envelope `MSG05` completo guardado em PostgreSQL também está logo ali em baixo.»

---

## 4:00 – 5:30 · Impacto de atrasos reais (**Reavaliação**)

`[Ação: clicar em "Reavaliação" na barra lateral; se ainda não houver execuções, clicar em "Executar todos"]`

> «No **Incremento 2**, passamos à reavaliação operacional com GTFS-Realtime. Como definimos no plano, isto é uma **reprodução offline** de uma captura real da TUB — 19 de outubro às 17:27:08, 70 atualizações no ficheiro `.pb` — sem depender de internet e usando exatamente os mesmos critérios `1.0`.
>
> Temos aqui os cinco cenários que validam os três comportamentos críticos:»

`[Ação: clicar em "Previsões disponíveis (RT01)"]`
> «Primeiro, **`RT01`**: temos previsões válidas para os dois autocarros. O tempo disponível passa de 512 para 604 segundos e a ligação mantém-se **Viável**.»

`[Ação: clicar em "Partida prevista em falta (RT02a)" e depois brevemente em "Correspondência ambígua na captura (RT02b)"]`
> «Segundo, **`RT02a`** e **`RT02b`**: quando falta uma previsão de partida ou quando há uma divergência real de sequência na captura `.pb`, o sistema ativa a regra **`RB09`**. Nunca substitui o que falta por zero nem mascara o horário planeado como se fosse uma previsão — marca explicitamente como em falta e preserva a avaliação planeada.»

`[Ação: clicar em "Perda de ligação (intervalo negativo) (RT03b)"]`
> «Por fim, **`RT03b`**, construído sobre um par real gerado por `B2`: no planeado tínhamos 207 segundos e o transbordo era viável, mas com o atraso capturado o segundo autocarro parte **antes** de o primeiro chegar. O intervalo fica negativo — **`-833 segundos`** (quase menos 14 minutos) — e a classificação passa imediatamente a **Inviável**.»

---

## 5:30 – 7:00 · Persistência, idempotência e rejeições (**Diagnóstico**)

`[Ação: clicar em "Diagnóstico" na barra lateral → clicar primeiro no separador local "Análises guardadas"]`

> «Para fechar, no separador **Diagnóstico** vemos o que está realmente persistido em PostgreSQL: as análises que acabámos de correr estão todas guardadas com o seu estado, etapa final e prazo `deadlineAt`.
>
> Para não termos de esperar 60 segundos ou corromper mensagens à mão durante a apresentação, deixámos aqui em baixo um painel de simulação controlada diretamente sobre o `COMP06`:»

`[Ação: clicar em "Mensagem repetida (T03)"]`
> «Em **`T03`**, reentregamos a `MSG05` de uma análise já concluída, simulando até uma chegada depois do prazo. O `COMP06` responde `DUPLICADA_PRESERVADA`: o estado mantém-se `Concluída` e continua a existir exatamente **1 resultado** na base de dados.»

`[Ação: clicar em "Prazo expirado (T05)" → esperar ~2 segundos → clicar no separador local "Rejeições" e abrir "Detalhes" da ocorrência PRAZO_EXPIRADO]`
> «Em **`T05`**, simulamos uma mensagem que chega depois de expirar o prazo de 60 segundos. O sistema nunca expõe resultados incompletos ou tardios: marca a análise como **`Expirada`**, grava **0 resultados** e coloca a ocorrência `PRAZO_EXPIRADO` na tabela de outbox.
>
> Como vimos agora ao mudar para **Rejeições**, os pendentes na outbox voltaram a `0` porque o publicador recuperável já enviou a ocorrência para o tópico Kafka `analise.rejeitados` e o consumidor de diagnóstico já a consolidou aqui com idempotência por `errorId`.»

---

## Fecho (15 segundos)

> «Em resumo, temos tanto o **Incremento 1** (oferta planeada fim-a-fim sobre Kafka e PostgreSQL) como o **Incremento 2** (reprodução offline GTFS-Realtime com `RB09` e intervalos negativos) e os mecanismos de idempotência e rejeições a funcionar e cobertos por mais de 130 testes automatizados. Estamos disponíveis para qualquer pergunta.»

---

## Respostas rápidas se o professor perguntar

- **«Os dados Realtime estão a vir em direto da TUB?»**  
  *«Não — por especificação do M3, reproduzimos offline a captura real de 19/10/2026 (`trip_updates (2).pb`) para garantir testes 100% reprodutíveis sem rede externa. O `vehicle_positions` ficou como complemento opcional fora do cálculo temporal.»*
- **«Onde está o caso `NAO_AVALIAVEL` por falta de percurso pedonal (`RB03`)?»**  
  *«Está validado nos testes automatizados de `B3`/`B4`: quando não há percurso verificável em `COMP08`, a análise segue o fluxo normal sem ir para `analise.rejeitados`, devolve `NAO_AVALIAVEL` e preenche `lacunasDados` com justificação.»*
- **«Porque não dá para editar os 120 segundos nem fazer login na interface?»**  
  *«Ficaram explicitamente fora do âmbito da interface de demonstração. Os critérios `1.0` são versionados em `COMP09` para garantir auditabilidade.»*
- **«E os outros cenários de integração (`T02`, `T04`, `T06`, `T07`, `T08`)?»**  
  *«Estão todos cobertos pela bateria JUnit 5 (incluindo testes contra Kafka e PostgreSQL reais) e registados em `docs/integracao.md` e `docs/evidencias/`.*»
