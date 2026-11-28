package lan.chess.server.game;

import lan.chess.common.protocol.Frame;

/**
 * Quien recibe los marcos de una partida. La sesión real y las pruebas cumplen el mismo contrato.
 */
@FunctionalInterface
public interface Seat {
    void send(Frame frame);
}
