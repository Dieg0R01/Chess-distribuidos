package lan.chess.server;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import com.sun.net.httpserver.HttpServer;

import lan.chess.common.domain.CloseReason;
import lan.chess.common.protocol.FrameCodec;
import lan.chess.server.config.AdvertisedHost;
import lan.chess.server.config.ConfigException;
import lan.chess.server.config.ServerConfig;
import lan.chess.server.http.HttpRouter;
import lan.chess.server.lobby.Lobby;
import lan.chess.server.log.Events;
import lan.chess.server.net.Session;

public final class ChessServer implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger("lan.chess.server");

    private final ServerConfig config;
    private final ServerSocket serverSocket;
    private final HttpServer httpServer;
    private final ExecutorService httpPool;
    private final Lobby lobby;
    private final Semaphore permits;
    private final ConcurrentHashMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicInteger sessionIndex = new AtomicInteger();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final FrameCodec codec = new FrameCodec();
    private final Thread acceptor;

    private ChessServer(
            ServerConfig config,
            ServerSocket serverSocket,
            HttpServer httpServer,
            ExecutorService httpPool,
            Lobby lobby) {
        this.config = config;
        this.serverSocket = serverSocket;
        this.httpServer = httpServer;
        this.httpPool = httpPool;
        this.lobby = lobby;
        this.permits = new Semaphore(config.maxConnections());
        this.acceptor = Thread.ofPlatform().name("chess-acceptor").unstarted(this::acceptLoop);
    }

    public static ChessServer start(ServerConfig config) throws ConfigException {
        String advertised;
        try {
            advertised = AdvertisedHost.resolve(config.advertisedHost(), config.bindHost());
        } catch (IOException e) {
            throw new ConfigException("No se pudo resolver la dirección anunciada: " + e.getMessage(), e);
        }
        HttpServer http = null;
        ExecutorService httpPool = null;
        ServerSocket tcp = null;
        try {
            httpPool = httpPool(config.httpThreads());
            http = createHttp(config.bindHost(), config.httpPort(), httpPool);
            tcp = bindTcp(config.bindHost(), config.tcpPort());
            Lobby lobby = new Lobby(config, advertised, tcp.getLocalPort(), http.getAddress().getPort());
            http.createContext("/", new HttpRouter(lobby));
            http.start();
            ChessServer server = new ChessServer(config, tcp, http, httpPool, lobby);
            LOG.info(Events.serverStarted(
                    advertised,
                    tcp.getLocalPort(),
                    http.getAddress().getPort(),
                    config.controls()));
            lobby.start();
            server.acceptor.start();
            return server;
        } catch (ConfigException e) {
            closeQuiet(tcp, http, httpPool);
            throw e;
        }
    }

    public int tcpPort() {
        return serverSocket.getLocalPort();
    }

    public int httpPort() {
        return httpServer.getAddress().getPort();
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        closeSocket(serverSocket);
        try {
            acceptor.join(2_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        lobby.stop(() -> {
            for (Session session : List.copyOf(sessions.values())) {
                session.close(CloseReason.SERVER_STOPPING);
            }
        });
        httpServer.stop(0);
        httpPool.shutdownNow();
    }

    private void acceptLoop() {
        while (running.get()) {
            boolean acquired;
            try {
                acquired = permits.tryAcquire(250, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (!acquired) {
                continue;
            }
            if (!running.get()) {
                permits.release();
                break;
            }
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException e) {
                permits.release();
                if (!running.get()) {
                    break;
                }
                continue;
            }
            Session session;
            try {
                int index = sessionIndex.incrementAndGet();
                session = Session.create(socket, config, codec, lobby, index, this::releaseSeat);
            } catch (IOException e) {
                permits.release();
                closeSocket(socket);
                continue;
            }
            sessions.put(session.sessionId(), session);
            try {
                session.start();
            } catch (IOException e) {
                session.close(null);
                continue;
            }
            LOG.info(Events.sessionAccepted(session.sessionId(), session.remote()));
        }
    }

    private void releaseSeat(Session session) {
        sessions.remove(session.sessionId());
        permits.release();
    }

    private static ExecutorService httpPool(int threads) {
        AtomicInteger ids = new AtomicInteger();
        return Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable);
            thread.setName("chess-http-" + ids.incrementAndGet());
            return thread;
        });
    }

    private static ServerSocket bindTcp(String host, int port) throws ConfigException {
        ServerSocket socket = null;
        try {
            socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(host, port), 50);
            return socket;
        } catch (IOException e) {
            if (socket != null) {
                closeSocket(socket);
            }
            throw occupied("tcp", port, e);
        }
    }

    private static HttpServer createHttp(String host, int port, ExecutorService pool) throws ConfigException {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
            server.setExecutor(pool);
            return server;
        } catch (IOException e) {
            throw occupied("http", port, e);
        }
    }

    private static ConfigException occupied(String channel, int port, IOException error) {
        String text = error.getMessage() == null ? "" : error.getMessage().toLowerCase(Locale.ROOT);
        if (error instanceof BindException
                || text.contains("already in use")
                || text.contains("address already in use")
                || text.contains("en uso")) {
            return new ConfigException("Puerto ocupado: " + channel + " " + port, error);
        }
        return new ConfigException("No se pudo abrir " + channel + " " + port + ": " + error.getMessage(), error);
    }

    private static void closeQuiet(ServerSocket tcp, HttpServer http, ExecutorService pool) {
        if (tcp != null) {
            closeSocket(tcp);
        }
        if (http != null) {
            try {
                http.stop(0);
            } catch (RuntimeException ignored) {
                // Todavía no había arrancado.
            }
        }
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    private static void closeSocket(ServerSocket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Ya estaba cerrado.
        }
    }

    private static void closeSocket(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Ya estaba cerrado.
        }
    }
}
