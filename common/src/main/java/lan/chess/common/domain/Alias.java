package lan.chess.common.domain;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Alias de 1 a 24 caracteres: letras Unicode, dígitos, espacio y {@code _}.
 * El alias vacío del {@code JOIN} se convierte en {@link #DEFAULT_NAME} en el análisis del cuerpo, no aquí.
 */
public record Alias(String value) {
    public static final String DEFAULT_NAME = "Jugador";

    private static final Pattern PATTERN = Pattern.compile("^[\\p{L}\\p{Nd} _]{1,24}$");

    public static Optional<Alias> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        if (!PATTERN.matcher(trimmed).matches()) {
            return Optional.empty();
        }
        return Optional.of(new Alias(trimmed));
    }

    @Override
    public String toString() {
        return value;
    }
}
