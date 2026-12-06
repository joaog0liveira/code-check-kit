use std::path::PathBuf;

fn root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("..")
}

fn text(relative: &str) -> String {
    std::fs::read_to_string(root().join(relative)).unwrap_or_else(|error| panic!("{relative}: {error}"))
}

#[test]
fn release_tem_cinco_alvos_e_actions_por_sha() {
    let workflow = text(".github/workflows/release.yml");
    for target in [
        "x86_64-pc-windows-msvc",
        "x86_64-unknown-linux-musl",
        "aarch64-unknown-linux-musl",
        "aarch64-apple-darwin",
        "x86_64-apple-darwin",
    ] {
        assert!(workflow.contains(target), "{target}");
    }
    assert!(workflow.contains("SHA256SUMS"));
    assert!(workflow.contains("contents: write"));
    for line in workflow.lines().filter(|line| line.contains("uses:")) {
        let sha = line.split('@').nth(1).and_then(|rest| rest.split_whitespace().next()).unwrap_or("");
        assert_eq!(sha.len(), 40, "action sem SHA completo: {line}");
        assert!(sha.chars().all(|c| c.is_ascii_hexdigit()), "{line}");
    }
}

#[test]
fn skill_e_modelo_de_ci_conferem_o_hash_do_plugin() {
    let skill = text("plugin/skills/configurar/SKILL.md");
    let template = text("templates/github-workflow.yml");
    let hook = text("plugin/hooks/hooks.json");
    for document in [&skill, &template] {
        assert!(document.contains("plugin/checksums.sha256"));
        assert!(document.contains("Sem binário conferido para esta plataforma"));
        assert!(!document.contains("codecheck.jar"));
    }
    assert!(hook.contains("hook-plugin"));
    assert!(!hook.contains("ProtectPolicy.java"));
    assert!(text(".claude-plugin/plugin.json").contains("\"version\": \"0.6.0\""));
}
