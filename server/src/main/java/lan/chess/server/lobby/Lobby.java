package lan.chess.server.lobby;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import lan.chess.common.concurrent.Threads;
import lan.chess.common.domain.Alias;
import lan.chess.common.domain.Color;
import lan.chess.common.domain.SeatState;
import lan.chess.common.domain.TimeControl;
import lan.chess.common.protocol.Frame;
import lan.chess.common.protocol.Order;
import lan.chess.common.protocol.ProtocolError;
import lan.chess.server.archive.Archive;
import lan.chess.server.config.ServerConfig;
import lan.chess.server.game.Game;
import lan.chess.server.net.Session;

/**
 * Colas y emparejadores. El asiento solo deposita marcos; la transición de estado es un compare-and-set.
 */
public final class Lobby {
    private final ServerConfig config;
    private final String advertisedHost;
    private final int tcpPort;
    private final int httpPort;
    private final Semaphore tables;
    private final AtomicLong arrival = new AtomicLong();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final ConcurrentHashMap<TimeControl, Lane> lanes = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timers;
    private final List<Thread> matchmakers = new ArrayList<>();
    private final List<ExecutorService> games = new CopyOnWriteArrayList<>();
    private final Archive archive;
    public Lobby(ServerConfig config, String advertisedHost, int tcpPort, int httpPort) {
        this.config = config;
        this.advertisedHost = advertisedHost;
        this.tcpPort = tcpPort;
        this.httpPort = httpPort;
        this.tables = new Semaphore(config.maxGames());
        this.archive = new Archive(config.archiveDirectory());
        this.timers = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "chess-timers");
            return thread;
        });
        for (TimeControl control : config.controls()) {
            lanes.put(control, new Lane(control, config.queuePerControl()));
        }
    }
    public void armJoin(Session session) {
        session.armJoinTimer(timers, config.joinMs());
    }
    public void join(Session session, String body) {
        Parse parse = parsedOptional(body);
        if (parse.error.isPresent()) {
            session.send(Frame.of(Order.ERROR, parse.error.get().name()));
            return;
        }
        Parsed parsed = parse.parsed;
        session.assignQueue(parsed.alias, parsed.control, arrival.incrementAndGet());
        if (!session.compareAndSet(SeatState.CONNECTED, SeatState.QUEUED)) {
            session.clearControl();
            session.send(Frame.of(Order.ERROR, ProtocolError.WRONG_STATE.name()));
            return;
        }
        Lane lane = lanes.get(parsed.control);
        if (!lane.offer(session, () -> {
            session.cancelJoinTimer();
            session.send(Frame.of(Order.JOINED, parsed.control.name() + " " + linePosition(lane, session)));
        })) {
            session.compareAndSet(SeatState.QUEUED, SeatState.CONNECTED);
            session.clearControl();
            session.send(Frame.of(Order.ERROR, ProtocolError.QUEUE_FULL.name()));
            return;
        }
    }
    public void leave(Session session) {
        if (!session.compareAndSet(SeatState.QUEUED, SeatState.CONNECTED)) {
            session.send(Frame.of(Order.ERROR, ProtocolError.WRONG_STATE.name()));
            return;
        }
        TimeControl control = session.control();
        if (control != null) {
            Lane lane = lanes.get(control);
            if (lane != null) {
                lane.remove(session);
            }
        }
        session.clearControl();
        armJoin(session);
    }
    public void detach(Session session) {
        unlink(session);
        session.releaseTableOnce();
    }
    public void unlink(Session session) {
        session.cancelJoinTimer();
        for (Lane lane : lanes.values()) {
            lane.remove(session);
        }
    }
    private static int linePosition(Lane lane, Session session) {
        int position = 1;
        for (Session ahead : new Session[] {lane.pulled, lane.tableWhite, lane.tableBlack}) {
            if (ahead != null && ahead != session && ahead.state() == SeatState.QUEUED) {
                position++;
            }
        }
        for (Session queued : lane.queue) {
            if (queued == session) {
                return position;
            }
            position++;
        }
        return Math.max(1, position - 1);
    }
    private Parse parsedOptional(String raw) {
        String body = raw == null ? "" : raw.trim();
        if (body.isEmpty()) {
            return Parse.error(ProtocolError.BAD_CONTROL);
        }
        int split = body.lastIndexOf(' ');
        String aliasRaw;
        String controlToken;
        if (split < 0) {
            aliasRaw = "";
            controlToken = body;
        } else {
            aliasRaw = body.substring(0, split).trim();
            controlToken = body.substring(split + 1).trim();
        }
        Optional<TimeControl> control = TimeControl.parse(controlToken);
        if (control.isEmpty() || !config.enabled(control.get())) {
            return Parse.error(ProtocolError.BAD_CONTROL);
        }
        Alias alias;
        if (aliasRaw.isEmpty()) {
            alias = Alias.parse(Alias.DEFAULT_NAME).orElseThrow();
        } else {
            Optional<Alias> parsedAlias = Alias.parse(aliasRaw);
            if (parsedAlias.isEmpty()) {
                return Parse.error(ProtocolError.BAD_ALIAS);
            }
            alias = parsedAlias.get();
        }
        return Parse.ok(new Parsed(alias, control.get()));
    }
    private record Parsed(Alias alias, TimeControl control) {
    }
    private record Parse(Optional<ProtocolError> error, Parsed parsed) {
        private static Parse error(ProtocolError error) {
            return new Parse(Optional.of(error), null);
        }

        private static Parse ok(Parsed parsed) {
            return new Parse(Optional.empty(), parsed);
        }
    }
    private static final class Lane {
        private final TimeControl control;
        private final ArrayBlockingQueue<Session> queue;
        private final Object wake = new Object();
        private volatile Session pulled;
        private volatile Session tableWhite;
        private volatile Session tableBlack;

        private Lane(TimeControl control, int capacity) {
            this.control = control;
            this.queue = new ArrayBlockingQueue<>(capacity);
        }

        private boolean offer(Session session, Runnable beforeWake) {
            synchronized (wake) {
                if (!queue.offer(session)) {
                    return false;
                }
                beforeWake.run();
                wake.notifyAll();
                return true;
            }
        }

        private Session poll(AtomicBoolean serverRunning) {
            synchronized (wake) {
                while (serverRunning.get() && !Thread.currentThread().isInterrupted()) {
                    Session session = queue.poll();
                    if (session != null) {
                        return session;
                    }
                    try {
                        wake.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                }
                return null;
            }
        }

        private void remove(Session session) {
            synchronized (wake) {
                queue.remove(session);
            }
        }

        private void wake() {
            synchronized (wake) {
                wake.notifyAll();
            }
        }

    }
}
