package lan.chess.client.board;

import java.util.function.Consumer;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.util.Duration;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;

import lan.chess.client.board.BoardSnapshot.Cell;

/**
 * Tablero 8×8. Solo pinta el modelo y avisa qué casilla se ha tocado.
 */
public final class BoardView {
    private static final double SIZE = 52;
    private static final Color LIGHT = Color.web("#f0d9b5");
    private static final Color DARK = Color.web("#b58863");

    private final Label whiteClock = new Label();
    private final Label blackClock = new Label();
    private final GridPane grid = new GridPane();
    private final VBox root;
    private Consumer<String> onSelect = square -> {
    };
    private Runnable onTick = () -> {
    };
    private Timeline clocks;

    public BoardView() {
        HBox clocks = new HBox(16, whiteClock, blackClock);
        root = new VBox(8, clocks, grid);
    }

    public Node node() {
        return root;
    }

    public void setOnSelect(Consumer<String> onSelect) {
        this.onSelect = onSelect;
    }

    public void setOnTick(Runnable onTick) {
        this.onTick = onTick;
    }

    public void showClocks(String white, String black) {
        whiteClock.setText(white);
        blackClock.setText(black);
    }

    public void stopClocks() {
        if (clocks != null) {
            clocks.stop();
        }
    }

    public void render(BoardSnapshot snap) {
        showClocks(snap.whiteClock(), snap.blackClock());
        grid.getChildren().clear();
        if (snap.cells().size() != 64) {
            stopClocks();
            return;
        }
        startClocks();
        for (int row = 0; row < 8; row++) {
            grid.add(label(snap.cells().get(row * 8).square().substring(1)), 0, row);
            for (int column = 0; column < 8; column++) {
                grid.add(cell(snap.cells().get(row * 8 + column), column, row), column + 1, row);
            }
        }
        for (int column = 0; column < 8; column++) {
            grid.add(label(snap.cells().get(56 + column).square().substring(0, 1)), column + 1, 8);
        }
    }

    private StackPane cell(Cell cell, int column, int row) {
        boolean light = (column + row) % 2 == 0;
        Rectangle background = new Rectangle(SIZE, SIZE, light ? LIGHT : DARK);
        background.setMouseTransparent(true);
        StackPane pane = new StackPane(background);
        pane.setMinSize(SIZE, SIZE);
        pane.setMaxSize(SIZE, SIZE);
        if (!cell.piece().isEmpty()) {
            pane.getChildren().add(PieceNode.glyph(cell.piece(), SIZE * 0.92));
        }
        if (cell.selected()) {
            background.setStroke(Color.web("#163e72"));
            background.setStrokeWidth(3);
        }
        pane.setOnMouseClicked(event -> onSelect.accept(cell.square()));
        return pane;
    }

    private void startClocks() {
        if (clocks == null) {
            clocks = new Timeline(new KeyFrame(Duration.millis(100), event -> onTick.run()));
            clocks.setCycleCount(Animation.INDEFINITE);
        }
        if (clocks.getStatus() != Animation.Status.RUNNING) {
            clocks.play();
        }
    }

    private static Label label(String value) {
        Label text = new Label(value);
        text.setTextFill(Color.web("#333333"));
        return text;
    }

}
