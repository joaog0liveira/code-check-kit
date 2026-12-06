use std::path::Path;

use quick_xml::events::Event;
use quick_xml::Reader;

pub struct Declared {
    pub required: Vec<String>,
    pub skipped: Vec<(String, String)>,
}

struct Elem {
    name: String,
    text: String,
    children: Vec<Elem>,
}

pub fn declared(project_dir: &Path, poms: &[std::path::PathBuf]) -> std::io::Result<Declared> {
    let mut modules = Vec::new();
    let mut dependencies = Vec::new();
    let mut skipped = Vec::new();
    for pom in poms {
        let project = parse(project_dir, pom)?;
        let mut group = text(&project, "groupId");
        if group.is_empty() {
            group = children(&project, "parent").into_iter().find_map(|parent| {
                let value = text(&parent, "groupId");
                if value.is_empty() { None } else { Some(value) }
            }).unwrap_or_default();
        }
        push_unique(&mut modules, format!("{group}:{}", text(&project, "artifactId")));
        let mut managed_tests = Vec::new();
        for management in children(&project, "dependencyManagement") {
            for dependency in dependencies_of(&management) {
                if text(&dependency, "scope") == "test" {
                    push_unique(&mut managed_tests, name_of(&project, &group, &dependency));
                }
            }
        }
        for dependency in dependencies_of(&project) {
            let name = name_of(&project, &group, &dependency);
            let scope = text(&dependency, "scope");
            if scope == "test" || (scope.is_empty() && managed_tests.iter().any(|item| item == &name)) {
                continue;
            }
            if scope == "provided" || scope == "system" {
                skipped.retain(|(item, _)| item != &name);
                skipped.push((name, scope));
            } else if text(&dependency, "optional") == "true" {
                skipped.retain(|(item, _)| item != &name);
                skipped.push((name, "optional".into()));
            } else {
                push_unique(&mut dependencies, name);
            }
        }
    }
    dependencies.retain(|name| !modules.iter().any(|module| module == name));
    skipped.retain(|(name, _)| !modules.iter().any(|module| module == name) && !dependencies.iter().any(|item| item == name));
    Ok(Declared { required: dependencies, skipped })
}

fn name_of(project: &Elem, group: &str, dependency: &Elem) -> String {
    format!(
        "{}:{}",
        resolve(project, group, &text(dependency, "groupId")),
        resolve(project, group, &text(dependency, "artifactId"))
    )
}

fn resolve(project: &Elem, group: &str, value: &str) -> String {
    let Some(key) = value.strip_prefix("${").and_then(|rest| rest.strip_suffix('}')) else {
        return value.to_string();
    };
    if key == "project.groupId" || key == "pom.groupId" {
        return group.to_string();
    }
    for properties in children(project, "properties") {
        let found = text(&properties, key);
        if !found.is_empty() {
            return found;
        }
    }
    value.to_string()
}

fn dependencies_of(parent: &Elem) -> Vec<&Elem> {
    children(parent, "dependencies").into_iter().flat_map(|list| children(list, "dependency")).collect()
}

fn children<'a>(parent: &'a Elem, name: &str) -> Vec<&'a Elem> {
    parent.children.iter().filter(|child| child.name == name).collect()
}

fn text(parent: &Elem, name: &str) -> String {
    children(parent, name).into_iter().map(|child| child.text.trim().to_string()).find(|value| !value.is_empty()).unwrap_or_default()
}

fn push_unique(list: &mut Vec<String>, value: String) {
    if !list.iter().any(|item| item == &value) {
        list.push(value);
    }
}

fn parse(project_dir: &Path, pom: &Path) -> std::io::Result<Elem> {
    let bytes = std::fs::read(project_dir.join(pom)).map_err(|error| read_error(pom, &error.to_string()))?;
    let xml = String::from_utf8_lossy(&bytes);
    let mut reader = Reader::from_str(&xml);
    let mut buffer = Vec::new();
    let mut stack = vec![Elem { name: String::new(), text: String::new(), children: Vec::new() }];
    loop {
        match reader.read_event_into(&mut buffer) {
            Ok(Event::Start(event)) => stack.push(element(&event.name().as_ref())),
            Ok(Event::Empty(event)) => stack.last_mut().unwrap().children.push(element(&event.name().as_ref())),
            Ok(Event::Text(event)) => {
                let text = event.unescape().map_err(|error| read_error(pom, &error.to_string()))?;
                stack.last_mut().unwrap().text.push_str(&text);
            }
            Ok(Event::CData(event)) => stack.last_mut().unwrap().text.push_str(&String::from_utf8_lossy(&event)),
            Ok(Event::End(_)) => {
                let done = stack.pop().unwrap();
                stack.last_mut().unwrap().children.push(done);
            }
            Ok(Event::DocType(_)) => return Err(read_error(pom, "DOCTYPE não é aceito")),
            Ok(Event::Eof) => break,
            Ok(_) => {}
            Err(error) => return Err(read_error(pom, &error.to_string())),
        }
        buffer.clear();
    }
    stack.pop().unwrap().children.into_iter().find(|child| child.name == "project").ok_or_else(|| read_error(pom, "elemento project ausente"))
}

fn element(name: &[u8]) -> Elem {
    let raw = String::from_utf8_lossy(name);
    let local = raw.rsplit(':').next().unwrap_or(&raw).to_string();
    Elem { name: local, text: String::new(), children: Vec::new() }
}

fn read_error(pom: &Path, detail: &str) -> std::io::Error {
    let shown = pom.to_string_lossy().replace('\\', "/");
    std::io::Error::other(format!("Não foi possível ler {shown}: {detail}"))
}
