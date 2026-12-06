use std::path::{Path, PathBuf};

use crate::gate::ScanContext;

pub struct Prepared {
    pub directory: Option<PathBuf>,
    pub warnings: Vec<String>,
}

pub fn prepare(ctx: &ScanContext) -> std::io::Result<Prepared> {
    let project = ctx.project_dir;
    let cited = cited_patterns(project)?;
    let source = project.join(".codecheck").join("semgrep");
    let mut warnings = Vec::new();
    if plain_dir(&source) {
        let mut names = std::fs::read_dir(&source)?
            .collect::<Result<Vec<_>, _>>()?
            .into_iter()
            .map(|entry| entry.file_name().to_string_lossy().to_string())
            .collect::<Vec<_>>();
        names.sort();
        for name in names {
            let lower = name.to_ascii_lowercase();
            let rule = lower.ends_with(".yaml") || lower.ends_with(".yml");
            if rule {
                let stem = &name[..name.rfind('.').unwrap_or(name.len())];
                if !cited.iter().any(|item| item == stem) {
                    warnings.push(format!("regra do projeto sem lição aprovada, não executada: {name}"));
                }
            }
        }
    }
    if cited.is_empty() {
        return Ok(Prepared { directory: None, warnings });
    }
    if !plain_dir(&source) {
        return Err(std::io::Error::other(format!(
            "Faltam as regras do projeto em .codecheck/semgrep: {}",
            cited.join(", ")
        )));
    }
    let target = ctx.out_dir.join("regras-projeto");
    std::fs::create_dir_all(&target)?;
    let real_project = std::fs::canonicalize(project)?;
    for name in &cited {
        let file = source.join(format!("{name}.yaml"));
        if !plain_file(&file) || !inside(&file, &real_project) {
            return Err(std::io::Error::other(format!(
                "A lição aprovada cita o padrão '{name}', mas .codecheck/semgrep/{name}.yaml não existe ou não é um arquivo comum."
            )));
        }
        std::fs::copy(&file, target.join(format!("{name}.yaml")))?;
    }
    Ok(Prepared { directory: Some(target), warnings })
}

fn cited_patterns(project: &Path) -> std::io::Result<Vec<String>> {
    let lessons = crate::memory::read(project).map_err(|error| std::io::Error::other(error.to_string()))?;
    let mut cited = Vec::new();
    for lesson in lessons.unwrap_or_default() {
        if lesson.approved {
            if let Some(name) = lesson.pattern {
                if !cited.contains(&name) {
                    cited.push(name);
                }
            }
        }
    }
    Ok(cited)
}

fn plain_dir(path: &Path) -> bool {
    let Ok(meta) = std::fs::symlink_metadata(path) else {
        return false;
    };
    meta.is_dir() && !meta.file_type().is_symlink() && !reparse(&meta)
}

fn plain_file(path: &Path) -> bool {
    let Ok(meta) = std::fs::symlink_metadata(path) else {
        return false;
    };
    meta.file_type().is_file() && !meta.file_type().is_symlink() && !reparse(&meta)
}

fn inside(file: &Path, project: &Path) -> bool {
    std::fs::canonicalize(file).map(|real| real.starts_with(project)).unwrap_or(false)
}

fn reparse(meta: &std::fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        meta.file_attributes() & 0x400 != 0
    }
    #[cfg(not(windows))]
    {
        let _ = meta;
        false
    }
}
