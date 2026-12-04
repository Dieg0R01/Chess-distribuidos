package lan.chess.client.board;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.LongSupplier;

import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.Piece;
import com.github.bhlangonijr.chesslib.Side;
import com.github.bhlangonijr.chesslib.Square;
import com.github.bhlangonijr.chesslib.move.Move;

import lan.chess.client.board.BoardSnapshot.Cell;
import lan.chess.common.domain.Color;
import lan.chess.common.pgn.Pgn;

/**
 * Tablero local para pintar. La jugada que cuenta llega en {@code MOVED};
 * un adelanto se deshace si llega un error.
 */
public final class BoardModel {
    private final Color color;
    private final LongSupplier clock;
    private final Board board = new Board();
    private long whiteMs;
    private long blackMs;
    private long whiteShown;
    private long blackShown;
    private long anchorNanos;
    private Color ticking = Color.WHITE;
    private String selected = "";
    private String heldFen = "";
    private String pendingUci = "";
    private boolean pending;
    private final List<String> played = new ArrayList<>();

    private BoardModel(Color color, long whiteMs, long blackMs, LongSupplier clock) {
        this.color = color;
        this.whiteMs = whiteMs;
        this.blackMs = blackMs;
        this.clock = clock;
        anchor();
    }

    public static BoardModel start(Color color, long whiteMs, long blackMs) {
        return start(color, whiteMs, blackMs, System::nanoTime);
    }

    static BoardModel start(Color color, long whiteMs, long blackMs, LongSupplier clock) {
        Objects.requireNonNull(color, "color");
        Objects.requireNonNull(clock, "clock");
        return new BoardModel(color, whiteMs, blackMs, clock);
    }

    public boolean preview(String uci) {
        Objects.requireNonNull(uci, "uci");
        if (pending || turn() != color) {
            return false;
        }
        Move move = legal(uci);
        if (move == null || !owns(board.getPiece(move.getFrom()))) {
            return false;
        }
        heldFen = board.getFen();
        apply(move);
        pending = true;
        pendingUci = uci;
        selected = "";
        return true;
    }

    public List<String> targets(String square) {
        Objects.requireNonNull(square, "square");
        if (!canMoveFrom(square)) {
            return List.of();
        }
        return squaresFrom(square);
    }

    public List<String> ucis(String from, String to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (!canMoveFrom(from) || parse(to) == null) {
            return List.of();
        }
        String prefix = from + to;
        List<String> found = new ArrayList<>();
        for (Move move : board.legalMoves()) {
            String uci = move.toString();
            if (uci.startsWith(prefix) && (uci.length() == prefix.length() || uci.length() == prefix.length() + 1)) {
                found.add(uci);
            }
        }
        return List.copyOf(found);
    }

    public void rejected() {
        if (!pending) {
            return;
        }
        board.loadFromFen(heldFen);
        pending = false;
        pendingUci = "";
        heldFen = "";
        selected = "";
    }

    public void moved(String uci, long whiteMs, long blackMs) {
        Objects.requireNonNull(uci, "uci");
        this.whiteMs = whiteMs;
        this.blackMs = blackMs;
        boolean applied = false;
        if (pending && uci.equals(pendingUci)) {
            pending = false;
            pendingUci = "";
            heldFen = "";
            applied = true;
        } else {
            if (pending) {
                board.loadFromFen(heldFen);
                pending = false;
                pendingUci = "";
                heldFen = "";
            }
            Move move = legal(uci);
            if (move != null) {
                apply(move);
                applied = true;
            }
        }
        if (applied) {
            played.add(uci);
        }
        selected = "";
        anchor();
    }

    public void tick() {
        long elapsedMs = (clock.getAsLong() - anchorNanos) / 1_000_000L;
        if (elapsedMs < 0) {
            elapsedMs = 0;
        }
        switch (ticking) {
            case WHITE -> {
                whiteShown = remaining(whiteMs, elapsedMs);
                blackShown = blackMs;
            }
            case BLACK -> {
                whiteShown = whiteMs;
                blackShown = remaining(blackMs, elapsedMs);
            }
        }
    }

    public String chosen(String square) {
        Objects.requireNonNull(square, "square");
        if (pending || parse(square) == null) {
            return "";
        }
        if (!selected.isEmpty() && !selected.equals(square) && !ucis(selected, square).isEmpty()) {
            return selected;
        }
        select(square);
        return "";
    }

    public void select(String square) {
        Objects.requireNonNull(square, "square");
        if (pending || parse(square) == null) {
            return;
        }
        if (square.equals(selected)) {
            selected = "";
            return;
        }
        if (turn() != color || !owns(pieceAt(square))) {
            selected = "";
            return;
        }
        selected = square;
    }

    public String status() {
        String turn = switch (turn()) {
            case WHITE -> "Turno de las blancas";
            case BLACK -> "Turno de las negras";
        };
        if (board.isKingAttacked()) {
            return "Jaque · " + turn;
        }
        return turn;
    }

    public BoardSnapshot snapshot() {
        List<Cell> cells = new ArrayList<>(64);
        for (int row = 0; row < 8; row++) {
            for (int column = 0; column < 8; column++) {
                String square = squareAt(column, row);
                cells.add(new Cell(square, code(pieceAt(square)), square.equals(selected)));
            }
        }
        return new BoardSnapshot(true, List.copyOf(cells), clock(whiteShown, Color.WHITE), clock(blackShown, Color.BLACK), moves());
    }

    private String moves() {
        if (played.isEmpty()) {
            return "";
        }
        return Pgn.sanLine(played);
    }

    private void anchor() {
        anchorNanos = clock.getAsLong();
        ticking = turn();
        whiteShown = whiteMs;
        blackShown = blackMs;
    }

    private static long remaining(long official, long elapsedMs) {
        if (elapsedMs >= official) {
            return 0;
        }
        return official - elapsedMs;
    }

    private void apply(Move move) {
        if (!board.doMove(move)) {
            throw new IllegalStateException("jugada legal rechazada por chesslib: " + move);
        }
    }

    private Move legal(String uci) {
        for (Move move : board.legalMoves()) {
            if (move.toString().equals(uci)) {
                return move;
            }
        }
        return null;
    }

    private List<String> squaresFrom(String square) {
        String from = square.toUpperCase(Locale.ROOT);
        List<String> targets = new ArrayList<>();
        for (Move move : board.legalMoves()) {
            if (!move.getFrom().name().equals(from)) {
                continue;
            }
            String to = move.getTo().name().toLowerCase(Locale.ROOT);
            if (!targets.contains(to)) {
                targets.add(to);
            }
        }
        return List.copyOf(targets);
    }

    private boolean canMoveFrom(String square) {
        return !pending && parse(square) != null && turn() == color && owns(pieceAt(square));
    }

    private String squareAt(int column, int row) {
        int file = switch (color) {
            case WHITE -> column;
            case BLACK -> 7 - column;
        };
        int rank = switch (color) {
            case WHITE -> 7 - row;
            case BLACK -> row;
        };
        return "" + (char) ('a' + file) + (char) ('1' + rank);
    }

    private Piece pieceAt(String square) {
        Square parsed = parse(square);
        if (parsed == null) {
            return Piece.NONE;
        }
        return board.getPiece(parsed);
    }

    private boolean owns(Piece piece) {
        if (piece == Piece.NONE) {
            return false;
        }
        return switch (color) {
            case WHITE -> piece.getPieceSide() == Side.WHITE;
            case BLACK -> piece.getPieceSide() == Side.BLACK;
        };
    }

    public Color sideToMove() {
        return turn();
    }

    public boolean pending() {
        return pending;
    }

    private Color turn() {
        return switch (board.getSideToMove()) {
            case WHITE -> Color.WHITE;
            case BLACK -> Color.BLACK;
        };
    }

    private String clock(long ms, Color side) {
        String label = switch (side) {
            case WHITE -> "Blancas ";
            case BLACK -> "Negras ";
        };
        String text = label + format(ms);
        if (ticking == side) {
            return text + " · en turno";
        }
        return text;
    }

    private static String format(long ms) {
        if (ms < 0) {
            ms = 0;
        }
        if (ms < 10_000) {
            long seconds = ms / 1_000;
            long tenths = (ms % 1_000) / 100;
            return "0:0" + seconds + "." + tenths;
        }
        long seconds = ms / 1_000;
        long minutes = seconds / 60;
        long rest = seconds % 60;
        return minutes + ":" + (rest < 10 ? "0" : "") + rest;
    }

    private static String code(Piece piece) {
        return switch (piece) {
            case NONE -> "";
            case WHITE_PAWN -> "wP";
            case WHITE_KNIGHT -> "wN";
            case WHITE_BISHOP -> "wB";
            case WHITE_ROOK -> "wR";
            case WHITE_QUEEN -> "wQ";
            case WHITE_KING -> "wK";
            case BLACK_PAWN -> "bP";
            case BLACK_KNIGHT -> "bN";
            case BLACK_BISHOP -> "bB";
            case BLACK_ROOK -> "bR";
            case BLACK_QUEEN -> "bQ";
            case BLACK_KING -> "bK";
        };
    }

    private static Square parse(String square) {
        if (square.length() != 2) {
            return null;
        }
        char file = square.charAt(0);
        char rank = square.charAt(1);
        if (file < 'a' || file > 'h' || rank < '1' || rank > '8') {
            return null;
        }
        return Square.valueOf(square.toUpperCase(Locale.ROOT));
    }
}
