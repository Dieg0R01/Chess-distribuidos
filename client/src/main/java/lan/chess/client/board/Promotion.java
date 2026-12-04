package lan.chess.client.board;

/**
 * Las cuatro piezas que se pueden elegir al coronar un peón.
 */
public enum Promotion {
    QUEEN("q", "Dama", "Q"),
    ROOK("r", "Torre", "R"),
    BISHOP("b", "Alfil", "B"),
    KNIGHT("n", "Caballo", "N");

    private final String suffix;
    private final String label;
    private final String letter;

    Promotion(String suffix, String label, String letter) {
        this.suffix = suffix;
        this.label = label;
        this.letter = letter;
    }

    private String suffix() {
        return suffix;
    }

    public String label() {
        return label;
    }

    public String pieceCode(boolean white) {
        return (white ? "w" : "b") + letter;
    }

    public String uci(String from, String to) {
        return from + to + suffix;
    }
}
