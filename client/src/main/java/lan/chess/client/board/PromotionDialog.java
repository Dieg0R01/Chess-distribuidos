package lan.chess.client.board;

import java.util.Optional;

import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Pide la pieza de una promoción. Cerrar la ventana sin elegir no devuelve nada.
 */
public final class PromotionDialog {
    private PromotionDialog() {
    }

    public static Optional<Promotion> ask(Window owner, boolean white) {
        Stage dialog = new Stage();
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.setTitle("Promoción");
        dialog.setResizable(false);
        Promotion[] picked = new Promotion[1];
        HBox row = new HBox(8);
        for (Promotion piece : Promotion.values()) {
            Button button = new Button(piece.label());
            button.setGraphic(PieceNode.glyph(piece.pieceCode(white), 64));
            button.setContentDisplay(ContentDisplay.TOP);
            button.setOnAction(event -> {
                picked[0] = piece;
                dialog.close();
            });
            row.getChildren().add(button);
        }
        VBox root = new VBox(12, new Label("Elige la pieza"), row);
        root.setPadding(new Insets(16));
        dialog.setScene(new Scene(root));
        dialog.sizeToScene();
        dialog.showAndWait();
        return Optional.ofNullable(picked[0]);
    }
}
