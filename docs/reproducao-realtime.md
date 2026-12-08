
# Reprodução offline de GTFS Realtime

## Objetivo

Disponibilizar a reprodução local da captura real GTFS
Realtime de 19 de outubro de 2026, sem dependência do MAP,
de serviços externos ou de uma ligação à Internet.

## Origem dos dados

- Ficheiro: dados/realtime/trip_updates (2).pb
- Versão GTFS Realtime: 2.0
- Instante UTC: 2026-10-19T16:27:08Z
- Hora local: 2026-10-19 17:27:08 (Europe/Lisbon)
- Atualizações de viagem: 70
- Origem: REPRODUCAO_CAPTURA_REAL_2026-10-19

A reprodução preserva a data original da captura e não
representa informação operacional em tempo real.

## Compilação e preparação

A partir da raiz do projeto, com as dependências Maven
previamente disponíveis:

```powershell
mvn -o compile
mvn -o dependency:copy-dependencies "-DincludeScope=runtime"
```

## Comandos de utilização (Windows)

### Resumo da captura

```powershell
java -cp "target/classes;target/dependency/*" pt.interlink.realtime.ReproducaoRealtimeCli
```

### Consulta por viagem

```powershell
java -cp "target/classes;target/dependency/*" pt.interlink.realtime.ReproducaoRealtimeCli --trip 85_27
```

### Consulta por paragem

```powershell
java -cp "target/classes;target/dependency/*" pt.interlink.realtime.ReproducaoRealtimeCli --stop 275
```

### Consulta por viagem e paragem

```powershell
java -cp "target/classes;target/dependency/*" pt.interlink.realtime.ReproducaoRealtimeCli --trip 85_27 --stop 275
```

## Integração com B1 e B2

O pacote pt.interlink.realtime disponibiliza:

- LeitorGtfsRealtime: descodificação do ficheiro protobuf.
- CapturaRealtime: metadados e atualizações de viagem.
- AtualizacaoViagem: identificação e previsões por viagem.
- PrevisaoParagem: identificação, sequência, estados
  operacionais, horários previstos e atrasos.
- ReproducaoRealtimeCli: consulta local por linha de comandos.

Exemplo de utilização programática:

```java
CapturaRealtime captura = new LeitorGtfsRealtime().ler(
    Path.of("dados/realtime/trip_updates (2).pb"),
    "REPRODUCAO_CAPTURA_REAL_2026-10-19"
);

var viagens = captura.atualizacoesPorViagem("85_27");

for (var viagem : viagens) {
    var previsoes = viagem.previsoesPorParagem("275");
}
```

## Tratamento da informação

- Os instantes absolutos são preservados.
- Os horários locais utilizam Europe/Lisbon.
- Os valores ausentes são preservados como null e
  apresentados na CLI como SEM_DADOS.
- Não são fabricadas previsões nem atrasos.
- São preservadas múltiplas correspondências.
- São preservados os estados operacionais.
- A CLI verifica o timestamp esperado da captura.

## Resultados da validação

- 70 atualizações de viagem na captura.
- 12 atualizações relativas à paragem 275.
- 43 atualizações de paragem na viagem 85_27.
- Chegada prevista da viagem 85_27 à paragem 275:
  18:00:26, em hora local.
- 14 testes automáticos do leitor.
- 9 testes automáticos da CLI.
- 66 testes executados no projeto, sem falhas ou erros.

## Limitações e responsabilidades

A reprodução utiliza uma única captura histórica, não
constituindo uma ligação a um feed Realtime ativo.

A oferta estática disponível termina a sua validade em
12 de outubro de 2026, antes da data da captura.

A correspondência com uma oferta estática válida, a
seleção de serviços e a pesquisa de alternativas são
responsabilidades de B1 e B2.

A avaliação e classificação dos transbordos são
responsabilidades de B3 e B4.

A validação conjunta com os responsáveis de B1 e B2
encontra-se pendente.
