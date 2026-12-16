package pt.interlink.persistencia;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import static pt.interlink.persistencia.ResultadoValidacaoEtapa.DecisaoConsumoEtapa.*;
import static pt.interlink.rejeitados.OcorrenciaRejeicao.*;

/** O envio é síncrono. Uma falha propaga-se à rota antes do commit do offset de entrada. */
public record ControloFiltroKafka(EtapaPipeline etapa, ConsumosFiltro consumos,
        Consumer<EventoFiltro> publicar) implements ControloFiltro {

    private void conferir(String componente) {
        if (!etapa.componentId().equals(componente)) throw new IllegalArgumentException("Filtro incorreto");
    }

    @Override
    public ResultadoValidacaoEtapa verificarEntradaEtapa(EtapaPipeline atual, EnvelopeMensagem m,
            OrigemMensagem origem, Instant agora, String original) {
        conferir(atual.componentId());
        var anterior = consumos.pesquisar(m.analysisId(), m.messageId());
        if (anterior.isPresent()) {
            // Se o envio do progresso falhou após a saída, repete apenas o evento idempotente.
            var r = anterior.get();
            if (r.sucesso()) publicar.accept(new EventoFiltro(1, etapa, r.analise(), r.mensagem(),
                    r.instante(), null, false));
            return new ResultadoValidacaoEtapa(DUPLICADA_IGNORAR, null, null, "Já consumida pelo filtro");
        }
        boolean invalida = m.sequenceNumber() != etapa.sequenceEntrada();
        if (!invalida && !agora.isAfter(m.deadlineAt()))
            return new ResultadoValidacaoEtapa(PROCESSAR, null, null, "Entrada válida");
        var erro = registarFalhaDefinitiva(etapa.componentId(), m.analysisId(), m.messageId(),
                invalida ? CODIGO_SEQUENCIA_INVALIDA : CODIGO_PRAZO_EXPIRADO,
                invalida ? "Sequência esperada: " + etapa.sequenceEntrada() + ", recebida: " + m.sequenceNumber()
                         : "Prazo global ultrapassado em " + etapa.componentId(),
                m.deadlineAt(), origem, !invalida, agora, original);
        return new ResultadoValidacaoEtapa(invalida ? SEQUENCIA_INVALIDA_REJEITAR : EXPIRADA_REJEITAR,
                null, erro, erro.reason());
    }

    @Override
    public boolean registarConclusaoEtapa(EtapaPipeline atual, String analise, String mensagem, Instant agora) {
        conferir(atual.componentId());
        consumos.guardar(new ConsumosFiltro.Registo(analise, mensagem, agora, true));
        publicar.accept(new EventoFiltro(1, etapa, analise, mensagem, agora, null, false));
        return true;
    }

    @Override
    public boolean jaConsumiu(String componente, String mensagem) {
        conferir(componente);
        return consumos.existe(null, mensagem);
    }

    @Override
    public OcorrenciaRejeicao registarFalhaDefinitiva(String componente, String analise, String mensagem,
            String codigo, String motivo, Instant prazo, OrigemMensagem origem, boolean terminal,
            Instant agora, String original) {
        conferir(componente);
        String identidade = componente + ":" + origem.topic() + ":" + origem.partition() + ":" + origem.offset();
        String id = "ERR-" + (origem.offset() == null ? UUID.randomUUID()
                : UUID.nameUUIDFromBytes(identidade.getBytes(StandardCharsets.UTF_8)));
        var erro = new OcorrenciaRejeicao(id, SCHEMA_VERSION_PADRAO, agora, analise, mensagem, componente,
                codigo, motivo == null || motivo.isBlank() ? codigo : motivo, prazo, origem, original);
        publicar.accept(new EventoFiltro(1, etapa, analise, mensagem, agora, erro, terminal));
        if (terminal && analise != null && mensagem != null)
            consumos.guardar(new ConsumosFiltro.Registo(analise, mensagem, agora, false));
        return erro;
    }

    @Override
    public OcorrenciaRejeicao registarEnvelopeDanificado(String componente, String motivo, OrigemMensagem origem,
            Instant agora, String original) {
        return registarFalhaDefinitiva(componente, null, null, CODIGO_CONTRATO_INVALIDO, motivo,
                null, origem, false, agora, original);
    }
}
