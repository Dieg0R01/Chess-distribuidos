package lan.chess.server.http;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.logging.Logger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import lan.chess.server.lobby.Lobby;
import lan.chess.server.log.Events;

public final class HttpRouter implements HttpHandler {
    private static final Logger LOG = Logger.getLogger("lan.chess.server");
    private static final String XML = "application/xml; charset=utf-8";

    private final Lobby lobby;

    public HttpRouter(Lobby lobby) {
        this.lobby = lobby;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        long started = System.nanoTime();
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        int statusCode;
        if ("GET".equals(method) && "/room".equals(path)) {
            respond(exchange, 200, XML, null, lobby.roomXml());
            statusCode = 200;
        } else if ("GET".equals(method) && "/games".equals(path)) {
            respond(exchange, 200, XML, null, lobby.gamesXml());
            statusCode = 200;
        } else if ("GET".equals(method) && pgnPath(path)) {
            statusCode = pgn(exchange, path);
        } else if ("GET".equals(method) && path.startsWith("/games/") && path.length() > "/games/".length()) {
            statusCode = game(exchange, path);
        } else if ("GET".equals(method)) {
            respond(exchange, 404, XML, null, error(404, "not found"));
            statusCode = 404;
        } else {
            respond(exchange, 405, XML, "GET", error(405, "method not allowed"));
            statusCode = 405;
        }
        long millis = (System.nanoTime() - started) / 1_000_000L;
        LOG.info(Events.httpRequest(method, path, statusCode, millis));
    }

    private int game(HttpExchange exchange, String path) throws IOException {
        String id = path.substring("/games/".length());
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            respond(exchange, 400, XML, null, error(400, "bad id"));
            return 400;
        }
        byte[] body = lobby.gameXml(uuid);
        if (body == null) {
            respond(exchange, 404, XML, null, error(404, "not found"));
            return 404;
        }
        respond(exchange, 200, XML, null, body);
        return 200;
    }

    private int pgn(HttpExchange exchange, String path) throws IOException {
        String id = path.substring("/games/".length(), path.length() - "/pgn".length());
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            respond(exchange, 400, XML, null, error(400, "bad id"));
            return 400;
        }
        byte[] body = lobby.pgn(uuid);
        if (body == null) {
            respond(exchange, 404, XML, null, error(404, "not found"));
            return 404;
        }
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + id + ".pgn\"");
        respond(exchange, 200, "application/x-chess-pgn", null, body);
        return 200;
    }

    private static boolean pgnPath(String path) {
        return path.startsWith("/games/") && path.endsWith("/pgn") && path.length() > "/games//pgn".length();
    }

    private static byte[] error(int status, String message) {
        return ("<error status=\"" + status + "\" message=\"" + message + "\"/>").getBytes(StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange exchange, int status, String type, String allow, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        if (allow != null) {
            exchange.getResponseHeaders().set("Allow", allow);
        }
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }
}
