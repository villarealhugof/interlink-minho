# Relatório M1 — InterLink Minho (Grupo 7 · ACSI 2026/2027)

> Documento de referência do Momento 1 (Pentágono Urbano — Barcelos, Braga, Vila Nova de Famalicão, Guimarães e Viana do Castelo), adicionado ao repositório para contexto e rastreabilidade entre M1, M2 e M3.
> Autores (Grupo 7): Miguel Gomes, Hugo Real, Bernardo Cunha, Pedro Fernandes e Simão Peixoto.

## 1. Visão e Posicionamento
- **Problema:** fragmentação da oferta de transporte público entre municípios, autoridades e operadores, dificultando a análise integrada de ligações intermunicipais, horários e transbordos mesmo com a agregação de dados no Minho Access Point (MAP).
- **Posicionamento:** sistema de apoio à decisão (SAD) para técnicos de mobilidade, coordenadores e gestores institucionais (e não uma aplicação destinada prioritariamente a passageiros).
- **Objetivos (O01–O06):** disponibilizar oferta programada GTFS (O01), identificar alternativas intermunicipais (O02), avaliar transbordos com regras explícitas e rastreáveis (O03), distinguir incompatibilidades de insuficiência de dados (O04), produzir indicadores e relatórios com proveniência e limites (O05), permitir evolução gradual para novos corredores e GTFS Realtime (O06).
- **Âmbito:**
  - *Primeira versão (GTFS Schedule):* importação/validação, consulta, análise de ligações, avaliação de transbordos, sinalização de problemas, indicadores, relatórios e configuração de critérios (hipótese de piloto inicial: corredor Braga–Guimarães, sujeita à cobertura dos feeds).
  - *Evolução (GTFS Realtime):* complementar oferta planeada com atualizações operacionais válidas; a ausência de dados Realtime nunca autoriza assumir pontualidade.
  - *Exclusões:* operação/alteração de horários, gestão de frotas, bilhética, monitorização contínua, recolha de procura real, simulação hipotética e API pública no MVP.
- **Calendário académico:** M1 (21/22 out. 2026), M2 (18/19 nov. 2026), M3 (16/17 dez. 2026).

## 2. Pressupostos, Restrições e Riscos Principais
- **Pressupostos (PR01–PR05):** disponibilidade de feeds no MAP (PR01), identificação de viagens/paragens/calendários ou lacunas (PR02), critérios de transferência documentados (PR03), âmbito compatível com prazos (PR04), Realtime condicionado à verificação de acesso, atualização e associação ao Schedule (PR05).
- **Restrições:** cobertura/qualidade dos feeds; proximidade em linha reta não comprova percurso pedonal acessível; prazos académicos; o Pentágono analisa mas não intervém diretamente na operação.
- **Riscos (R01–R08):**
  - `R01` Cobertura insuficiente do GTFS (Média / Alto) — mitigação: inspeção e eventual ajuste do piloto.
  - `R02` Inconsistência entre fontes (Média / Alto).
  - `R03` Transferências mal estimadas (Média / Alto) — mitigação: critérios documentados e estado indeterminado (`NAO_AVALIAVEL`).
  - `R04` Confusão entre o real e o planeado (Média / Alto).
  - `R05` Dependência de stakeholders (Média / Médio).
  - `R06` Alargamento prematuro do âmbito (Alta / Alto) — mitigação: entregas incrementais.
  - `R07` Dados Realtime indisponíveis ou desatualizados (Alta / Alto).
  - `R08` Falta de reprodutibilidade (Média / Médio).

## 3. Benchmarking e Limitações
- **Referências analisadas:** Transitland (Atlas, DMFR, `transitland-lib`) e OpenTripPlanner (GTFS + OpenStreetMap + GTFS Realtime + algoritmo RAPTOR).
- **Limitações (L01–L06):** cobertura (L01), oferta planeada ≠ execução real (L02), dados para transferências pedonais (L03), integração entre feeds distintos (L04), acesso a Realtime contínuo (L05), âmbito e prazo do primeiro protótipo (L06).

## 4. Requisitos Funcionais (RF01–RF15)
| ID | Requisito | Prioridade | UC |
|---|---|---|---|
| RF01 | Importar e Validar Dados GTFS Schedule | Must | UC06 |
| RF02 | Consultar Oferta de Transporte | Must | UC01 |
| RF03 | Analisar Ligações Intermunicipais | Must | UC02 |
| RF04 | Avaliar Transbordos (incluindo deslocação pedonal sem dupla contabilização) | Must | UC02 |
| RF05 | Identificar e Sinalizar Problemas Potenciais (distinguindo insuficiência de dados) | Must | UC02 / UC03.1 |
| RF06 | Consultar Indicadores de Mobilidade (`IND01`–`IND05`) | Must | UC03.2 |
| RF07 | Gerar Relatórios de Análise (PDF/CSV com proveniência) | Must | UC04 |
| RF08 | Configurar Critérios de Análise (tempo mínimo, velocidade pedonal e limiar de espera) | Must | UC05 |
| RF09 | Visualizar Ligações Geograficamente | Should | UC01 / UC02 |
| RF12 | Consultar Problemas de Articulação | Must | UC03.1 |
| RF13 | Gerir Fontes de Dados | Should | UC07 |
| RF10 | Simular Alterações de Horários | Futuro | Roadmap |
| RF11 | Disponibilizar Resultados por API | Futuro | Roadmap |
| RF14 | Integrar Atualizações GTFS Realtime | Futuro | Evolução UC06 |
| RF15 | Reavaliar Ligações com Dados Realtime | Futuro | Evolução UC02 |

## 5. Requisitos Não Funcionais (RNF01–RNF07)
- `RNF01` Interoperabilidade (Must)
- `RNF02` Rastreabilidade (Must)
- `RNF03` Fiabilidade — proibido concluir como comprovado perante dados insuficientes (Must)
- `RNF04` Reprodutibilidade determinística (Must)
- `RNF05` Usabilidade sem exigir leitura direta dos ficheiros GTFS (Should)
- `RNF06` Evolutividade para mais concelhos e GTFS Realtime (Should)
- `RNF07` Segurança, RBAC para Administrador e conformidade RGPD (Must)

## 6. Regras de Negócio (RB01–RB09)
- `RB01` Calendários e Exceções de Serviço (`calendar.txt` e `calendar_dates.txt`, sem excluir feriados automaticamente).
- `RB02` Tempo Mínimo de Transbordo (acrescentando deslocação pedonal entre paragens distintas sem dupla contabilização).
- `RB03` Deslocação Pedonal entre Paragens (apenas com dados verificáveis; linha reta não comprova acessibilidade).
- `RB04` Espera Excessiva (apenas acima de limiar explícito configurado).
- `RB05` Cobertura e Insuficiência de Dados (distinguir inexistência de serviço de falta de dados).
- `RB06` Oferta Planeada e Dados Operacionais (identificar claramente oferta planeada na Fase 1).
- `RB07` Fontes e Limitações dos Relatórios (preservar sempre fontes, versão, período, parâmetros e limitações).
- `RB08` Autorização de Alterações (restrito ao Administrador).
- `RB09` Ausência de Atualizações Realtime (nunca interpretar ausência de dados Realtime como prova de pontualidade).

## 7. Indicadores Propostos (`IND01`–`IND05`) e Casos de Uso (`UC01`–`UC07`)
- **Indicadores:** `IND01` Proporção de transbordos viáveis (%), `IND02` Tempo médio entre serviços (min), `IND03` Proporção de esperas prolongadas (%), `IND04` Alternativas por hora, `IND05` Cobertura de dados (condicional).
- **Atores:** Técnico de Mobilidade, Gestor/Coordenador, Administrador do Sistema.
- **Casos de Uso:** `UC01` Consultar Oferta, `UC02` Analisar Ligação Intermunicipal, `UC03.1` Consultar Problemas de Articulação, `UC03.2` Consultar Indicadores de Mobilidade, `UC04` Gerar Relatório de Análise, `UC05` Configurar Critérios de Análise, `UC06` Importar Dados para Análise, `UC07` Gerir Fontes de Dados.
