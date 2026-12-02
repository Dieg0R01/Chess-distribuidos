package lan.chess.server;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.logging.LogManager;

import lan.chess.server.config.ConfigException;
import lan.chess.server.config.ServerConfigLoader;

public final class ServerMain {
    private ServerMain() {
    }

    public static void main(String[] args) {
        installLogging();
        System.exit(exitCode(args));
    }

    public static int exitCode(String[] args) {
        try {
            ChessServer server = start(args);
            CountDownLatch stopped = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.close();
                stopped.countDown();
            }, "chess-shutdown"));
            stopped.await();
            return 0;
        } catch (ConfigException e) {
            System.err.println(e.getMessage());
            return 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 1;
        }
    }

    public static ChessServer start(String[] args) throws ConfigException {
        return ChessServer.start(ServerConfigLoader.load(configPath(args)));
    }

    static Path configPath(String[] args) throws ConfigException {
        if (args == null || args.length == 0) {
            return Path.of("config/chess-server.xml");
        }
        if (args.length == 2 && "--config".equals(args[0])) {
            return Path.of(args[1]);
        }
        throw new ConfigException("Uso: chess-server [--config ruta.xml]");
    }

    private static void installLogging() {
        Path path = Path.of("config/logging.properties");
        if (!Files.isRegularFile(path)) {
            return;
        }
        try {
            Files.createDirectories(Path.of("logs"));
            try (InputStream input = Files.newInputStream(path)) {
                LogManager.getLogManager().readConfiguration(input);
            }
        } catch (IOException e) {
            System.err.println("No se pudo abrir el registro: " + e.getMessage());
        }
    }
}
