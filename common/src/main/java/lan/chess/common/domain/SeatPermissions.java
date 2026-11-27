package lan.chess.common.domain;

import java.util.Optional;

import lan.chess.common.protocol.Order;
import lan.chess.common.protocol.ProtocolError;

/**
 * Matriz de permisos del asiento. Una orden permitida devuelve vacío; el despacho no cambia el estado si hay error.
 */
public final class SeatPermissions {
    private SeatPermissions() {
    }

    public static Optional<ProtocolError> reject(SeatState state, Order order) {
        return switch (order) {
            case JOIN -> state == SeatState.CONNECTED
                    ? Optional.empty()
                    : Optional.of(ProtocolError.WRONG_STATE);
            case LEAVE -> state == SeatState.QUEUED
                    ? Optional.empty()
                    : Optional.of(ProtocolError.WRONG_STATE);
            case READY -> switch (state) {
                case AWAITING_READY -> Optional.empty();
                case IN_GAME, ARCHIVING, CLOSED -> Optional.of(ProtocolError.WRONG_STATE);
                case CONNECTED, QUEUED -> Optional.of(ProtocolError.NOT_READY_PHASE);
            };
            case MOVE, RESIGN, DRAW_OFFER, DRAW_ACCEPT, DRAW_DECLINE -> state == SeatState.IN_GAME
                    ? Optional.empty()
                    : Optional.of(ProtocolError.WRONG_STATE);
            case WELCOME, JOINED, ERROR, PAIRED, MATCH_READY, MATCH_CANCELLED, START, SESSION_CLOSED, GAME_OVER, MOVED,
                    DRAW_OFFERED, DRAW_DECLINED -> Optional.of(ProtocolError.WRONG_STATE);
        };
    }
}
