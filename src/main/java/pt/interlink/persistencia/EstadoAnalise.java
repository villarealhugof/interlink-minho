package pt.interlink.persistencia;

/**
 * Estados oficiais do ciclo de vida de uma análise na Pipeline B
 * (secção 4.7 do documento M3).
 *
 * <p>Fluxo nominal: {@code Pendente -> Em processamento -> A persistir -> Concluída}.
 * Antes da conclusão, uma falha técnica definitiva ou expiração de prazo conduz aos
 * estados terminais {@code Falhada} ou {@code Expirada}.</p>
 */
public enum EstadoAnalise {

    PENDENTE("Pendente", false),
    EM_PROCESSAMENTO("Em processamento", false),
    A_PERSISTIR("A persistir", false),
    CONCLUIDA("Concluída", true),
    FALHADA("Falhada", true),
    EXPIRADA("Expirada", true);

    private final String valor;
    private final boolean terminal;

    EstadoAnalise(String valor, boolean terminal) {
        this.valor = valor;
        this.terminal = terminal;
    }

    /** Representação textual oficial persistida em PostgreSQL. */
    public String valor() {
        return valor;
    }

    /** Indica se o estado é terminal (não deve ser reativado automaticamente). */
    public boolean isTerminal() {
        return terminal;
    }

    /** Converte a representação textual da base de dados para o enum correspondente. */
    public static EstadoAnalise deValor(String texto) {
        if (texto == null) {
            throw new IllegalArgumentException("Estado da análise não pode ser nulo.");
        }
        for (EstadoAnalise estado : values()) {
            if (estado.valor.equals(texto) || estado.name().equalsIgnoreCase(texto)) {
                return estado;
            }
        }
        throw new IllegalArgumentException("Estado de análise desconhecido: " + texto);
    }
}
