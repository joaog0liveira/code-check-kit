use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

use serde_json::Value;

use crate::gitinfo::GitRepo;
use crate::process::CommandRunner;
use crate::scanners::relative;

const GENERATED: &[&str] = &[".git", ".codecheck", "target", "build", "node_modules"];

pub fn project_files(project: &Path, runner: &dyn CommandRunner) -> std::io::Result<Vec<PathBuf>> {
    let repo = GitRepo::new(project, runner);
    if repo.is_repository() {
        return repo.project_files();
    }
    let mut files = Vec::new();
    walk(project, project, &mut files)?;
    Ok(files)
}

fn walk(root: &Path, dir: &Path, files: &mut Vec<PathBuf>) -> std::io::Result<()> {
    let mut entries: Vec<_> = std::fs::read_dir(dir)?.collect::<Result<Vec<_>, _>>()?;
    entries.sort_by_key(|entry| entry.file_name());
    for entry in entries {
        let path = entry.path();
        let meta = std::fs::symlink_metadata(&path)?;
        if meta.file_type().is_symlink() || reparse(&meta) {
            continue;
        }
        if meta.is_dir() {
            let name = entry.file_name();
            let name = name.to_string_lossy();
            if path != root && GENERATED.contains(&name.as_ref()) {
                continue;
            }
            walk(root, &path, files)?;
        } else if meta.is_file() {
            if let Ok(relative_path) = path.strip_prefix(root) {
                files.push(relative_path.to_path_buf());
            }
        }
    }
    Ok(())
}

pub fn list(files: &[PathBuf], scanned: &Value) -> Vec<String> {
    let mut seen = std::collections::HashSet::new();
    if let Some(paths) = scanned.as_array() {
        for path in paths {
            seen.insert(relative(path.as_str().unwrap_or("")).to_string());
        }
    }
    let mut unseen: BTreeMap<&str, i32> = BTreeMap::new();
    for file in files {
        let path = portable(file);
        let language = language_of(&path);
        if let Some(language) = language {
            if !seen.contains(&path) {
                *unseen.entry(language).or_insert(0) += 1;
            }
        }
    }
    unseen
        .into_iter()
        .map(|(language, count)| format!("código não analisado pelo kit, em {language}: {count} arquivo(s)"))
        .collect()
}

fn portable(path: &Path) -> String {
    path.components()
        .map(|component| component.as_os_str().to_string_lossy().to_string())
        .collect::<Vec<_>>()
        .join("/")
}

fn language_of(path: &str) -> Option<&'static str> {
    let dot = path.rfind('.')?;
    let extension = path[dot + 1..].to_ascii_lowercase();
    Some(match extension.as_str() {
        "cs" | "cshtml" | "razor" => "C#",
        "fs" => "F#",
        "vb" => "Visual Basic",
        "js" | "jsx" | "mjs" | "cjs" => "JavaScript",
        "ts" | "tsx" => "TypeScript",
        "vue" => "Vue",
        "svelte" => "Svelte",
        "py" => "Python",
        "go" => "Go",
        "rs" => "Rust",
        "rb" => "Ruby",
        "php" => "PHP",
        "java" => "Java",
        "kt" => "Kotlin",
        "scala" => "Scala",
        "swift" => "Swift",
        "dart" => "Dart",
        "ex" | "exs" => "Elixir",
        "c" | "h" | "cpp" | "hpp" | "cc" => "C/C++",
        _ => return None,
    })
}

fn reparse(meta: &std::fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        return meta.file_attributes() & 0x400 != 0;
    }
    #[cfg(not(windows))]
    {
        let _ = meta;
        false
    }
}
