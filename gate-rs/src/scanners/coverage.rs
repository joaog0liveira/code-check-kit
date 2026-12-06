use std::path::{Path, PathBuf};

use regex::Regex;
use serde_json::Value;

use crate::scanners::read_report;

pub struct Gaps {
    pub missing: Vec<String>,
    pub warnings: Vec<String>,
}

struct Expected {
    file: String,
    packages: Vec<String>,
}

struct Coverage {
    root: PathBuf,
    missing: Vec<String>,
    warnings: Vec<String>,
    expected: Vec<Expected>,
}

const NODE_LOCKS: &[&str] = &["package-lock.json", "yarn.lock", "pnpm-lock.yaml", "bun.lock"];
const PYTHON_LOCKS: &[&str] = &["poetry.lock", "uv.lock", "requirements.txt"];

pub fn missing_lock(root: &Path, files: &[PathBuf]) -> std::io::Result<Option<String>> {
    let coverage = inspect(root, files)?;
    Ok(if coverage.missing.is_empty() { None } else { Some(coverage.missing.join(" ")) })
}

pub fn check(root: &Path, files: &[PathBuf], results: &Value) -> std::io::Result<Gaps> {
    let mut coverage = inspect(root, files)?;
    let expected = std::mem::take(&mut coverage.expected);
    for wanted in expected {
        confirm(&mut coverage, &wanted, results);
    }
    Ok(Gaps { missing: coverage.missing, warnings: coverage.warnings })
}

fn inspect(root: &Path, files: &[PathBuf]) -> std::io::Result<Coverage> {
    let mut coverage = Coverage { root: root.to_path_buf(), missing: Vec::new(), warnings: Vec::new(), expected: Vec::new() };
    let mut inherited = false;
    for file in files {
        let name = file_name(file).to_ascii_lowercase();
        if name == "directory.build.props" || name == "directory.build.targets" {
            inherited |= !references(&coverage.text(file)?).is_empty();
        }
    }
    for file in files {
        coverage.manifest(file, inherited)?;
    }
    Ok(coverage)
}

impl Coverage {
    fn manifest(&mut self, file: &Path, inherited: bool) -> std::io::Result<()> {
        let name = file_name(file);
        let lower = name.to_ascii_lowercase();
        if lower.ends_with(".csproj") || lower.ends_with(".fsproj") || lower.ends_with(".vbproj") {
            self.dotnet(file, inherited)?;
        } else if is_requirements(file) {
            self.requirements(file)?;
        } else if lower.ends_with(".cabal") {
            let text = self.text(file)?;
            self.unsupported(file, text.contains("build-depends"));
        } else {
            match name.as_str() {
                "packages.config" => {
                    if self.text(file)?.contains("<package ") {
                        self.expected.push(Expected { file: show(file), packages: Vec::new() });
                    }
                }
                "package.json" => self.node(file)?,
                "composer.json" => self.composer(file)?,
                "Cargo.toml" => {
                    let declares = cargo_declares(&self.text(file)?);
                    self.lock(file, declares, &["Cargo.lock"], Some("[workspace]"), "Cargo.toml");
                }
                "Gemfile" => {
                    let text = self.text(file)?;
                    self.lock(file, has_line(&text, &["gem ", "gem(", "gemspec"]), &["Gemfile.lock"], None, "");
                }
                "pubspec.yaml" => {
                    let text = self.text(file)?;
                    self.lock(file, yaml_block(&text, "dependencies"), &["pubspec.lock"], Some("workspace:"), "pubspec.yaml");
                }
                "Package.swift" => {
                    let text = self.text(file)?;
                    self.lock(file, text.contains(".package("), &["Package.resolved"], None, "");
                }
                "Podfile" => {
                    let text = self.text(file)?;
                    self.lock(file, has_line(&text, &["pod ", "pod("]), &["Podfile.lock"], None, "");
                }
                "mix.exs" => {
                    let text = self.text(file)?;
                    self.lock(file, text.contains("{:"), &["mix.lock"], Some("apps_path"), "mix.exs");
                }
                "conanfile.txt" => {
                    let text = self.text(file)?;
                    self.lock(file, toml_keys(&text, "requires"), &["conan.lock"], None, "");
                }
                "conanfile.py" => {
                    let text = self.text(file)?;
                    self.lock(file, text.contains("requires"), &["conan.lock"], None, "");
                }
                "build.sbt" => {
                    let text = self.text(file)?;
                    self.lock(file, text.contains("libraryDependencies"), &["build.sbt.lock"], Some("project"), "build.sbt");
                }
                "Project.toml" => {
                    let text = self.text(file)?;
                    self.lock(file, toml_keys(&text, "deps"), &["Manifest.toml"], None, "");
                }
                "Pipfile" => {
                    let text = self.text(file)?;
                    self.lock(file, toml_keys(&text, "packages"), &["Pipfile.lock"], None, "");
                }
                "pyproject.toml" => {
                    let text = self.text(file)?;
                    let declares = pyproject(&text);
                    self.lock(file, declares, PYTHON_LOCKS, Some("[tool.uv.workspace]"), "pyproject.toml");
                }
                "setup.py" | "setup.cfg" => {
                    let text = self.text(file)?;
                    self.lock(file, text.contains("install_requires"), PYTHON_LOCKS, None, "");
                }
                "go.mod" => {
                    let text = self.text(file)?;
                    if has_line(&text, &["require ", "require("]) {
                        self.expected.push(Expected { file: show(file), packages: Vec::new() });
                    }
                }
                "build.gradle" | "build.gradle.kts" => self.gradle(file),
                "gradle.lockfile" => {
                    let text = self.text(file)?;
                    if text.lines().any(|line| !line.starts_with('#') && line.split(':').count() >= 3) {
                        self.expected.push(Expected { file: show(file), packages: Vec::new() });
                    }
                }
                "vcpkg.json" => {
                    let declares = read_report(&self.root.join(file))
                        .map(|json| !json.pointer("/dependencies").map(|node| node.as_array().map(|items| items.is_empty()).unwrap_or(true)).unwrap_or(true))
                        .unwrap_or(true);
                    self.unsupported(file, declares);
                }
                "deno.json" | "deno.jsonc" => {
                    let text = self.text(file)?;
                    self.unsupported(file, text.contains("npm:") || text.contains("jsr:"));
                }
                "cpanfile" => {
                    let text = self.text(file)?;
                    self.unsupported(file, text.contains("requires"));
                }
                "stack.yaml" => {
                    let text = self.text(file)?;
                    self.unsupported(file, has_line(&text, &["resolver:", "snapshot:"]));
                }
                "renv.lock" => self.unsupported(file, true),
                _ => {}
            }
        }
        Ok(())
    }

    fn unsupported(&mut self, file: &Path, declares: bool) {
        if declares {
            self.push_missing(format!("{}: o Trivy não analisa este gerenciador de dependências.", show(file)));
        }
    }

    fn lock(&mut self, manifest: &Path, declares: bool, names: &[&str], fragment: Option<&str>, marker_file: &str) {
        if !declares {
            return;
        }
        let mut current = initial_folder(manifest);
        let mut own = true;
        loop {
            if own || fragment.is_some_and(|fragment| self.contains(&current, marker_file, fragment)) {
                for candidate in names {
                    let lock = current.join(candidate);
                    if self.root.join(&lock).is_file() {
                        self.expected.push(Expected { file: show(&lock), packages: Vec::new() });
                        return;
                    }
                }
            }
            own = false;
            match next_folder(&current) {
                Some(parent) => current = parent,
                None => break,
            }
        }
        self.push_missing(format!(
            "Falta o lockfile de {} ({}): sem ele as dependências não são analisadas.",
            show(manifest),
            names.join(" ou ")
        ));
    }

    fn dotnet(&mut self, file: &Path, inherited: bool) -> std::io::Result<()> {
        let refs = references(&self.text(file)?);
        if refs.is_empty() && (!inherited || self.root.join(file).with_file_name("packages.config").is_file()) {
            return Ok(());
        }
        let lock = file.with_file_name("packages.lock.json");
        if !self.root.join(&lock).is_file() {
            self.push_missing(format!(
                "Falta {} para {}: sem ele os pacotes NuGet não são analisados. Defina RestorePackagesWithLockFile como true, rode 'dotnet restore' e inclua o arquivo no Git.",
                show(&lock),
                show(file)
            ));
            return Ok(());
        }
        let packages = refs.into_iter().filter(|name| !name.contains("$(") && !name.contains('*') && !name.contains(';')).collect();
        self.expected.push(Expected { file: show(&lock), packages });
        Ok(())
    }

    fn node(&mut self, file: &Path) -> std::io::Result<()> {
        let Some(manifest) = read_report(&self.root.join(file)) else {
            self.push_missing(format!("Não foi possível ler {}.", show(file)));
            return Ok(());
        };
        let declares = manifest.get("dependencies").and_then(Value::as_object).map(|items| !items.is_empty()).unwrap_or(false);
        let mut current = initial_folder(file);
        let mut own = true;
        if declares {
            loop {
                let workspace = self.root.join(&current).join("pnpm-workspace.yaml").is_file()
                    || read_report(&self.root.join(&current).join("package.json")).map(|json| json.get("workspaces").is_some()).unwrap_or(false);
                if own || workspace {
                    for candidate in NODE_LOCKS {
                        let lock = current.join(candidate);
                        if self.root.join(&lock).is_file() {
                            self.expected.push(Expected { file: show(&lock), packages: Vec::new() });
                            return Ok(());
                        }
                    }
                }
                own = false;
                match next_folder(&current) {
                    Some(parent) => current = parent,
                    None => break,
                }
            }
            self.push_missing(format!(
                "Falta o lockfile de {} ({}): sem ele as dependências não são analisadas.",
                show(file),
                NODE_LOCKS.join(" ou ")
            ));
        }
        Ok(())
    }

    fn composer(&mut self, file: &Path) -> std::io::Result<()> {
        let Some(manifest) = read_report(&self.root.join(file)) else {
            self.push_missing(format!("Não foi possível ler {}.", show(file)));
            return Ok(());
        };
        let declares = manifest.get("require").and_then(Value::as_object).map(|items| {
            items.keys().any(|name| name != "php" && !name.starts_with("ext-") && !name.starts_with("lib-"))
        }).unwrap_or(false);
        self.lock(file, declares, &["composer.lock"], None, "");
        Ok(())
    }

    fn gradle(&mut self, file: &Path) {
        let lock = file.with_file_name("gradle.lockfile");
        if !self.root.join(&lock).is_file() {
            self.push_missing(format!(
                "Falta {}: sem ele as dependências do Gradle não são analisadas. Ative o dependency locking e rode 'gradle dependencies --write-locks'.",
                show(&lock)
            ));
        }
    }

    fn requirements(&mut self, file: &Path) -> std::io::Result<()> {
        let text = self.text(file)?;
        let joined = Regex::new(r"\\\r?\n").unwrap().replace_all(&text, " ").into_owned();
        let comment = Regex::new(r"(^|\s)#.*$").unwrap();
        let hash = Regex::new(r"--hash[=\s]\S+").unwrap();
        let lines: Vec<String> = joined.lines().map(|line| hash.replace_all(&comment.replace_all(line, ""), "").trim().to_string()).filter(|line| !line.is_empty()).collect();
        let read = file_name(file) == "requirements.txt";
        let mut pinned = Vec::new();
        let mut loose = Vec::new();
        let mut declares = false;
        let included = Regex::new(r"^(-r|--requirement)[\s=]*(\S+)").unwrap();
        let requirement = Regex::new(r"^[A-Za-z0-9][A-Za-z0-9._-]*\s*(\[[^\]]*\])?\s*($|[<>=!~;@])").unwrap();
        let name_pattern = Regex::new(r"^[A-Za-z0-9][A-Za-z0-9._-]*").unwrap();
        let pinned_pattern = Regex::new(r"^[A-Za-z0-9][A-Za-z0-9._-]*\s*(\[[^\]]*\])?\s*===?\s*[^*,;\s]+\s*(;.*)?$").unwrap();
        for (index, line) in lines.iter().enumerate() {
            if let Some(found) = included.captures(line) {
                let other = found.get(2).unwrap().as_str();
                if !is_requirements(Path::new(other)) {
                    self.push_missing(format!("{} inclui {other}, que o Trivy não analisa.", show(file)));
                }
            } else if line.contains("://") || line.contains("git+") {
                self.push_warning(format!("dependência não analisada pelo Trivy (por URL) em {}", show(file)));
            } else if requirement.is_match(line) {
                declares = true;
                let found = name_pattern.find(line).map(|item| item.as_str().to_string()).unwrap_or_else(|| format!("linha {}", index + 1));
                if pinned_pattern.is_match(line) { pinned.push(found); } else { loose.push(found); }
            }
        }
        if !declares {
            return Ok(());
        }
        if !read {
            let where_ = show(file).to_ascii_lowercase();
            if Regex::new("dev|test|lint|doc").unwrap().is_match(&where_) {
                self.push_warning(format!("dependências de desenvolvimento não analisadas pelo Trivy: {}", show(file)));
            } else {
                self.push_missing(format!("{}: o Trivy só analisa arquivos chamados requirements.txt.", show(file)));
            }
            return Ok(());
        }
        if !loose.is_empty() {
            self.push_missing(format!("{}: pacotes sem versão fixa (==), portanto não analisados: {}.", show(file), loose.join(", ")));
        }
        if !pinned.is_empty() {
            self.expected.push(Expected { file: show(file), packages: pinned });
        }
        Ok(())
    }

    fn contains(&self, folder: &Path, file: &str, fragment: &str) -> bool {
        let candidate = self.root.join(folder).join(file);
        std::fs::read(&candidate).map(|bytes| decode(&bytes).contains(fragment)).unwrap_or(false)
    }

    fn text(&self, file: &Path) -> std::io::Result<String> {
        let absolute = self.root.join(file);
        if absolute.is_file() { Ok(decode(&std::fs::read(absolute)?)) } else { Ok(String::new()) }
    }

    fn push_missing(&mut self, value: String) {
        if !self.missing.iter().any(|item| item == &value) {
            self.missing.push(value);
        }
    }

    fn push_warning(&mut self, value: String) {
        if !self.warnings.iter().any(|item| item == &value) {
            self.warnings.push(value);
        }
    }
}

fn confirm(coverage: &mut Coverage, wanted: &Expected, results: &Value) {
    let mut found = Vec::new();
    if let Some(items) = results.as_array() {
        for result in items {
            if result.get("Target").and_then(Value::as_str) == Some(wanted.file.as_str()) {
                if let Some(packages) = result.get("Packages").and_then(Value::as_array) {
                    for item in packages {
                        push_unique(&mut found, normalized(&wanted.file, item.get("Name").and_then(Value::as_str).unwrap_or("")));
                    }
                }
            }
        }
    }
    if found.is_empty() {
        coverage.push_missing(format!("O Trivy não analisou {}.", wanted.file));
        return;
    }
    let absent: Vec<_> = wanted.packages.iter().filter(|name| !found.iter().any(|item| item == &normalized(&wanted.file, name))).cloned().collect();
    if !absent.is_empty() {
        coverage.push_missing(format!("{} não traz estes pacotes (desatualizado?): {}.", wanted.file, absent.join(", ")));
    }
}

fn normalized(file: &str, name: &str) -> String {
    let lower = name.to_ascii_lowercase();
    if file.ends_with(".txt") { Regex::new(r"[._-]+").unwrap().replace_all(&lower, "-").into_owned() } else { lower }
}

fn references(xml: &str) -> Vec<String> {
    let stripped = Regex::new(r"(?s)<!--.*?-->").unwrap().replace_all(xml, "");
    Regex::new(r#"<PackageReference\s[^>]*?Include\s*=\s*["']([^"']+)["']"#).unwrap()
        .captures_iter(&stripped).map(|item| item.get(1).unwrap().as_str().to_string()).collect()
}

fn cargo_declares(toml: &str) -> bool {
    let mut section = String::new();
    let nested = Regex::new(r"(.*\.)?(build-)?dependencies\..+").unwrap();
    let plain = Regex::new(r"(.*\.)?(build-)?dependencies").unwrap();
    for raw in toml.lines() {
        let line = raw.trim();
        if line.starts_with('[') {
            section = line.replace(['[', ']'], "");
            if nested.is_match(&section) {
                return true;
            }
        } else if !line.is_empty() && !line.starts_with('#') && plain.is_match(&section) {
            return true;
        }
    }
    false
}

fn toml_keys(toml: &str, section: &str) -> bool {
    !section_lines(toml, section).is_empty()
}

fn section_lines(toml: &str, wanted: &str) -> Vec<String> {
    let header = Regex::new(r#"\[[\[]?[A-Za-z0-9_."' -]+\][\]]?"#).unwrap();
    let mut lines = Vec::new();
    let mut inside = false;
    for raw in toml.lines() {
        let line = raw.trim();
        if header.is_match(line) {
            inside = line == format!("[{wanted}]");
        } else if inside && !line.is_empty() && !line.starts_with('#') {
            lines.push(line.to_string());
        }
    }
    lines
}

fn pyproject(toml: &str) -> bool {
    let project = section_lines(toml, "project").join("\n");
    let declared = Regex::new(r"(?m)^dependencies\s*=").unwrap().is_match(&project)
        && !Regex::new(r"(?m)^dependencies\s*=\s*\[\s*\]").unwrap().is_match(&project);
    let dynamic = Regex::new(r#"(?m)^dynamic\s*=[^\]]*["']dependencies["']"#).unwrap().is_match(&project);
    let poetry = section_lines(toml, "tool.poetry.dependencies").iter().any(|line| !Regex::new(r"python\s*=.*").unwrap().is_match(line));
    declared || dynamic || poetry || toml_keys(toml, "project.optional-dependencies")
}

fn yaml_block(yaml: &str, key: &str) -> bool {
    let mut inside = false;
    for line in yaml.lines() {
        if line.trim().is_empty() || line.trim().starts_with('#') {
            continue;
        }
        if !line.starts_with(char::is_whitespace) {
            let prefix = format!("{key}:");
            if line.starts_with(&prefix) && !line[prefix.len()..].replace("{}", "").trim().is_empty() {
                return true;
            }
            inside = line.starts_with(&prefix);
        } else if inside {
            return true;
        }
    }
    false
}

fn has_line(text: &str, starts: &[&str]) -> bool {
    text.lines().map(str::trim).any(|line| starts.iter().any(|start| line.starts_with(start) || line == *start))
}

fn is_requirements(file: &Path) -> bool {
    let name = file_name(file).to_ascii_lowercase();
    if !name.ends_with(".txt") {
        return false;
    }
    name.starts_with("requirements") || file.parent().and_then(|parent| parent.file_name()).map(|parent| parent.to_string_lossy().eq_ignore_ascii_case("requirements")).unwrap_or(false)
}

fn initial_folder(manifest: &Path) -> PathBuf {
    match manifest.parent() {
        Some(parent) if !parent.as_os_str().is_empty() => parent.to_path_buf(),
        _ => PathBuf::new(),
    }
}

fn next_folder(current: &Path) -> Option<PathBuf> {
    if current.as_os_str().is_empty() {
        return None;
    }
    match current.parent() {
        Some(parent) if !parent.as_os_str().is_empty() => Some(parent.to_path_buf()),
        _ => Some(PathBuf::new()),
    }
}

fn decode(bytes: &[u8]) -> String {
    let utf16 = bytes.len() > 1 && ((bytes[0] == 0xFF && bytes[1] == 0xFE) || (bytes[0] == 0xFE && bytes[1] == 0xFF));
    let text = if utf16 {
        let units: Vec<u16> = bytes[2..].chunks(2).filter_map(|pair| pair.get(1).map(|second| u16::from_le_bytes([pair[0], *second]))).collect();
        let units = if bytes[0] == 0xFE { units.into_iter().map(u16::swap_bytes).collect() } else { units };
        String::from_utf16_lossy(&units)
    } else {
        String::from_utf8_lossy(bytes).into_owned()
    };
    text.trim_start_matches('\u{feff}').to_string()
}

fn show(file: &Path) -> String {
    file.components().map(|component| component.as_os_str().to_string_lossy().to_string()).collect::<Vec<_>>().join("/")
}

fn file_name(file: &Path) -> String {
    file.file_name().map(|name| name.to_string_lossy().to_string()).unwrap_or_default()
}

fn push_unique(list: &mut Vec<String>, value: String) {
    if !list.iter().any(|item| item == &value) {
        list.push(value);
    }
}
