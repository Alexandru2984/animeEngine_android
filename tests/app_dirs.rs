//! The platform layer names the app's directories (the Android app's
//! private storage) and every path the engine makes follows them.
//!
//! An integration test, so a process of its own: the directories are
//! process-wide and set once.

use anima_engine::util::{app_dirs, set_app_dirs, AppDirs};
use std::path::PathBuf;

#[test]
fn named_directories_replace_xdg_and_hold() {
    let root = std::env::temp_dir().join(format!("anima-app-dirs-{}", std::process::id()));
    let named = AppDirs::new(root.join("config"), root.join("files"), root.join("cache"));

    assert!(set_app_dirs(named.clone()));
    assert_eq!(app_dirs(), Some(named.clone()));
    // Naming the same ones again is fine; naming others is refused.
    assert!(set_app_dirs(named.clone()));
    let other = AppDirs::new(
        PathBuf::from("/x"),
        PathBuf::from("/y"),
        PathBuf::from("/z"),
    );
    assert!(!set_app_dirs(other));
    assert_eq!(app_dirs(), Some(named));

    assert_eq!(anima_engine::demo::dir(), root.join("files").join("demo"));
    assert_eq!(
        anima_engine::crash::recovery_path(),
        Some(root.join("cache").join("crash-recovery.toml"))
    );
    assert_eq!(anima_engine::perf::snapshot_dir(), root.join("cache"));
}
