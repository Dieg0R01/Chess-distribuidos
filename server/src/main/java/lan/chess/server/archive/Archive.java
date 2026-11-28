package lan.chess.server.archive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.stream.Stream;

import lan.chess.server.log.Events;

/**
 * Escribe el PGN de una partida cerrada y lo vuelve a leer del disco.
 */
public final class Archive {
    private static final Logger LOG = Logger.getLogger("lan.chess.server");

    private final Path directory;

    public Archive(Path directory) {
        this.directory = directory;
    }

    public List<String> ids() {
        try (Stream<Path> listing = Files.list(directory)) {
            return listing
                    .filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".pgn"))
                    .map(name -> name.substring(0, name.length() - ".pgn".length()))
                    .filter(Archive::canonical)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    public boolean contains(UUID id) {
        return Files.isRegularFile(file(id.toString()));
    }

    public void store(ClosedGame game) {
        try {
            Files.writeString(file(game.gameId()), game.pgnText(), StandardCharsets.UTF_8);
            LOG.info(Events.pgnPublished(game.gameId()));
        } catch (IOException e) {
            LOG.info(Events.pgnFailed(game.gameId(), "io"));
        }
    }

    public byte[] read(UUID id) {
        Path path = file(id.toString());
        if (!Files.isRegularFile(path)) {
            return null;
        }
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            return null;
        }
    }

    private Path file(String gameId) {
        return directory.resolve(gameId + ".pgn");
    }

    private static boolean canonical(String gameId) {
        try {
            return UUID.fromString(gameId).toString().equals(gameId);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
