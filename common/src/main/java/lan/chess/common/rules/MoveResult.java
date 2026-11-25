package lan.chess.common.rules;

import java.util.Optional;

public sealed interface MoveResult permits MoveResult.Accepted, MoveResult.Rejected {
    record Accepted(Position position, Optional<Ending> ending) implements MoveResult {
    }

    record Rejected() implements MoveResult {
    }
}
