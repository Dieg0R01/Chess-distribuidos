package lan.chess.common.domain;

import java.util.Optional;

/**
 * Ritmos cerrados del MVP. El nombre del enumerado es el token del protocolo y de la configuración.
 */
public enum TimeControl {
    BLITZ_3_2(180_000, 2_000, "180+2"),
    RAPID_10_0(600_000, 0, "600");

    private final int initialMs;
    private final int incrementMs;
    private final String pgn;

    TimeControl(int initialMs, int incrementMs, String pgn) {
        this.initialMs = initialMs;
        this.incrementMs = incrementMs;
        this.pgn = pgn;
    }

    public int initialMs() {
        return initialMs;
    }

    public int incrementMs() {
        return incrementMs;
    }

    public String pgn() {
        return pgn;
    }

    public static Optional<TimeControl> parse(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        for (TimeControl control : values()) {
            if (control.name().equals(token)) {
                return Optional.of(control);
            }
        }
        return Optional.empty();
    }
}
