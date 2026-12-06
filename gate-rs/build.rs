use std::fs;
use std::path::Path;

fn main() {
    let rules = Path::new("../rules");
    println!("cargo:rerun-if-changed=../rules");
    let mut entries = Vec::new();
    walk(rules, rules, &mut entries);
    let mut code = String::from("&[\n");
    for (rel, abs) in entries {
        let abs = abs.replace('\\', "/");
        code.push_str(&format!("    ({rel:?}, include_str!({abs:?})),\n"));
    }
    code.push_str("]\n");
    let out = Path::new(&std::env::var("OUT_DIR").unwrap()).join("rules_bundle.rs");
    fs::write(out, code).unwrap();
}

fn walk(root: &Path, dir: &Path, entries: &mut Vec<(String, String)>) {
    let Ok(read) = fs::read_dir(dir) else {
        return;
    };
    for item in read.flatten() {
        let path = item.path();
        if path.is_dir() {
            walk(root, &path, entries);
        } else if path.is_file() {
            let rel = path.strip_prefix(root).unwrap().to_string_lossy().replace('\\', "/");
            let abs = path.canonicalize().unwrap_or_else(|_| path.to_path_buf());
            let abs = abs.to_string_lossy().replace('\\', "/").trim_start_matches("//?/").to_string();
            entries.push((rel, abs));
        }
    }
}
