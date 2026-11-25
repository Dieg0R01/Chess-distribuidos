package lan.chess.common.rules;

import lan.chess.common.domain.Color;
import lan.chess.common.domain.GameResult;
import lan.chess.common.domain.Termination;

public record Ending(Termination termination, GameResult result) {
    public static Ending draw(Termination termination) {
        return new Ending(termination, GameResult.DRAW);
    }

    public static Ending timeout(Position position, Color flagged) {
        Color rival = flagged.opposite();
        if (Material.hasInsufficientMaterial(position, rival)) {
            return draw(Termination.TIMEOUT);
        }
        return new Ending(Termination.TIMEOUT, GameResult.win(rival));
    }

    public static Ending resign(Color player) {
        return new Ending(Termination.RESIGN, GameResult.win(player.opposite()));
    }

    public static Ending abandon(Color player) {
        return new Ending(Termination.ABANDON, GameResult.win(player.opposite()));
    }

    public static Ending agreedDraw() {
        return draw(Termination.AGREED_DRAW);
    }
}
