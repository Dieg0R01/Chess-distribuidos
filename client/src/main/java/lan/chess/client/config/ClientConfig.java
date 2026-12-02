package lan.chess.client.config;

/**
 * Destino y alias leídos de {@code config/chess-client.xml}. El alias puede ir vacío.
 */
public record ClientConfig(String host, int tcpPort, int httpPort, String alias) {
}
