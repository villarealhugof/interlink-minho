package pt.interlink.suporte;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Implementação em ficheiros do componente de suporte COMP07 (DOfertaGTFS).
 *
 * <p>Disponibiliza a B1 (COMP02) a oferta GTFS Schedule necessária para selecionar serviços
 * ativos: {@code calendar.txt}, {@code calendar_dates.txt}, {@code trips.txt} e
 * {@code stop_times.txt}. Pode ser carregada a partir da pasta GTFS ({@code dados/map/})
 * ou da amostra de teste ({@code dados/amostra.json}, gerada por
 * {@code scripts/preparar_amostra.py}), que usa os mesmos nomes de ficheiros e colunas.</p>
 *
 * <p>Regra de calendário (especificação GTFS): um serviço está ativo numa data se a data estiver
 * entre {@code start_date} e {@code end_date} e o dia da semana tiver valor {@code 1} em
 * {@code calendar.txt}; depois aplicam-se as exceções de {@code calendar_dates.txt}
 * ({@code exception_type=1} acrescenta o serviço nessa data, {@code 2} remove-o).</p>
 */
public class RepositorioOfertaGtfs {

    /** Linha de {@code calendar.txt}. {@code dias[0]} = segunda-feira ... {@code dias[6]} = domingo. */
    public record Calendario(String serviceId, boolean[] dias, LocalDate inicio, LocalDate fim) {
    }

    /** Linha de {@code calendar_dates.txt}. */
    public record ExcecaoCalendario(String serviceId, LocalDate data, int exceptionType) {
    }

    /** Linha de {@code trips.txt} (apenas os campos usados por B1). */
    public record Viagem(String tripId, String routeId, String serviceId) {
    }

    /** Linha de {@code stop_times.txt}. As horas ficam em texto GTFS (podem ser &ge; 24:00:00). */
    public record HorarioParagem(String tripId, String stopId, int sequencia,
                                 String horaChegada, String horaPartida) {
    }

    private static final DateTimeFormatter DATA_GTFS = DateTimeFormatter.BASIC_ISO_DATE; // AAAAMMDD

    private final String ofertaVersion;
    private final List<Calendario> calendarios;
    private final List<ExcecaoCalendario> excecoes;
    private final List<Viagem> viagens;
    private final Map<String, List<HorarioParagem>> paragensPorViagem;

    /**
     * Construtor que recebe a oferta já carregada em memória.
     * Útil também para testes unitários sem dependência de ficheiros no disco.
     */
    public RepositorioOfertaGtfs(String ofertaVersion,
                                 List<Calendario> calendarios,
                                 List<ExcecaoCalendario> excecoes,
                                 List<Viagem> viagens,
                                 List<HorarioParagem> horarios) {
        this.ofertaVersion = ofertaVersion;
        this.calendarios = List.copyOf(calendarios);
        this.excecoes = List.copyOf(excecoes);
        this.viagens = List.copyOf(viagens);

        Map<String, List<HorarioParagem>> mapa = new HashMap<>();
        for (HorarioParagem h : horarios) {
            mapa.computeIfAbsent(h.tripId(), k -> new ArrayList<>()).add(h);
        }
        for (List<HorarioParagem> lista : mapa.values()) {
            lista.sort(Comparator.comparingInt(HorarioParagem::sequencia));
        }
        this.paragensPorViagem = mapa;
    }

    /**
     * Carrega a oferta a partir de uma pasta GTFS (ex.: {@code dados/map/}).
     *
     * @param pasta         pasta com {@code calendar.txt}, {@code calendar_dates.txt},
     *                      {@code trips.txt} e {@code stop_times.txt}.
     * @param ofertaVersion versão identificada da oferta (ex.: {@code TUB-2026-v1}).
     * @throws IOException se algum ficheiro não existir ou não puder ser lido.
     */
    public static RepositorioOfertaGtfs carregarDePasta(Path pasta, String ofertaVersion) throws IOException {
        return new RepositorioOfertaGtfs(
                ofertaVersion,
                lerCsv(pasta.resolve("calendar.txt")).stream().map(RepositorioOfertaGtfs::paraCalendario).toList(),
                lerCsv(pasta.resolve("calendar_dates.txt")).stream().map(RepositorioOfertaGtfs::paraExcecao).toList(),
                lerCsv(pasta.resolve("trips.txt")).stream().map(RepositorioOfertaGtfs::paraViagem).toList(),
                lerCsv(pasta.resolve("stop_times.txt")).stream().map(RepositorioOfertaGtfs::paraHorario).toList()
        );
    }

    /**
     * Carrega a oferta a partir da amostra de teste (ex.: {@code dados/amostra.json}).
     * A versão da oferta é lida do campo {@code ofertaVersion} da amostra.
     *
     * @throws IOException se o ficheiro não existir ou tiver JSON inválido.
     */
    public static RepositorioOfertaGtfs carregarDeAmostra(Path ficheiro) throws IOException {
        JsonNode raiz = new ObjectMapper().readTree(ficheiro.toFile());
        return new RepositorioOfertaGtfs(
                raiz.path("ofertaVersion").asText(),
                linhasJson(raiz.path("calendar")).stream().map(RepositorioOfertaGtfs::paraCalendario).toList(),
                linhasJson(raiz.path("calendar_dates")).stream().map(RepositorioOfertaGtfs::paraExcecao).toList(),
                linhasJson(raiz.path("trips")).stream().map(RepositorioOfertaGtfs::paraViagem).toList(),
                linhasJson(raiz.path("stop_times")).stream().map(RepositorioOfertaGtfs::paraHorario).toList()
        );
    }

    /** Versão identificada da oferta carregada (ex.: {@code TUB-2026-v1}). */
    public LocalDate inicio() {
        return calendarios.stream().map(Calendario::inicio).min(LocalDate::compareTo).orElseThrow();
    }

    public LocalDate fim() {
        return calendarios.stream().map(Calendario::fim).max(LocalDate::compareTo).orElseThrow();
    }

    public boolean cobre(LocalDate data) {
        return calendarios.stream().anyMatch(c -> !data.isBefore(c.inicio()) && !data.isAfter(c.fim()));
    }

    public void validar(Set<String> paragens, Set<String> linhas) {
        Set<String> servicos = new java.util.HashSet<>();
        Set<String> ids = new java.util.HashSet<>();
        if (viagens.isEmpty() || calendarios.isEmpty()) throw new IllegalArgumentException("Oferta vazia");
        for (Calendario c : calendarios) {
            if (c.serviceId().isBlank() || !servicos.add(c.serviceId()) || c.fim().isBefore(c.inicio()))
                throw new IllegalArgumentException("Calendário inválido");
        }
        for (ExcecaoCalendario e : excecoes) {
            if (!servicos.contains(e.serviceId()) || (e.exceptionType() != 1 && e.exceptionType() != 2))
                throw new IllegalArgumentException("Exceção inválida");
        }
        for (Viagem v : viagens) {
            if (v.tripId().isBlank() || !ids.add(v.tripId()) || !linhas.contains(v.routeId())
                    || !servicos.contains(v.serviceId()) || paragensDaViagem(v.tripId()).size() < 2)
                throw new IllegalArgumentException("Viagem inválida");
            int anterior = -1;
            for (HorarioParagem h : paragensDaViagem(v.tripId())) {
                if (!paragens.contains(h.stopId()) || h.sequencia() <= anterior
                        || TempoGtfs.paraSegundos(h.horaChegada()) > TempoGtfs.paraSegundos(h.horaPartida()))
                    throw new IllegalArgumentException("Horário inválido");
                anterior = h.sequencia();
            }
        }
        if (!ids.containsAll(paragensPorViagem.keySet())) throw new IllegalArgumentException("Horários órfãos");
    }

    public String ofertaVersion() {
        return ofertaVersion;
    }

    /** Viagens da oferta, pela ordem de {@code trips.txt}. */
    public List<Viagem> viagens() {
        return viagens;
    }

    /** Paragens de uma viagem, ordenadas por {@code stop_sequence}. Lista vazia se não houver. */
    public List<HorarioParagem> paragensDaViagem(String tripId) {
        return paragensPorViagem.getOrDefault(tripId, List.of());
    }

    /**
     * Serviços ativos numa data: primeiro {@code calendar.txt} (validade e dia da semana),
     * depois as exceções de {@code calendar_dates.txt} para essa data.
     *
     * @param data data de serviço (ex.: 2026-06-15).
     * @return conjunto de {@code service_id} ativos.
     */
    public Set<String> servicosAtivos(LocalDate data) {
        Set<String> ativos = new LinkedHashSet<>();
        int indiceDia = data.getDayOfWeek().getValue() - DayOfWeek.MONDAY.getValue(); // 0 = segunda

        for (Calendario c : calendarios) {
            boolean dentroDaValidade = !data.isBefore(c.inicio()) && !data.isAfter(c.fim());
            if (dentroDaValidade && c.dias()[indiceDia]) {
                ativos.add(c.serviceId());
            }
        }
        for (ExcecaoCalendario e : excecoes) {
            if (e.data().equals(data)) {
                if (e.exceptionType() == 1) {
                    ativos.add(e.serviceId());
                } else if (e.exceptionType() == 2) {
                    ativos.remove(e.serviceId());
                }
            }
        }
        return ativos;
    }

    // ---------------------------------------------------------------- conversão de linhas

    private static Calendario paraCalendario(Map<String, String> l) {
        String[] colunas = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"};
        boolean[] dias = new boolean[7];
        for (int i = 0; i < 7; i++) {
            if (!"1".equals(l.get(colunas[i])) && !"0".equals(l.get(colunas[i])))
                throw new IllegalArgumentException("Dia de calendário inválido");
            dias[i] = "1".equals(l.get(colunas[i]));
        }
        return new Calendario(l.get("service_id"), dias,
                LocalDate.parse(l.get("start_date"), DATA_GTFS),
                LocalDate.parse(l.get("end_date"), DATA_GTFS));
    }

    private static ExcecaoCalendario paraExcecao(Map<String, String> l) {
        return new ExcecaoCalendario(l.get("service_id"),
                LocalDate.parse(l.get("date"), DATA_GTFS),
                Integer.parseInt(l.get("exception_type")));
    }

    private static Viagem paraViagem(Map<String, String> l) {
        return new Viagem(l.get("trip_id"), l.get("route_id"), l.get("service_id"));
    }

    private static HorarioParagem paraHorario(Map<String, String> l) {
        return new HorarioParagem(l.get("trip_id"), l.get("stop_id"),
                Integer.parseInt(l.get("stop_sequence")),
                l.get("arrival_time"), l.get("departure_time"));
    }

    // ---------------------------------------------------------------- leitura de ficheiros

    /**
     * Lê um ficheiro GTFS em CSV, devolvendo cada linha como mapa coluna → valor.
     *
     * <p>Os quatro ficheiros usados por B1 em {@code dados/map/} não contêm aspas nem vírgulas
     * dentro dos valores (verificado), pelo que a separação simples por vírgula é suficiente.
     * Se aparecer uma aspa, a leitura falha em vez de interpretar mal a linha.</p>
     */
    private static List<Map<String, String>> lerCsv(Path ficheiro) throws IOException {
        List<String> linhas = Files.readAllLines(ficheiro, StandardCharsets.UTF_8);
        List<Map<String, String>> resultado = new ArrayList<>();
        if (linhas.isEmpty()) {
            return resultado;
        }
        String cabecalho = linhas.get(0).replace("\uFEFF", ""); // remove BOM, se existir
        String[] colunas = cabecalho.trim().split(",", -1);

        for (int n = 1; n < linhas.size(); n++) {
            String linha = linhas.get(n).trim();
            if (linha.isEmpty()) {
                continue;
            }
            if (linha.contains("\"")) {
                throw new IOException(ficheiro.getFileName() + " linha " + (n + 1)
                        + ": valores entre aspas não são suportados por este leitor.");
            }
            String[] valores = linha.split(",", -1);
            Map<String, String> registo = new HashMap<>();
            for (int i = 0; i < colunas.length && i < valores.length; i++) {
                registo.put(colunas[i].trim(), valores[i].trim());
            }
            resultado.add(registo);
        }
        return resultado;
    }

    /** Converte um array JSON de objetos (formato da amostra) em lista de mapas coluna → valor. */
    private static List<Map<String, String>> linhasJson(JsonNode array) {
        List<Map<String, String>> resultado = new ArrayList<>();
        for (JsonNode objeto : array) {
            Map<String, String> registo = new HashMap<>();
            objeto.fields().forEachRemaining(e -> registo.put(e.getKey(), e.getValue().asText()));
            resultado.add(registo);
        }
        return resultado;
    }
}