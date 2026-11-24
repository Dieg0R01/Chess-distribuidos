package lan.chess.common.protocol;

import java.util.Optional;

/**
 * Órdenes del marco v1. Los códigos 12–15 y 25–255 están reservados.
 */
public enum Order {
    WELCOME(1),
    JOIN(2),
    JOINED(3),
    LEAVE(4),
    ERROR(5),
    PAIRED(6),
    MATCH_READY(7),
    READY(8),
    MATCH_CANCELLED(9),
    START(10),
    SESSION_CLOSED(11);

    private final int code;

    Order(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static Optional<Order> fromCode(int code) {
        for (Order order : values()) {
            if (order.code == code) {
                return Optional.of(order);
            }
        }
        return Optional.empty();
    }
}
