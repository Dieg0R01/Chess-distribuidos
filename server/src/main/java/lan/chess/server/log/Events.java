package lan.chess.server.log;

import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import lan.chess.common.domain.TimeControl;

/**
 * Líneas {@code evento clave=valor}. El testigo de presencia no es un parámetro: no se registra.
 */
public final class Events {
    private Events() {
    }

    public static String serverStarted(String advertised, int tcp, int http, Iterable<TimeControl> controls) {
        String names = StreamSupport.stream(controls.spliterator(), false)
                .map(TimeControl::name)
                .collect(Collectors.joining(","));
        return "SERVER_STARTED listening tcp=" + tcp
                + " http=" + http
                + " advertised=" + token(advertised)
                + " controls=" + names;
    }

    public static String sessionAccepted(UUID sessionId, String remote) {
        return "SESSION_ACCEPTED session=" + sessionId + " remote=" + token(remote);
    }

    public static String moveAccepted(String gameId, int ply, String uci, long procMs) {
        return "MOVE_ACCEPTED game=" + token(gameId) + " ply=" + ply + " uci=" + token(uci) + " procMs=" + procMs;
    }

    public static String moveRejected(String gameId, String reason) {
        return "MOVE_REJECTED game=" + token(gameId) + " reason=" + token(reason);
    }

    public static String flagFired(String gameId, int ply, long lateMs) {
        return "FLAG_FIRED game=" + token(gameId) + " ply=" + ply + " lateMs=" + lateMs;
    }

    public static String flagStale(String gameId, int ply, long lateMs) {
        return "FLAG_STALE game=" + token(gameId) + " ply=" + ply + " lateMs=" + lateMs;
    }

    public static String gameOver(String gameId, String result, String termination) {
        return "GAME_OVER game=" + token(gameId) + " result=" + token(result) + " termination=" + token(termination);
    }

    public static String pgnPublished(String gameId) {
        return "PGN_PUBLISHED game=" + token(gameId);
    }

    public static String pgnFailed(String gameId, String reason) {
        return "PGN_FAILED game=" + token(gameId) + " reason=" + token(reason);
    }

    public static String drawOffered(String gameId, String color) {
        return "DRAW_OFFERED game=" + token(gameId) + " color=" + token(color);
    }

    public static String drawAccepted(String gameId, String color) {
        return "DRAW_ACCEPTED game=" + token(gameId) + " color=" + token(color);
    }

    public static String drawDeclined(String gameId, String color) {
        return "DRAW_DECLINED game=" + token(gameId) + " color=" + token(color);
    }

    public static String abandon(String gameId, String color, String cause) {
        return "ABANDON game=" + token(gameId) + " color=" + token(color) + " cause=" + token(cause);
    }

    public static String httpRequest(String method, String path, int status, long millis) {
        return "HTTP_REQUEST method=" + token(method) + " path=" + token(path) + " status=" + status + " ms=" + millis;
    }

    private static String token(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\n', '_').replace('\r', '_').replace(' ', '_');
    }
}
