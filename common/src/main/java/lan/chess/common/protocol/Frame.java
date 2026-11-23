package lan.chess.common.protocol;

import java.util.Objects;

/**
 * Un marco ya decodificado. {@code orderCode} puede ser un código reservado o desconocido.
 */
public record Frame(int version, int orderCode, String body) {
    public Frame {
        Objects.requireNonNull(body, "body");
    }

    public static Frame of(Order order, String body) {
        Objects.requireNonNull(order, "order");
        return new Frame(FrameCodec.VERSION, order.code(), body);
    }
}
