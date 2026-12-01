package lan.chess.server.net;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import lan.chess.common.concurrent.Threads;
import lan.chess.common.domain.Alias;
import lan.chess.common.domain.CloseReason;
import lan.chess.common.domain.Color;
import lan.chess.common.domain.SeatPermissions;
import lan.chess.common.domain.SeatState;
import lan.chess.common.domain.TimeControl;
import lan.chess.common.protocol.Frame;
import lan.chess.common.protocol.FrameCodec;
import lan.chess.common.protocol.FrameReadException;
import lan.chess.common.protocol.Order;
import lan.chess.common.protocol.ProtocolError;
import lan.chess.server.config.ServerConfig;
import lan.chess.server.game.AbandonCause;
import lan.chess.server.game.Game;
import lan.chess.server.game.Seat;
import lan.chess.server.lobby.Lobby;
import lan.chess.server.lobby.ReadyTable;

/**
 * Asiento TCP. Solo el hilo escritor toca el flujo de salida.
 */
public final class Session implements Seat {
    private static final Frame END = new Frame(0, 0, "");

    private final UUID sessionId;
    private final String remote;
    private final Socket socket;
    private final ArrayBlockingQueue<Frame> outbox;
    private final FrameCodec codec;
    private final Lobby lobby;
    private final AtomicBoolean open = new AtomicBoolean(true);
    private final AtomicReference<SeatState> state = new AtomicReference<>(SeatState.CONNECTED);
    private final Consumer<Session> onClosed;
    private final Thread reader;
    private final Thread writer;
    private Alias alias;
    private TimeControl control;
    private long arrival;
    private long joinedAtNanos;
    private volatile Runnable releaseTable;
    private volatile ReadyTable table;
    private volatile Game game;
    private volatile Color color;
    private final AtomicReference<AbandonCause> pendingAbandon = new AtomicReference<>();
    private final AtomicBoolean confirmed = new AtomicBoolean();
    private ScheduledFuture<?> joinTimer;

    private Session(
            Socket socket,
            ServerConfig config,
            FrameCodec codec,
            Lobby lobby,
            int index,
            Consumer<Session> onClosed) {
        this.sessionId = UUID.randomUUID();
        this.remote = remoteOf(socket);
        this.socket = socket;
        this.outbox = new ArrayBlockingQueue<>(config.outboxFrames());
        this.codec = codec;
        this.lobby = lobby;
        this.onClosed = onClosed;
        this.reader = Thread.ofPlatform().name("chess-session-" + index).unstarted(this::readLoop);
        this.writer = Thread.ofPlatform().name("chess-writer-" + index).unstarted(this::writeLoop);
    }

    public static Session create(
            Socket socket,
            ServerConfig config,
            FrameCodec codec,
            Lobby lobby,
            int index,
            Consumer<Session> onClosed) throws IOException {
        socket.setTcpNoDelay(true);
        return new Session(socket, config, codec, lobby, index, onClosed);
    }

    public void start() throws IOException {
        writer.start();
        Frame welcome = Frame.of(Order.WELCOME, sessionId.toString());
        if (!outbox.offer(welcome)) {
            close(null);
            throw new IOException("bandeja de salida llena");
        }
        reader.start();
        lobby.armJoin(this);
    }

    public UUID sessionId() {
        return sessionId;
    }

    public String remote() {
        return remote;
    }

    public SeatState state() {
        return state.get();
    }

    public boolean compareAndSet(SeatState expected, SeatState update) {
        return state.compareAndSet(expected, update);
    }

    public void assignQueue(Alias assignedAlias, TimeControl assignedControl, long assignedArrival) {
        this.alias = assignedAlias;
        this.control = assignedControl;
        this.arrival = assignedArrival;
        this.joinedAtNanos = System.nanoTime();
    }

    public void clearControl() {
        this.control = null;
    }

    public Alias alias() {
        return alias;
    }

    public TimeControl control() {
        return control;
    }

    public long arrival() {
        return arrival;
    }

    public long joinedAtNanos() {
        return joinedAtNanos;
    }

    public void onTable(Runnable releaseOnce) {
        this.releaseTable = releaseOnce;
    }

    public void attachTable(ReadyTable readyTable) {
        this.table = readyTable;
        confirmed.set(false);
    }

    public void attachGame(Game current, Color playing) {
        this.game = current;
        this.color = playing;
        if (pendingAbandon.get() != null) {
            postAbandon();
        }
    }

    public void noteAbandon(AbandonCause cause) {
        if (!pendingAbandon.compareAndSet(null, cause)) {
            return;
        }
        postAbandon();
    }

    private void postAbandon() {
        Game current = game;
        Color playing = color;
        AbandonCause cause = pendingAbandon.get();
        if (current != null && playing != null && cause != null) {
            current.abandon(playing, cause);
        }
    }

    public void beginArchive() {
        releaseTableOnce();
        if (!state.compareAndSet(SeatState.IN_GAME, SeatState.ARCHIVING)) {
            return;
        }
        lobby.armArchiveGrace(this);
    }

    public boolean claimReady() {
        return confirmed.compareAndSet(false, true);
    }

    public void clearReady() {
        confirmed.set(false);
    }

    @Override
    public void send(Frame frame) {
        if (!open.get() || !outbox.offer(frame)) {
            close(null);
        }
    }

    public void armJoinTimer(ScheduledExecutorService scheduler, int joinMs) {
        cancelJoinTimer();
        try {
            joinTimer = scheduler.schedule(this::expireJoin, joinMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // El servidor ya se está parando.
        }
    }

    public void cancelJoinTimer() {
        ScheduledFuture<?> timer = joinTimer;
        if (timer != null) {
            timer.cancel(false);
        }
    }

    public void close(CloseReason reason) {
        if (!open.compareAndSet(true, false)) {
            return;
        }
        SeatState previous = state.getAndSet(SeatState.CLOSED);
        cancelJoinTimer();
        ReadyTable current = table;
        if (current != null) {
            current.onClosed(this, reason);
        }
        if (previous == SeatState.IN_GAME && reason != CloseReason.SERVER_STOPPING) {
            lobby.unlink(this);
            noteAbandon(AbandonCause.TCP);
        } else {
            lobby.detach(this);
            releaseTableOnce();
            if (reason != null) {
                outbox.offer(Frame.of(Order.SESSION_CLOSED, reason.name()));
            }
        }
        if (!outbox.offer(END)) {
            writer.interrupt();
            closeSocket();
        }
        onClosed.accept(this);
        Threads.join(writer);
        closeSocket();
        Threads.join(reader);
    }

    private void expireJoin() {
        if (state.get() == SeatState.CONNECTED) {
            close(CloseReason.JOIN_TIMEOUT);
        }
    }

    public void releaseTableOnce() {
        Runnable release = releaseTable;
        releaseTable = null;
        if (release != null) {
            release.run();
        }
    }

    private void writeLoop() {
        boolean handedOff = false;
        try {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            while (true) {
                Frame frame = outbox.take();
                if (frame == END) {
                    break;
                }
                codec.write(out, frame);
                out.flush();
                if (terminal(frame)) {
                    socket.shutdownOutput();
                    handedOff = true;
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // El cliente cerró o la bandeja ya no tiene destino.
        } finally {
            if (!handedOff) {
                closeSocket();
                close(null);
            }
        }
    }

    private void readLoop() {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()))) {
            while (open.get()) {
                try {
                    handle(codec.read(in));
                } catch (FrameReadException.InvalidUtf8 e) {
                    send(Frame.of(Order.ERROR, ProtocolError.UNKNOWN_ORDER.name()));
                }
            }
        } catch (IOException | FrameReadException ignored) {
            // EOF, longitud ilegal o socket cerrado.
        } finally {
            close(null);
        }
    }

    private void handle(Frame frame) {
        if (state.get() == SeatState.ARCHIVING) {
            return;
        }
        if (frame.version() != FrameCodec.VERSION) {
            send(Frame.of(Order.ERROR, ProtocolError.UNSUPPORTED_VERSION.name()));
            close(null);
            return;
        }
        Optional<Order> known = Order.fromCode(frame.orderCode());
        if (known.isEmpty()) {
            send(Frame.of(Order.ERROR, ProtocolError.UNKNOWN_ORDER.name()));
            return;
        }
        Order order = known.get();
        if (order == Order.READY && confirmed.get()) {
            if (state.get() != SeatState.AWAITING_READY) {
                confirmed.set(false);
            }
            return;
        }
        Optional<ProtocolError> rejection = SeatPermissions.reject(state.get(), order);
        if (rejection.isPresent()) {
            send(Frame.of(Order.ERROR, rejection.get().name()));
            return;
        }
        switch (order) {
            case JOIN -> lobby.join(this, frame.body());
            case LEAVE -> lobby.leave(this);
            case READY -> {
                ReadyTable current = table;
                if (current != null) {
                    current.ready(this);
                }
            }
            case MOVE -> {
                Game current = game;
                Color playing = color;
                if (current != null && playing != null) {
                    current.post(playing, frame.body(), System.nanoTime());
                }
            }
            case RESIGN -> inGame(Game::resign);
            case DRAW_OFFER -> inGame(Game::offer);
            case DRAW_ACCEPT -> inGame(Game::acceptDraw);
            case DRAW_DECLINE -> inGame(Game::declineDraw);
            default -> throw new IllegalStateException(order.name());
        }
    }

    private void inGame(BiConsumer<Game, Color> action) {
        Game current = game;
        Color playing = color;
        if (current != null && playing != null) {
            action.accept(current, playing);
        }
    }

    private static boolean terminal(Frame frame) {
        if (frame.orderCode() == Order.GAME_OVER.code() || frame.orderCode() == Order.SESSION_CLOSED.code()) {
            return true;
        }
        return frame.orderCode() == Order.ERROR.code()
                && frame.body().startsWith(ProtocolError.UNSUPPORTED_VERSION.name());
    }

    private void closeSocket() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // El otro hilo ya cerró el socket.
        }
    }

    private static String remoteOf(Socket socket) {
        String host = socket.getInetAddress() == null ? "unknown" : socket.getInetAddress().getHostAddress();
        return host + ":" + socket.getPort();
    }
}
