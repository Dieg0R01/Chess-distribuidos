package lan.chess.server.lobby;

import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import lan.chess.common.domain.CloseReason;
import lan.chess.common.domain.SeatState;
import lan.chess.common.domain.TimeControl;
import lan.chess.server.net.Session;

/**
 * Mesa anterior a {@code START}. La barrera arranca la partida; el plazo o el rival la rompen y el asentamiento mira quién llegó a esperarla.
 */
public final class ReadyTable {
    private enum Phase {
        OPEN,
        STARTED,
        CANCELLED
    }

    private final Lobby lobby;
    private final String gameId;
    private final TimeControl control;
    private final Session white;
    private final Session black;
    private final Runnable releasePermit;
    private final ScheduledExecutorService timers;
    private final long readyMs;
    private final AtomicReference<Phase> phase = new AtomicReference<>(Phase.OPEN);
    private final CyclicBarrier barrier;
    private ScheduledFuture<?> deadline;

    ReadyTable(
            Lobby lobby,
            String gameId,
            TimeControl control,
            Session white,
            Session black,
            Runnable releasePermit,
            ScheduledExecutorService timers,
            int readyMs) {
        this.lobby = lobby;
        this.gameId = gameId;
        this.control = control;
        this.white = white;
        this.black = black;
        this.releasePermit = releasePermit;
        this.timers = timers;
        this.readyMs = readyMs;
        this.barrier = new CyclicBarrier(2, this::startGame);
    }

    void open() {
        try {
            deadline = timers.schedule(this::onTimeout, readyMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            onTimeout();
        }
    }

    public void ready(Session session) {
        if (!session.claimReady()) {
            return;
        }
        try {
            barrier.await();
        } catch (BrokenBarrierException e) {
            // El plazo o el rival ya rompieron la mesa.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void onClosed(Session session, CloseReason reason) {
        if (reason == CloseReason.SERVER_STOPPING) {
            if (phase.compareAndSet(Phase.OPEN, Phase.CANCELLED)) {
                disarm();
                releasePermit.run();
            }
            return;
        }
        if (!beginCancel()) {
            return;
        }
        settle(session == white ? black : white, "OPPONENT_LEFT");
        releasePermit.run();
    }

    private void onTimeout() {
        if (!beginCancel()) {
            return;
        }
        settle(white, "READY_TIMEOUT");
        settle(black, "READY_TIMEOUT");
        releasePermit.run();
    }

    private void settle(Session session, String reason) {
        if (session.state() != SeatState.AWAITING_READY) {
            return;
        }
        lobby.requeue(session, reason);
    }

    private boolean beginCancel() {
        if (!phase.compareAndSet(Phase.OPEN, Phase.CANCELLED)) {
            return false;
        }
        disarm();
        return true;
    }

    private void disarm() {
        ScheduledFuture<?> timer = deadline;
        if (timer != null) {
            timer.cancel(false);
        }
        try {
            barrier.reset();
        } catch (RuntimeException ignored) {
            // La barrera ya estaba rota.
        }
    }

    private void startGame() {
        if (!phase.compareAndSet(Phase.OPEN, Phase.STARTED)) {
            return;
        }
        ScheduledFuture<?> timer = deadline;
        if (timer != null) {
            timer.cancel(false);
        }
        white.compareAndSet(SeatState.AWAITING_READY, SeatState.IN_GAME);
        black.compareAndSet(SeatState.AWAITING_READY, SeatState.IN_GAME);
        lobby.openGame(gameId, control, white, black);
    }

    static ExecutorService gameExecutor(String gameId) {
        String name = "chess-game-" + gameId.substring(0, 8);
        return Executors.newSingleThreadExecutor(runnable -> Thread.ofPlatform().name(name).unstarted(runnable));
    }
}
