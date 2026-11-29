package lan.chess.server.game;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

import lan.chess.common.domain.Color;
import lan.chess.common.domain.TimeControl;
import lan.chess.common.pgn.Pgn;
import lan.chess.common.protocol.Frame;
import lan.chess.common.protocol.Order;
import lan.chess.common.protocol.ProtocolError;
import lan.chess.common.rules.Ending;
import lan.chess.common.rules.Position;
import lan.chess.server.archive.Archive;
import lan.chess.server.archive.ClosedGame;
import lan.chess.server.log.Events;

/**
 * Partida en un solo hilo. El tablero y los relojes solo cambian aquí.
 */
public final class Game {
    private static final Logger LOG = Logger.getLogger("lan.chess.server");

    private final String gameId;
    private final TimeControl control;
    private final Seat white;
    private final Seat black;
    private final ScheduledExecutorService timers;
    private final ExecutorService executor;
    private final LongSupplier nanos;
    private Position position;
    private long whiteMs;
    private long blackMs;
    private int ply;
    private long turnStartNanos;
    private ScheduledFuture<?> flag;
    private boolean over;
    private Color pendingFrom;
    private int offeredPly = -1;
    private volatile Runnable whenFinished;
    private String site = "";
    private String whiteName = "";
    private String blackName = "";
    private Instant startedAt = Instant.EPOCH;
    private final List<String> moves = new ArrayList<>();
    private final List<Long> clocks = new ArrayList<>();
    private Archive archive;

    public Game(
            String gameId,
            TimeControl control,
            Seat white,
            Seat black,
            ScheduledExecutorService timers,
            ExecutorService executor,
            LongSupplier nanos) {
        this(gameId, control, Position.initial(), control.initialMs(), control.initialMs(), white, black, timers, executor, nanos);
    }

    public Game(
            String gameId,
            TimeControl control,
            Position position,
            long whiteMs,
            long blackMs,
            Seat white,
            Seat black,
            ScheduledExecutorService timers,
            ExecutorService executor,
            LongSupplier nanos) {
        this.gameId = gameId;
        this.control = control;
        this.position = position;
        this.white = white;
        this.black = black;
        this.timers = timers;
        this.executor = executor;
        this.nanos = nanos;
        this.whiteMs = whiteMs;
        this.blackMs = blackMs;
    }

    public void whenFinished(Runnable callback) {
        this.whenFinished = callback;
    }

    public void describe(String site, String whiteName, String blackName, Archive archive) {
        this.site = site;
        this.whiteName = whiteName;
        this.blackName = blackName;
        this.archive = archive;
    }

    public void open() {
        submit(this::begin);
    }

    public void post(Color color, String uci, long receivedNanos) {
        submit(() -> onMove(color, uci, receivedNanos));
    }

    public void resign(Color color) {
        submit(() -> onResign(color));
    }

    public void offer(Color color) {
        submit(() -> onOffer(color));
    }

    public void acceptDraw(Color color) {
        submit(() -> onAccept(color));
    }

    public void declineDraw(Color color) {
        submit(() -> onDecline(color));
    }

    public void abandon(Color color, AbandonCause cause) {
        submit(() -> onAbandon(color, cause));
    }

    private void begin() {
        startedAt = Instant.now();
        turnStartNanos = nanos.getAsLong();
        arm(clockMs());
        Frame start = Frame.of(Order.START, whiteMs + " " + blackMs);
        white.send(start);
        black.send(start);
    }

    private void onMove(Color color, String uci, long receivedNanos) {
        if (over) {
            return;
        }
        long now = nanos.getAsLong();
        long elapsed = Math.max(0, TimeUnit.NANOSECONDS.toMillis(now - turnStartNanos));
        Turn.Decision decision = Turn.decide(
                position,
                whiteMs,
                blackMs,
                elapsed,
                control.incrementMs(),
                color,
                uci);
        switch (decision) {
            case Turn.Decision.Played played -> accept(color, uci, receivedNanos, played, now);
            case Turn.Decision.Illegal() -> reject(color, ProtocolError.ILLEGAL_MOVE);
            case Turn.Decision.NotYourTurn() -> reject(color, ProtocolError.NOT_YOUR_TURN);
            case Turn.Decision.Flagged() -> finish(Ending.timeout(position, position.sideToMove()));
        }
    }

    private void accept(Color color, String uci, long receivedNanos, Turn.Decision.Played played, long now) {
        position = played.position();
        whiteMs = played.whiteMs();
        blackMs = played.blackMs();
        ply++;
        if (pendingFrom != null && pendingFrom != color) {
            Color offerer = pendingFrom;
            pendingFrom = null;
            tellDeclined(offerer);
        }
        moves.add(uci);
        clocks.add(remaining(color));
        long procMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - receivedNanos);
        LOG.info(Events.moveAccepted(gameId, ply, uci, procMs));
        Frame moved = Frame.of(Order.MOVED, Turn.movedBody(uci, whiteMs, blackMs));
        white.send(moved);
        black.send(moved);
        if (played.ending().isPresent()) {
            finish(played.ending().get());
            return;
        }
        turnStartNanos = now;
        arm(clockMs());
    }

    private void reject(Color color, ProtocolError error) {
        seat(color).send(Frame.of(Order.ERROR, error.name()));
        LOG.info(Events.moveRejected(gameId, error.name()));
    }

    private void onFlag(int flaggedPly) {
        if (over) {
            return;
        }
        if (flaggedPly != ply) {
            LOG.info(Events.flagStale(gameId, flaggedPly, elapsedMs()));
            return;
        }
        long elapsed = elapsedMs();
        long clock = clockMs();
        if (elapsed < clock) {
            arm(clock - elapsed);
            return;
        }
        LOG.info(Events.flagFired(gameId, flaggedPly, elapsed - clock));
        finish(Ending.timeout(position, position.sideToMove()));
    }

    private void onResign(Color color) {
        if (over) {
            return;
        }
        finish(Ending.resign(color));
    }

    private void onAbandon(Color color, AbandonCause cause) {
        if (over) {
            return;
        }
        LOG.info(Events.abandon(gameId, color.name(), cause.name()));
        finish(Ending.abandon(color));
    }

    private void onOffer(Color color) {
        if (over) {
            return;
        }
        if (ply == 0 || position.sideToMove() == color || offeredPly == ply) {
            seat(color).send(Frame.of(Order.ERROR, ProtocolError.DRAW_NOT_ALLOWED.name()));
            return;
        }
        pendingFrom = color;
        offeredPly = ply;
        tellOffered(color);
    }

    private void onAccept(Color color) {
        if (over) {
            return;
        }
        if (pendingFrom == null || pendingFrom == color) {
            seat(color).send(Frame.of(Order.ERROR, ProtocolError.DRAW_NOT_PENDING.name()));
            return;
        }
        LOG.info(Events.drawAccepted(gameId, color.name()));
        finish(Ending.agreedDraw());
    }

    private void onDecline(Color color) {
        if (over) {
            return;
        }
        if (pendingFrom == null || pendingFrom == color) {
            seat(color).send(Frame.of(Order.ERROR, ProtocolError.DRAW_NOT_PENDING.name()));
            return;
        }
        Color offerer = pendingFrom;
        pendingFrom = null;
        tellDeclined(offerer);
    }

    private void tellOffered(Color offerer) {
        LOG.info(Events.drawOffered(gameId, offerer.name()));
        seat(offerer.opposite()).send(Frame.of(Order.DRAW_OFFERED, ""));
    }

    private void tellDeclined(Color offerer) {
        LOG.info(Events.drawDeclined(gameId, offerer.name()));
        seat(offerer).send(Frame.of(Order.DRAW_DECLINED, ""));
    }

    private void finish(Ending ending) {
        if (over) {
            return;
        }
        over = true;
        pendingFrom = null;
        ScheduledFuture<?> current = flag;
        if (current != null) {
            current.cancel(false);
        }
        LOG.info(Events.gameOver(gameId, ending.result().pgn(), ending.termination().name()));
        if (archive != null) {
            archive.store(closed(ending));
        }
        Frame frame = Frame.of(Order.GAME_OVER, gameId + " " + ending.result().pgn() + " " + ending.termination().name());
        white.send(frame);
        black.send(frame);
        Runnable finished = whenFinished;
        if (finished != null) {
            finished.run();
        }
    }

    private ClosedGame closed(Ending ending) {
        String text = Pgn.text(new Pgn.Game(
                site,
                startedAt,
                whiteName,
                blackName,
                ending.result(),
                control,
                ending.termination(),
                gameId,
                Instant.now(),
                List.copyOf(moves),
                List.copyOf(clocks)));
        return new ClosedGame(gameId, text);
    }

    private void arm(long delayMs) {
        ScheduledFuture<?> current = flag;
        if (current != null) {
            current.cancel(false);
        }
        int turn = ply;
        try {
            flag = timers.schedule(() -> submit(() -> onFlag(turn)), Math.max(0, delayMs), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // El servidor ya no acepta plazos.
        }
    }

    private void submit(Runnable task) {
        try {
            executor.execute(task);
        } catch (RejectedExecutionException ignored) {
            // La partida ya se está cerrando.
        }
    }

    private long remaining(Color color) {
        return switch (color) {
            case WHITE -> whiteMs;
            case BLACK -> blackMs;
        };
    }

    private long clockMs() {
        return switch (position.sideToMove()) {
            case WHITE -> whiteMs;
            case BLACK -> blackMs;
        };
    }

    private long elapsedMs() {
        return Math.max(0, TimeUnit.NANOSECONDS.toMillis(nanos.getAsLong() - turnStartNanos));
    }

    private Seat seat(Color color) {
        return switch (color) {
            case WHITE -> white;
            case BLACK -> black;
        };
    }
}
