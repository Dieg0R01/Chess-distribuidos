package lan.chess.client;

import lan.chess.client.board.BoardSnapshot;

/**
 * Lo que la vista pinta. La red no viaja en este objeto.
 */
public record SalaSnapshot(
        Phase phase,
        String status,
        String connectionError,
        String aliasError,
        String controlError,
        String notice,
        boolean searchEnabled,
        boolean leaveEnabled,
        boolean readyEnabled,
        BoardSnapshot board,
        boolean resignEnabled,
        boolean offerEnabled,
        boolean drawOffered,
        String result,
        String gameId) {

    public enum Phase {
        LOBBY,
        CONNECTING,
        QUEUED,
        PAIRED,
        READY,
        PLAYING,
        FINISHED
    }
}
