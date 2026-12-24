//! Minimal, bounds-checked zip archive inspection.
//!
//! Taiyoshi only needs structural facts about an APK (entry counts, size
//! totals, presence of required files, suspicious paths) before handing
//! the file to the platform validator — a hand-rolled central-directory
//! walk keeps the dependency surface tiny and allocation-free.

use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::Path;

const EOCD_SIGNATURE: [u8; 4] = [0x50, 0x4B, 0x05, 0x06];
const CEN_SIGNATURE: [u8; 4] = [0x50, 0x4B, 0x01, 0x02];
const MAX_EOCD_SEARCH: u64 = 0xFFFF + 22;
const MAX_ENTRIES: u32 = 1_000_000;

#[derive(Debug, Default)]
pub struct ArchiveSummary {
    pub entry_count: u64,
    pub total_uncompressed: u64,
    pub largest_entry: u64,
    pub has_manifest: bool,
    pub has_classes_dex: bool,
    pub has_signature_block: bool,
    pub suspicious_paths: u64,
}

impl ArchiveSummary {
    pub fn to_json(&self) -> String {
        format!(
            "{{\"entryCount\":{},\"totalUncompressed\":{},\"largestEntry\":{},\
             \"hasManifest\":{},\"hasClassesDex\":{},\"hasSignatureBlock\":{},\
             \"suspiciousPaths\":{}}}",
            self.entry_count,
            self.total_uncompressed,
            self.largest_entry,
            self.has_manifest,
            self.has_classes_dex,
            self.has_signature_block,
            self.suspicious_paths
        )
    }
}

/// Inspects the zip at `path`; error when the file is not a readable archive.
pub fn inspect(path: &str) -> std::io::Result<String> {
    let summary = inspect_inner(Path::new(path))?;
    Ok(summary.to_json())
}

fn inspect_inner(path: &Path) -> std::io::Result<ArchiveSummary> {
    let mut file = File::open(path)?;
    let file_len = file.metadata()?.len();
    if file_len < 22 {
        return Err(invalid("file too small"));
    }

    // Locate the End Of Central Directory record (scan backwards over
    // the comment region).
    let scan_len = std::cmp::min(file_len, MAX_EOCD_SEARCH);
    let scan_start = file_len - scan_len;
    file.seek(SeekFrom::Start(scan_start))?;
    let mut tail = vec![0u8; scan_len as usize];
    file.read_exact(&mut tail)?;

    let eocd_rel = find_eocd(&tail).ok_or_else(|| invalid("eocd not found"))?;
    let eocd_pos = scan_start + eocd_rel as u64;

    let entry_count = u16_at(&tail, eocd_rel + 10) as u64;
    let cd_size = u32_at(&tail, eocd_rel + 12) as u64;
    let cd_offset = u32_at(&tail, eocd_rel + 16) as u64;
    if entry_count as u32 > MAX_ENTRIES {
        return Err(invalid("too many entries"));
    }
    if cd_offset + cd_size > file_len || cd_offset > eocd_pos {
        return Err(invalid("central directory out of bounds"));
    }

    let mut summary = ArchiveSummary {
        entry_count,
        ..Default::default()
    };

    // Walk central directory records.
    let mut cen = vec![0u8; cd_size as usize];
    file.seek(SeekFrom::Start(cd_offset))?;
    file.read_exact(&mut cen)?;

    let mut pos: usize = 0;
    let mut processed: u64 = 0;
    while pos + 46 <= cen.len() && processed < entry_count {
        if cen[pos..pos + 4] != CEN_SIGNATURE {
            return Err(invalid("bad central directory entry"));
        }
        let method = u16_at(&cen, pos + 10);
        let uncompressed = u32_at(&cen, pos + 24) as u64;
        let name_len = u16_at(&cen, pos + 28) as usize;
        let extra_len = u16_at(&cen, pos + 30) as usize;
        let comment_len = u16_at(&cen, pos + 32) as usize;
        let header_end = pos + 46 + name_len + extra_len + comment_len;
        if header_end > cen.len() {
            return Err(invalid("entry name out of bounds"));
        }
        let name = std::str::from_utf8(&cen[pos + 46..pos + 46 + name_len])
            .map_err(|_| invalid("non-utf8 entry name"))?;

        summary.total_uncompressed = summary.total_uncompressed.saturating_add(uncompressed);
        if uncompressed > summary.largest_entry {
            summary.largest_entry = uncompressed;
        }
        if name == "AndroidManifest.xml" {
            summary.has_manifest = true;
        }
        if name == "classes.dex" {
            summary.has_classes_dex = true;
        }
        if name.starts_with("META-INF/")
            && (name.ends_with(".RSA") || name.ends_with(".DSA") || name.ends_with(".EC"))
        {
            summary.has_signature_block = true;
        }
        if name.contains("..") || name.starts_with('/') {
            summary.suspicious_paths = summary.suspicious_paths.saturating_add(1);
        }
        let _ = method; // compression method is not needed for structure facts

        pos = header_end;
        processed += 1;
    }

    if processed != entry_count {
        return Err(invalid("central directory truncated"));
    }

    Ok(summary)
}

fn find_eocd(tail: &[u8]) -> Option<usize> {
    if tail.len() < 22 {
        return None;
    }
    let mut i = tail.len() - 22;
    loop {
        if tail[i..i + 4] == EOCD_SIGNATURE {
            return Some(i);
        }
        if i == 0 {
            return None;
        }
        i -= 1;
    }
}

fn u16_at(buf: &[u8], at: usize) -> u16 {
    u16::from_le_bytes([buf[at], buf[at + 1]])
}

fn u32_at(buf: &[u8], at: usize) -> u32 {
    u32::from_le_bytes([buf[at], buf[at + 1], buf[at + 2], buf[at + 3]])
}

fn invalid(msg: &str) -> std::io::Error {
    std::io::Error::new(std::io::ErrorKind::InvalidData, msg)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    /// Builds a tiny store-only zip (no compression) for tests.
    fn write_store_zip(path: &Path, entries: &[(&str, &[u8])]) {
        let mut offsets = Vec::new();
        let mut body = Vec::new();
        let mut central = Vec::new();

        for (name, data) in entries {
            let name_bytes = name.as_bytes();
            let offset = body.len() as u32;
            offsets.push(offset);

            // Local file header
            body.extend_from_slice(&[0x50, 0x4B, 0x03, 0x04]);
            body.extend_from_slice(&20u16.to_le_bytes()); // version needed
            body.extend_from_slice(&0u16.to_le_bytes()); // flags
            body.extend_from_slice(&0u16.to_le_bytes()); // method: store
            body.extend_from_slice(&0u16.to_le_bytes()); // time
            body.extend_from_slice(&0u16.to_le_bytes()); // date
            body.extend_from_slice(&0u32.to_le_bytes()); // crc (0 for test)
            body.extend_from_slice(&(data.len() as u32).to_le_bytes());
            body.extend_from_slice(&(data.len() as u32).to_le_bytes());
            body.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            body.extend_from_slice(&0u16.to_le_bytes()); // extra len
            body.extend_from_slice(name_bytes);
            body.extend_from_slice(data);

            // Central directory record
            central.extend_from_slice(&[0x50, 0x4B, 0x01, 0x02]);
            central.extend_from_slice(&20u16.to_le_bytes()); // version made by
            central.extend_from_slice(&20u16.to_le_bytes()); // version needed
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u32.to_le_bytes());
            central.extend_from_slice(&(data.len() as u32).to_le_bytes());
            central.extend_from_slice(&(data.len() as u32).to_le_bytes());
            central.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u32.to_le_bytes());
            central.extend_from_slice(&offset.to_le_bytes());
            central.extend_from_slice(name_bytes);
        }

        let cd_offset = body.len() as u32;
        let cd_size = central.len() as u32;
        body.extend_from_slice(&central);

        // EOCD
        body.extend_from_slice(&[0x50, 0x4B, 0x05, 0x06]);
        body.extend_from_slice(&0u16.to_le_bytes());
        body.extend_from_slice(&0u16.to_le_bytes());
        body.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        body.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        body.extend_from_slice(&cd_size.to_le_bytes());
        body.extend_from_slice(&cd_offset.to_le_bytes());
        body.extend_from_slice(&0u16.to_le_bytes());

        let mut f = File::create(path).unwrap();
        f.write_all(&body).unwrap();
    }

    #[test]
    fn inspectsSimpleArchive() {
        let path = std::env::temp_dir().join("taiyoshi-archive-test.zip");
        write_store_zip(
            &path,
            &[
                ("AndroidManifest.xml", b"binary-xml"),
                ("classes.dex", &[0x64; 32]),
                ("META-INF/CERT.RSA", b"pkcs7"),
                ("../evil.txt", b"bad"),
            ],
        );

        let json = inspect(path.to_str().unwrap()).unwrap();
        assert!(json.contains("\"entryCount\":4"));
        assert!(json.contains("\"hasManifest\":true"));
        assert!(json.contains("\"hasClassesDex\":true"));
        assert!(json.contains("\"hasSignatureBlock\":true"));
        assert!(json.contains("\"suspiciousPaths\":1"));
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn rejectsNonZip() {
        let path = std::env::temp_dir().join("taiyoshi-archive-notzip.bin");
        std::fs::write(&path, b"definitely not a zip file at all").unwrap();
        assert!(inspect(path.to_str().unwrap()).is_err());
        let _ = std::fs::remove_file(&path);
    }
}
