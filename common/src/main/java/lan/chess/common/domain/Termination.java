package lan.chess.common.domain;

public enum Termination {
    CHECKMATE,
    STALEMATE,
    INSUFFICIENT_MATERIAL,
    REPETITION,
    FIFTY_MOVE,
    RESIGN,
    AGREED_DRAW,
    TIMEOUT,
    ABANDON
}
