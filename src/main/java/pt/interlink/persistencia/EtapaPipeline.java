package pt.interlink.persistencia;

/**
 * Etapas e componentes da Pipeline B (COMP01 a COMP06), com os respetivos números
 * de sequência de entrada/saída e estado resultante após conclusão.
 */
public enum EtapaPipeline {

    COMP01("COMP01", 0, 1, "analise.pedido", EstadoAnalise.PENDENTE),
    COMP02_B1("COMP02", 1, 2, "analise.pedido", EstadoAnalise.EM_PROCESSAMENTO),
    COMP03_B2("COMP03", 2, 3, "analise.servicos-ativos", EstadoAnalise.EM_PROCESSAMENTO),
    COMP04_B3("COMP04", 3, 4, "analise.alternativas-candidatas", EstadoAnalise.EM_PROCESSAMENTO),
    COMP05_B4("COMP05", 4, 5, "analise.transbordos-avaliados", EstadoAnalise.A_PERSISTIR),
    COMP06("COMP06", 5, 5, "analise.resultados-classificados", EstadoAnalise.CONCLUIDA);

    private final String componentId;
    private final int sequenceEntrada;
    private final int sequenceSaida;
    private final String topicoEntrada;
    private final EstadoAnalise estadoAposConclusao;

    EtapaPipeline(
            String componentId,
            int sequenceEntrada,
            int sequenceSaida,
            String topicoEntrada,
            EstadoAnalise estadoAposConclusao
    ) {
        this.componentId = componentId;
        this.sequenceEntrada = sequenceEntrada;
        this.sequenceSaida = sequenceSaida;
        this.topicoEntrada = topicoEntrada;
        this.estadoAposConclusao = estadoAposConclusao;
    }

    public String componentId() {
        return componentId;
    }

    public int sequenceEntrada() {
        return sequenceEntrada;
    }

    public int sequenceSaida() {
        return sequenceSaida;
    }

    public String topicoEntrada() {
        return topicoEntrada;
    }

    public EstadoAnalise estadoAposConclusao() {
        return estadoAposConclusao;
    }
}
