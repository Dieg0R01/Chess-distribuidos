package lan.chess.common.concurrent;

public final class Threads {
    private Threads() {
    }

    public static void join(Thread thread) {
        if (thread == null || thread == Thread.currentThread() || thread.getState() == Thread.State.NEW) {
            return;
        }
        try {
            thread.join(2_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
