package lan.chess.client.net;

import java.util.UUID;

import lan.chess.common.domain.CancelDestination;
import lan.chess.common.domain.CloseReason;
import lan.chess.common.domain.Color;
import lan.chess.common.domain.GameResult;
import lan.chess.common.domain.Termination;
import lan.chess.common.domain.TimeControl;
import lan.chess.common.protocol.ProtocolError;

/**
 * Lo que el lector entrega al modelo tras leer un marco del servidor.
 */
public sealed interface ServerEvent {
    record Welcome() implements ServerEvent {
    }

    record Joined(TimeControl control, int position) implements ServerEvent {
    }

    record Failed(ProtocolError code) implements ServerEvent {
    }

    record Paired(Color color, String opponent) implements ServerEvent {
    }

    record MatchReady(UUID gameId, Color color, TimeControl control, String opponent) implements ServerEvent {
    }

    record MatchCancelled(CancelDestination destination) implements ServerEvent {
    }

    record Started(long whiteMs, long blackMs) implements ServerEvent {
    }

    record SessionClosed(CloseReason reason) implements ServerEvent {
    }

    record GameOver(UUID gameId, GameResult result, Termination termination) implements ServerEvent {
    }

    record Moved(String uci, long whiteMs, long blackMs) implements ServerEvent {
    }

    record DrawOffered() implements ServerEvent {
    }

    record DrawDeclined() implements ServerEvent {
    }
}
