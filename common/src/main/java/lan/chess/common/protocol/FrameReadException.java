package lan.chess.common.protocol;

/**
 * El marco no se puede interpretar. La longitud se rechaza antes de reservar el cuerpo.
 */
public abstract sealed class FrameReadException extends Exception {

    private FrameReadException(String message, Throwable cause) {
        super(message, cause);
    }

    public static final class NegativeLength extends FrameReadException {
        public NegativeLength(int length) {
            super("longitud negativa: " + length, null);
        }
    }

    public static final class LengthTooLarge extends FrameReadException {
        public LengthTooLarge(int length) {
            super("longitud mayor que " + FrameCodec.MAX_BODY_LENGTH + ": " + length, null);
        }
    }

    public static final class Truncated extends FrameReadException {
        public Truncated(String part, Throwable cause) {
            super("marco truncado en " + part, cause);
        }
    }

    public static final class InvalidUtf8 extends FrameReadException {
        public InvalidUtf8(Throwable cause) {
            super("UTF-8 inválido", cause);
        }
    }
}
