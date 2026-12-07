package lan.chess.client;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import lan.chess.client.SalaSnapshot.Phase;
import lan.chess.client.board.BoardModel;
import lan.chess.client.board.BoardSnapshot;
import lan.chess.client.config.ClientConfig;
import lan.chess.client.net.ServerEvent;
import lan.chess.client.net.TcpSeat;
import lan.chess.common.domain.Alias;
import lan.chess.common.domain.Color;
import lan.chess.common.domain.TimeControl;
import lan.chess.common.protocol.Order;
import lan.chess.common.protocol.ProtocolError;

/**
 * Sala del cliente. Los botones solo dejan trabajo en cola: el TCP va en otro hilo.
 */
public final class SalaSession implements AutoCloseable {
    private final Object gate = new Object();
    private final ClientConfig config;
    private final Executor delivery;
    private final Consumer<SalaSnapshot> listener;
    private final SeatOpener opener;
    private final ExecutorService io;
    private Phase phase = Phase.LOBBY;
    private int position;
    private String opponent = "";
    private Color playing = Color.WHITE;
    private String banner = "";
    private boolean readySent;
    private String pendingAlias = "";
    private TimeControl pendingControl = TimeControl.BLITZ_3_2;
    private String connectionError = "";
    private String aliasError = "";
    private String controlError = "";
    private String notice = "";
    private TcpSeat seat;
    private BoardModel board;
    private boolean offerReady;
    private boolean incomingOffer;
    private boolean declined;
    private UUID gameId;
    private String result = "";
    private boolean welcomeSeen;
    private boolean joinSent;
    private boolean disposed;

    private SalaSession(ClientConfig config, Executor delivery, Consumer<SalaSnapshot> listener, SeatOpener opener) {
        this.config = config;
        this.delivery = delivery;
        this.listener = listener;
        this.opener = opener;
        this.io = Executors.newSingleThreadExecutor(task -> thread("chess-client-io", task));
    }

    public static SalaSession open(ClientConfig config, Executor delivery, Consumer<SalaSnapshot> listener) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(delivery, "delivery");
        Objects.requireNonNull(listener, "listener");
        SalaSession[] box = new SalaSession[1];
        SalaSession session = new SalaSession(config, delivery, listener,
                events -> TcpSeat.connect(config.host(), config.tcpPort(), events, delivery, () -> box[0].onSeatClosed()));
        box[0] = session;
        return session;
    }

    static SalaSession open(ClientConfig config, Executor delivery, Consumer<SalaSnapshot> listener, SeatOpener opener) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(delivery, "delivery");
        Objects.requireNonNull(listener, "listener");
        Objects.requireNonNull(opener, "opener");
        return new SalaSession(config, delivery, listener, opener);
    }

    public SalaSnapshot current() {
        synchronized (gate) {
            return snapshot();
        }
    }

    public void search(String alias, TimeControl control) {
        Objects.requireNonNull(control, "control");
        Optional<Alias> parsed = Alias.parse(alias);
        boolean connecting;
        synchronized (gate) {
            if (disposed || phase != Phase.LOBBY) {
                return;
            }
            connectionError = "";
            notice = "";
            controlError = "";
            if (parsed.isEmpty()) {
                aliasError = "Alias no válido";
                connecting = false;
            } else {
                aliasError = "";
                pendingAlias = parsed.get().value();
                pendingControl = control;
                phase = Phase.CONNECTING;
                joinSent = false;
                connecting = true;
            }
        }
        signal();
        if (connecting) {
            io.execute(this::openOrJoin);
        }
    }

    public void leave() {
        synchronized (gate) {
            if (disposed || phase != Phase.QUEUED || seat == null) {
                return;
            }
            seat.send(Order.LEAVE, "");
            phase = Phase.LOBBY;
            position = 0;
        }
        signal();
    }

    public void ready() {
        synchronized (gate) {
            if (disposed || phase != Phase.READY || seat == null || readySent) {
                return;
            }
            readySent = true;
            seat.send(Order.READY, "");
        }
        signal();
    }

    public void select(String square) {
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || board == null) {
                return;
            }
            board.select(square);
        }
        signal();
    }

    public String choose(String square) {
        Objects.requireNonNull(square, "square");
        String origin;
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || board == null) {
                return "";
            }
            origin = board.chosen(square);
        }
        if (origin.isEmpty()) {
            signal();
        }
        return origin;
    }

    public List<String> targets(String square) {
        Objects.requireNonNull(square, "square");
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || board == null) {
                return List.of();
            }
            return board.targets(square);
        }
    }

    public List<String> ucis(String from, String to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || board == null) {
                return List.of();
            }
            return board.ucis(from, to);
        }
    }

    public void play(String uci) {
        Objects.requireNonNull(uci, "uci");
        if (sendMove(uci)) {
            signal();
        }
    }

    public boolean type(String text) {
        Objects.requireNonNull(text, "text");
        if (!sendMove(text.trim().toLowerCase(Locale.ROOT))) {
            return false;
        }
        signal();
        return true;
    }

    private boolean sendMove(String uci) {
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || board == null || seat == null) {
                return false;
            }
            if (!board.preview(uci)) {
                return false;
            }
            incomingOffer = false;
            declined = false;
            seat.send(Order.MOVE, uci);
            return true;
        }
    }

    public void resign() {
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || seat == null) {
                return;
            }
            seat.send(Order.RESIGN, "");
        }
        signal();
    }

    public void offerDraw() {
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || seat == null || board == null || !offerReady || board.pending()) {
                return;
            }
            offerReady = false;
            seat.send(Order.DRAW_OFFER, "");
        }
        signal();
    }

    public void acceptDraw() {
        answerDraw(Order.DRAW_ACCEPT);
    }

    public void declineDraw() {
        answerDraw(Order.DRAW_DECLINE);
    }

    private void answerDraw(Order order) {
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || seat == null || !incomingOffer) {
                return;
            }
            incomingOffer = false;
            seat.send(order, "");
        }
        signal();
    }

    public void newGame() {
        if (release(Phase.CONNECTING)) {
            io.execute(this::openOrJoin);
        }
    }

    public void backToLobby() {
        release(Phase.LOBBY);
    }

    public void tick() {
        synchronized (gate) {
            if (disposed || phase != Phase.PLAYING || board == null) {
                return;
            }
            board.tick();
        }
    }

    @Override
    public void close() {
        TcpSeat current;
        synchronized (gate) {
            if (disposed) {
                return;
            }
            disposed = true;
            current = seat;
            seat = null;
        }
        io.shutdownNow();
        if (current != null) {
            current.close();
        }
        await(io);
    }

    private void openOrJoin() {
        TcpSeat stray = null;
        try {
            boolean connect;
            synchronized (gate) {
                connect = !disposed && phase == Phase.CONNECTING && seat == null;
                if (!disposed && phase == Phase.CONNECTING && seat != null && !joinSent) {
                    joinSent = true;
                    seat.send(Order.JOIN, joinBody());
                }
            }
            if (!connect) {
                return;
            }
            TcpSeat opened = opener.open(this::onEvent);
            synchronized (gate) {
                if (disposed || phase != Phase.CONNECTING) {
                    stray = opened;
                } else {
                    seat = opened;
                    if (welcomeSeen && !joinSent) {
                        joinSent = true;
                        seat.send(Order.JOIN, joinBody());
                    }
                }
            }
        } catch (IOException e) {
            synchronized (gate) {
                if (!disposed && phase == Phase.CONNECTING && seat == null) {
                    phase = Phase.LOBBY;
                    connectionError = offline();
                }
            }
            signal();
        }
        if (stray != null) {
            stray.close();
        }
    }

    private void onEvent(ServerEvent event) {
        TcpSeat dropSeat = null;
        synchronized (gate) {
            if (disposed) {
                return;
            }
            switch (event) {
                case ServerEvent.Welcome welcome -> welcome(welcome);
                case ServerEvent.Joined joined -> joined(joined);
                case ServerEvent.Failed failed -> failed(failed);
                case ServerEvent.SessionClosed closed -> {
                    dropSeat = seat;
                    seat = null;
                    welcomeSeen = false;
                    joinSent = false;
                    phase = Phase.LOBBY;
                    position = 0;
                    board = null;
                    clearDraw();
                    clearResult();
                    connectionError = "";
                }
                case ServerEvent.Paired paired -> paired(paired);
                case ServerEvent.MatchReady ready -> matchReady(ready);
                case ServerEvent.MatchCancelled cancelled -> cancelled(cancelled);
                case ServerEvent.Started started -> started(started);
                case ServerEvent.GameOver over -> finished(over);
                case ServerEvent.Moved moved -> moved(moved);
                case ServerEvent.DrawOffered offered -> drawOffered(offered);
                case ServerEvent.DrawDeclined declinedEvent -> drawDeclined(declinedEvent);
            }
        }
        if (dropSeat != null) {
            dropSeat.close();
        }
        signal();
    }

    private void onSeatClosed() {
        synchronized (gate) {
            if (disposed || seat == null) {
                return;
            }
            seat = null;
            welcomeSeen = false;
            joinSent = false;
            if (phase != Phase.FINISHED) {
                phase = Phase.LOBBY;
                position = 0;
                board = null;
                clearDraw();
                clearResult();
                connectionError = offline();
            }
        }
        signal();
    }

    private void welcome(ServerEvent.Welcome welcome) {
        welcomeSeen = true;
        if (phase == Phase.CONNECTING && seat != null && !joinSent) {
            joinSent = true;
            seat.send(Order.JOIN, joinBody());
        }
    }

    private void joined(ServerEvent.Joined joined) {
        phase = Phase.QUEUED;
        position = joined.position();
        banner = "";
        aliasError = "";
        controlError = "";
        notice = "";
        connectionError = "";
    }

    private void paired(ServerEvent.Paired paired) {
        phase = Phase.PAIRED;
        opponent = paired.opponent();
        playing = paired.color();
        banner = "";
        readySent = false;
    }

    private void matchReady(ServerEvent.MatchReady ready) {
        phase = Phase.READY;
        opponent = ready.opponent();
        playing = ready.color();
        banner = "";
        readySent = false;
    }

    private void cancelled(ServerEvent.MatchCancelled cancelled) {
        readySent = false;
        switch (cancelled.destination()) {
            case QUEUED -> {
                phase = Phase.QUEUED;
                banner = "Vuelves a la cola";
            }
        }
    }

    private void started(ServerEvent.Started started) {
        board = BoardModel.start(playing, started.whiteMs(), started.blackMs());
        phase = Phase.PLAYING;
        banner = "";
        notice = "";
        readySent = false;
        clearDraw();
        clearResult();
    }

    private void finished(ServerEvent.GameOver over) {
        if (board == null) {
            return;
        }
        gameId = over.gameId();
        result = ResultText.of(playing, over.result(), over.termination());
        phase = Phase.FINISHED;
        banner = "";
        notice = "";
        clearDraw();
    }

    private void moved(ServerEvent.Moved moved) {
        if (board == null) {
            return;
        }
        board.moved(moved.uci(), moved.whiteMs(), moved.blackMs());
        notice = "";
        incomingOffer = false;
        offerReady = board.sideToMove() != playing;
    }

    private void drawOffered(ServerEvent.DrawOffered offered) {
        Objects.requireNonNull(offered);
        incomingOffer = true;
        declined = false;
    }

    private void drawDeclined(ServerEvent.DrawDeclined declinedEvent) {
        Objects.requireNonNull(declinedEvent);
        declined = true;
        incomingOffer = false;
    }

    private void failed(ServerEvent.Failed failed) {
        switch (failed.code()) {
            case BAD_ALIAS -> {
                phase = Phase.LOBBY;
                aliasError = "Alias no válido";
            }
            case BAD_CONTROL -> {
                phase = Phase.LOBBY;
                controlError = "Ritmo no válido";
            }
            case QUEUE_FULL -> {
                phase = Phase.LOBBY;
                notice = "La cola está llena. Prueba " + other(pendingControl).name() + ".";
            }
            case ILLEGAL_MOVE, NOT_YOUR_TURN -> {
                if (board != null) {
                    board.rejected();
                }
                notice = failed.code().name();
            }
            case UNKNOWN_ORDER, WRONG_STATE, NOT_READY_PHASE, UNSUPPORTED_VERSION, DRAW_NOT_ALLOWED,
                    DRAW_NOT_PENDING -> {
                notice = failed.code().name();
                if (failed.code().closesSeat()) {
                    phase = Phase.LOBBY;
                    board = null;
                    clearResult();
                }
            }
        }
    }

    private void signal() {
        SalaSnapshot snap;
        synchronized (gate) {
            if (disposed) {
                return;
            }
            snap = snapshot();
        }
        try {
            delivery.execute(() -> listener.accept(snap));
        } catch (RuntimeException ignored) {
            // La ventana ya no acepta entregas.
        }
    }

    private SalaSnapshot snapshot() {
        boolean inGame = phase == Phase.PLAYING && board != null && seat != null;
        String shownNotice = notice.isEmpty() && declined ? "Tablas rechazadas" : notice;
        return new SalaSnapshot(
                phase,
                statusText(),
                connectionError,
                aliasError,
                controlError,
                shownNotice,
                phase == Phase.LOBBY,
                phase == Phase.QUEUED,
                phase == Phase.READY && !readySent,
                board != null && (phase == Phase.PLAYING || phase == Phase.FINISHED)
                        ? board.snapshot()
                        : BoardSnapshot.hidden(),
                inGame,
                inGame && offerReady && !board.pending(),
                inGame && incomingOffer,
                result,
                gameId == null ? "" : gameId.toString());
    }

    private String statusText() {
        if (!banner.isEmpty()) {
            return banner;
        }
        return switch (phase) {
            case QUEUED -> "En cola · posición " + position;
            case PAIRED -> "Emparejado con " + opponent + " · esperando mesa";
            case READY -> opponent + " · " + colorName(playing);
            case PLAYING -> board == null ? "" : board.status();
            case FINISHED -> result;
            case LOBBY, CONNECTING -> "";
        };
    }

    private static String colorName(Color color) {
        return switch (color) {
            case WHITE -> "Blancas";
            case BLACK -> "Negras";
        };
    }

    private String joinBody() {
        return pendingAlias + " " + pendingControl.name();
    }

    private String offline() {
        return "No se puede conectar a " + config.host() + ":" + config.tcpPort();
    }

    private static TimeControl other(TimeControl control) {
        return switch (control) {
            case BLITZ_3_2 -> TimeControl.RAPID_10_0;
            case RAPID_10_0 -> TimeControl.BLITZ_3_2;
        };
    }

    private boolean release(Phase next) {
        TcpSeat drop;
        synchronized (gate) {
            if (disposed || phase != Phase.FINISHED) {
                return false;
            }
            drop = seat;
            seat = null;
            board = null;
            clearDraw();
            clearResult();
            notice = "";
            connectionError = "";
            welcomeSeen = false;
            joinSent = false;
            position = 0;
            phase = next;
        }
        if (drop != null) {
            drop.close();
        }
        signal();
        return true;
    }

    private void clearDraw() {
        offerReady = false;
        incomingOffer = false;
        declined = false;
    }

    private void clearResult() {
        result = "";
        gameId = null;
    }

    private static Thread thread(String name, Runnable task) {
        return Thread.ofPlatform().name(name).unstarted(task);
    }

    private static void await(ExecutorService executor) {
        try {
            executor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @FunctionalInterface
    interface SeatOpener {
        TcpSeat open(Consumer<ServerEvent> events) throws IOException;
    }
}
