package lan.chess.client.net;

import java.util.UUID;
import java.util.regex.Pattern;

import lan.chess.common.domain.CancelDestination;
import lan.chess.common.domain.CancelReason;
import lan.chess.common.domain.CloseReason;
import lan.chess.common.domain.Color;
import lan.chess.common.domain.GameResult;
import lan.chess.common.domain.Termination;
import lan.chess.common.domain.TimeControl;
import lan.chess.common.protocol.Frame;
import lan.chess.common.protocol.FrameCodec;
import lan.chess.common.protocol.Order;
import lan.chess.common.protocol.ProtocolError;

/**
 * Traduce un marco del servidor al evento del modelo. El alias, cuando viaja, es el resto del cuerpo.
 */
public final class ServerEvents {
    private static final Pattern UCI = Pattern.compile("^[a-h][1-8][a-h][1-8][qrbn]?$");

    private ServerEvents() {
    }

    public static ServerEvent parse(Frame frame) {
        if (frame.version() != FrameCodec.VERSION) {
            throw new IllegalArgumentException("versión: " + frame.version());
        }
        Order order = Order.fromCode(frame.orderCode())
                .orElseThrow(() -> new IllegalArgumentException("orden desconocida: " + frame.orderCode()));
        String body = frame.body();
        return switch (order) {
            case WELCOME -> welcome(body);
            case JOINED -> joined(body);
            case ERROR -> failed(body);
            case PAIRED -> paired(body);
            case MATCH_READY -> matchReady(body);
            case MATCH_CANCELLED -> cancelled(body);
            case START -> started(body);
            case SESSION_CLOSED -> closed(body);
            case GAME_OVER -> gameOver(body);
            case MOVED -> moved(body);
            case DRAW_OFFERED -> offered(body);
            case DRAW_DECLINED -> declined(body);
            case JOIN, LEAVE, READY, MOVE, RESIGN, DRAW_OFFER, DRAW_ACCEPT, DRAW_DECLINE ->
                    throw new IllegalArgumentException("orden de cliente: " + order);
        };
    }

    private static ServerEvent welcome(String body) {
        String[] tokens = fixed(body, 1);
        uuid(tokens[0]);
        return new ServerEvent.Welcome();
    }

    private static ServerEvent joined(String body) {
        String[] tokens = fixed(body, 2);
        int position = positive(tokens[1], "position");
        return new ServerEvent.Joined(control(tokens[0]), position);
    }

    private static ServerEvent failed(String body) {
        String trimmed = required(body);
        int space = trimmed.indexOf(' ');
        String code = space < 0 ? trimmed : trimmed.substring(0, space);
        return new ServerEvent.Failed(named(ProtocolError.class, code));
    }

    private static ServerEvent paired(String body) {
        String[] head = fixedThenRest(body, 1);
        return new ServerEvent.Paired(color(head[0]), head[1]);
    }

    private static ServerEvent matchReady(String body) {
        String[] head = fixedThenRest(body, 3);
        return new ServerEvent.MatchReady(uuid(head[0]), color(head[1]), control(head[2]), head[3]);
    }

    private static ServerEvent cancelled(String body) {
        String[] tokens = fixed(body, 2);
        named(CancelReason.class, tokens[0]);
        return new ServerEvent.MatchCancelled(named(CancelDestination.class, tokens[1]));
    }

    private static ServerEvent started(String body) {
        String[] tokens = fixed(body, 2);
        return new ServerEvent.Started(clock(tokens[0]), clock(tokens[1]));
    }

    private static ServerEvent closed(String body) {
        String[] tokens = fixed(body, 1);
        return new ServerEvent.SessionClosed(named(CloseReason.class, tokens[0]));
    }

    private static ServerEvent gameOver(String body) {
        String[] tokens = fixed(body, 3);
        return new ServerEvent.GameOver(uuid(tokens[0]), result(tokens[1]), named(Termination.class, tokens[2]));
    }

    private static ServerEvent moved(String body) {
        String[] tokens = fixed(body, 3);
        if (!UCI.matcher(tokens[0]).matches()) {
            throw new IllegalArgumentException("uci: " + tokens[0]);
        }
        return new ServerEvent.Moved(tokens[0], clock(tokens[1]), clock(tokens[2]));
    }

    private static ServerEvent offered(String body) {
        if (!body.isBlank()) {
            throw new IllegalArgumentException("cuerpo: " + body);
        }
        return new ServerEvent.DrawOffered();
    }

    private static ServerEvent declined(String body) {
        if (!body.isBlank()) {
            throw new IllegalArgumentException("cuerpo: " + body);
        }
        return new ServerEvent.DrawDeclined();
    }

    private static String[] fixed(String body, int count) {
        String trimmed = required(body);
        String[] tokens = new String[count];
        int cursor = 0;
        for (int i = 0; i < count; i++) {
            int space = trimmed.indexOf(' ', cursor);
            if (space < 0) {
                if (i != count - 1) {
                    throw bad(trimmed);
                }
                tokens[i] = trimmed.substring(cursor);
                return tokens;
            }
            if (space == cursor) {
                throw bad(trimmed);
            }
            tokens[i] = trimmed.substring(cursor, space);
            cursor = space + 1;
            if (i == count - 1) {
                throw bad(trimmed);
            }
        }
        throw bad(trimmed);
    }

    private static String[] fixedThenRest(String body, int fixedCount) {
        String trimmed = required(body);
        String[] tokens = new String[fixedCount + 1];
        int cursor = 0;
        for (int i = 0; i < fixedCount; i++) {
            int space = trimmed.indexOf(' ', cursor);
            if (space < 0 || space == cursor) {
                throw bad(trimmed);
            }
            tokens[i] = trimmed.substring(cursor, space);
            cursor = space + 1;
        }
        if (cursor >= trimmed.length()) {
            throw bad(trimmed);
        }
        tokens[fixedCount] = trimmed.substring(cursor);
        return tokens;
    }

    private static String required(String body) {
        String trimmed = body == null ? "" : body.trim();
        if (trimmed.isEmpty()) {
            throw bad(body);
        }
        return trimmed;
    }

    private static int positive(String token, String name) {
        try {
            int value = Integer.parseInt(token);
            if (value <= 0) {
                throw new IllegalArgumentException(name + ": " + token);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + ": " + token);
        }
    }

    private static long clock(String token) {
        try {
            long value = Long.parseLong(token);
            if (value < 0) {
                throw new IllegalArgumentException("reloj: " + token);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("reloj: " + token);
        }
    }

    private static UUID uuid(String token) {
        try {
            return UUID.fromString(token);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("uuid: " + token);
        }
    }

    private static TimeControl control(String token) {
        return TimeControl.parse(token).orElseThrow(() -> new IllegalArgumentException("ritmo: " + token));
    }

    private static Color color(String token) {
        return named(Color.class, token);
    }

    private static GameResult result(String token) {
        for (GameResult candidate : GameResult.values()) {
            if (candidate.pgn().equals(token)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("resultado: " + token);
    }

    private static <E extends Enum<E>> E named(Class<E> type, String token) {
        for (E candidate : type.getEnumConstants()) {
            if (candidate.name().equals(token)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException(type.getSimpleName() + ": " + token);
    }

    private static IllegalArgumentException bad(String body) {
        return new IllegalArgumentException("cuerpo: " + body);
    }
}
