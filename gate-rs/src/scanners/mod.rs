pub(crate) use uncovered::project_files;

pub mod gitleaks;
pub mod semgrep;
pub mod trivy;
mod coverage;
mod patterns;
mod pom;
mod uncovered;

use serde_json::Value;

pub fn read_report(path: &std::path::Path) -> Option<Value> {
    let text = std::fs::read_to_string(path).ok()?;
    serde_json::from_str(&text).ok()
}

pub fn relative(path: &str) -> &str {
    path.strip_prefix("/src/").unwrap_or(path)
}

pub fn tail(text: &str) -> String {
    let cleaned = strip_ansi(text.trim());
    let lines: Vec<&str> = cleaned.lines().collect();
    let start = lines.len().saturating_sub(3);
    lines[start..].join(" | ")
}

fn strip_ansi(text: &str) -> String {
    let mut out = String::new();
    let chars: Vec<char> = text.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        if chars[i].is_control() && i + 1 < chars.len() && chars[i + 1] == '[' {
            i += 2;
            while i < chars.len() && (chars[i].is_ascii_digit() || chars[i] == ';') {
                i += 1;
            }
            if i < chars.len() && chars[i] == 'm' {
                i += 1;
            }
            continue;
        }
        out.push(chars[i]);
        i += 1;
    }
    out
}
