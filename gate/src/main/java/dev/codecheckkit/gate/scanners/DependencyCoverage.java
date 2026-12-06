package dev.codecheckkit.gate.scanners;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Confere se tudo o que o projeto declara como dependência foi de fato analisado. O Trivy ignora em
 * silêncio o que não sabe ler; aqui isso vira lacuna.
 */
final class DependencyCoverage {

    /** O que faltou analisar: {@code missing} impede o resultado, {@code warnings} só avisa. */
    record Gaps(List<String> missing, List<String> warnings) {}

    /** Um arquivo que precisa aparecer no relatório, com os pacotes que ele precisa trazer. */
    private record Expected(String file, List<String> packages) {}

    private static final List<String> NODE_LOCKS =
            List.of("package-lock.json", "yarn.lock", "pnpm-lock.yaml", "bun.lock");
    private static final List<String> PYTHON_LOCKS = List.of("poetry.lock", "uv.lock", "requirements.txt");
    private static final Pattern PACKAGE_REFERENCE =
            Pattern.compile("<PackageReference\\s[^>]*?Include\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern REQUIREMENT_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern REQUIREMENT =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*\\s*(\\[[^\\]]*\\])?\\s*($|[<>=!~;@])");
    private static final Pattern PINNED =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*\\s*(\\[[^\\]]*\\])?\\s*===?\\s*[^*,;\\s]+\\s*(;.*)?$");
    private static final Pattern INCLUDED_REQUIREMENTS = Pattern.compile("^(-r|--requirement)[\\s=]*(\\S+)");
    private static final Pattern DEVELOPMENT = Pattern.compile("dev|test|lint|doc");

    private final Path root;
    private final Set<String> missing = new LinkedHashSet<>();
    private final Set<String> warnings = new LinkedHashSet<>();
    private final List<Expected> expected = new ArrayList<>();

    private DependencyCoverage(Path root) {
        this.root = root;
    }

    /** O que se sabe antes de rodar o Trivy: lockfile ausente, versão solta, gerenciador não suportado. */
    static String missingLock(Path root, List<Path> files) throws IOException {
        DependencyCoverage coverage = inspect(root, files);
        return coverage.missing.isEmpty() ? null : String.join(" ", coverage.missing);
    }

    static Gaps check(Path root, List<Path> files, JsonNode results) throws IOException {
        DependencyCoverage coverage = inspect(root, files);
        for (Expected expected : coverage.expected) {
            coverage.confirm(expected, results);
        }
        return new Gaps(List.copyOf(coverage.missing), List.copyOf(coverage.warnings));
    }

    private static DependencyCoverage inspect(Path root, List<Path> files) throws IOException {
        DependencyCoverage coverage = new DependencyCoverage(root);
        boolean inherited = false;
        for (Path file : files) {
            String name = name(file).toLowerCase(Locale.ROOT);
            if (name.equals("directory.build.props") || name.equals("directory.build.targets")) {
                inherited |= !references(coverage.text(file)).isEmpty();
            }
        }
        for (Path file : files) {
            coverage.manifest(file, inherited);
        }
        return coverage;
    }

    private void manifest(Path file, boolean inheritedReferences) throws IOException {
        String name = name(file);
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".csproj") || lower.endsWith(".fsproj") || lower.endsWith(".vbproj")) {
            dotnet(file, inheritedReferences);
        } else if (isRequirements(file)) {
            requirements(file);
        } else if (lower.endsWith(".cabal")) {
            unsupported(file, text -> text.contains("build-depends"));
        } else {
            switch (name) {
                case "packages.config" -> {
                    if (text(file).contains("<package ")) {
                        expected.add(new Expected(show(file), List.of()));
                    }
                }
                case "package.json" -> node(file);
                case "composer.json" -> composer(file);
                case "Cargo.toml" -> lock(file, cargo(text(file)), List.of("Cargo.lock"),
                        folder -> contains(folder, "Cargo.toml", "[workspace]"));
                case "Gemfile" -> lock(file, hasLine(text(file), "gem ", "gem(", "gemspec"),
                        List.of("Gemfile.lock"), null);
                case "pubspec.yaml" -> lock(file, yamlBlock(text(file), "dependencies"), List.of("pubspec.lock"),
                        folder -> contains(folder, "pubspec.yaml", "workspace:"));
                case "Package.swift" -> lock(file, text(file).contains(".package("), List.of("Package.resolved"), null);
                case "Podfile" -> lock(file, hasLine(text(file), "pod ", "pod("), List.of("Podfile.lock"), null);
                case "mix.exs" -> lock(file, text(file).contains("{:"), List.of("mix.lock"),
                        folder -> contains(folder, "mix.exs", "apps_path"));
                case "conanfile.txt" -> lock(file, tomlKeys(text(file), "requires"), List.of("conan.lock"), null);
                case "conanfile.py" -> lock(file, text(file).contains("requires"), List.of("conan.lock"), null);
                case "build.sbt" -> lock(file, text(file).contains("libraryDependencies"), List.of("build.sbt.lock"),
                        folder -> contains(folder, "build.sbt", "project"));
                case "Project.toml" -> lock(file, tomlKeys(text(file), "deps"), List.of("Manifest.toml"), null);
                case "Pipfile" -> lock(file, tomlKeys(text(file), "packages"), List.of("Pipfile.lock"), null);
                case "pyproject.toml" -> lock(file, pyproject(text(file)), PYTHON_LOCKS,
                        folder -> contains(folder, "pyproject.toml", "[tool.uv.workspace]"));
                case "setup.py", "setup.cfg" -> lock(file, text(file).contains("install_requires"), PYTHON_LOCKS, null);
                case "go.mod" -> {
                    if (hasLine(text(file), "require ", "require(")) {
                        expected.add(new Expected(show(file), List.of()));
                    }
                }
                case "build.gradle", "build.gradle.kts" -> gradle(file);
                case "gradle.lockfile" -> {
                    if (text(file).lines().anyMatch(line -> !line.startsWith("#") && line.split(":").length >= 3)) {
                        expected.add(new Expected(show(file), List.of()));
                    }
                }
                case "vcpkg.json" -> unsupported(file,
                        text -> Reports.read(root.resolve(file)).map(json -> !json.path("dependencies").isEmpty()).orElse(true));
                case "deno.json", "deno.jsonc" -> unsupported(file,
                        text -> text.contains("npm:") || text.contains("jsr:"));
                case "cpanfile" -> unsupported(file, text -> text.contains("requires"));
                case "stack.yaml" -> unsupported(file,
                        text -> hasLine(text, "resolver:", "snapshot:"));
                case "renv.lock" -> unsupported(file, text -> true);
                default -> { }
            }
        }
    }

    private void unsupported(Path file, Predicate<String> declares) throws IOException {
        if (declares.test(text(file))) {
            missing.add(show(file) + ": o Trivy não analisa este gerenciador de dependências.");
        }
    }

    /** Exige um dos lockfiles na pasta do manifesto ou na raiz de um workspace acima dela. */
    private void lock(Path manifest, boolean declares, List<String> names, Predicate<Path> workspace) {
        if (!declares) {
            return;
        }
        Path current = manifest.getParent() == null ? Path.of("") : manifest.getParent();
        boolean own = true;
        while (current != null) {
            if (own || (workspace != null && workspace.test(current))) {
                for (String candidate : names) {
                    Path lock = current.resolve(candidate);
                    if (Files.isRegularFile(root.resolve(lock))) {
                        expected.add(new Expected(show(lock), List.of()));
                        return;
                    }
                }
            }
            own = false;
            current = current.toString().isEmpty() ? null
                    : current.getParent() == null ? Path.of("") : current.getParent();
        }
        missing.add("Falta o lockfile de " + show(manifest) + " (" + String.join(" ou ", names)
                + "): sem ele as dependências não são analisadas.");
    }

    private void dotnet(Path file, boolean inheritedReferences) throws IOException {
        List<String> references = references(text(file));
        if (references.isEmpty()) {
            if (!inheritedReferences || Files.isRegularFile(root.resolve(file.resolveSibling("packages.config")))) {
                return;
            }
        }
        Path lock = file.resolveSibling("packages.lock.json");
        if (!Files.isRegularFile(root.resolve(lock))) {
            missing.add("Falta " + show(lock) + " para " + show(file) + ": sem ele os pacotes NuGet não são analisados. "
                    + "Defina RestorePackagesWithLockFile como true, rode 'dotnet restore' e inclua o arquivo no Git.");
            return;
        }
        expected.add(new Expected(show(lock), references.stream()
                .filter(name -> !name.contains("$(") && !name.contains("*") && !name.contains(";")).toList()));
    }

    private void node(Path file) {
        JsonNode manifest = Reports.read(root.resolve(file)).orElse(null);
        if (manifest == null) {
            missing.add("Não foi possível ler " + show(file) + ".");
            return;
        }
        lock(file, !manifest.path("dependencies").isEmpty(), NODE_LOCKS,
                folder -> Files.isRegularFile(root.resolve(folder).resolve("pnpm-workspace.yaml"))
                        || Reports.read(root.resolve(folder).resolve("package.json"))
                                .map(json -> json.has("workspaces")).orElse(false));
    }

    private void composer(Path file) {
        JsonNode manifest = Reports.read(root.resolve(file)).orElse(null);
        if (manifest == null) {
            missing.add("Não foi possível ler " + show(file) + ".");
            return;
        }
        boolean declares = false;
        for (var names = manifest.path("require").fieldNames(); names.hasNext(); ) {
            String name = names.next();
            declares |= !name.equals("php") && !name.startsWith("ext-") && !name.startsWith("lib-");
        }
        lock(file, declares, List.of("composer.lock"), null);
    }

    private void gradle(Path file) {
        Path lock = file.resolveSibling("gradle.lockfile");
        if (!Files.isRegularFile(root.resolve(lock))) {
            missing.add("Falta " + show(lock) + ": sem ele as dependências do Gradle não são analisadas. "
                    + "Ative o dependency locking e rode 'gradle dependencies --write-locks'.");
        }
    }

    private static boolean isRequirements(Path file) {
        String name = name(file).toLowerCase(Locale.ROOT);
        if (!name.endsWith(".txt")) {
            return false;
        }
        Path parent = file.getParent();
        return name.startsWith("requirements")
                || (parent != null && name(parent).equalsIgnoreCase("requirements"));
    }

    /** O Trivy só lê o arquivo chamado requirements.txt e, nele, só o que tem versão fixa. */
    private void requirements(Path file) throws IOException {
        List<String> lines = text(file).replaceAll("\\\\\\r?\\n", " ").lines()
                .map(line -> line.replaceAll("(^|\\s)#.*$", "").replaceAll("--hash[=\\s]\\S+", "").strip())
                .filter(line -> !line.isEmpty())
                .toList();
        boolean read = name(file).equals("requirements.txt");
        List<String> pinned = new ArrayList<>();
        List<String> loose = new ArrayList<>();
        boolean declares = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            Matcher included = INCLUDED_REQUIREMENTS.matcher(line);
            if (included.find()) {
                String other = included.group(2);
                if (!isRequirements(Path.of(other))) {
                    missing.add(show(file) + " inclui " + other + ", que o Trivy não analisa.");
                }
            } else if (line.contains("://") || line.contains("git+")) {
                warnings.add("dependência não analisada pelo Trivy (por URL) em " + show(file));
            } else if (REQUIREMENT.matcher(line).find()) {
                declares = true;
                Matcher name = REQUIREMENT_NAME.matcher(line);
                String found = name.find() ? name.group() : "linha " + (i + 1);
                (PINNED.matcher(line).matches() ? pinned : loose).add(found);
            }
        }
        if (!declares) {
            return;
        }
        if (!read) {
            String where = show(file).toLowerCase(Locale.ROOT);
            if (DEVELOPMENT.matcher(where).find()) {
                warnings.add("dependências de desenvolvimento não analisadas pelo Trivy: " + show(file));
            } else {
                missing.add(show(file) + ": o Trivy só analisa arquivos chamados requirements.txt.");
            }
            return;
        }
        if (!loose.isEmpty()) {
            missing.add(show(file) + ": pacotes sem versão fixa (==), portanto não analisados: "
                    + String.join(", ", loose) + ".");
        }
        if (!pinned.isEmpty()) {
            expected.add(new Expected(show(file), pinned));
        }
    }

    private void confirm(Expected wanted, JsonNode results) {
        Set<String> found = new LinkedHashSet<>();
        for (JsonNode result : results) {
            if (result.path("Target").asText().equals(wanted.file())) {
                for (JsonNode item : result.path("Packages")) {
                    found.add(normalized(wanted.file(), item.path("Name").asText()));
                }
            }
        }
        if (found.isEmpty()) {
            missing.add("O Trivy não analisou " + wanted.file() + ".");
            return;
        }
        List<String> absent = wanted.packages().stream()
                .filter(name -> !found.contains(normalized(wanted.file(), name))).toList();
        if (!absent.isEmpty()) {
            missing.add(wanted.file() + " não traz estes pacotes (desatualizado?): " + String.join(", ", absent) + ".");
        }
    }

    private static String normalized(String file, String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return file.endsWith(".txt") ? lower.replaceAll("[._-]+", "-") : lower;
    }

    private static List<String> references(String xml) {
        List<String> names = new ArrayList<>();
        Matcher matcher = PACKAGE_REFERENCE.matcher(XML_COMMENT.matcher(xml).replaceAll(""));
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    private static boolean cargo(String toml) {
        String section = "";
        for (String raw : toml.lines().toList()) {
            String line = raw.strip();
            if (line.startsWith("[")) {
                section = line.replaceAll("[\\[\\]]", "");
                if (section.matches("(.*\\.)?(build-)?dependencies\\..+")) {
                    return true;
                }
            } else if (!line.isEmpty() && !line.startsWith("#")
                    && section.matches("(.*\\.)?(build-)?dependencies")) {
                return true;
            }
        }
        return false;
    }

    /** Há alguma linha de conteúdo na seção {@code [nome]} de um arquivo no estilo TOML? */
    private static boolean tomlKeys(String toml, String section) {
        return section(toml, section).stream().findAny().isPresent();
    }

    private static List<String> section(String toml, String wanted) {
        List<String> lines = new ArrayList<>();
        boolean inside = false;
        for (String raw : toml.lines().toList()) {
            String line = raw.strip();
            if (line.matches("\\[\\[?[A-Za-z0-9_.\"' -]+\\]\\]?")) {
                inside = line.equals("[" + wanted + "]");
            } else if (inside && !line.isEmpty() && !line.startsWith("#")) {
                lines.add(line);
            }
        }
        return lines;
    }

    private static boolean pyproject(String toml) {
        String project = String.join("\n", section(toml, "project"));
        boolean declared = Pattern.compile("(?m)^dependencies\\s*=").matcher(project).find()
                && !Pattern.compile("(?m)^dependencies\\s*=\\s*\\[\\s*\\]").matcher(project).find();
        boolean dynamic = Pattern.compile("(?m)^dynamic\\s*=[^\\]]*[\"']dependencies[\"']").matcher(project).find();
        boolean poetry = section(toml, "tool.poetry.dependencies").stream()
                .anyMatch(line -> !line.matches("python\\s*=.*"));
        return declared || dynamic || poetry || tomlKeys(toml, "project.optional-dependencies");
    }

    private static boolean yamlBlock(String yaml, String key) {
        boolean inside = false;
        for (String line : yaml.lines().toList()) {
            if (line.isBlank() || line.strip().startsWith("#")) {
                continue;
            }
            if (!Character.isWhitespace(line.charAt(0))) {
                if (line.startsWith(key + ":") && !line.substring(key.length() + 1).replace("{}", "").isBlank()) {
                    return true;
                }
                inside = line.startsWith(key + ":");
            } else if (inside) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasLine(String text, String... starts) {
        return text.lines().map(String::strip)
                .anyMatch(line -> List.of(starts).stream().anyMatch(start -> line.startsWith(start) || line.equals(start)));
    }

    private boolean contains(Path folder, String file, String fragment) {
        Path candidate = root.resolve(folder).resolve(file);
        try {
            return Files.isRegularFile(candidate) && decode(Files.readAllBytes(candidate)).contains(fragment);
        } catch (IOException e) {
            return false;
        }
    }

    /** Arquivo listado pelo Git mas ausente no disco conta como vazio. */
    private String text(Path file) throws IOException {
        Path absolute = root.resolve(file);
        return Files.isRegularFile(absolute) ? decode(Files.readAllBytes(absolute)) : "";
    }

    /** O PowerShell antigo grava {@code pip freeze > requirements.txt} em UTF-16. */
    private static String decode(byte[] bytes) {
        boolean utf16 = bytes.length > 1 && (bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE
                || bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF);
        String text = new String(bytes, utf16 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static String show(Path file) {
        return file.toString().replace('\\', '/');
    }

    private static String name(Path file) {
        return file.getFileName().toString();
    }
}
