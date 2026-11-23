package lan.chess.common.domain;

public enum GameResult {
    WHITE_WIN("1-0"),
    BLACK_WIN("0-1"),
    DRAW("1/2-1/2");

    private final String pgn;

    GameResult(String pgn) {
        this.pgn = pgn;
    }

    public String pgn() {
        return pgn;
    }

    public static GameResult win(Color color) {
        return switch (color) {
            case WHITE -> WHITE_WIN;
            case BLACK -> BLACK_WIN;
        };
    }
}
