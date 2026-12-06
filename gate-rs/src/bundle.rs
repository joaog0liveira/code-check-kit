use std::fs;
use std::path::{Path, PathBuf};

pub struct RulesBundle {
    directory: PathBuf,
}

impl RulesBundle {
    pub fn extract() -> std::io::Result<Self> {
        let unique = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let directory = std::env::temp_dir().join(format!("codecheck-regras-{}-{unique}", std::process::id()));
        fs::create_dir_all(&directory)?;
        let files: &[(&str, &str)] = include!(concat!(env!("OUT_DIR"), "/rules_bundle.rs"));
        if files.is_empty() {
            return Err(std::io::Error::other("As regras não estão no pacote do kit."));
        }
        for (relative, content) in files {
            let target = directory.join(relative);
            if let Some(parent) = target.parent() {
                fs::create_dir_all(parent)?;
            }
            fs::write(target, content)?;
        }
        Ok(Self { directory })
    }

    pub fn directory(&self) -> &Path {
        &self.directory
    }
}

pub fn delete_tree(root: &Path) -> std::io::Result<()> {
    let meta = match fs::symlink_metadata(root) {
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(error),
        Ok(meta) => meta,
    };
    if is_link(&meta) {
        return fs::remove_file(root);
    }
    if meta.is_dir() {
        for entry in fs::read_dir(root)? {
            delete_tree(&entry?.path())?;
        }
        fs::remove_dir(root)
    } else {
        fs::remove_file(root)
    }
}

fn is_link(meta: &fs::Metadata) -> bool {
    if meta.file_type().is_symlink() {
        return true;
    }
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const FILE_ATTRIBUTE_REPARSE_POINT: u32 = 0x400;
        return meta.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0;
    }
    #[cfg(not(windows))]
    {
        false
    }
}

impl Drop for RulesBundle {
    fn drop(&mut self) {
        let _ = delete_tree(&self.directory);
    }
}
