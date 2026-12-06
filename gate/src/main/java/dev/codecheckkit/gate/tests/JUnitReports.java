package dev.codecheckkit.gate.tests;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Relatórios no formato JUnit XML, que ferramentas de teste de várias linguagens geram. */
final class JUnitReports {

    private static final long LIMIT = 50L * 1024 * 1024;

    private JUnitReports() {}

    /** As mensagens de erro não repetem o conteúdo do arquivo. */
    static List<TestCaseResult> read(Path file) throws IOException {
        if (Files.size(file) > LIMIT) {
            throw new IOException(file.getFileName() + " passa de 50 MB.");
        }
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        List<TestCaseResult> cases = new ArrayList<>();
        try (InputStream input = Files.newInputStream(file)) {
            XMLStreamReader xml = factory.createXMLStreamReader(input);
            boolean root = true;
            String type = null;
            String name = null;
            String status = null;
            while (xml.hasNext()) {
                int event = xml.next();
                if (event == XMLStreamConstants.DTD) {
                    throw unreadable(file);
                }
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String element = xml.getLocalName();
                    if (root && !element.equals("testsuite") && !element.equals("testsuites")) {
                        throw unreadable(file);
                    }
                    root = false;
                    if (element.equals("testcase")) {
                        type = attribute(xml, "classname", attribute(xml, "class", ""));
                        name = attribute(xml, "name", "");
                        status = "passou";
                    } else if (status != null && (element.equals("failure") || element.equals("error"))) {
                        status = "falhou";
                    } else if (status != null && element.equals("skipped") && status.equals("passou")) {
                        status = "pulado";
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT && xml.getLocalName().equals("testcase")) {
                    // Falha sem nome de caso é da classe inteira.
                    cases.add(new TestCaseResult(type, name.isBlank() ? "*" : name, status));
                    status = null;
                }
            }
            if (root) {
                throw unreadable(file);
            }
        } catch (XMLStreamException e) {
            throw unreadable(file);
        }
        return cases;
    }

    private static String attribute(XMLStreamReader xml, String name, String otherwise) {
        String value = xml.getAttributeValue(null, name);
        return value == null || value.isEmpty() ? otherwise : value;
    }

    private static IOException unreadable(Path file) {
        return new IOException("Relatório ilegível: " + file.getFileName() + " não é um JUnit XML aceito.");
    }
}
