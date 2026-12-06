use std::io::Write;

const USAGE: &str = "\
Uso: codecheck check [--modo rapido|completo] [--projeto <pasta>] [--base <ref>]
       codecheck hook instalar [--projeto <pasta>]";

pub fn run(args: &[String], _stdout: &mut dyn Write, stderr: &mut dyn Write) -> i32 {
    let _ = writeln!(stderr, "{USAGE}");
    let _ = args;
    3
}

#[cfg(test)]
mod tests {
    use super::run;

    #[test]
    fn sem_argumentos_sai_com_tres() {
        let mut out = Vec::new();
        let mut err = Vec::new();
        let code = run(&[], &mut out, &mut err);
        assert_eq!(code, 3);
        let text = String::from_utf8(err).unwrap();
        assert!(text.contains("Uso:"));
        assert!(text.contains("check"));
    }
}
