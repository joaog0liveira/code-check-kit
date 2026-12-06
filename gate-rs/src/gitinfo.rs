use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::Duration;

use crate::process::{CommandRunner, ProcessOutcome};

pub struct GitRepo<'a> {
    dir: &'a Path,
    runner: &'a dyn CommandRunner,
}

impl<'a> GitRepo<'a> {
    pub fn new(dir: &'a Path, runner: &'a dyn CommandRunner) -> Self {
        Self { dir, runner }
    }

    pub fn is_repository(&self) -> bool {
        self.dir.join(".git").exists()
    }

    pub fn is_linked_worktree(&self) -> bool {
        fs::metadata(self.dir.join(".git")).map(|meta| meta.is_file()).unwrap_or(false)
    }

    pub fn is_shallow(&self) -> std::io::Result<bool> {
        Ok(self.require(&["rev-parse", "--is-shallow-repository"])?.trim() == "true")
    }

    pub fn has_commits(&self) -> std::io::Result<bool> {
        Ok(self.git(&["rev-parse", "--verify", "-q", "HEAD"])?.exit_code == 0)
    }

    pub fn head(&self) -> std::io::Result<String> {
        let outcome = self.git(&["rev-parse", "--verify", "-q", "HEAD"])?;
        Ok(if outcome.exit_code == 0 {
            outcome.stdout.trim().to_string()
        } else {
            "sem commits".into()
        })
    }

    pub fn uncommitted_files(&self) -> std::io::Result<Vec<PathBuf>> {
        let mut names = Vec::new();
        if self.has_commits()? {
            names.extend(self.list(&["diff", "--name-only", "-z", "--no-renames", "HEAD"])?);
            names.extend(self.list(&["ls-files", "-z", "--others", "--exclude-standard"])?);
        } else {
            names.extend(self.list(&["ls-files", "-z", "--cached", "--others", "--exclude-standard"])?);
        }
        Ok(self.existing(names))
    }

    pub fn project_files(&self) -> std::io::Result<Vec<PathBuf>> {
        Ok(self.existing(self.list(&["ls-files", "-z", "--cached", "--others", "--exclude-standard"])?))
    }

    pub fn inner_repositories(&self) -> std::io::Result<Vec<String>> {
        let mut found = Vec::new();
        for entry in self.list(&["ls-files", "--stage", "-z"])? {
            if let Some(rest) = entry.strip_prefix("160000 ") {
                if let Some((_, path)) = rest.split_once('\t') {
                    found.push(path.to_string());
                }
            }
        }
        for name in self.list(&["ls-files", "-z", "--others", "--exclude-standard"])? {
            if name.ends_with('/') {
                found.push(name);
            }
        }
        Ok(found)
    }

    pub fn resolves(&self, reference: &str) -> std::io::Result<bool> {
        if !plain_ref(reference) {
            return Ok(false);
        }
        let spec = format!("{reference}^{{commit}}");
        Ok(self.git(&["rev-parse", "--verify", "-q", &spec])?.exit_code == 0)
    }

    pub fn show(&self, reference: &str, path: &str) -> std::io::Result<Option<String>> {
        let spec = format!("{reference}:{path}");
        let outcome = self.git(&["show", &spec])?;
        Ok(if outcome.exit_code == 0 { Some(outcome.stdout) } else { None })
    }

    pub fn list_tracked(&self, reference: &str, folder: &str) -> std::io::Result<Vec<String>> {
        self.list(&["ls-tree", "-r", "--name-only", "-z", reference, "--", folder])
    }

    pub fn changes(&self, reference: &str) -> std::io::Result<BTreeMap<String, String>> {
        let spec = format!("{reference}...HEAD");
        let tokens = self.list(&["diff", "--name-status", "-z", "--no-renames", &spec])?;
        let mut changes = BTreeMap::new();
        let mut index = 0;
        while index + 1 < tokens.len() {
            let status = tokens[index].chars().next().unwrap_or('?').to_string();
            changes.insert(tokens[index + 1].clone(), status);
            index += 2;
        }
        Ok(changes)
    }

    pub fn added_lines(&self, reference: &str) -> std::io::Result<BTreeMap<String, Vec<String>>> {
        let spec = format!("{reference}...HEAD");
        let text = self.require(&["diff", "-U0", "--no-color", "--no-renames", &spec])?;
        let mut added = BTreeMap::new();
        let mut current: Option<String> = None;
        for line in text.split('\n') {
            if let Some(path) = line.strip_prefix("+++ b/") {
                current = Some(path.to_string());
            } else if line.starts_with('+') && !line.starts_with("+++") {
                if let Some(path) = &current {
                    added.entry(path.clone()).or_insert_with(Vec::new).push(line[1..].to_string());
                }
            }
        }
        Ok(added)
    }

    fn existing(&self, names: Vec<String>) -> Vec<PathBuf> {
        let mut seen = Vec::new();
        let mut files = Vec::new();
        for name in names {
            if seen.contains(&name) {
                continue;
            }
            seen.push(name.clone());
            let path = self.dir.join(&name);
            if fs::symlink_metadata(&path).map(|meta| meta.file_type().is_file()).unwrap_or(false) {
                files.push(PathBuf::from(name));
            }
        }
        files
    }

    fn list(&self, args: &[&str]) -> std::io::Result<Vec<String>> {
        Ok(self
            .require(args)?
            .split('\0')
            .filter(|name| !name.is_empty())
            .map(str::to_string)
            .collect())
    }

    fn require(&self, args: &[&str]) -> std::io::Result<String> {
        let outcome = self.git(args)?;
        if outcome.exit_code != 0 {
            return Err(std::io::Error::other(format!("git {} falhou: {}", args[0], outcome.stderr.trim())));
        }
        Ok(outcome.stdout)
    }

    fn git(&self, args: &[&str]) -> std::io::Result<ProcessOutcome> {
        let mut command = vec!["git".into(), "-C".into(), self.dir.to_string_lossy().to_string()];
        command.extend(args.iter().map(|arg| (*arg).to_string()));
        self.runner.run(&command, Duration::from_secs(120), None, &[])
    }
}

fn plain_ref(reference: &str) -> bool {
    let mut chars = reference.chars();
    let Some(first) = chars.next() else {
        return false;
    };
    if !first.is_ascii_alphanumeric() {
        return false;
    }
    chars.all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '/' | '@' | '~' | '^' | '-'))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    struct Fake {
        answers: Mutex<Vec<(i32, String, String)>>,
        commands: Mutex<Vec<Vec<String>>>,
    }

    impl CommandRunner for Fake {
        fn run(
            &self,
            command: &[String],
            _: std::time::Duration,
            _: Option<&Path>,
            _: &[(String, String)],
        ) -> std::io::Result<ProcessOutcome> {
            self.commands.lock().unwrap().push(command.to_vec());
            let (exit_code, stdout, stderr) = self.answers.lock().unwrap().remove(0);
            Ok(ProcessOutcome { exit_code, timed_out: false, stdout, stderr })
        }
    }

    #[test]
    fn referencia_que_parece_opcao_nao_vai_ao_git() {
        let dir = std::env::temp_dir();
        let fake = Fake { answers: Mutex::new(vec![]), commands: Mutex::new(vec![]) };
        let repo = GitRepo::new(&dir, &fake);
        assert!(!repo.resolves("--all").unwrap());
        assert!(fake.commands.lock().unwrap().is_empty());
    }

    #[test]
    fn head_sem_commit_e_shallow() {
        let dir = std::env::temp_dir().join(format!("cck-git-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(dir.join(".git")).unwrap();
        let fake = Fake {
            answers: Mutex::new(vec![
                (1, String::new(), "fatal".into()),
                (0, "true\n".into(), String::new()),
                (0, "abc\n".into(), String::new()),
            ]),
            commands: Mutex::new(vec![]),
        };
        let repo = GitRepo::new(&dir, &fake);
        assert!(repo.is_repository());
        assert!(!repo.is_linked_worktree());
        assert_eq!(repo.head().unwrap(), "sem commits");
        assert!(repo.is_shallow().unwrap());
        assert!(repo.resolves("HEAD").unwrap());
        let commands = fake.commands.lock().unwrap();
        assert!(commands[1].iter().any(|part| part == "--is-shallow-repository"));
        assert!(commands[2].iter().any(|part| part.contains("^{commit}")));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn submodulo_aparece_como_repositorio_interno() {
        let dir = std::env::temp_dir();
        let fake = Fake {
            answers: Mutex::new(vec![
                (0, "160000 abc\tvendor/lib\0".into(), String::new()),
                (0, "nested/\0".into(), String::new()),
            ]),
            commands: Mutex::new(vec![]),
        };
        let repo = GitRepo::new(&dir, &fake);
        assert_eq!(repo.inner_repositories().unwrap(), vec!["vendor/lib".to_string(), "nested/".to_string()]);
    }
}
