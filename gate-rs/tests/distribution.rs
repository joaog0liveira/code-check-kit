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
fn publicacao_indica_o_repositorio_e_exige_tag_existente() {
    let workflow = text(".github/workflows/release.yml");
    assert!(workflow.contains("workflow_dispatch:"));
    assert!(!workflow.contains("\n  push:"));
    let (_, publish) = workflow.split_once("\n  publish:").expect("job publish ausente");
    let (checks, command) = publish.split_once("gh release edit ").expect("comando de publicação ausente");
    assert!(checks.contains("refs/tags/$RELEASE_TAG^{commit}"));
    assert!(checks.contains("cmp SHA256SUMS"));
    assert!(checks.contains("sha256sum --check --strict SHA256SUMS"));
    assert!(command.contains("--repo \"$GITHUB_REPOSITORY\" --draft=false --verify-tag"));
}

#[test]
fn skill_e_modelo_de_ci_conferem_o_hash_do_plugin() {
    let skill = text("plugin/skills/configurar/SKILL.md");
    let template = text("templates/github-workflow.yml");
    for document in [&skill, &template] {
        assert!(document.contains("plugin/checksums.sha256"));
        assert!(document.contains("Sem binário conferido para esta plataforma"));
        assert!(!document.contains("codecheck.jar"));
    }
    let plugin: serde_json::Value = serde_json::from_str(&text(".claude-plugin/plugin.json")).unwrap();
    let version = env!("CARGO_PKG_VERSION");
    assert_eq!(plugin["version"].as_str(), Some(version));
    let tag = format!("KIT_TAG: v{version}");
    assert!(template.lines().any(|line| line.trim() == tag));
    assert!(skill.contains("campo `version` de `${CLAUDE_PLUGIN_ROOT}/.claude-plugin/plugin.json`"));
}

#[test]
fn hook_e_skills_usam_o_mesmo_executavel() {
    let hooks: serde_json::Value = serde_json::from_str(&text("plugin/hooks/hooks.json")).unwrap();
    let hook = &hooks["hooks"]["PreToolUse"][0]["hooks"][0];
    let command = hook["command"].as_str().expect("comando do hook ausente");
    assert_eq!(command, "${CLAUDE_PLUGIN_ROOT}/bin/codecheck.exe");
    assert_eq!(hook["args"], serde_json::json!(["hook-plugin"]));
    let configure = text("plugin/skills/configurar/SKILL.md");
    assert!(configure.contains(&format!("Grave o binário conferido em `{command}`")));
    let check = text("plugin/skills/checar/SKILL.md");
    assert!(check.contains(&format!("`\"{command}\" check`")));
    assert!(check.contains(&format!("`\"{command}\" check --modo rapido`")));
}
