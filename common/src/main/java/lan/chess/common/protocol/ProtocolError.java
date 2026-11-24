package lan.chess.common.protocol;

/**
 * Códigos del cuerpo de {@code ERROR}. El nombre del enumerado es el token del protocolo.
 */
public enum ProtocolError {
    BAD_CONTROL(false),
    BAD_ALIAS(false),
    UNKNOWN_ORDER(false),
    WRONG_STATE(false),
    QUEUE_FULL(false),
    NOT_READY_PHASE(false),
    UNSUPPORTED_VERSION(true);

    private final boolean closesSeat;

    ProtocolError(boolean closesSeat) {
        this.closesSeat = closesSeat;
    }

    public boolean closesSeat() {
        return closesSeat;
    }
}
