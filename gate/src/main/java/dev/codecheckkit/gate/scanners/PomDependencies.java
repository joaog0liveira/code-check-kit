package dev.codecheckkit.gate.scanners;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** O que os POMs do projeto declaram, para conferir se o relatório de dependências cobriu tudo. */
final class PomDependencies {

    /**
     * Dependências diretas fora do escopo de teste, como {@code grupo:artefato}, sem os módulos do próprio projeto.
     * {@code skipped} guarda as que o Trivy não analisa (provided, system e optional), com o motivo.
     */
    record Declared(Set<String> required, Map<String, String> skipped) {}

    private PomDependencies() {}

    static Declared declared(Path projectDir, List<Path> poms) throws IOException {
        Set<String> modules = new LinkedHashSet<>();
        Set<String> dependencies = new LinkedHashSet<>();
        Map<String, String> skipped = new LinkedHashMap<>();
        for (Path pom : poms) {
            Element project = parse(projectDir, pom);
            String group = text(project, "groupId");
            if (group.isEmpty()) {
                group = children(project, "parent").stream().map(parent -> text(parent, "groupId")).findFirst().orElse("");
            }
            modules.add(group + ":" + text(project, "artifactId"));
            Set<String> managedTests = new LinkedHashSet<>();
            for (Element management : children(project, "dependencyManagement")) {
                for (Element dependency : dependencies(management)) {
                    if (text(dependency, "scope").equals("test")) {
                        managedTests.add(name(project, group, dependency));
                    }
                }
            }
            for (Element dependency : dependencies(project)) {
                String name = name(project, group, dependency);
                String scope = text(dependency, "scope");
                if (scope.equals("test") || (scope.isEmpty() && managedTests.contains(name))) {
                    continue;
                }
                if (scope.equals("provided") || scope.equals("system")) {
                    skipped.put(name, scope);
                } else if (text(dependency, "optional").equals("true")) {
                    skipped.put(name, "optional");
                } else {
                    dependencies.add(name);
                }
            }
        }
        dependencies.removeAll(modules);
        skipped.keySet().removeAll(modules);
        skipped.keySet().removeAll(dependencies);
        return new Declared(dependencies, skipped);
    }

    private static String name(Element project, String group, Element dependency) {
        return resolve(project, group, text(dependency, "groupId")) + ":"
                + resolve(project, group, text(dependency, "artifactId"));
    }

    private static String resolve(Element project, String group, String value) {
        if (!value.startsWith("${") || !value.endsWith("}")) {
            return value;
        }
        String key = value.substring(2, value.length() - 1);
        if (key.equals("project.groupId") || key.equals("pom.groupId")) {
            return group;
        }
        return children(project, "properties").stream().map(properties -> text(properties, key))
                .filter(found -> !found.isEmpty()).findFirst().orElse(value);
    }

    private static List<Element> dependencies(Element parent) {
        return children(parent, "dependencies").stream().flatMap(list -> children(list, "dependency").stream()).toList();
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> found = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && element.getTagName().equals(name)) {
                found.add(element);
            }
        }
        return found;
    }

    private static String text(Element parent, String name) {
        return children(parent, name).stream().map(element -> element.getTextContent().strip()).findFirst().orElse("");
    }

    private static Element parse(Path projectDir, Path pom) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            return builder.parse(projectDir.resolve(pom).toFile()).getDocumentElement();
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("Não foi possível ler " + pom + ": " + e.getMessage(), e);
        }
    }
}
