use std::fs::File;
use std::io::BufReader;
use std::path::Path;

use quick_xml::events::{BytesStart, Event};
use quick_xml::Reader;

const LIMIT: u64 = 50 * 1024 * 1024;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TestCaseResult {
    pub kind: String,
    pub name: String,
    pub status: String,
}

pub fn read(file: &Path) -> std::io::Result<Vec<TestCaseResult>> {
    let size = std::fs::metadata(file)?.len();
    if size > LIMIT {
        return Err(std::io::Error::other(format!("{} passa de 50 MB.", file_name(file))));
    }
    let mut reader = Reader::from_reader(BufReader::new(File::open(file)?));
    let mut buffer = Vec::new();
    let mut root = true;
    let mut closed_root = false;
    let mut depth = 0i32;
    let mut kind = String::new();
    let mut name = String::new();
    let mut status: Option<String> = None;
    let mut cases = Vec::new();
    loop {
        let event = reader.read_event_into(&mut buffer).map_err(|_| unreadable(file))?;
        match event {
            Event::DocType(_) => return Err(unreadable(file)),
            Event::Start(element) => {
                if closed_root && depth == 0 {
                    return Err(unreadable(file));
                }
                depth += 1;
                visit(element.name().as_ref(), &element, &mut root, file, &mut kind, &mut name, &mut status)?;
            }
            Event::Empty(element) => {
                if closed_root && depth == 0 {
                    return Err(unreadable(file));
                }
                visit(element.name().as_ref(), &element, &mut root, file, &mut kind, &mut name, &mut status)?;
                if local_name(element.name().as_ref()) == "testcase" {
                    push_case(&kind, &name, &status, &mut cases);
                    status = None;
                }
                if depth == 0 {
                    closed_root = true;
                }
            }
            Event::End(element) => {
                depth -= 1;
                if local_name(element.name().as_ref()) == "testcase" {
                    push_case(&kind, &name, &status, &mut cases);
                    status = None;
                }
                if depth == 0 {
                    closed_root = true;
                }
            }
            Event::Eof => break,
            _ => {}
        }
        buffer.clear();
    }
    if root {
        return Err(unreadable(file));
    }
    Ok(cases)
}

fn visit(
    raw_name: &[u8],
    element: &BytesStart<'_>,
    root: &mut bool,
    file: &Path,
    kind: &mut String,
    name: &mut String,
    status: &mut Option<String>,
) -> std::io::Result<()> {
    let local = local_name(raw_name);
    if *root && local != "testsuite" && local != "testsuites" {
        return Err(unreadable(file));
    }
    *root = false;
    if local == "testcase" {
        *kind = attribute(element, "classname").or_else(|| attribute(element, "class")).unwrap_or_default();
        *name = attribute(element, "name").unwrap_or_default();
        *status = Some("passou".into());
    } else if status.is_some() && (local == "failure" || local == "error") {
        *status = Some("falhou".into());
    } else if status.as_deref() == Some("passou") && local == "skipped" {
        *status = Some("pulado".into());
    }
    Ok(())
}

fn push_case(kind: &str, name: &str, status: &Option<String>, cases: &mut Vec<TestCaseResult>) {
    let Some(status) = status else {
        return;
    };
    cases.push(TestCaseResult {
        kind: kind.to_string(),
        name: if name.trim().is_empty() { "*".into() } else { name.to_string() },
        status: status.clone(),
    });
}

fn attribute(element: &BytesStart<'_>, name: &str) -> Option<String> {
    for attr in element.attributes().flatten() {
        if attr.key.local_name().as_ref() == name.as_bytes() {
            let value = attr.unescape_value().ok()?.into_owned();
            if value.is_empty() {
                return None;
            }
            return Some(value);
        }
    }
    None
}

fn local_name(name: &[u8]) -> String {
    let raw = String::from_utf8_lossy(name);
    raw.rsplit(':').next().unwrap_or(raw.as_ref()).to_string()
}

fn file_name(file: &Path) -> String {
    file.file_name().map(|name| name.to_string_lossy().to_string()).unwrap_or_default()
}

fn unreadable(file: &Path) -> std::io::Error {
    std::io::Error::other(format!("Relatório ilegível: {} não é um JUnit XML aceito.", file_name(file)))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample(name: &str) -> Vec<TestCaseResult> {
        let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../gate/src/test/resources/junit").join(format!("{name}.xml"));
        read(&path).unwrap()
    }

    fn passed(kind: &str, name: &str) -> TestCaseResult {
        TestCaseResult { kind: kind.into(), name: name.into(), status: "passou".into() }
    }

    #[test]
    fn surefire_com_falha_erro_e_pulado() {
        assert_eq!(
            sample("surefire"),
            vec![
                passed("ex.PedidoTest", "soma"),
                TestCaseResult { kind: "ex.PedidoTest".into(), name: "negativo(int)[1]".into(), status: "falhou".into() },
                TestCaseResult { kind: "ex.PedidoTest$Dentro".into(), name: "*".into(), status: "falhou".into() },
                TestCaseResult { kind: "ex.PedidoTest".into(), name: "depois".into(), status: "pulado".into() },
            ]
        );
    }

    #[test]
    fn formatos_de_outras_linguagens() {
        assert_eq!(
            sample("dotnet"),
            vec![
                passed("Loja.Tests.PedidoTests", "NaoAceitaValorNegativo"),
                TestCaseResult { kind: "Loja.Tests.PedidoTests".into(), name: "Total(valor: 1)".into(), status: "falhou".into() },
            ]
        );
        assert_eq!(
            sample("pytest"),
            vec![
                passed("tests.test_pedido.TestPedido", "test_total"),
                TestCaseResult { kind: "tests.test_pedido".into(), name: "test_negativo[-1]".into(), status: "pulado".into() },
            ]
        );
        assert_eq!(sample("jest").iter().map(|case| case.name.as_str()).collect::<Vec<_>>(), ["pedido não aceita valor negativo, nunca"]);
        assert_eq!(sample("vitest"), vec![passed("src/pedido.test.ts", "pedido > soma itens #1")]);
        assert_eq!(
            sample("node"),
            vec![
                passed("test", "soma"),
                TestCaseResult { kind: "test".into(), name: "solto".into(), status: "falhou".into() },
            ]
        );
        assert_eq!(sample("gotestsum"), vec![passed("exemplo.com/loja", "TestTotal/negativo")]);
        assert_eq!(sample("phpunit"), vec![passed("Tests.PedidoTest", "testSoma")]);
    }

    #[test]
    fn relatorio_perigoso_ou_quebrado_nao_e_lido() {
        let dir = std::env::temp_dir().join(format!("cck-junit-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("fora.txt"), "conteudo-secreto").unwrap();
        let secret = dir.join("fora.txt");
        let samples = [
            format!("<!DOCTYPE testsuite [<!ENTITY x SYSTEM \"{}\">]><testsuite><testcase classname=\"a\" name=\"&x;\"/></testsuite>", secret.display()),
            "<!DOCTYPE testsuite><testsuite/>".into(),
            "<testsuite><testcase classname=\"conteudo-secreto\"".into(),
            "<testsuite></testsuite><testsuite/>".into(),
            "<html>conteudo-secreto</html>".into(),
            String::new(),
        ];
        for content in samples {
            let file = dir.join("r.xml");
            std::fs::write(&file, content).unwrap();
            let error = read(&file).unwrap_err().to_string();
            assert!(error.contains("r.xml"), "{error}");
            assert!(!error.contains("conteudo-secreto"), "{error}");
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn relatorio_gigantesco_nao_e_lido() {
        let file = std::env::temp_dir().join(format!("cck-junit-grande-{}.xml", std::process::id()));
        let handle = std::fs::File::create(&file).unwrap();
        handle.set_len(LIMIT + 1).unwrap();
        let error = read(&file).unwrap_err().to_string();
        assert!(error.contains("50 MB"), "{error}");
        let _ = std::fs::remove_file(&file);
    }
}
