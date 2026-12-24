//! Streaming SHA-256 over files, in fixed-size chunks.

use sha2::{Digest, Sha256};
use std::fs::File;
use std::io::{BufReader, Read};
use std::path::Path;

const CHUNK_SIZE: usize = 64 * 1024;

/// Computes the lowercase hex SHA-256 of the file at `path`.
pub fn sha256_file(path: &str) -> std::io::Result<String> {
    let file = File::open(Path::new(path))?;
    let mut reader = BufReader::with_capacity(CHUNK_SIZE, file);
    let mut digest = Sha256::new();
    let mut buf = [0u8; CHUNK_SIZE];

    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            break;
        }
        digest.update(&buf[..n]);
    }

    Ok(hex_encode(&digest.finalize()))
}

fn hex_encode(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        out.push_str(&format!("{:02x}", b));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_vector() {
        // NIST vector for "abc"
        let dir = std::env::temp_dir();
        let path = dir.join("taiyoshi-hash-test.txt");
        std::fs::write(&path, b"abc").unwrap();
        let hex = sha256_file(path.to_str().unwrap()).unwrap();
        assert_eq!(
            hex,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn empty_file() {
        let dir = std::env::temp_dir();
        let path = dir.join("taiyoshi-hash-empty.bin");
        std::fs::write(&path, b"").unwrap();
        let hex = sha256_file(path.to_str().unwrap()).unwrap();
        assert_eq!(
            hex,
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn missing_file_is_error() {
        assert!(sha256_file("/nonexistent/taiyoshi/nope.bin").is_err());
    }
}
