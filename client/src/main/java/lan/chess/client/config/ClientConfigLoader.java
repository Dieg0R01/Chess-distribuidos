package lan.chess.client.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import lan.chess.common.domain.Alias;
import lan.chess.common.xml.XmlDocuments;

public final class ClientConfigLoader {
    private ClientConfigLoader() {
    }

    public static ClientConfig load(Path path) throws ConfigException {
        Element root = parse(path);
        if (!"chessClient".equals(root.getTagName())) {
            throw new ConfigException("Falta la clave obligatoria chessClient");
        }
        Element server = child(root, "server");
        String host = requiredText(server, "host", "host");
        int tcp = port(server, "tcpPort");
        int http = port(server, "httpPort");
        if (tcp == http) {
            throw new ConfigException("Valor no válido para ports: tcp=" + tcp + " http=" + http);
        }
        return new ClientConfig(host.trim(), tcp, http, alias(child(root, "alias")));
    }

    private static String alias(Element element) throws ConfigException {
        String value = element.getTextContent() == null ? "" : element.getTextContent().trim();
        if (value.isEmpty()) {
            return "";
        }
        return Alias.parse(value)
                .orElseThrow(() -> new ConfigException("Valor no válido para alias: " + value))
                .value();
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

    private static int port(Element server, String name) throws ConfigException {
        String raw = requiredAttribute(server, name, name).trim();
        int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new ConfigException("Valor no válido para " + name + ": " + raw);
        }
        if (value < 1 || value > 65_535) {
            throw new ConfigException("Valor no válido para " + name + ": " + value);
        }
        return value;
    }
}
