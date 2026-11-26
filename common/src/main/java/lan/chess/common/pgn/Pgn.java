package lan.chess.common.pgn;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.github.bhlangonijr.chesslib.Board;
import com.github.bhlangonijr.chesslib.move.Move;
import com.github.bhlangonijr.chesslib.move.MoveConversionException;
import com.github.bhlangonijr.chesslib.move.MoveList;

import lan.chess.common.domain.GameResult;
import lan.chess.common.domain.Termination;
import lan.chess.common.domain.TimeControl;

/**
 * Texto PGN determinista. Los mismos datos producen los mismos bytes.
 */
public final class Pgn {
    public static final String EVENT = "Sala de Ajedrez LAN";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd").withZone(ZoneOffset.UTC);
    private static final int LINE = 80;

    private Pgn() {
    }

    public record Game(
            String site,
            Instant startedAt,
            String white,
            String black,
            GameResult result,
            TimeControl control,
            Termination termination,
            String gameId,
            Instant endedAt,
            List<String> uci,
            List<Long> clocks) {

        public Game {
            uci = List.copyOf(uci);
            clocks = List.copyOf(clocks);
            if (!clocks.isEmpty() && clocks.size() != uci.size()) {
                throw new IllegalArgumentException("relojes del PGN");
            }
        }

        public Game(
                String site,
                Instant startedAt,
                String white,
                String black,
                GameResult result,
                TimeControl control,
                Termination termination,
                String gameId,
                Instant endedAt,
                List<String> uci) {
            this(site, startedAt, white, black, result, control, termination, gameId, endedAt, uci, List.of());
        }
    }

    public static String text(Game game) {
        StringBuilder out = new StringBuilder();
        header(out, "Event", EVENT);
        header(out, "Site", game.site());
        header(out, "Date", DATE.format(game.startedAt()));
        header(out, "Round", "-");
        header(out, "White", game.white());
        header(out, "Black", game.black());
        header(out, "Result", game.result().pgn());
        header(out, "TimeControl", game.control().pgn());
        header(out, "Termination", standard(game.termination()));
        header(out, "GameId", game.gameId());
        header(out, "Control", game.control().name());
        header(out, "EndReason", game.termination().name());
        header(out, "EndTime", DateTimeFormatter.ISO_INSTANT.format(game.endedAt().truncatedTo(ChronoUnit.SECONDS)));
        out.append('\n');
        out.append(movetext(san(game.uci()), game.clocks(), game.result().pgn()));
        return out.toString();
    }

    public static String sanLine(List<String> uci) {
        List<String> san = san(uci);
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < san.size(); i++) {
            if (i > 0) {
                line.append(' ');
            }
            if (i % 2 == 0) {
                line.append(i / 2 + 1).append(". ");
            }
            line.append(san.get(i));
        }
        return line.toString();
    }

    public static List<String> san(List<String> uci) {
        Board board = new Board();
        MoveList list = new MoveList();
        for (String move : uci) {
            Move legal = board.legalMoves().stream()
                    .filter(candidate -> candidate.toString().equals(move))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("jugada ausente del PGN: " + move));
            list.add(legal);
            if (!board.doMove(legal)) {
                throw new IllegalStateException("jugada ausente del PGN: " + move);
            }
        }
        try {
            return List.of(list.toSanArray());
        } catch (MoveConversionException e) {
            throw new IllegalStateException("no se pudo escribir el SAN", e);
        }
    }

    public static String standard(Termination termination) {
        return switch (termination) {
            case CHECKMATE, STALEMATE, INSUFFICIENT_MATERIAL, REPETITION, FIFTY_MOVE, RESIGN, AGREED_DRAW -> "normal";
            case TIMEOUT -> "time forfeit";
            case ABANDON -> "abandoned";
        };
    }

    private static String clock(long ms) {
        long total = Math.max(0, ms) / 1000;
        long hours = total / 3600;
        long minutes = (total % 3600) / 60;
        long seconds = total % 60;
        return hours + ":" + pad(minutes) + ":" + pad(seconds);
    }

    private static String pad(long value) {
        if (value < 10) {
            return "0" + value;
        }
        return Long.toString(value);
    }

    private static void header(StringBuilder out, String name, String value) {
        out.append('[').append(name).append(" \"").append(escape(value)).append("\"]\n");
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String movetext(List<String> san, List<Long> clocks, String result) {
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < san.size(); i++) {
            if (i % 2 == 0) {
                tokens.add((i / 2 + 1) + ".");
            }
            tokens.add(san.get(i));
            if (!clocks.isEmpty()) {
                tokens.add("{[%clk " + clock(clocks.get(i)) + "]}");
            }
        }
        tokens.add(result);
        StringBuilder out = new StringBuilder();
        StringBuilder line = new StringBuilder();
        for (String token : tokens) {
            if (line.isEmpty()) {
                line.append(token);
            } else if (line.length() + 1 + token.length() <= LINE) {
                line.append(' ').append(token);
            } else {
                out.append(line).append('\n');
                line.setLength(0);
                line.append(token);
            }
        }
        if (!line.isEmpty()) {
            out.append(line).append('\n');
        }
        return out.toString();
    }
}
