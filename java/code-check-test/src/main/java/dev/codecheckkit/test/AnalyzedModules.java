package dev.codecheckkit.test;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** De quais módulos vieram as classes analisadas, pela pasta de build de cada uma. */
final class AnalyzedModules {

    private AnalyzedModules() {}

    static List<String> of(JavaClasses classes) {
        Set<String> modules = new TreeSet<>();
        for (JavaClass type : classes) {
            type.getSource().ifPresent(source -> {
                String location = source.getUri().toString();
                if (location.startsWith("jar:")) {
                    location = location.substring(4, location.indexOf('!'));
                }
                if (location.startsWith("file:")) {
                    String path = Path.of(URI.create(location)).toString().replace('\\', '/');
                    int build = Math.max(path.lastIndexOf("/target/"), path.lastIndexOf("/build/"));
                    if (build > 0) {
                        modules.add(path.substring(0, build));
                    }
                }
            });
        }
        return List.copyOf(modules);
    }
}
