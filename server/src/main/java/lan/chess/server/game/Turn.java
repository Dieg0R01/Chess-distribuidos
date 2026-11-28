package lan.chess.server.game;

import java.util.Optional;

import lan.chess.common.domain.Color;
import lan.chess.common.rules.Ending;
import lan.chess.common.rules.MoveResult;
import lan.chess.common.rules.Position;

/**
 * Una jugada con el tiempo ya descontado. El ejecutor mide ese tiempo; aquí solo se aplica la regla.
 */
public final class Turn {
    private Turn() {
    }

    public sealed interface Decision permits Decision.Played, Decision.Illegal, Decision.NotYourTurn, Decision.Flagged {
        record Played(Position position, long whiteMs, long blackMs, Optional<Ending> ending) implements Decision {
        }

        record Illegal() implements Decision {
        }

        record NotYourTurn() implements Decision {
        }

        record Flagged() implements Decision {
        }
    }

    public static Decision decide(
            Position position,
            long whiteMs,
            long blackMs,
            long elapsedMs,
            int incrementMs,
            Color side,
            String uci) {
        if (side != position.sideToMove()) {
            return new Decision.NotYourTurn();
        }
        long clock = switch (side) {
            case WHITE -> whiteMs;
            case BLACK -> blackMs;
        };
        long remaining = clock - elapsedMs;
        if (remaining <= 0) {
            return new Decision.Flagged();
        }
        MoveResult result = position.play(uci);
        return switch (result) {
            case MoveResult.Rejected() -> new Decision.Illegal();
            case MoveResult.Accepted accepted -> played(side, accepted, whiteMs, blackMs, remaining + incrementMs);
        };
    }

    public static String movedBody(String uci, long whiteMs, long blackMs) {
        return uci + " " + whiteMs + " " + blackMs;
    }

    private static Decision.Played played(Color side, MoveResult.Accepted accepted, long whiteMs, long blackMs, long moverMs) {
        Position position = accepted.position();
        Optional<Ending> ending = accepted.ending();
        return switch (side) {
            case WHITE -> new Decision.Played(position, moverMs, blackMs, ending);
            case BLACK -> new Decision.Played(position, whiteMs, moverMs, ending);
        };
    }
}
