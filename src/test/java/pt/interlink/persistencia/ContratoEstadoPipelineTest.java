package pt.interlink.persistencia;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.persistencia.ResultadoValidacaoEtapa.DecisaoConsumoEtapa;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes do contrato comum de estados, idempotência, ordem e expiração
 * disponibilizado aos filtros B1–B4 e COMP01 (cenários T01, T02, T04, T05, T06, T07 e T08).
 */
class ContratoEstadoPipelineTest {

    private static EnvelopeMensagem carregarExemplo(String nome) throws Exception {
        String json = Files.readString(Path.of("exemplos/186-16", nome));
        return MensagemJson.ler(json);
    }

    private static EnvelopeMensagem comIds(EnvelopeMensagem base, String analysisId, String messageId) {
        return new EnvelopeMensagem(
                messageId,
                analysisId,
                base.timestamp(),
                base.sequenceNumber(),
                base.causationId(),
                base.deadlineAt(),
                base.schemaVersion(),
                base.ofertaVersion(),
                base.criteriosVersion(),
                base.payload()
        );
    }

    @Test
    @DisplayName("T01: Fluxo nominal COMP01 -> B1 -> B2 -> B3 -> B4 -> COMP06 evolui por todos os estados oficiais")
    void fluxoNominalPercorreEstadosOficiais() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        EnvelopeMensagem msg01 = carregarExemplo("MSG01.json");
        EnvelopeMensagem msg02 = carregarExemplo("MSG02.json");
        EnvelopeMensagem msg03 = carregarExemplo("MSG03.json");
        EnvelopeMensagem msg04 = carregarExemplo("MSG04.json");
        EnvelopeMensagem msg05 = carregarExemplo("MSG05.json");

        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");

        RegistoAnalise criada = repo.registarAnalisePendente(msg01, t0);
        assertEquals(EstadoAnalise.PENDENTE, criada.estado());
        assertEquals("COMP01", criada.ultimaEtapaConcluida());

        // B1 consome MSG01
        assertTrue(repo.verificarEntradaEtapa(
                EtapaPipeline.COMP02_B1, msg01, new OrigemMensagem("analise.pedido", 0, 1L), t0.plusSeconds(1)
        ).deveProcessar());
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, msg01.analysisId(), msg01.messageId(), t0.plusSeconds(1)));
        assertEquals(EstadoAnalise.EM_PROCESSAMENTO, repo.obterAnalise(msg01.analysisId()).orElseThrow().estado());

        // B2 consome MSG02
        assertTrue(repo.verificarEntradaEtapa(
                EtapaPipeline.COMP03_B2, msg02, new OrigemMensagem("analise.servicos-ativos", 0, 1L), t0.plusSeconds(2)
        ).deveProcessar());
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, msg02.analysisId(), msg02.messageId(), t0.plusSeconds(2)));

        // B3 consome MSG03
        assertTrue(repo.verificarEntradaEtapa(
                EtapaPipeline.COMP04_B3, msg03, new OrigemMensagem("analise.alternativas-candidatas", 0, 1L), t0.plusSeconds(3)
        ).deveProcessar());
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, msg03.analysisId(), msg03.messageId(), t0.plusSeconds(3)));

        // B4 consome MSG04 -> estado passa a 'A persistir'
        assertTrue(repo.verificarEntradaEtapa(
                EtapaPipeline.COMP05_B4, msg04, new OrigemMensagem("analise.transbordos-avaliados", 0, 1L), t0.plusSeconds(4)
        ).deveProcessar());
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP05_B4, msg04.analysisId(), msg04.messageId(), t0.plusSeconds(4)));
        assertEquals(EstadoAnalise.A_PERSISTIR, repo.obterAnalise(msg04.analysisId()).orElseThrow().estado());

        // COMP06 persiste MSG05 -> estado 'Concluída'
        ResultadoPersistenciaComp06 res = repo.processarMsg05Transacional(
                msg05, new OrigemMensagem("analise.resultados-classificados", 0, 1L), t0.plusSeconds(5)
        );
        assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, res.decisao());
        assertEquals(EstadoAnalise.CONCLUIDA, repo.obterAnalise(msg05.analysisId()).orElseThrow().estado());
        assertEquals(1, repo.contarResultados(msg05.analysisId()));
    }

    @Test
    @DisplayName("T02: Reentrega de MSG02 em B2 é reconhecida como duplicada sem efeitos adicionais")
    void t02ReentregaMsg02IgnoradaPorIdempotencia() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        EnvelopeMensagem msg01 = carregarExemplo("MSG01.json");
        EnvelopeMensagem msg02 = carregarExemplo("MSG02.json");
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");

        repo.registarAnalisePendente(msg01, t0);
        repo.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, msg01.analysisId(), msg01.messageId(), t0.plusSeconds(1));

        // Primeira entrega de MSG02 em B2
        ResultadoValidacaoEtapa primeira = repo.verificarEntradaEtapa(
                EtapaPipeline.COMP03_B2, msg02, new OrigemMensagem("analise.servicos-ativos", 0, 10L), t0.plusSeconds(2)
        );
        assertEquals(DecisaoConsumoEtapa.PROCESSAR, primeira.decisao());
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, msg02.analysisId(), msg02.messageId(), t0.plusSeconds(2)));
        assertTrue(repo.jaConsumiu("COMP03", msg02.messageId()));

        // Reentrega exatamente igual de MSG02
        ResultadoValidacaoEtapa repetida = repo.verificarEntradaEtapa(
                EtapaPipeline.COMP03_B2, msg02, new OrigemMensagem("analise.servicos-ativos", 0, 10L), t0.plusSeconds(3)
        );
        assertEquals(DecisaoConsumoEtapa.DUPLICADA_IGNORAR, repetida.decisao());
        assertFalse(repo.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, msg02.analysisId(), msg02.messageId(), t0.plusSeconds(3)));
    }

    @Test
    @DisplayName("T04 e T05 em filtro intermédio: atraso dentro do prazo prossegue; após deadlineAt expira com PRAZO_EXPIRADO")
    void t04AtrasoDentroPrazoET05ExpiracaoEmFiltroIntermedio() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria(() -> "ERR-B2-001");
        EnvelopeMensagem msg01 = carregarExemplo("MSG01.json");
        EnvelopeMensagem msg02 = carregarExemplo("MSG02.json");
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");

        // T04: atraso de 45 s (dentro de deadlineAt 12:01:00Z)
        repo.registarAnalisePendente(msg01, t0);
        assertTrue(repo.verificarEntradaEtapa(
                EtapaPipeline.COMP02_B1, msg01, new OrigemMensagem("analise.pedido", 0, 1L), t0.plusSeconds(45)
        ).deveProcessar());
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, msg01.analysisId(), msg01.messageId(), t0.plusSeconds(45)));

        // T05: MSG02 chega após deadlineAt (12:01:05Z)
        ResultadoValidacaoEtapa expirada = repo.verificarEntradaEtapa(
                EtapaPipeline.COMP03_B2, msg02, new OrigemMensagem("analise.servicos-ativos", 0, 2L),
                Instant.parse("2026-11-25T12:01:05Z")
        );
        assertEquals(DecisaoConsumoEtapa.EXPIRADA_REJEITAR, expirada.decisao());
        assertEquals(EstadoAnalise.EXPIRADA, repo.obterAnalise(msg01.analysisId()).orElseThrow().estado());
        assertNotNull(expirada.ocorrencia());
        assertEquals(OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO, expirada.ocorrencia().code());
        assertEquals(1, repo.listarOcorrenciasPendentes().size());
    }

    @Test
    @DisplayName("T06: Mensagem fora de ordem aguarda dependência; sequência impossível vai para rejeitados")
    void t06MensagemForaDeOrdemESequenciaInvalida() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        EnvelopeMensagem msg01 = carregarExemplo("MSG01.json");
        EnvelopeMensagem msg03 = carregarExemplo("MSG03.json");
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");

        repo.registarAnalisePendente(msg01, t0);

        // B3 recebe MSG03 antes de B1/B2 concluírem (ainda dentro do prazo)
        ResultadoValidacaoEtapa foraDeOrdem = repo.verificarEntradaEtapa(
                EtapaPipeline.COMP04_B3, msg03, new OrigemMensagem("analise.alternativas-candidatas", 0, 5L),
                t0.plusSeconds(5)
        );
        assertEquals(DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR, foraDeOrdem.decisao());
        assertTrue(repo.listarOcorrenciasPendentes().isEmpty());

        // Sequência inválida: B2 recebe MSG03 (sequenceNumber=3 em vez de 2)
        ResultadoValidacaoEtapa seqInvalida = repo.verificarEntradaEtapa(
                EtapaPipeline.COMP03_B2, msg03, new OrigemMensagem("analise.servicos-ativos", 0, 6L),
                t0.plusSeconds(6)
        );
        assertEquals(DecisaoConsumoEtapa.SEQUENCIA_INVALIDA_REJEITAR, seqInvalida.decisao());
        assertEquals(OcorrenciaRejeicao.CODIGO_SEQUENCIA_INVALIDA, seqInvalida.ocorrencia().code());
        assertEquals(1, repo.listarOcorrenciasPendentes().size());
    }

    @Test
    @DisplayName("T07 e T08: Análises simultâneas são independentes e falha numa análise preserva resultados anteriores")
    void t07ET08IsolamentoEntreAnalisesEFalhaPreservaAnteriores() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        EnvelopeMensagem msg01Base = carregarExemplo("MSG01.json");
        EnvelopeMensagem msg05Base = carregarExemplo("MSG05.json");
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");

        EnvelopeMensagem msg01A = comIds(msg01Base, "ANA-A", "MSG01-A");
        EnvelopeMensagem msg05A = comIds(msg05Base, "ANA-A", "MSG05-A");
        EnvelopeMensagem msg01B = comIds(msg01Base, "ANA-B", "MSG01-B");

        // ANA-A é concluída e persistida
        repo.registarAnalisePendente(msg01A, t0);
        repo.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, "ANA-A", "MSG01-A", t0.plusSeconds(1));
        repo.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, "ANA-A", "MSG02-A", t0.plusSeconds(2));
        repo.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, "ANA-A", "MSG03-A", t0.plusSeconds(3));
        repo.registarConclusaoEtapa(EtapaPipeline.COMP05_B4, "ANA-A", "MSG04-A", t0.plusSeconds(4));
        ResultadoPersistenciaComp06 resA = repo.processarMsg05Transacional(
                msg05A, new OrigemMensagem("analise.resultados-classificados", 0, 1L), t0.plusSeconds(5)
        );
        assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, resA.decisao());

        // ANA-B arranca em paralelo e sofre falha definitiva
        repo.registarAnalisePendente(msg01B, t0.plusSeconds(2));
        repo.registarFalhaDefinitiva(
                "COMP03", "ANA-B", "MSG02-B",
                OcorrenciaRejeicao.CODIGO_FALHA_TECNICA,
                "Erro técnico definitivo na pesquisa de ANA-B.",
                msg01B.deadlineAt(),
                new OrigemMensagem("analise.servicos-ativos", 0, 9L),
                true,
                t0.plusSeconds(10)
        );

        // ANA-B está Falhada, mas ANA-A e o seu resultado continuam intactos (T08)
        assertEquals(EstadoAnalise.FALHADA, repo.obterAnalise("ANA-B").orElseThrow().estado());
        assertEquals(0, repo.contarResultados("ANA-B"));

        assertEquals(EstadoAnalise.CONCLUIDA, repo.obterAnalise("ANA-A").orElseThrow().estado());
        assertEquals(1, repo.contarResultados("ANA-A"));
        assertTrue(repo.obterResultado("ANA-A").isPresent());
        assertEquals(List.of("ANA-B"), repo.listarOcorrenciasPendentes().stream()
                .map(p -> p.ocorrencia().analysisId()).toList());
    }
}
