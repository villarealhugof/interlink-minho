package pt.interlink.persistencia;

/**
 * Exceção não verificada lançada perante erros de acesso ou serialização na camada
 * de persistência PostgreSQL da Pipeline B.
 */
public class PersistenciaException extends RuntimeException {

    public PersistenciaException(String message, Throwable cause) {
        super(message, cause);
    }

    public PersistenciaException(String message) {
        super(message);
    }
}
