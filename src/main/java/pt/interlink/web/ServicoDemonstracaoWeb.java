package pt.interlink.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import pt.interlink.avaliacao.AvaliadorRealtimeB3;
import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.classificacao.ClassificadorRealtimeB4;
import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.pedido.PedidoAnalise;
import pt.interlink.pedido.SubmissaoPedido;
import pt.interlink.persistencia.ContratoEstadoPipeline;
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.PersistenciaRealtimeComp06;
import pt.interlink.persistencia.ProcessadorPersistenciaComp06;
import pt.interlink.persistencia.RegistoAnalise;
import pt.interlink.persistencia.ResultadoAnalisePersistido;
import pt.interlink.persistencia.ResultadoPersistenciaComp06;
import pt.interlink.persistencia.ResultadoRealtimePersistido;
import pt.interlink.pesquisa.PesquisadorAlternativasB2;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.LeitorGtfsRealtime;
import pt.interlink.rejeitados.OcorrenciaPendente;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.rejeitados.RegistoDiagnostico;
import pt.interlink.selecao.SeletorServicosB1;
import pt.interlink.suporte.CriterioAvaliacao;
import pt.interlink.suporte.PrevisaoOperacionalTransbordo;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.RepositorioOfertaGtfs;
import pt.interlink.web.CatalogoParagensGtfs.LinhaGtfs;
import pt.interlink.web.CatalogoParagensGtfs.ParagemGtfs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Fachada de aplicação dos endpoints HTTP da interface de demonstração (tarefas 26 a 28),
 * articulando {@code COMP01} (submissão de pedidos), {@code COMP06} (consulta de estado,
 * resultados, diagnóstico e simulações T03/T05) e a reprodução offline do Incremento 2
 * ({@code RT01}–{@code RT03} sobre {@code dados/realtime/trip_updates (2).pb}).
 */
public class ServicoDemonstracaoWeb {

    public static final String SCHEMA_VERSION_PADRAO = "1.0";
    public static final String OFERTA_PLANEADA_PADRAO = "TUB-2026-v1";
    public static final String OFERTA_OUTUBRO = "TUB-2026-v1-amostra-20261019";
    public static final String CRITERIOS_PADRAO = "1.0";
    public static final String ORIGEM_CAPTURA_REAL = "REPRODUCAO_CAPTURA_REAL_2026-10-19";

    @FunctionalInterface
    public interface EnviadorMsg01 {
        void enviar(EnvelopeMensagem msg01) throws Exception;
    }

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final ContratoEstadoPipeline repositorio;
    private final EnviadorMsg01 enviadorMsg01;
    private final String descricaoModoEnvio;
    private final Path pastaDados;
    private final Path pastaExemplos;
    private final Clock clock;

    private final CatalogoParagensGtfs catalogo;
    private final AtualizadorOferta ofertas;
    private final MonitorRealtime monitor;

    AtualizadorOferta.Resultado verificarAgora() {
        var resultado = ofertas.verificarAgora();
        if (resultado != AtualizadorOferta.Resultado.EM_CURSO) monitor.verificar();
        return resultado;
    }

    public void iniciarAtualizacao() {
        ofertas.iniciar();
        monitor.iniciar();
    }
    private final RepositorioCriterios repositorioCriterios;
    private final RepositorioGeografiaPedonal repositorioGeografia;
    private final RepositorioOfertaGtfs ofertaCompletaMap;
    private final RepositorioOfertaGtfs amostraOutubro;
    private final CapturaRealtime capturaOutubro;

    private final AvaliadorRealtimeB3 avaliadorRealtimeB3;
    private final ClassificadorRealtimeB4 classificadorRealtimeB4;
    private final PersistenciaRealtimeComp06 persistenciaRealtimeComp06;
    private final AtomicLong contadorOffsetsSimulados = new AtomicLong(500L);

    public ServicoDemonstracaoWeb(
            ContratoEstadoPipeline repositorio,
            EnviadorMsg01 enviadorMsg01,
            String descricaoModoEnvio,
            Path pastaDados,
            Path pastaExemplos,
            Clock clock
    ) throws IOException {
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio é obrigatório");
        this.enviadorMsg01 = Objects.requireNonNull(enviadorMsg01, "enviadorMsg01 é obrigatório");
        this.descricaoModoEnvio = descricaoModoEnvio == null ? "kafka" : descricaoModoEnvio;
        this.pastaDados = Objects.requireNonNull(pastaDados, "pastaDados é obrigatória");
        this.pastaExemplos = Objects.requireNonNull(pastaExemplos, "pastaExemplos é obrigatória");
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");

        this.catalogo = CatalogoParagensGtfs.carregarDePastaGtfs(pastaDados.resolve("map"));
        this.repositorioCriterios = RepositorioCriterios.carregarDeFicheiro(pastaDados.resolve("criterios.json"));
        this.repositorioGeografia = RepositorioGeografiaPedonal.carregarDeFicheiro(
                pastaDados.resolve("geografia_pedonal.json")
        );
        this.ofertaCompletaMap = RepositorioOfertaGtfs.carregarDePasta(
                pastaDados.resolve("map"), OFERTA_PLANEADA_PADRAO
        );
        this.ofertas = new AtualizadorOferta(pt.interlink.suporte.VersoesOferta.raiz(pastaDados),
                pastaDados.resolve("map"), new AtualizadorOferta.Oferta(ofertaCompletaMap, catalogo), clock);
        this.monitor = new MonitorRealtime(clock, System.getenv("GTFS_RT_URL"),
                Long.parseLong(System.getenv().getOrDefault("GTFS_RT_MAX_IDADE_SEG", "90")));
        this.amostraOutubro = RepositorioOfertaGtfs.carregarDeAmostra(
                pastaDados.resolve("amostra_2026-10-19.json")
        );
        this.capturaOutubro = new LeitorGtfsRealtime().ler(
                pastaDados.resolve("realtime").resolve("trip_updates (2).pb"),
                ORIGEM_CAPTURA_REAL
        );

        this.avaliadorRealtimeB3 = new AvaliadorRealtimeB3(repositorioCriterios, repositorioGeografia);
        this.classificadorRealtimeB4 = new ClassificadorRealtimeB4(repositorioCriterios);
        this.persistenciaRealtimeComp06 = new PersistenciaRealtimeComp06(repositorio, clock,
                () -> "RT-" + UUID.randomUUID());
    }

    /**
     * Cria um {@link EnviadorMsg01} em processo (sem precisar de Kafka ativo), executando
     * sequencialmente {@code B1 -> B2 -> B3 -> B4 -> COMP06} sobre o {@link ContratoEstadoPipeline}.
     * Útil para testes HTTP locais e pré-visualização autónoma.
     */
    public static EnviadorMsg01 criarEnviadorPipelineLocal(
            ContratoEstadoPipeline repositorio,
            Path pastaDados,
            Clock clock
    ) throws IOException {
        RepositorioOfertaGtfs oferta = RepositorioOfertaGtfs.carregarDePasta(
                pastaDados.resolve("map"), OFERTA_PLANEADA_PADRAO
        );
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(pastaDados.resolve("criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(
                pastaDados.resolve("geografia_pedonal.json")
        );

        SeletorServicosB1 b1 = new SeletorServicosB1(clock, () -> UUID.randomUUID().toString(),
                new pt.interlink.suporte.VersoesOferta(oferta,
                        pt.interlink.suporte.VersoesOferta.raiz(pastaDados))::obter);
        PesquisadorAlternativasB2 b2 = new PesquisadorAlternativasB2(clock, () -> UUID.randomUUID().toString(), geografia);
        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia, clock, () -> UUID.randomUUID().toString());
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios, clock, () -> UUID.randomUUID().toString());
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repositorio, clock);

        return msg01 -> {
            Instant t = clock.instant();
            String msg01Json = MensagemJson.escrever(msg01);

            String msg02Json = b1.selecionarJson(msg01Json);
            EnvelopeMensagem msg02 = MensagemJson.ler(msg02Json);
            repositorio.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, msg01.analysisId(), msg01.messageId(), t);

            String msg03Json = b2.pesquisarJson(msg02Json);
            EnvelopeMensagem msg03 = MensagemJson.ler(msg03Json);
            repositorio.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, msg02.analysisId(), msg02.messageId(), t);

            String msg04Json = b3.avaliarJson(msg03Json);
            EnvelopeMensagem msg04 = MensagemJson.ler(msg04Json);
            repositorio.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, msg03.analysisId(), msg03.messageId(), t);

            String msg05Json = b4.classificarJson(msg04Json);
            repositorio.registarConclusaoEtapa(EtapaPipeline.COMP05_B4, msg04.analysisId(), msg04.messageId(), t);

            comp06.processarJson(msg05Json, new OrigemMensagem("analise.resultados-classificados", 0, 1L));
        };
    }

    /** GET /api/estado */
    public ObjectNode obterEstadoSistema() {
        List<RegistoAnalise> analises = repositorio.listarAnalises();
        List<OcorrenciaPendente> pendentes = repositorio.listarOcorrenciasPendentes();
        List<RegistoDiagnostico> diagnosticos = repositorio.listarDiagnosticos();
        List<ResultadoRealtimePersistido> reavaliacoes = repositorio.listarResultadosRealtime();

        long concluidas = analises.stream().filter(a -> a.estado() == EstadoAnalise.CONCLUIDA).count();
        long expiradas = analises.stream().filter(a -> a.estado() == EstadoAnalise.EXPIRADA).count();
        long falhadas = analises.stream().filter(a -> a.estado() == EstadoAnalise.FALHADA).count();
        long emCurso = analises.stream().filter(a -> !a.estado().isTerminal()).count();

        ObjectNode raiz = MAPPER.createObjectNode();
        raiz.put("status", "OK");
        raiz.put("modoTransporte", descricaoModoEnvio);
        raiz.put("schemaVersion", SCHEMA_VERSION_PADRAO);
        var ativa = ofertas.ativa();
        var catalogo = ativa.catalogo();
        raiz.put("ofertaPlaneadaVersion", ativa.id());
        ofertas.descrever(raiz, ativa);
        monitor.descrever(raiz);
        ObjectNode alertas = AlertasQualidadeDados.avaliar(
                ativa,
                ofertas.ofertaAnterior(),
                raiz.path("gtfs"),
                raiz.path("realtime"),
                analises,
                ofertas.ultimoHistorico(),
                clock
        );
        raiz.set("alertasQualidade", alertas.path("alertas"));
        raiz.set("resumoAlertas", alertas.path("resumo"));
        raiz.put("ofertaOutubroVersion", OFERTA_OUTUBRO);
        raiz.put("criteriosVersion", CRITERIOS_PADRAO);
        raiz.put("prazoGlobalSeg", pt.interlink.suporte.ConfiguracaoPipeline.prazoSegundos());
        raiz.put("totalParagensCatalogadas", catalogo.paragens().size());

        Optional<CriterioAvaliacao> critOpt = repositorioCriterios.obterPorVersao(CRITERIOS_PADRAO);
        critOpt.ifPresent(c -> {
            ObjectNode cNode = raiz.putObject("criterios");
            cNode.put("criteriosVersion", c.criteriosVersion());
            cNode.put("fonteId", c.fonteId());
            cNode.put("tempoMinimoSeg", c.tempoMinimoSeg());
            cNode.put("limiarEsperaProlongadaSeg", c.limiarEsperaProlongadaSeg());
            cNode.put("velocidadePedonalMps", c.velocidadePedonalMps());
        });

        ObjectNode capNode = raiz.putObject("capturaRealtime");
        capNode.put("ficheiro", "dados/realtime/trip_updates (2).pb");
        capNode.put("versaoGtfsRealtime", capturaOutubro.versaoGtfsRealtime());
        capNode.put("instanteUtc", capturaOutubro.instanteCaptura().toString());
        capNode.put("instanteLocal", "2026-10-19 17:27:08 WEST (Europe/Lisbon)");
        capNode.put("origemCaptura", capturaOutubro.origemCaptura());
        capNode.put("totalAtualizacoesViagem", capturaOutubro.numeroAtualizacoes());
        capNode.put("viagensCompativeis", 59);
        capNode.put("ocorrenciasParagem275", capturaOutubro.previsoesPorParagem("275").size());

        ObjectNode contadores = raiz.putObject("contadores");
        contadores.put("totalAnalises", analises.size());
        contadores.put("concluidas", concluidas);
        contadores.put("expiradas", expiradas);
        contadores.put("falhadas", falhadas);
        contadores.put("emCurso", emCurso);
        contadores.put("pendentesOutbox", pendentes.size());
        contadores.put("diagnosticosRejeitados", diagnosticos.size());
        contadores.put("reavaliacoesRealtime", reavaliacoes.size());

        return raiz;
    }

    /** GET /api/paragens */
    public ObjectNode listarParagens(String termoPesquisa, int limite) {
        var catalogo = ofertas.ativa().catalogo();
        int lim = limite <= 0 ? 300 : Math.min(limite, 2500);
        List<ParagemGtfs> lista = catalogo.pesquisarParagens(termoPesquisa, lim);

        ObjectNode raiz = MAPPER.createObjectNode();
        raiz.put("totalCatalogo", catalogo.paragens().size());
        ArrayNode arr = raiz.putArray("paragens");
        for (ParagemGtfs p : lista) {
            ObjectNode n = arr.addObject();
            n.put("stopId", p.stopId());
            n.put("nome", p.nome());
            if (p.lat() != null) {
                n.put("lat", p.lat());
            }
            if (p.lon() != null) {
                n.put("lon", p.lon());
            }
        }
        return raiz;
    }

    /** POST /api/analises — COMP01 submissão de pedido */
    public ObjectNode submeterAnalise(JsonNode body) throws Exception {
        return submeter(body, null);
    }

    private ObjectNode submeter(JsonNode body, String anterior) throws Exception {
        if (body == null || !body.isObject()) {
            throw new IllegalArgumentException("O corpo do pedido deve ser um objeto JSON válido.");
        }

        String origemId = textoObrigatorio(body, "origemId");
        String destinoId = textoObrigatorio(body, "destinoId");
        LocalDate dataAnalise = parseData(textoObrigatorio(body, "dataAnalise"));
        LocalTime horaInicio = parseHora(textoObrigatorio(body, "horaInicio"), "horaInicio");
        LocalTime horaFim = parseHora(textoObrigatorio(body, "horaFim"), "horaFim");

        JsonNode maxNode = body.get("maxTransbordos");
        if (maxNode == null || !maxNode.isIntegralNumber() || !maxNode.canConvertToInt()) {
            throw new IllegalArgumentException("O campo maxTransbordos deve ser um número inteiro >= 0.");
        }
        int maxTransbordos = maxNode.asInt();

        ofertas.antesDaAnalise();
        monitor.verificarSeNecessario();
        SelecaoOferta.DecisaoOferta decisaoOferta = ofertas.escolherComExplicacao(
                dataAnalise, origemId, destinoId, monitor.capturaValida());
        String ofertaVersion = decisaoOferta.versao();
        if (anterior != null && (ofertaVersion.equals(anterior) || !ofertaVersion.equals(ofertas.ativa().id())))
            throw new IllegalArgumentException("Não há uma nova oferta ativa compatível com este pedido.");
        String criteriosVersion = body.path("criteriosVersion").asText(CRITERIOS_PADRAO);
        if (criteriosVersion.isBlank()) {
            criteriosVersion = CRITERIOS_PADRAO;
        }

        PedidoAnalise pedido = new PedidoAnalise(
                origemId, destinoId, dataAnalise, horaInicio, horaFim, maxTransbordos
        );

        SubmissaoPedido submissao = new SubmissaoPedido(clock);
        EnvelopeMensagem msg01 = submissao.criarMensagem(
                pedido, SCHEMA_VERSION_PADRAO, ofertaVersion, criteriosVersion
        );

        RegistoAnalise registo = repositorio.registarAnalisePendente(msg01, msg01.timestamp());
        enviadorMsg01.enviar(msg01);

        // Relê o estado após o envio (no modo em processo já poderá estar Concluída; em Kafka estará Pendente)
        RegistoAnalise atualizado = repositorio.obterAnalise(msg01.analysisId()).orElse(registo);

        ObjectNode resposta = MAPPER.createObjectNode();
        resposta.set("analise", mapearAnalise(atualizado));
        resposta.set("msg01", MAPPER.valueToTree(msg01));
        resposta.put("ofertaHistorica", !ofertaVersion.equals(ofertas.ativa().id()));
        resposta.set("explicacaoOferta", decisaoOferta.explicacao());
        return resposta;
    }

    ObjectNode analisarZip(byte[] bytes) throws IOException {
        return ofertas.analisarZip(bytes);
    }

    ObjectNode painelGtfs(String comparar) {
        var painel = ofertas.painel(comparar);
        monitor.descrever(painel);
        ObjectNode alertas = AlertasQualidadeDados.avaliar(
                ofertas.ativa(),
                ofertas.ofertaAnterior(),
                painel.path("gtfs"),
                painel.path("realtime"),
                repositorio.listarAnalises(),
                painel.path("historico"),
                clock
        );
        painel.set("alertasQualidade", alertas.path("alertas"));
        painel.set("resumoAlertas", alertas.path("resumo"));
        return painel;
    }

    /** GET /api/analises/{analysisId}/mapa?alternativa={altId} */
    public Optional<ObjectNode> obterMapaAnalise(String analysisId, String alternativaId) {
        Optional<ResultadoAnalisePersistido> resOpt = repositorio.obterResultado(analysisId);
        if (resOpt.isEmpty()) {
            return Optional.empty();
        }
        ResultadoAnalisePersistido res = resOpt.get();
        AtualizadorOferta.Oferta oferta = null;
        Path pastaOferta = null;
        try {
            oferta = ofertas.obter(res.ofertaVersion());
            pastaOferta = ofertas.pastaDaVersao(res.ofertaVersion());
        } catch (RuntimeException ignored) {
            // Oferta histórica sem ficheiros em disco — usa fallback sem coordenadas.
        }
        return Optional.of(GeometriaPercursoGtfs.construir(
                res, alternativaId, oferta, pastaOferta, repositorioGeografia));
    }

    private ResultadoAnalisePersistido resultadoOriginal(String id) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Indique uma análise concluída.");
        return repositorio.obterResultado(id)
                .orElseThrow(() -> new IllegalArgumentException("Resultado ainda indisponível."));
    }

    ObjectNode reavaliarOferta(String id) throws Exception {
        var original = resultadoOriginal(id);
        var pedido = (ObjectNode) original.pedido().deepCopy();
        pedido.put("criteriosVersion", original.criteriosVersion());
        var nova = submeter(pedido, original.ofertaVersion());
        nova.put("originalId", id);
        return nova;
    }

    ObjectNode atualidadeAnalise(String id) {
        var original = resultadoOriginal(id);
        var pedido = original.pedido();
        var data = parseData(pedido.path("dataAnalise").asText());
        var n = MAPPER.createObjectNode();
        n.put("novaOferta", ofertas.maisRecente(original.ofertaVersion(), data,
                pedido.path("origemId").asText(), pedido.path("destinoId").asText()));
        n.put("ativa", ofertas.ativa().id());
        n.put("versao", original.ofertaVersion());
        n.put("alternativas", original.alternativas().size());
        int viaveis = 0;
        for (var alt : original.alternativas()) {
            boolean viavel = true;
            for (var tr : alt.path("transbordos"))
                if (!"VIAVEL".equals(tr.path("classificacao").asText())) viavel = false;
            if (viavel) viaveis++;
        }
        n.put("viaveis", viaveis);
        var previsoes = n.putArray("previsoes");
        var captura = monitor.descrever(n);
        if (captura == null) return n;
        if (!data.equals(captura.instanteCapturaLocal().toLocalDate()) ||
                !original.ofertaVersion().equals(ofertas.ativa().id())) {
            n.put("aviso", "A captura não corresponde à data ou à oferta da análise.");
            return n;
        }
        var dados = ofertas.obter(original.ofertaVersion()).dados();
        var filtrada = new CapturaRealtime(captura.versaoGtfsRealtime(), captura.instanteCaptura(),
                captura.origemCaptura(), captura.atualizacoes().stream()
                        .filter(v -> v.dataServico() == null || data.equals(v.dataServico())).toList());
        for (var alt : original.alternativas()) {
            for (var tr : alt.path("transbordos")) {
                var entrada = avaliadorRealtimeB3.extrairPrevisaoTransbordo(tr, data.toString(),
                        original.ofertaVersion(), original.criteriosVersion(), dados, filtrada);
                var avaliacao = classificadorRealtimeB4.classificar(avaliadorRealtimeB3.avaliar(entrada));
                boolean cancelada = java.util.stream.Stream.of("tripChegadaId", "tripPartidaId")
                        .map(campo -> filtrada.atualizacoesPorViagem(tr.path(campo).asText()))
                        .anyMatch(lista -> lista.size() == 1 && "CANCELED".equals(lista.getFirst().scheduleRelationship()));
                if (cancelada || avaliacao.hasNonNull("classificacaoPrevista")) {
                    var linha = previsoes.addObject();
                    linha.put("alternativa", alt.path("alternativaId").asText());
                    linha.put("transbordo", tr.path("transbordoId").asText());
                    linha.put("planeado", tr.path("classificacao").asText());
                    linha.put("previsto", cancelada ? "VIAGEM CANCELADA" : avaliacao.path("classificacaoPrevista").asText());
                    linha.set("tempoPrevistoSeg", avaliacao.path("tempoPrevistoSeg"));
                    linha.put("motivo", cancelada ? "Viagem cancelada" : avaliacao.path("justificacaoComparativa").asText());
                }
            }
        }
        if (previsoes.isEmpty()) n.put("aviso", "Sem previsões compatíveis para estes transbordos.");
        return n;
    }

    /** GET /api/analises */
    public ObjectNode listarAnalises() {
        ObjectNode raiz = MAPPER.createObjectNode();
        ArrayNode arr = raiz.putArray("analises");
        for (RegistoAnalise a : repositorio.listarAnalises()) {
            arr.add(mapearAnalise(a));
        }
        return raiz;
    }

    /** GET /api/analises/{analysisId} */
    public Optional<ObjectNode> obterDetalheAnalise(String analysisId) {
        Optional<RegistoAnalise> analiseOpt = repositorio.obterAnalise(analysisId);
        if (analiseOpt.isEmpty()) {
            return Optional.empty();
        }

        RegistoAnalise analise = analiseOpt.get();
        ObjectNode raiz = MAPPER.createObjectNode();
        raiz.set("analise", mapearAnalise(analise));

        Optional<ResultadoAnalisePersistido> resOpt = repositorio.obterResultado(analysisId);
        if (resOpt.isPresent()) {
            raiz.set("resultado", mapearResultadoEnriquecido(resOpt.get()));
        } else {
            raiz.putNull("resultado");
        }

        ArrayNode ocorrencias = raiz.putArray("ocorrencias");
        for (RegistoDiagnostico d : repositorio.listarDiagnosticos()) {
            if (analysisId.equals(d.ocorrencia().analysisId())) {
                ObjectNode o = MAPPER.valueToTree(d.ocorrencia());
                o.put("origemRegisto", "DIAGNOSTICO_REJEITADOS");
                o.put("registadoEm", d.registadoEm().toString());
                ocorrencias.add(o);
            }
        }
        for (OcorrenciaPendente p : repositorio.listarOcorrenciasPendentes()) {
            if (analysisId.equals(p.ocorrencia().analysisId())) {
                ObjectNode o = MAPPER.valueToTree(p.ocorrencia());
                o.put("origemRegisto", "OUTBOX_PENDENTE");
                o.put("criadoEm", p.criadoEm().toString());
                ocorrencias.add(o);
            }
        }

        return Optional.of(raiz);
    }

    /** GET /api/realtime */
    public ObjectNode obterDadosRealtime() {
        ObjectNode raiz = MAPPER.createObjectNode();

        ObjectNode banner = raiz.putObject("captura");
        banner.put("modo", "REPRODUÇÃO OFFLINE DE CAPTURA REAL");
        banner.put("ficheiro", "dados/realtime/trip_updates (2).pb");
        banner.put("versaoGtfsRealtime", capturaOutubro.versaoGtfsRealtime());
        banner.put("instanteUtc", capturaOutubro.instanteCaptura().toString());
        banner.put("instanteLocal", "2026-10-19 17:27:08 WEST");
        banner.put("fusoHorario", "Europe/Lisbon");
        banner.put("origemCaptura", capturaOutubro.origemCaptura());
        banner.put("ofertaOutubroVersion", OFERTA_OUTUBRO);
        banner.put("criteriosVersion", CRITERIOS_PADRAO);
        banner.put("totalAtualizacoesViagem", capturaOutubro.numeroAtualizacoes());
        banner.put("ocorrenciasParagem275", capturaOutubro.previsoesPorParagem("275").size());

        ArrayNode cenarios = raiz.putArray("cenariosDisponiveis");
        adicionarMetaCenario(cenarios, "RT01", "RT01 · Previsões disponíveis (viabilidade mantida)",
                "Par real B2 (1423 → 1829): 19_79 → 87_534 na paragem 275 (+512 s planeado vs +604 s previsto).",
                "19_79", "87_534", "275");
        adicionarMetaCenario(cenarios, "RT02A", "RT02a · Previsão de partida em falta (RB09)",
                "19_79 → 87_534 em 275 sem previsão de partida: preserva análise planeada sem mascarar horário planeado.",
                "19_79", "87_534", "275");
        adicionarMetaCenario(cenarios, "RT02B", "RT02b · Correspondência ambígua na captura .pb (RB09)",
                "24_172 → 87_534 em 275 com divergência real de stop_sequence em 24_172 face a dados/map/.",
                "24_172", "87_534", "275");
        adicionarMetaCenario(cenarios, "RT03A", "RT03a · Intervalo previsto insuficiente (+88 s < 120 s)",
                "95_32 → 40_130 em 275: atraso reduz espera de +1237 s (espera prolongada) para +88 s (INVIAVEL).",
                "95_32", "40_130", "275");
        adicionarMetaCenario(cenarios, "RT03B", "RT03b · Intervalo negativo / Perda de ligação (-833 s)",
                "Par real B2 (12 → 15): 85_27 → 90_260 na paragem 275 (+207 s planeado vs -833 s previsto).",
                "85_27", "90_260", "275");

        ArrayNode persistidos = raiz.putArray("resultadosPersistidos");
        for (ResultadoRealtimePersistido r : repositorio.listarResultadosRealtime()) {
            persistidos.add(mapearResultadoRealtimeEnriquecido(r));
        }

        return raiz;
    }

    /** POST /api/realtime/reavaliar */
    public ObjectNode executarReavaliacaoRealtime(JsonNode body) throws IOException {
        String cenario = body != null ? body.path("cenario").asText("TODOS").trim().toUpperCase(Locale.ROOT) : "TODOS";

        List<String> aExecutar = switch (cenario) {
            case "TODOS", "ALL" -> List.of("RT01", "RT02A", "RT02B", "RT03A", "RT03B");
            case "RT01", "RT02A", "RT02B", "RT03A", "RT03B" -> List.of(cenario);
            default -> throw new IllegalArgumentException("Cenário Realtime desconhecido: " + cenario);
        };

        ObjectNode resposta = MAPPER.createObjectNode();
        ArrayNode executados = resposta.putArray("executados");

        for (String cod : aExecutar) {
            ResultadoRealtimePersistido res = executarUmCenarioRealtime(cod);
            executados.add(mapearResultadoRealtimeEnriquecido(res));
        }

        ArrayNode todos = resposta.putArray("resultadosPersistidos");
        for (ResultadoRealtimePersistido r : repositorio.listarResultadosRealtime()) {
            todos.add(mapearResultadoRealtimeEnriquecido(r));
        }
        return resposta;
    }

    private ResultadoRealtimePersistido executarUmCenarioRealtime(String codigo) throws IOException {
        return switch (codigo) {
            case "RT01" -> {
                JsonNode msg03 = pesquisarMsg03Outubro("ANA-UI-RT01", "1423", "1829", "17:27:00", "18:00:00");
                ObjectNode avaliado = avaliadorRealtimeB3.avaliarTransbordoDeMsg03(
                        msg03, "19_79", "87_534", "275", amostraOutubro, capturaOutubro
                );
                ObjectNode classificado = classificadorRealtimeB4.classificar(avaliado);
                yield persistenciaRealtimeComp06.persistir("RT01-19_79-87_534", null, classificado);
            }
            case "RT02A" -> {
                PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                        "275", "275", "19_79", "87_534", "2026-10-19",
                        "17:29:18", "17:37:50", "17:30:09", null,
                        false, OFERTA_OUTUBRO, CRITERIOS_PADRAO,
                        capturaOutubro.instanteCaptura().toString(),
                        "CENARIO_SINTETICO_PREVISAO_EM_FALTA"
                );
                ObjectNode classificado = classificadorRealtimeB4.classificar(avaliadorRealtimeB3.avaliar(entrada));
                yield persistenciaRealtimeComp06.persistir("RT02A-FALTA-PARTIDA-19_79-87_534", null, classificado);
            }
            case "RT02B" -> {
                ObjectNode tr = MAPPER.createObjectNode();
                tr.put("tripChegadaId", "24_172");
                tr.put("tripPartidaId", "87_534");
                tr.put("paragemChegadaId", "275");
                tr.put("paragemPartidaId", "275");
                tr.put("horaChegada", "17:29:24");
                tr.put("horaPartida", "17:37:50");
                PrevisaoOperacionalTransbordo prev = avaliadorRealtimeB3.extrairPrevisaoTransbordo(
                        tr, "2026-10-19", OFERTA_PLANEADA_PADRAO, CRITERIOS_PADRAO, ofertaCompletaMap, capturaOutubro
                );
                ObjectNode classificado = classificadorRealtimeB4.classificar(avaliadorRealtimeB3.avaliar(prev));
                yield persistenciaRealtimeComp06.persistir("RT02B-AMBIGUA-24_172-87_534", null, classificado);
            }
            case "RT03A" -> {
                PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                        "275", "275", "95_32", "40_130", "2026-10-19",
                        "17:22:50", "17:43:27", "17:37:11", "17:38:39",
                        false, OFERTA_OUTUBRO, CRITERIOS_PADRAO,
                        capturaOutubro.instanteCaptura().toString(),
                        ORIGEM_CAPTURA_REAL
                );
                ObjectNode classificado = classificadorRealtimeB4.classificar(avaliadorRealtimeB3.avaliar(entrada));
                yield persistenciaRealtimeComp06.persistir("RT03A-CURTO-95_32-40_130", null, classificado);
            }
            case "RT03B" -> {
                JsonNode msg03 = pesquisarMsg03Outubro("ANA-UI-RT03", "12", "15", "17:30:00", "18:00:00");
                ObjectNode avaliado = avaliadorRealtimeB3.avaliarTransbordoDeMsg03(
                        msg03, "85_27", "90_260", "275", amostraOutubro, capturaOutubro
                );
                ObjectNode classificado = classificadorRealtimeB4.classificar(avaliado);
                yield persistenciaRealtimeComp06.persistir("RT03B-NEGATIVO-85_27-90_260", null, classificado);
            }
            default -> throw new IllegalArgumentException("Cenário desconhecido: " + codigo);
        };
    }

    private JsonNode pesquisarMsg03Outubro(
            String analysisId,
            String origemId,
            String destinoId,
            String horaInicio,
            String horaFim
    ) throws IOException {
        ObjectNode msg01 = (ObjectNode) MAPPER.readTree(
                pastaExemplos.resolve("186-16").resolve("MSG01.json").toFile()
        );
        msg01.put("analysisId", analysisId);
        msg01.put("messageId", "MSG01-" + analysisId);
        msg01.put("ofertaVersion", OFERTA_OUTUBRO);

        ObjectNode pedido = (ObjectNode) msg01.path("payload");
        pedido.put("origemId", origemId);
        pedido.put("destinoId", destinoId);
        pedido.put("dataAnalise", "2026-10-19");
        pedido.put("horaInicio", horaInicio);
        pedido.put("horaFim", horaFim);
        pedido.put("maxTransbordos", 1);

        JsonNode msg02 = new SeletorServicosB1(amostraOutubro).selecionar(msg01);
        return new PesquisadorAlternativasB2().pesquisar(msg02);
    }

    /** GET /api/diagnostico */
    public ObjectNode obterDiagnostico() {
        List<RegistoAnalise> analises = repositorio.listarAnalises();
        List<OcorrenciaPendente> pendentes = repositorio.listarOcorrenciasPendentes();
        List<RegistoDiagnostico> diagnosticos = repositorio.listarDiagnosticos();

        ObjectNode raiz = MAPPER.createObjectNode();

        ObjectNode resumo = raiz.putObject("resumo");
        resumo.put("totalAnalises", analises.size());
        resumo.put("concluidas", analises.stream().filter(a -> a.estado() == EstadoAnalise.CONCLUIDA).count());
        resumo.put("expiradas", analises.stream().filter(a -> a.estado() == EstadoAnalise.EXPIRADA).count());
        resumo.put("falhadas", analises.stream().filter(a -> a.estado() == EstadoAnalise.FALHADA).count());
        resumo.put("emCurso", analises.stream().filter(a -> !a.estado().isTerminal()).count());
        resumo.put("pendentesOutbox", pendentes.size());
        resumo.put("diagnosticosRejeitados", diagnosticos.size());

        ArrayNode arrAnalises = raiz.putArray("analises");
        for (RegistoAnalise a : analises) {
            arrAnalises.add(mapearAnalise(a));
        }

        ArrayNode arrPendentes = raiz.putArray("ocorrenciasPendentes");
        for (OcorrenciaPendente p : pendentes) {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("chaveKafka", p.chaveKafka());
            n.put("estadoPublicacao", p.estadoPublicacao().name());
            n.put("criadoEm", p.criadoEm().toString());
            n.set("ocorrencia", MAPPER.valueToTree(p.ocorrencia()));
            arrPendentes.add(n);
        }

        ArrayNode arrDiag = raiz.putArray("diagnosticosRejeitados");
        List<RegistoDiagnostico> ordenados = diagnosticos.stream()
                .sorted((a, b) -> b.registadoEm().compareTo(a.registadoEm()))
                .toList();
        for (RegistoDiagnostico d : ordenados) {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("registadoEm", d.registadoEm().toString());
            n.put("retencaoAte", d.retencaoAte().toString());
            n.set("ocorrencia", MAPPER.valueToTree(d.ocorrencia()));
            arrDiag.add(n);
        }

        return raiz;
    }

    /** POST /api/diagnostico/simular-t03 — Reentrega de MSG05 após conclusão */
    public ObjectNode simularDuplicacaoT03(JsonNode body) throws IOException {
        String analysisIdAlvo = body != null ? body.path("analysisId").asText("").trim() : "";

        Optional<ResultadoAnalisePersistido> existenteOpt = analysisIdAlvo.isEmpty()
                ? repositorio.listarAnalises().stream()
                        .filter(a -> a.estado() == EstadoAnalise.CONCLUIDA)
                        .findFirst()
                        .flatMap(a -> repositorio.obterResultado(a.analysisId()))
                : repositorio.obterResultado(analysisIdAlvo);

        String msg05Json;
        String analysisId;
        if (existenteOpt.isPresent()) {
            ResultadoAnalisePersistido existente = existenteOpt.get();
            analysisId = existente.analysisId();
            msg05Json = MAPPER.writeValueAsString(existente.msg05Completa());
        } else {
            // Cria uma análise concluída de demonstração a partir do anexo oficial MSG05.json
            analysisId = "ANA-T03-" + sufixoCurto();
            Instant agora = clock.instant();
            ObjectNode m5 = (ObjectNode) MAPPER.readTree(
                    pastaExemplos.resolve("186-16").resolve("MSG05.json").toFile()
            );
            m5.put("analysisId", analysisId);
            m5.put("messageId", "MSG05-T03-" + sufixoCurto());
            m5.put("timestamp", agora.minusSeconds(10).toString());
            m5.put("deadlineAt", agora.plusSeconds(50).toString());
            msg05Json = MAPPER.writeValueAsString(m5);

            ProcessadorPersistenciaComp06 c6Inicial = new ProcessadorPersistenciaComp06(repositorio, clock);
            c6Inicial.processarJson(
                    msg05Json,
                    new OrigemMensagem("analise.resultados-classificados", 0, contadorOffsetsSimulados.incrementAndGet())
            );
        }

        // Reentregar exatamente a mesma MSG05 MESMO APÓS deadlineAt (secção 5.1 M3 / cenário T03)
        Clock relogioPosPrazo = Clock.fixed(clock.instant().plusSeconds(3600), ZoneOffset.UTC);
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repositorio, relogioPosPrazo);
        ResultadoPersistenciaComp06 reentrega = comp06.processarJson(
                msg05Json,
                new OrigemMensagem("analise.resultados-classificados", 0, contadorOffsetsSimulados.incrementAndGet())
        );

        ObjectNode resp = MAPPER.createObjectNode();
        resp.put("cenario", "T03");
        resp.put("analysisId", analysisId);
        resp.put("decisao", reentrega.decisao().name());
        resp.put("estadoFinal", reentrega.estadoFinal() != null ? reentrega.estadoFinal().valor() : "Concluída");
        resp.put("contagemResultadosPersistidos", repositorio.contarResultados(analysisId));
        resp.put("detalhe", reentrega.detalhe());
        return resp;
    }

    /** POST /api/diagnostico/simular-t05 — Prazo expirado em 'A persistir' -> Expirada + Outbox PRAZO_EXPIRADO */
    public ObjectNode simularExpiracaoT05() throws IOException {
        Instant agora = clock.instant();
        Instant criadoEm = agora.minusSeconds(65);
        Instant deadlineExpirado = agora.minusSeconds(5);

        String analysisId = "ANA-T05-" + sufixoCurto();
        String msg01Id = "MSG01-" + sufixoCurto();
        String msg05Id = "MSG05-" + sufixoCurto();

        ObjectNode m1 = (ObjectNode) MAPPER.readTree(pastaExemplos.resolve("186-16").resolve("MSG01.json").toFile());
        m1.put("analysisId", analysisId);
        m1.put("messageId", msg01Id);
        m1.put("timestamp", criadoEm.toString());
        m1.put("deadlineAt", deadlineExpirado.toString());
        EnvelopeMensagem msg01 = MensagemJson.ler(MAPPER.writeValueAsString(m1));

        // Coloca a análise em 'A persistir' antes de o prazo terminar
        repositorio.registarAnalisePendente(msg01, criadoEm);
        repositorio.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, analysisId, msg01Id, criadoEm.plusSeconds(2));
        repositorio.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, analysisId, "MSG02-" + sufixoCurto(), criadoEm.plusSeconds(5));
        repositorio.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, analysisId, "MSG03-" + sufixoCurto(), criadoEm.plusSeconds(8));
        repositorio.registarConclusaoEtapa(EtapaPipeline.COMP05_B4, analysisId, "MSG04-" + sufixoCurto(), criadoEm.plusSeconds(12));

        // Entrega MSG05 5 segundos depois de deadlineAt
        ObjectNode m5 = (ObjectNode) MAPPER.readTree(pastaExemplos.resolve("186-16").resolve("MSG05.json").toFile());
        m5.put("analysisId", analysisId);
        m5.put("messageId", msg05Id);
        m5.put("timestamp", criadoEm.plusSeconds(12).toString());
        m5.put("deadlineAt", deadlineExpirado.toString());

        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repositorio, Clock.fixed(agora, ZoneOffset.UTC));
        ResultadoPersistenciaComp06 res = comp06.processarJson(
                MAPPER.writeValueAsString(m5),
                new OrigemMensagem("analise.resultados-classificados", 0, contadorOffsetsSimulados.incrementAndGet())
        );

        // No modo local sem workers Kafka externos, regista também no diagnóstico para visualização imediata
        if ("local".equalsIgnoreCase(descricaoModoEnvio) && res.ocorrencia() != null) {
            repositorio.marcarOcorrenciaPublicada(res.ocorrencia().errorId(), agora);
            repositorio.registarDiagnosticoRejeicao(res.ocorrencia(), agora);
        }

        ObjectNode resp = MAPPER.createObjectNode();
        resp.put("cenario", "T05");
        resp.put("analysisId", analysisId);
        resp.put("decisao", res.decisao().name());
        resp.put("estadoFinal", res.estadoFinal() != null ? res.estadoFinal().valor() : "Expirada");
        resp.put("contagemResultadosPersistidos", repositorio.contarResultados(analysisId));
        if (res.ocorrencia() != null) {
            resp.put("errorId", res.ocorrencia().errorId());
            resp.put("code", res.ocorrencia().code());
        }
        resp.put("detalhe", res.detalhe());
        return resp;
    }

    /** POST /api/diagnostico/simular-danificado — Envelope JSON corrompido (chave Kafka = errorId) */
    public ObjectNode simularEnvelopeDanificado() {
        Instant agora = clock.instant();
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repositorio, Clock.fixed(agora, ZoneOffset.UTC));
        ResultadoPersistenciaComp06 res = comp06.processarJson(
                "{\"envelope\":\"json-corrompido-sem-fecho",
                new OrigemMensagem("analise.resultados-classificados", 0, contadorOffsetsSimulados.incrementAndGet())
        );

        if ("local".equalsIgnoreCase(descricaoModoEnvio) && res.ocorrencia() != null) {
            repositorio.marcarOcorrenciaPublicada(res.ocorrencia().errorId(), agora);
            repositorio.registarDiagnosticoRejeicao(res.ocorrencia(), agora);
        }

        ObjectNode resp = MAPPER.createObjectNode();
        resp.put("cenario", "ENVELOPE_DANIFICADO");
        resp.put("decisao", res.decisao().name());
        if (res.ocorrencia() != null) {
            resp.put("errorId", res.ocorrencia().errorId());
            resp.put("chaveKafka", res.ocorrencia().chaveKafka());
            resp.put("code", res.ocorrencia().code());
        }
        resp.put("detalhe", res.detalhe());
        return resp;
    }

    // ---- Mapeadores JSON enriquecidos com nomes legíveis (RNF05) ----

    CatalogoParagensGtfs catalogoHistorico(String versao, ObjectNode destino) {
        try {
            return ofertas.obter(versao).catalogo();
        } catch (RuntimeException e) {
            destino.put("avisoCatalogo", "Catálogo original indisponível. São apresentados os identificadores.");
            return CatalogoParagensGtfs.vazio();
        }
    }

    private ObjectNode mapearAnalise(RegistoAnalise a) {
        ObjectNode n = MAPPER.createObjectNode();
        var catalogo = catalogoHistorico(a.ofertaVersion(), n);
        n.put("analysisId", a.analysisId());
        n.put("estado", a.estado().valor());
        n.put("estadoCodigo", a.estado().name());
        n.put("terminal", a.estado().isTerminal());
        n.put("ultimaEtapaConcluida", a.ultimaEtapaConcluida());
        n.put("ultimaSequencia", a.ultimaSequencia());
        n.put("schemaVersion", a.schemaVersion());
        n.put("ofertaVersion", a.ofertaVersion());
        n.put("criteriosVersion", a.criteriosVersion());
        n.put("criadoEm", a.criadoEm() != null ? a.criadoEm().toString() : null);
        n.put("deadlineAt", a.deadlineAt() != null ? a.deadlineAt().toString() : null);
        n.put("atualizadoEm", a.atualizadoEm() != null ? a.atualizadoEm().toString() : null);
        n.put("concluidoEm", a.concluidoEm() != null ? a.concluidoEm().toString() : null);
        n.put("retencaoAte", a.retencaoAte() != null ? a.retencaoAte().toString() : null);
        n.put("temResultado", repositorio.contarResultados(a.analysisId()) > 0);

        ObjectNode pedidoEnriquecido = a.pedido() != null && a.pedido().isObject()
                ? ((ObjectNode) a.pedido().deepCopy())
                : MAPPER.createObjectNode();
        String origemId = pedidoEnriquecido.path("origemId").asText("");
        String destinoId = pedidoEnriquecido.path("destinoId").asText("");
        colocarSeNaoNulo(pedidoEnriquecido, "origemNome", catalogo.nomeParagem(origemId));
        colocarSeNaoNulo(pedidoEnriquecido, "destinoNome", catalogo.nomeParagem(destinoId));
        n.set("pedido", pedidoEnriquecido);
        return n;
    }

    private ObjectNode mapearResultadoEnriquecido(ResultadoAnalisePersistido r) {
        ObjectNode n = MAPPER.createObjectNode();
        var catalogo = catalogoHistorico(r.ofertaVersion(), n);
        n.put("analysisId", r.analysisId());
        n.put("messageId", r.messageId());
        n.put("causationId", r.causationId());
        n.put("schemaVersion", r.schemaVersion());
        n.put("ofertaVersion", r.ofertaVersion());
        n.put("criteriosVersion", r.criteriosVersion());
        n.put("persistidoEm", r.persistidoEm().toString());
        n.put("retencaoAte", r.retencaoAte().toString());
        n.put("naturezaDados", "OFERTA_PLANEADA_GTFS_SCHEDULE");

        int limiarEspera = repositorioCriterios.obterPorVersao(r.criteriosVersion())
                .map(CriterioAvaliacao::limiarEsperaProlongadaSeg)
                .orElse(1200);
        n.put("limiarEsperaProlongadaSeg", limiarEspera);

        ObjectNode pedido = r.pedido() != null && r.pedido().isObject()
                ? (ObjectNode) r.pedido().deepCopy()
                : MAPPER.createObjectNode();
        colocarSeNaoNulo(pedido, "origemNome", catalogo.nomeParagem(pedido.path("origemId").asText("")));
        colocarSeNaoNulo(pedido, "destinoNome", catalogo.nomeParagem(pedido.path("destinoId").asText("")));
        n.set("pedido", pedido);

        LocalDate dataPedido = null;
        String dataTxt = pedido.path("dataAnalise").asText("");
        if (!dataTxt.isBlank()) {
            try { dataPedido = LocalDate.parse(dataTxt); }
            catch (Exception ignored) { }
        }
        n.set("explicacaoOferta", ofertas.explicarOferta(
                r.ofertaVersion(),
                dataPedido,
                pedido.path("origemId").asText(""),
                pedido.path("destinoId").asText(""),
                monitor.capturaValida()
        ));

        ArrayNode alts = n.putArray("alternativas");
        if (r.alternativas() != null && r.alternativas().isArray()) {
            for (JsonNode altOrig : r.alternativas()) {
                ObjectNode alt = altOrig.deepCopy();

                ArrayNode segs = MAPPER.createArrayNode();
                for (JsonNode segOrig : altOrig.path("segmentos")) {
                    ObjectNode seg = segOrig.deepCopy();
                    String tripId = seg.path("tripId").asText("");
                    colocarSeNaoNulo(seg, "origemNome", catalogo.nomeParagem(seg.path("origemId").asText("")));
                    colocarSeNaoNulo(seg, "destinoNome", catalogo.nomeParagem(seg.path("destinoId").asText("")));
                    LinhaGtfs linha = catalogo.linhaDaViagem(tripId);
                    if (linha != null) {
                        seg.put("routeId", linha.routeId());
                        seg.put("linhaNomeCurto", linha.nomeCurto());
                        seg.put("linhaNomeLongo", linha.nomeLongo());
                    }
                    segs.add(seg);
                }
                alt.set("segmentos", segs);

                ArrayNode trs = MAPPER.createArrayNode();
                for (JsonNode trOrig : altOrig.path("transbordos")) {
                    ObjectNode tr = trOrig.deepCopy();
                    colocarSeNaoNulo(tr, "paragemChegadaNome", catalogo.nomeParagem(tr.path("paragemChegadaId").asText("")));
                    colocarSeNaoNulo(tr, "paragemPartidaNome", catalogo.nomeParagem(tr.path("paragemPartidaId").asText("")));
                    tr.put("limiarEsperaProlongadaSeg", limiarEspera);
                    trs.add(tr);
                }
                alt.set("transbordos", trs);
                alts.add(alt);
            }
        }

        n.set("msg05Completa", r.msg05Completa());
        return n;
    }

    private ObjectNode mapearResultadoRealtimeEnriquecido(ResultadoRealtimePersistido r) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("reavaliacaoId", r.reavaliacaoId());
        colocarSeNaoNulo(n, "analysisId", r.analysisId());
        n.put("tripChegadaId", r.tripChegadaId());
        n.put("tripPartidaId", r.tripPartidaId());
        n.put("paragemChegadaId", r.paragemChegadaId());
        n.put("paragemPartidaId", r.paragemPartidaId());
        colocarSeNaoNulo(n, "paragemChegadaNome", catalogo.nomeParagem(r.paragemChegadaId()));
        colocarSeNaoNulo(n, "paragemPartidaNome", catalogo.nomeParagem(r.paragemPartidaId()));

        LinhaGtfs l1 = catalogo.linhaDaViagem(r.tripChegadaId());
        if (l1 != null) {
            n.put("linhaChegadaCurta", l1.nomeCurto());
            n.put("linhaChegadaLonga", l1.nomeLongo());
        }
        LinhaGtfs l2 = catalogo.linhaDaViagem(r.tripPartidaId());
        if (l2 != null) {
            n.put("linhaPartidaCurta", l2.nomeCurto());
            n.put("linhaPartidaLonga", l2.nomeLongo());
        }

        n.put("dataServico", r.dataServico());
        n.put("ofertaVersion", r.ofertaVersion());
        n.put("criteriosVersion", r.criteriosVersion());
        n.put("instanteCaptura", r.instanteCaptura().toString());
        n.put("origemCaptura", r.origemCaptura());
        n.put("horaChegadaPlaneada", r.horaChegadaPlaneada());
        n.put("horaPartidaPlaneada", r.horaPartidaPlaneada());
        if (r.horaChegadaPrevista() != null) {
            n.put("horaChegadaPrevista", r.horaChegadaPrevista());
        } else {
            n.putNull("horaChegadaPrevista");
        }
        if (r.horaPartidaPrevista() != null) {
            n.put("horaPartidaPrevista", r.horaPartidaPrevista());
        } else {
            n.putNull("horaPartidaPrevista");
        }
        n.put("tempoPlaneadoSeg", r.tempoPlaneadoSeg());
        if (r.tempoPrevistoSeg() != null) {
            n.put("tempoPrevistoSeg", r.tempoPrevistoSeg());
        } else {
            n.putNull("tempoPrevistoSeg");
        }
        n.put("dadosOperacionaisSuficientes", r.dadosOperacionaisSuficientes());
        n.set("motivosIndisponibilidadeOperacional", MAPPER.valueToTree(r.motivosIndisponibilidadeOperacional()));
        if (r.tempoMinimoSeg() != null) {
            n.put("tempoMinimoSeg", r.tempoMinimoSeg());
        } else {
            n.putNull("tempoMinimoSeg");
        }
        if (r.tempoPedonalSeg() != null) {
            n.put("tempoPedonalSeg", r.tempoPedonalSeg());
        } else {
            n.putNull("tempoPedonalSeg");
        }
        n.put("percursoVerificavel", r.percursoVerificavel());
        n.set("lacunasDados", MAPPER.valueToTree(r.lacunasDados()));
        n.set("fontes", MAPPER.valueToTree(r.fontes()));
        n.put("classificacaoPlaneada", r.classificacaoPlaneada());
        if (r.esperaProlongadaPlaneada() != null) {
            n.put("esperaProlongadaPlaneada", r.esperaProlongadaPlaneada());
        } else {
            n.putNull("esperaProlongadaPlaneada");
        }
        if (r.classificacaoPrevista() != null) {
            n.put("classificacaoPrevista", r.classificacaoPrevista());
        } else {
            n.putNull("classificacaoPrevista");
        }
        if (r.esperaProlongadaPrevista() != null) {
            n.put("esperaProlongadaPrevista", r.esperaProlongadaPrevista());
        } else {
            n.putNull("esperaProlongadaPrevista");
        }
        n.put("justificacaoComparativa", r.justificacaoComparativa());
        n.put("persistidoEm", r.persistidoEm().toString());
        return n;
    }

    private void adicionarMetaCenario(
            ArrayNode lista,
            String codigo,
            String titulo,
            String descricao,
            String tripChegada,
            String tripPartida,
            String paragemId
    ) {
        ObjectNode c = lista.addObject();
        c.put("codigo", codigo);
        c.put("titulo", titulo);
        c.put("descricao", descricao);
        c.put("tripChegadaId", tripChegada);
        c.put("tripPartidaId", tripPartida);
        c.put("paragemId", paragemId);
        colocarSeNaoNulo(c, "paragemNome", catalogo.nomeParagem(paragemId));
    }

    private static void colocarSeNaoNulo(ObjectNode no, String campo, String valor) {
        if (valor != null && !valor.isBlank()) {
            no.put(campo, valor);
        }
    }

    private static String textoObrigatorio(JsonNode no, String campo) {
        JsonNode v = no.get(campo);
        if (v == null || v.isNull() || v.asText().isBlank()) {
            throw new IllegalArgumentException("O campo '" + campo + "' é obrigatório.");
        }
        return v.asText().trim();
    }

    private static LocalDate parseData(String texto) {
        try {
            return LocalDate.parse(texto);
        } catch (Exception e) {
            throw new IllegalArgumentException("Data de análise inválida (esperado AAAA-MM-DD): " + texto);
        }
    }

    private static LocalTime parseHora(String texto, String campo) {
        String norm = texto.length() == 5 ? texto + ":00" : texto;
        try {
            return LocalTime.parse(norm);
        } catch (Exception e) {
            throw new IllegalArgumentException("Hora inválida em '" + campo + "' (esperado HH:MM:SS): " + texto);
        }
    }

    private static String sufixoCurto() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
