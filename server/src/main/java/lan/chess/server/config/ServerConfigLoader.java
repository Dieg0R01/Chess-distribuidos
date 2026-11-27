package lan.chess.server.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import lan.chess.common.domain.TimeControl;
import lan.chess.common.xml.XmlDocuments;

public final class ServerConfigLoader {
    private ServerConfigLoader() {
    }

    public static ServerConfig load(Path path) throws ConfigException {
        Element root = parse(path);
        if (!"chessServer".equals(root.getTagName())) {
            throw new ConfigException("Falta la clave obligatoria chessServer");
        }
        Element bind = child(root, "bind");
        Element advertised = child(root, "advertised");
        Element ports = child(root, "ports");
        Element capacity = child(root, "capacity");
        Element timeouts = child(root, "timeouts");
        Element controls = child(root, "controls");
        Element archive = child(root, "archive");

        String bindHost = requiredText(bind, "host", "bind");
        if (bindHost.isBlank()) {
            throw new ConfigException("Valor no válido para bind: " + bindHost);
        }
        String advertisedHost = requiredAttribute(advertised, "host", "advertised");
        int tcp = port(ports, "tcp");
        int http = port(ports, "http");
        if (tcp == http) {
            throw new ConfigException("Valor no válido para ports: tcp=" + tcp + " http=" + http);
        }

        ServerConfig config = new ServerConfig(
                bindHost.trim(),
                advertisedHost.trim(),
                tcp,
                http,
                integer(capacity, "maxGames", 1, Integer.MAX_VALUE),
                integer(capacity, "maxConnections", 2, Integer.MAX_VALUE),
                integer(capacity, "queuePerControl", 1, Integer.MAX_VALUE),
                integer(capacity, "outboxFrames", 8, Integer.MAX_VALUE),
                integer(capacity, "httpThreads", 1, Integer.MAX_VALUE),
                integer(timeouts, "readyMs", 100, Integer.MAX_VALUE),
                integer(timeouts, "joinMs", 100, Integer.MAX_VALUE),
                readControls(controls),
                Path.of(requiredText(archive, "directory", "archive").trim()));
        ensureWritable(config.archiveDirectory());
        return config;
    }

    private static Element parse(Path path) throws ConfigException {
        if (!Files.isRegularFile(path)) {
            throw new ConfigException("No se puede leer la configuración " + path.toAbsolutePath());
        }
        try {
            return XmlDocuments.parse(path);
        } catch (IOException e) {
            throw new ConfigException("No se puede leer la configuración " + path.toAbsolutePath() + ": " + e.getMessage(), e);
        }
    }

    private static List<TimeControl> readControls(Element controls) throws ConfigException {
        List<TimeControl> parsed = new ArrayList<>();
        NodeList nodes = controls.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (!(node instanceof Element element) || !"control".equals(element.getTagName())) {
                continue;
            }
            String text = element.getTextContent().trim();
            TimeControl control = TimeControl.parse(text)
                    .orElseThrow(() -> new ConfigException("Ritmo desconocido: " + text));
            if (parsed.contains(control)) {
                throw new ConfigException("Valor no válido para control: " + text);
            }
            parsed.add(control);
        }
        if (parsed.isEmpty()) {
            throw new ConfigException("Falta la clave obligatoria control");
        }
        return parsed;
    }

    private static void ensureWritable(Path directory) throws ConfigException {
        try {
            Files.createDirectories(directory);
            Path probe = Files.createTempFile(directory, ".probe-", ".tmp");
            Files.deleteIfExists(probe);
        } catch (IOException e) {
            throw new ConfigException("Valor no válido para archive: " + directory, e);
        }
    }

    private static Element child(Element parent, String name) throws ConfigException {
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node instanceof Element element && name.equals(element.getTagName())) {
                return element;
            }
        }
        throw new ConfigException("Falta la clave obligatoria " + name);
    }

    private static String requiredAttribute(Element element, String attribute, String key) throws ConfigException {
        if (!element.hasAttribute(attribute)) {
            throw new ConfigException("Falta la clave obligatoria " + key);
        }
        return element.getAttribute(attribute);
    }

    private static String requiredText(Element element, String attribute, String key) throws ConfigException {
        String value = requiredAttribute(element, attribute, key);
        if (value.isBlank()) {
            throw new ConfigException("Valor no válido para " + key + ": " + value);
        }
        return value;
    }

    private static int port(Element ports, String name) throws ConfigException {
        return integer(ports, name, 1, 65_535);
    }

    private static int integer(Element element, String attribute, int min, int max) throws ConfigException {
        String raw = requiredAttribute(element, attribute, attribute).trim();
        int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new ConfigException("Valor no válido para " + attribute + ": " + raw);
        }
        if (value < min || value > max) {
            throw new ConfigException("Valor no válido para " + attribute + ": " + value);
        }
        return value;
    }
}
