package lan.chess.client.board;

import java.util.List;

/**
 * Lo que la vista pinta del tablero. La orientación ya va en el orden de las casillas.
 */
public record BoardSnapshot(
        boolean visible,
        List<Cell> cells,
        String whiteClock,
        String blackClock,
        String moves) {

    public static BoardSnapshot hidden() {
        return new BoardSnapshot(false, List.of(), "", "", "");
    }

    /**
     * Una casilla en el orden de la pantalla, de izquierda a derecha y de arriba abajo.
     */
    public record Cell(String square, String piece, boolean selected) {
    }
}
