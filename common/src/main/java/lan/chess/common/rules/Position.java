package lan.chess.common.rules;

import java.util.Optional;
import java.util.regex.Pattern;

import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.Side;
import com.github.bhlangonijr.chesslib.move.Move;

import lan.chess.common.domain.Color;
import lan.chess.common.domain.GameResult;
import lan.chess.common.domain.Termination;

public final class Position {
    private static final Pattern UCI = Pattern.compile("^[a-h][1-8][a-h][1-8][qrbn]?$");
    private final Board board;
    private Position(Board board) {
        this.board = board;
    }
    public static Position initial() {
        return new Position(new Board());
    }
    public static Position fromFen(String fen) {
        Board loaded = new Board();
        loaded.loadFromFen(fen);
        return new Position(loaded);
    }
    public String fen() {
        return board.getFen();
    }
    public Color sideToMove() {
        Side side = board.getSideToMove();
        return switch (side) {
            case WHITE -> Color.WHITE;
            case BLACK -> Color.BLACK;
        };
    }
    public MoveResult play(String uci) {
        Move move = legal(uci);
        if (move == null) {
            return new MoveResult.Rejected();
        }
        Board next = board.clone();
        if (!next.doMove(move)) {
            throw new IllegalStateException("jugada legal rechazada por chesslib: " + uci);
        }
        Position position = new Position(next);
        return new MoveResult.Accepted(position, Optional.empty());
    }
    Board board() {
        return board;
    }
    private Move legal(String uci) {
        if (uci == null || !UCI.matcher(uci).matches()) {
            return null;
        }
        for (Move move : board.legalMoves()) {
            if (move.toString().equals(uci)) {
                return move;
            }
        }
        return null;
    }
}
