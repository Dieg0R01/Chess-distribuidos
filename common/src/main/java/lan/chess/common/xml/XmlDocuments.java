package lan.chess.common.xml;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Element;
import org.xml.sax.SAXException;

/**
 * Lectura XML sin DOCTYPE ni entidades externas.
 */
public final class XmlDocuments {
    private XmlDocuments() {
    }

    public static Element parse(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return parse(input);
        }
    }

    public static Element parse(byte[] body) throws IOException {
        return parse(new ByteArrayInputStream(body));
    }
    /**
     * Justificación de las características de seguridad:
     * Para ficheros de configuración chess-server y chess-client, no se necesita
     * soporte de entidades externas, por lo que se desactivan las características
     * de seguridad que no son necesarias.
     * https://www.geeksforgeeks.org/ethical-hacking/xml-external-entity-xxe-and-billion-laughs-attack/
     * https://docs.oracle.com/en/java/javase/11/security/java-api-xml-processing-jaxp-security-guide.html
     */
    private static Element parse(InputStream input) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            return factory.newDocumentBuilder().parse(input).getDocumentElement();
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
