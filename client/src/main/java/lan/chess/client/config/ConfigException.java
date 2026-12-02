package lan.chess.client.config;

/**
 * La configuración no permite arrancar. El mensaje nombra la clave y, si existe, el valor.
 */
public final class ConfigException extends Exception {
    public ConfigException(String message) {
        super(message);
    }

    public ConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
