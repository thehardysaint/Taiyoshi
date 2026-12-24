//! Taiyoshi native engine.
//!
//! Scope (deliberately narrow, per project policy): operations where a
//! Rust implementation is measurably better than plain Kotlin — streaming
//! SHA-256 over multi-hundred-MB APKs and binary archive inspection.
//! Application logic, UI, package management, and installation stay in
//! Kotlin; this crate has no Android or application-layer dependencies
//! beyond JNI.

mod archive;
mod hash;

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

/// Engine version reported to Kotlin via [NativeEngine.version].
#[no_mangle]
pub extern "system" fn Java_app_taiyoshi_core_security_NativeEngine_nativeVersion(
    _env: JNIEnv,
    _class: JClass,
) -> jstring {
    let env = _env;
    match env.new_string(env!("CARGO_PKG_VERSION")) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// Streaming SHA-256 of the file at `path`, lowercase hex.
/// Returns null on I/O failure (Kotlin falls back to its own hashing).
#[no_mangle]
pub extern "system" fn Java_app_taiyoshi_core_security_NativeEngine_nativeSha256File(
    env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    let mut env = env;
    let path = match env.get_string(&path) {
        Ok(p) => p.to_str().ok().map(|s| s.to_string()),
        Err(_) => None,
    };
    let hex = path.and_then(|p| hash::sha256_file(p.as_str()).ok());
    match hex {
        Some(h) => match env.new_string(h) {
            Ok(s) => s.into_raw(),
            Err(_) => std::ptr::null_mut(),
        },
        None => std::ptr::null_mut(),
    }
}

/// Inspects the archive at `path` and returns a JSON summary string.
/// Returns null when the file cannot be read as a zip archive.
#[no_mangle]
pub extern "system" fn Java_app_taiyoshi_core_security_NativeEngine_nativeInspectArchive(
    env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    let mut env = env;
    let path = match env.get_string(&path) {
        Ok(p) => p.to_str().ok().map(|s| s.to_string()),
        Err(_) => None,
    };
    let summary = path.and_then(|p| archive::inspect(p.as_str()).ok());
    match summary {
        Some(json) => match env.new_string(json) {
            Ok(s) => s.into_raw(),
            Err(_) => std::ptr::null_mut(),
        },
        None => std::ptr::null_mut(),
    }
}
