package lan.chess.client;

import lan.chess.client.config.ClientConfig;

/**
 * Decisión de arranque antes de abrir la ventana. Un rechazo no muestra la sala.
 */
public sealed interface LaunchPlan {
    record Ready(ClientConfig config) implements LaunchPlan {
    }

    record Refused(String message) implements LaunchPlan {
    }
}
