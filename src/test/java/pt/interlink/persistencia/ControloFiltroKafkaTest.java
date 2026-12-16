package pt.interlink.persistencia;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import pt.interlink.avaliacao.*;
import pt.interlink.classificacao.*;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.pesquisa.*;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.selecao.*;
import pt.interlink.suporte.*;
import static org.junit.jupiter.api.Assertions.*;
import static pt.interlink.persistencia.EtapaPipeline.*;

class ControloFiltroKafkaTest {
    private static final Instant T = Instant.parse("2026-11-25T12:00:08Z");
    private static final Clock CLOCK = Clock.fixed(T, ZoneOffset.UTC);
    private static final OrigemMensagem ORIGEM = new OrigemMensagem("analise.pedido", 0, 7L);
    private final List<EventoFiltro> eventos = new ArrayList<>();

    private static class Consumos implements ConsumosFiltro {
        final Map<String, Registo> ids = new HashMap<>();
        public Optional<Registo> pesquisar(String a, String m) {
            return Optional.ofNullable(ids.getOrDefault(a, ids.get(m)));
        }
        public void guardar(Registo r) {
            ids.put(r.analise(), r);
            ids.put(r.mensagem(), r);
        }
    }

    private ControloFiltroKafka filtro(EtapaPipeline etapa) {
        return new ControloFiltroKafka(etapa, new Consumos(), eventos::add);
    }

    @Test
    void quatroRotasSemEstadoGlobalNemDependenciaDoConsumidorDeProgresso() throws Exception {
        var criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        var geo = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        var oferta = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra.json"));
        try (var ctx = new DefaultCamelContext()) {
            ctx.addRoutes(new RotaSelecaoB1("direct:b1", "direct:b2",
                    new SeletorServicosB1(oferta), filtro(COMP02_B1), CLOCK));
            ctx.addRoutes(new RotaPesquisaB2("direct:b2", "direct:b3",
                    new PesquisadorAlternativasB2(), filtro(COMP03_B2), CLOCK));
            ctx.addRoutes(new RotaAvaliacaoB3("direct:b3", "direct:b4",
                    new AvaliadorTransbordosB3(criterios, geo), filtro(COMP04_B3), CLOCK));
            ctx.addRoutes(new RotaClassificacaoB4("direct:b4", "mock:resultado",
                    new ClassificadorTransbordosB4(criterios), filtro(COMP05_B4), CLOCK));
            ctx.start();
            var saida = ctx.getEndpoint("mock:resultado", MockEndpoint.class);
            try (var produtor = ctx.createProducerTemplate()) {
                var msg = Files.readString(Path.of("exemplos/186-16/MSG01.json"));
                produtor.sendBody("direct:b1", msg);
                produtor.sendBody("direct:b1", msg);
            }
            assertEquals(1, saida.getReceivedCounter());
            assertEquals(5, MensagemJson.ler(saida.getExchanges().getFirst().getMessage().getBody(String.class)).sequenceNumber());
            // Os endpoints síncronos concluem pela ordem inversa: nenhum filtro espera o anterior.
            assertEquals(List.of(COMP05_B4, COMP04_B3, COMP03_B2, COMP02_B1, COMP02_B1),
                    eventos.stream().map(EventoFiltro::etapa).toList());
            for (var evento : eventos) assertEquals(evento, EventoFiltro.ler(evento.json()));
        }
    }

    @Test
    void rejeicaoRecuperavelComOriginalEIdentificadorEstavel() throws Exception {
        var filtro = filtro(COMP02_B1);
        String original = Files.readString(Path.of("exemplos/186-16/MSG01.json")) + " ".repeat(12000);
        var msg = MensagemJson.ler(original);
        var res = filtro.verificarEntradaEtapa(COMP02_B1, msg, ORIGEM, msg.deadlineAt().plusSeconds(1), original);
        assertFalse(res.deveProcessar());
        var evento = EventoFiltro.ler(eventos.getFirst().json());
        assertTrue(evento.terminal());
        assertEquals("PRAZO_EXPIRADO", evento.erro().code());
        assertEquals(original, evento.erro().originalPayload());
        var repetida = filtro(COMP02_B1).verificarEntradaEtapa(COMP02_B1, msg, ORIGEM,
                msg.deadlineAt().plusSeconds(8), original);
        assertEquals(evento.erro().errorId(), repetida.ocorrencia().errorId());
        var ordem = filtro(COMP03_B2).verificarEntradaEtapa(COMP03_B2, msg, ORIGEM, T, original);
        assertEquals("SEQUENCIA_INVALIDA", ordem.ocorrencia().code());
        assertFalse(eventos.getLast().terminal());
    }

    @Test
    void falhaNoCanalDeEstadoNaoConfirmaOffset() throws Exception {
        var historico = new Consumos();
        var filtro = new ControloFiltroKafka(COMP05_B4, historico, e -> {
            eventos.add(e);
            if (eventos.size() == 1) throw new IllegalStateException("offline");
        });
        var criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        try (var ctx = new DefaultCamelContext()) {
            ctx.addRoutes(new RotaClassificacaoB4("direct:entrada", "mock:saida",
                    new ClassificadorTransbordosB4(criterios), filtro, CLOCK));
            ctx.start();
            var commits = new ArrayList<String>();
            KafkaManualCommit commit = () -> commits.add("confirmado");
            try (var p = ctx.createProducerTemplate()) {
                String original = Files.readString(Path.of("exemplos/186-16/MSG04.json"));
                assertThrows(CamelExecutionException.class, () -> p.sendBodyAndHeader(
                        "direct:entrada", original, KafkaConstants.MANUAL_COMMIT, commit));
                assertTrue(commits.isEmpty());
                p.sendBodyAndHeader("direct:entrada", original, KafkaConstants.MANUAL_COMMIT, commit);
            }
            assertEquals(1, commits.size());
            assertEquals(1, ctx.getEndpoint("mock:saida", MockEndpoint.class).getReceivedCounter());
            assertEquals(2, eventos.size());
            assertEquals(eventos.getFirst(), eventos.getLast());
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL", matches=".+")
    void postgresIsolaFiltrosEImpedeRegressaoDeEstado() throws Exception {
        var cfg = ProtecaoBaseDados.configuracaoTestes();
        ProtecaoBaseDados.exigirBaseDeTestes(cfg.jdbcUrl());
        var repo = new RepositorioPipelinePostgres(cfg);
        repo.inicializarEsquema();
        String id = UUID.randomUUID().toString();
        String mensagem = UUID.randomUUID().toString();
        var b1 = ConsumosFiltro.postgres(cfg, COMP02_B1);
        b1.guardar(new ConsumosFiltro.Registo(id, mensagem, T, true));
        assertTrue(b1.existe(id, mensagem));
        assertFalse(ConsumosFiltro.postgres(cfg, COMP03_B2).existe(id, mensagem));
        var json = Files.readString(Path.of("exemplos/186-16/MSG01.json")).replace("ANA-001", id);
        var msg = MensagemJson.ler(json);
        assertEquals(id, msg.analysisId());
        repo.registarAnalisePendente(msg, T);
        var b4 = new EventoFiltro(1, COMP05_B4, id, mensagem, T, null, false);
        repo.aplicarEvento(b4);
        repo.aplicarEvento(b4);
        repo.aplicarEvento(new EventoFiltro(1, COMP02_B1, id, mensagem, T, null, false));
        assertEquals(5, repo.obterAnalise(id).orElseThrow().ultimaSequencia());
        filtro(COMP05_B4).registarFalhaDefinitiva("COMP05", id, mensagem, "PRAZO_EXPIRADO", "Prazo",
                T, new OrigemMensagem("teste-" + id, 0, 1L), true, T, json);
        repo.aplicarEvento(eventos.getFirst());
        repo.aplicarEvento(eventos.getFirst());
        repo.aplicarEvento(b4);
        assertEquals(EstadoAnalise.EXPIRADA, repo.obterAnalise(id).orElseThrow().estado());
    }
}
