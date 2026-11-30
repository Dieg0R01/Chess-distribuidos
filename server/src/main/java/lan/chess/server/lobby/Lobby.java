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

    public void start() {
        for (Lane lane : lanes.values()) {
            Thread thread = Thread.ofPlatform().name("chess-matchmaker-" + lane.control.name()).unstarted(() -> match(lane));
            matchmakers.add(thread);
            thread.start();
        }
    }

    public void stop(Runnable notify) {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        for (Lane lane : lanes.values()) {
            lane.wake();
        }
        for (Thread thread : matchmakers) {
            thread.interrupt();
        }
        for (ExecutorService game : games) {
            game.shutdownNow();
        }
        for (ExecutorService game : games) {
            try {
                game.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        timers.shutdownNow();
        for (Thread thread : matchmakers) {
            Threads.join(thread);
        }
        notify.run();
    }

    public void armJoin(Session session) {
        session.armJoinTimer(timers, config.joinMs());
    }

    public void armArchiveGrace(Session session) {
        try {
            timers.schedule(() -> session.close(null), 5, TimeUnit.SECONDS);
        } catch (RejectedExecutionException ignored) {
            session.close(null);
        }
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

    public byte[] roomXml() {
        try {
            Document document = document();
            Element room = document.createElement("room");
            room.setAttribute("advertisedHost", advertisedHost);
            room.setAttribute("tcpPort", Integer.toString(tcpPort));
            room.setAttribute("httpPort", Integer.toString(httpPort));
            document.appendChild(room);
            int free = Math.max(0, tables.availablePermits());
            int active = Math.max(0, config.maxGames() - free);
            Element capacity = document.createElement("capacity");
            capacity.setAttribute("maxGames", Integer.toString(config.maxGames()));
            capacity.setAttribute("activeGames", Integer.toString(active));
            capacity.setAttribute("freeSlots", Integer.toString(free));
            room.appendChild(capacity);
            for (TimeControl control : config.controls()) {
                room.appendChild(queueElement(document, lanes.get(control)));
            }
            return bytes(document);
        } catch (ParserConfigurationException | TransformerException e) {
            return "<error status=\"500\" message=\"room\"/>".getBytes(StandardCharsets.UTF_8);
        }
    }

    public byte[] gamesXml() {
        try {
            Document document = document();
            Element games = document.createElement("games");
            List<String> ids = archive.ids();
            games.setAttribute("count", Integer.toString(ids.size()));
            document.appendChild(games);
            for (String id : ids) {
                games.appendChild(gameElement(document, id));
            }
            return bytes(document);
        } catch (ParserConfigurationException | TransformerException e) {
            return "<error status=\"500\" message=\"games\"/>".getBytes(StandardCharsets.UTF_8);
        }
    }

    public byte[] gameXml(UUID id) {
        if (!archive.contains(id)) {
            return null;
        }
        try {
            Document document = document();
            document.appendChild(gameElement(document, id.toString()));
            return bytes(document);
        } catch (ParserConfigurationException | TransformerException e) {
            return "<error status=\"500\" message=\"game\"/>".getBytes(StandardCharsets.UTF_8);
        }
    }

    private static Document document() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().newDocument();
    }

    private static byte[] bytes(Document document) throws TransformerException {
        TransformerFactory transformers = TransformerFactory.newInstance();
        transformers.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Transformer transformer = transformers.newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        transformer.transform(new DOMSource(document), new StreamResult(output));
        return output.toByteArray();
    }

    private static Element gameElement(Document document, String id) {
        Element game = document.createElement("game");
        game.setAttribute("id", id);
        return game;
    }

    public byte[] pgn(UUID id) {
        return archive.read(id);
    }

    private Element queueElement(Document document, Lane lane) {
        Element queue = document.createElement("queue");
        queue.setAttribute("control", lane.control.name());
        appendLine(document, queue, lane.pulled);
        appendLine(document, queue, lane.tableWhite);
        appendLine(document, queue, lane.tableBlack);
        for (Session session : lane.queue) {
            appendLine(document, queue, session);
        }
        return queue;
    }

    private static void appendLine(Document document, Element queue, Session session) {
        if (session != null && session.state() == SeatState.QUEUED && session.alias() != null) {
            queue.appendChild(player(document, session, "line"));
        }
    }

    private static Element player(Document document, Session session, String place) {
        long waited = Math.max(0, (System.nanoTime() - session.joinedAtNanos()) / 1_000_000L);
        Element element = document.createElement("player");
        element.setAttribute("alias", session.alias().value());
        element.setAttribute("waitedMs", Long.toString(waited));
        element.setAttribute("place", place);
        return element;
    }

    private void match(Lane lane) {
        Session pending = null;
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            Session white = pending != null ? pending : take(lane);
            pending = null;
            if (white == null) {
                lane.pulled = null;
                return;
            }
            if (white.state() != SeatState.QUEUED) {
                lane.pulled = null;
                continue;
            }
            lane.pulled = white;
            Session black = take(lane);
            lane.pulled = null;
            if (black == null) {
                return;
            }
            if (black.state() != SeatState.QUEUED) {
                pending = white.state() == SeatState.QUEUED ? white : null;
                continue;
            }
            if (white.state() != SeatState.QUEUED) {
                pending = black;
                continue;
            }
            pending = seatThem(lane, white, black);
        }
    }

    private Session take(Lane lane) {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            Session session = lane.poll(running);
            if (session == null) {
                return null;
            }
            if (session.state() == SeatState.QUEUED) {
                return session;
            }
        }
        return null;
    }

    private Session seatThem(Lane lane, Session white, Session black) {
        boolean announced = false;
        lane.tableWhite = white;
        lane.tableBlack = black;
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            if (white.state() != SeatState.QUEUED || black.state() != SeatState.QUEUED) {
                lane.tableWhite = null;
                lane.tableBlack = null;
                return white.state() == SeatState.QUEUED ? white : black.state() == SeatState.QUEUED ? black : null;
            }
            try {
                if (!tables.tryAcquire(250, TimeUnit.MILLISECONDS)) {
                    if (!announced) {
                        white.send(Frame.of(Order.PAIRED, Color.WHITE.name() + " " + black.alias().value()));
                        black.send(Frame.of(Order.PAIRED, Color.BLACK.name() + " " + white.alias().value()));
                        announced = true;
                    }
                    continue;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                lane.tableWhite = null;
                lane.tableBlack = null;
                return null;
            }
            if (!white.compareAndSet(SeatState.QUEUED, SeatState.AWAITING_READY)
                    || !black.compareAndSet(SeatState.QUEUED, SeatState.AWAITING_READY)) {
                tables.release();
                lane.tableWhite = null;
                lane.tableBlack = null;
                return white.state() == SeatState.QUEUED ? white : black.state() == SeatState.QUEUED ? black : null;
            }
            lane.tableWhite = null;
            lane.tableBlack = null;
            AtomicBoolean once = new AtomicBoolean();
            Runnable release = () -> {
                if (once.compareAndSet(false, true)) {
                    tables.release();
                }
            };
            white.onTable(release);
            black.onTable(release);
            String gameId = UUID.randomUUID().toString();
            ReadyTable table = new ReadyTable(this, gameId, lane.control, white, black, release, timers, config.readyMs());
            white.attachTable(table);
            black.attachTable(table);
            table.open();
            white.send(Frame.of(Order.MATCH_READY, matchReady(gameId, Color.WHITE, lane.control, black)));
            black.send(Frame.of(Order.MATCH_READY, matchReady(gameId, Color.BLACK, lane.control, white)));
            return null;
        }
        lane.tableWhite = null;
        lane.tableBlack = null;
        return null;
    }

    private static String matchReady(String gameId, Color color, TimeControl control, Session opponent) {
        return gameId + " " + color.name() + " " + control.name() + " " + opponent.alias().value();
    }

    void requeue(Session session, String reason) {
        session.clearReady();
        TimeControl control = session.control();
        Lane lane = control == null ? null : lanes.get(control);
        if (lane == null || session.alias() == null) {
            return;
        }
        session.assignQueue(session.alias(), control, arrival.incrementAndGet());
        if (!session.compareAndSet(SeatState.AWAITING_READY, SeatState.QUEUED)) {
            return;
        }
        if (!lane.offer(session, () -> {
            session.cancelJoinTimer();
            session.send(Frame.of(Order.MATCH_CANCELLED, reason + " QUEUED"));
            session.send(Frame.of(Order.JOINED, control.name() + " " + linePosition(lane, session)));
        })) {
            session.compareAndSet(SeatState.QUEUED, SeatState.CONNECTED);
            session.clearControl();
            armJoin(session);
            session.send(Frame.of(Order.MATCH_CANCELLED, reason + " QUEUED"));
            session.send(Frame.of(Order.ERROR, ProtocolError.QUEUE_FULL.name()));
            return;
        }
    }

    void openGame(String gameId, TimeControl control, Session white, Session black) {
        ExecutorService executor = ReadyTable.gameExecutor(gameId);
        games.add(executor);
        Game game = new Game(gameId, control, white, black, timers, executor, System::nanoTime);
        game.whenFinished(() -> {
            white.beginArchive();
            black.beginArchive();
            executor.shutdown();
        });
        game.describe(advertisedHost, white.alias().value(), black.alias().value(), archive);
        white.attachGame(game, Color.WHITE);
        black.attachGame(game, Color.BLACK);
        game.open();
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
