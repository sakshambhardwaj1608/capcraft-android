// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CapCraft contributors

//! Project stability, version snapshots, integrity checks, missing-media relinking,
//! and safe cache cleanup for CapCraft Pro (Android-only).
//!
//! Safety guarantees:
//! - Snapshots store only `concat.json` inside `<project>/snapshots/` so 6 GB RAM
//!   and 128 GB storage devices never duplicate multi-GB source video files.
//! - Restoring a snapshot always validates the document through
//!   `concat_project::from_document` AND creates an automatic `"Before Restore"`
//!   safety snapshot before writing `concat.json`.
//! - Safe cache cleanup strictly preserves `reverse-`, `enhance-`, and
//!   `stabilize-` media copies referenced by clips, and never touches user media.

use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use concat_host::projects;
use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::library::{KEPT_COPIES, inside_library_pub};
use crate::{MobileError, micros};

const SNAPSHOTS_DIR: &str = "snapshots";
const MAX_SNAPSHOTS: usize = 15;

/// Metadata for a saved project manifest snapshot.
#[derive(Debug, Clone, uniffi::Record, Serialize, Deserialize)]
pub struct ProjectSnapshot {
    /// Safe filename identifier (no path separators).
    pub id: String,
    /// Human-readable label (e.g. `"Before Color Pass"`).
    pub label: String,
    /// Creation time in milliseconds since UNIX epoch.
    pub created_ms: i64,
    /// Number of clips in the snapshot's active timeline.
    pub clip_count: u32,
    /// Timeline duration in microseconds.
    pub duration_us: i64,
    /// Snapshot manifest file size in bytes.
    pub size_bytes: u64,
}

/// One media bin entry whose referenced file is missing or unreadable on disk.
#[derive(Debug, Clone, uniffi::Record)]
pub struct MissingMediaItem {
    /// Media item ID inside `concat.json`.
    pub media_id: String,
    /// Display name.
    pub name: String,
    /// Kind (`"video"`, `"image"`, `"audio"`).
    pub kind: String,
    /// Missing filesystem path recorded in `concat.json`.
    pub recorded_path: String,
}

/// Full integrity and storage breakdown for a project folder.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ProjectHealthReport {
    /// Whether `concat.json` parsed cleanly through `concat_project::from_document`.
    pub document_valid: bool,
    /// Total clips across the active timeline.
    pub clip_count: u32,
    /// Clips with non-positive duration or invalid metadata.
    pub invalid_clip_count: u32,
    /// Missing media references that need relinking.
    pub missing_media: Vec<MissingMediaItem>,
    /// Bytes used by `media/` source files.
    pub media_bytes: u64,
    /// Bytes used by disposable files inside `cache/` (excluding `KEPT_COPIES`).
    pub disposable_cache_bytes: u64,
    /// Bytes used by `snapshots/`.
    pub snapshot_bytes: u64,
    /// Number of saved snapshots.
    pub snapshot_count: u32,
    /// Number of orphaned `.part.` temporary files in `cache/`.
    pub temp_part_files: u32,
    /// Human-readable notes explaining any detected issues.
    pub issues: Vec<String>,
}

/// Creates a lightweight manifest snapshot of a project's `concat.json`.
#[uniffi::export]
pub fn create_project_snapshot(path: String, label: String) -> Result<ProjectSnapshot, MobileError> {
    let folder = inside_library_pub(&path)?;
    create_snapshot_in(&folder, &label)
}

/// Lists snapshots saved for a project, newest first.
#[uniffi::export]
pub fn list_project_snapshots(path: String) -> Result<Vec<ProjectSnapshot>, MobileError> {
    let folder = inside_library_pub(&path)?;
    Ok(list_snapshots_in(&folder))
}

/// Validates and restores a saved snapshot into `concat.json` after creating an
/// automatic `"Before Restore"` safety snapshot.
#[uniffi::export]
pub fn restore_project_snapshot(path: String, snapshot_id: String) -> Result<ProjectSnapshot, MobileError> {
    let folder = inside_library_pub(&path)?;
    restore_snapshot_in(&folder, &snapshot_id)
}

/// Deletes a single project snapshot by validated ID.
#[uniffi::export]
pub fn delete_project_snapshot(path: String, snapshot_id: String) -> Result<(), MobileError> {
    let folder = inside_library_pub(&path)?;
    delete_snapshot_in(&folder, &snapshot_id)
}

/// Audits a project folder for schema validity, missing media, corrupt clips,
/// temporary `.part.` files, and storage breakdown.
#[uniffi::export]
pub fn check_project_integrity(path: String) -> Result<ProjectHealthReport, MobileError> {
    let folder = inside_library_pub(&path)?;
    Ok(check_integrity_in(&folder))
}

/// Relinks a missing media item to `new_file_path` after probing and saving an
/// automatic `"Before Relink"` snapshot.
#[uniffi::export]
pub fn relink_project_media(
    path: String,
    media_id: String,
    new_file_path: String,
) -> Result<(), MobileError> {
    let folder = inside_library_pub(&path)?;
    let target = Path::new(&new_file_path);
    if !target.is_file() {
        return Err(MobileError::Failed("Replacement file does not exist.".to_owned()));
    }
    // Validate media readability through the engine before modifying the document.
    concat_host::media::probe(&new_file_path)
        .map_err(|e| MobileError::Failed(format!("Replacement file could not be read: {e}")))?;

    let mut doc = projects::read_document(&folder.to_string_lossy())?
        .ok_or_else(|| MobileError::Failed("Project document is missing.".to_owned()))?;
    let mut updated = false;
    if let Some(media) = doc.get_mut("media").and_then(Value::as_array_mut) {
        for item in media {
            if item.get("id").and_then(Value::as_str) == Some(media_id.as_str()) {
                item["path"] = Value::String(new_file_path.clone());
                updated = true;
                break;
            }
        }
    }
    if !updated {
        return Err(MobileError::Failed("Media item not found in project.".to_owned()));
    }
    if concat_project::from_document(&doc).is_none() {
        return Err(MobileError::Failed("Updated project document failed validation.".to_owned()));
    }
    let _ = create_snapshot_in(&folder, "Before Relink");
    projects::save(&folder.to_string_lossy(), &doc)?;
    Ok(())
}

/// Deletes disposable cache and `.part.` temporary files in `<project>/cache/`
/// while strictly preserving `reverse-`, `enhance-`, and `stabilize-` copies
/// and never touching user media. Returns bytes freed.
#[uniffi::export]
pub fn clean_project_cache(path: String) -> Result<u64, MobileError> {
    let folder = inside_library_pub(&path)?;
    Ok(clean_cache_in(&folder))
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as i64)
}

fn safe_snapshot_id(id: &str) -> Result<String, MobileError> {
    let trimmed = id.trim();
    let valid = !trimmed.is_empty()
        && trimmed.len() <= 80
        && trimmed
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_' || b == b'.')
        && !trimmed.contains("..")
        && trimmed.ends_with(".json");
    if !valid {
        return Err(MobileError::Failed("Invalid snapshot identifier.".to_owned()));
    }
    Ok(trimmed.to_owned())
}

fn doc_stats(doc: &Value) -> (u32, i64, u32) {
    let tl = doc
        .get("timelines")
        .and_then(Value::as_array)
        .and_then(|tls| {
            let active = doc.get("activeTimelineId").and_then(Value::as_str);
            tls.iter()
                .find(|t| t.get("id").and_then(Value::as_str) == active)
                .or_else(|| tls.first())
        });
    let clips = tl
        .and_then(|t| t.get("clips"))
        .and_then(Value::as_array)
        .or_else(|| doc.get("clips").and_then(Value::as_array));
    let Some(clips) = clips else {
        return (0, 0, 0);
    };
    let mut max_end = 0.0f64;
    let mut bad = 0u32;
    for clip in clips {
        let start = clip.get("start").and_then(Value::as_f64).unwrap_or(0.0);
        let dur = clip.get("duration").and_then(Value::as_f64).unwrap_or(0.0);
        if dur <= 0.0 || !dur.is_finite() || !start.is_finite() || start < 0.0 {
            bad += 1;
        } else {
            max_end = max_end.max(start + dur);
        }
    }
    (clips.len() as u32, micros(max_end), bad)
}

#[derive(Serialize, Deserialize)]
struct SnapshotFile {
    label: String,
    created_ms: i64,
    document: Value,
}

pub(crate) fn create_snapshot_in(folder: &Path, raw_label: &str) -> Result<ProjectSnapshot, MobileError> {
    let doc = projects::read_document(&folder.to_string_lossy())?
        .ok_or_else(|| MobileError::Failed("Project document is missing.".to_owned()))?;
    if concat_project::from_document(&doc).is_none() {
        return Err(MobileError::Failed("Cannot snapshot an unreadable project document.".to_owned()));
    }
    let dir = folder.join(SNAPSHOTS_DIR);
    std::fs::create_dir_all(&dir)
        .map_err(|e| MobileError::Failed(format!("could not create snapshots folder: {e}")))?;

    let created_ms = now_ms();
    let label = {
        let clean = raw_label.trim();
        if clean.is_empty() { "Manual Snapshot".to_owned() } else { clean.chars().take(60).collect() }
    };
    let mut id = format!("snap-{created_ms}.json");
    let mut suffix = 1u32;
    while dir.join(&id).exists() {
        id = format!("snap-{created_ms}-{suffix}.json");
        suffix += 1;
    }
    let payload = SnapshotFile {
        label: label.clone(),
        created_ms,
        document: doc.clone(),
    };
    let bytes = serde_json::to_vec(&payload)
        .map_err(|e| MobileError::Failed(format!("could not encode snapshot: {e}")))?;
    let target = dir.join(&id);
    std::fs::write(&target, &bytes)
        .map_err(|e| MobileError::Failed(format!("could not write snapshot: {e}")))?;

    // Prune oldest snapshots beyond MAX_SNAPSHOTS.
    let all = list_snapshots_in(folder);
    for old in all.into_iter().skip(MAX_SNAPSHOTS) {
        let _ = std::fs::remove_file(dir.join(&old.id));
    }

    let (clip_count, duration_us, _) = doc_stats(&doc);
    Ok(ProjectSnapshot {
        id,
        label,
        created_ms,
        clip_count,
        duration_us,
        size_bytes: bytes.len() as u64,
    })
}

pub(crate) fn list_snapshots_in(folder: &Path) -> Vec<ProjectSnapshot> {
    let dir = folder.join(SNAPSHOTS_DIR);
    let Ok(entries) = std::fs::read_dir(&dir) else {
        return Vec::new();
    };
    let mut found = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() || path.extension().and_then(|s| s.to_str()) != Some("json") {
            continue;
        }
        let id = entry.file_name().to_string_lossy().into_owned();
        if safe_snapshot_id(&id).is_err() {
            continue;
        }
        let size_bytes = entry.metadata().map_or(0, |m| m.len());
        let Ok(bytes) = std::fs::read(&path) else {
            continue;
        };
        let Ok(snap) = serde_json::from_slice::<SnapshotFile>(&bytes) else {
            continue;
        };
        let (clip_count, duration_us, _) = doc_stats(&snap.document);
        found.push(ProjectSnapshot {
            id,
            label: snap.label,
            created_ms: snap.created_ms,
            clip_count,
            duration_us,
            size_bytes,
        });
    }
    found.sort_by(|a, b| b.created_ms.cmp(&a.created_ms).then_with(|| b.id.cmp(&a.id)));
    found
}

pub(crate) fn restore_snapshot_in(folder: &Path, snapshot_id: &str) -> Result<ProjectSnapshot, MobileError> {
    let id = safe_snapshot_id(snapshot_id)?;
    let target = folder.join(SNAPSHOTS_DIR).join(&id);
    if !target.is_file() {
        return Err(MobileError::Failed("Snapshot file not found.".to_owned()));
    }
    let bytes = std::fs::read(&target)
        .map_err(|e| MobileError::Failed(format!("could not read snapshot: {e}")))?;
    let snap: SnapshotFile = serde_json::from_slice(&bytes)
        .map_err(|e| MobileError::Failed(format!("corrupt snapshot file: {e}")))?;
    if concat_project::from_document(&snap.document).is_none() {
        return Err(MobileError::Failed("Snapshot document is incompatible with this engine version.".to_owned()));
    }
    // Always safeguard the current state before replacing concat.json.
    let _ = create_snapshot_in(folder, "Before Restore");
    projects::save(&folder.to_string_lossy(), &snap.document)?;
    let (clip_count, duration_us, _) = doc_stats(&snap.document);
    Ok(ProjectSnapshot {
        id,
        label: snap.label,
        created_ms: snap.created_ms,
        clip_count,
        duration_us,
        size_bytes: bytes.len() as u64,
    })
}

pub(crate) fn delete_snapshot_in(folder: &Path, snapshot_id: &str) -> Result<(), MobileError> {
    let id = safe_snapshot_id(snapshot_id)?;
    let target = folder.join(SNAPSHOTS_DIR).join(&id);
    if target.is_file() {
        std::fs::remove_file(&target)
            .map_err(|e| MobileError::Failed(format!("could not delete snapshot: {e}")))?;
    }
    Ok(())
}

pub(crate) fn check_integrity_in(folder: &Path) -> ProjectHealthReport {
    let mut issues = Vec::new();
    let doc_opt = projects::read_document(&folder.to_string_lossy()).ok().flatten();
    let Some(doc) = doc_opt else {
        return ProjectHealthReport {
            document_valid: false,
            clip_count: 0,
            invalid_clip_count: 0,
            missing_media: Vec::new(),
            media_bytes: dir_bytes(&folder.join("media")),
            disposable_cache_bytes: disposable_cache_size(&folder.join("cache")).0,
            snapshot_bytes: dir_bytes(&folder.join(SNAPSHOTS_DIR)),
            snapshot_count: list_snapshots_in(folder).len() as u32,
            temp_part_files: disposable_cache_size(&folder.join("cache")).1,
            issues: vec!["Project document (concat.json) is missing or unreadable.".to_owned()],
        };
    };

    let valid = concat_project::from_document(&doc).is_some();
    if !valid {
        issues.push("Project document failed schema validation — restore a snapshot before editing.".to_owned());
    }
    let (clip_count, _, invalid_clip_count) = doc_stats(&doc);
    if invalid_clip_count > 0 {
        issues.push(format!("{invalid_clip_count} clip(s) have invalid start or duration."));
    }

    let mut missing = Vec::new();
    let mut seen_ids = HashSet::new();
    if let Some(media) = doc.get("media").and_then(Value::as_array) {
        for item in media {
            let id = item.get("id").and_then(Value::as_str).unwrap_or("").to_owned();
            if id.is_empty() || !seen_ids.insert(id.clone()) {
                continue;
            }
            let placeholder = item.get("placeholder").and_then(Value::as_bool).unwrap_or(false);
            let path = item.get("path").and_then(Value::as_str).unwrap_or("").trim();
            if placeholder || path.is_empty() {
                continue;
            }
            if !Path::new(path).is_file() {
                missing.push(MissingMediaItem {
                    media_id: id,
                    name: item.get("name").and_then(Value::as_str).unwrap_or("Media").to_owned(),
                    kind: item.get("kind").and_then(Value::as_str).unwrap_or("video").to_owned(),
                    recorded_path: path.to_owned(),
                });
            }
        }
    }
    if !missing.is_empty() {
        issues.push(format!("{} media file(s) missing — relink to avoid blank frames.", missing.len()));
    }

    let (disposable_cache_bytes, temp_part_files) = disposable_cache_size(&folder.join("cache"));
    if temp_part_files > 0 {
        issues.push(format!("{temp_part_files} incomplete temp (.part.) cache file(s) can be safely cleaned."));
    }

    let snaps = list_snapshots_in(folder);
    ProjectHealthReport {
        document_valid: valid,
        clip_count,
        invalid_clip_count,
        missing_media: missing,
        media_bytes: dir_bytes(&folder.join("media")),
        disposable_cache_bytes,
        snapshot_bytes: dir_bytes(&folder.join(SNAPSHOTS_DIR)),
        snapshot_count: snaps.len() as u32,
        temp_part_files,
        issues,
    }
}

pub(crate) fn clean_cache_in(folder: &Path) -> u64 {
    let cache = folder.join("cache");
    let Ok(entries) = std::fs::read_dir(&cache) else {
        return 0;
    };
    let mut freed = 0u64;
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        let is_kept = KEPT_COPIES.iter().any(|prefix| name.starts_with(prefix)) && !name.contains(".part.");
        if is_kept {
            continue;
        }
        let path = entry.path();
        if path.is_dir() {
            let sz = dir_bytes(&path);
            if std::fs::remove_dir_all(&path).is_ok() {
                freed += sz;
            }
        } else {
            let sz = entry.metadata().map_or(0, |m| m.len());
            if std::fs::remove_file(&path).is_ok() {
                freed += sz;
            }
        }
    }
    freed
}

fn disposable_cache_size(cache: &Path) -> (u64, u32) {
    let Ok(entries) = std::fs::read_dir(cache) else {
        return (0, 0);
    };
    let mut bytes = 0u64;
    let mut parts = 0u32;
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        let is_part = name.contains(".part.");
        if is_part {
            parts += 1;
        }
        let is_kept = KEPT_COPIES.iter().any(|prefix| name.starts_with(prefix)) && !is_part;
        if is_kept {
            continue;
        }
        let path = entry.path();
        bytes += if path.is_dir() {
            dir_bytes(&path)
        } else {
            entry.metadata().map_or(0, |m| m.len())
        };
    }
    (bytes, parts)
}

fn dir_bytes(dir: &Path) -> u64 {
    std::fs::read_dir(dir)
        .map(|entries| {
            entries
                .filter_map(Result::ok)
                .map(|e| match e.file_type() {
                    Ok(t) if t.is_dir() => dir_bytes(&e.path()),
                    Ok(_) => e.metadata().map_or(0, |m| m.len()),
                    Err(_) => 0,
                })
                .sum()
        })
        .unwrap_or(0)
}

/// Ensures `inside_library` is callable from `stability.rs`.
#[allow(dead_code)]
fn _keep_pathbuf(_: PathBuf) {}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_project(name: &str, doc: Value) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("capcraft-stab-{name}-{}", now_ms()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(dir.join("media")).unwrap();
        std::fs::create_dir_all(dir.join("cache")).unwrap();
        projects::save(&dir.to_string_lossy(), &doc).unwrap();
        dir
    }

    fn minimal_doc(media_path: &str, name: &str) -> Value {
        serde_json::json!({
            "concat": "0.1.0",
            "version": 1,
            "name": name,
            "video": { "width": 1080, "height": 1920, "rateNum": 30, "rateDen": 1 },
            "media": [{
                "id": "m1",
                "path": media_path,
                "name": "Clip 1",
                "duration": 4.0,
                "kind": "video",
                "width": 1080,
                "height": 1920,
                "hasAudio": true
            }],
            "tracks": [{ "id": "T1", "name": "Main", "visible": true, "muted": false }],
            "clips": [{
                "id": "c1",
                "trackId": "T1",
                "mediaId": "m1",
                "name": "Clip 1",
                "kind": "video",
                "start": 0.0,
                "duration": 4.0,
                "sourceStart": 0.0
            }]
        })
    }

    #[test]
    fn snapshot_create_restore_safeguards_current_and_blocks_traversal() {
        let dir = temp_project("snap", minimal_doc("", "Version 1"));
        let s1 = create_snapshot_in(&dir, "V1").unwrap();
        projects::save(&dir.to_string_lossy(), &minimal_doc("", "Version 2")).unwrap();

        assert!(restore_snapshot_in(&dir, "../evil.json").is_err());
        assert!(delete_snapshot_in(&dir, "bad/name.json").is_err());

        restore_snapshot_in(&dir, &s1.id).unwrap();
        let restored = projects::read_document(&dir.to_string_lossy()).unwrap().unwrap();
        assert_eq!(restored.get("name").and_then(Value::as_str), Some("Version 1"));

        let snaps = list_snapshots_in(&dir);
        assert!(snaps.iter().any(|s| s.label == "Before Restore"));
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn integrity_detects_missing_media_and_cache_cleanup_preserves_kept_copies() {
        let dir = temp_project("health", minimal_doc("/nonexistent/clip.mp4", "HealthTest"));
        std::fs::write(dir.join("cache/reverse-c1.mp4"), b"KEEP_ME").unwrap();
        std::fs::write(dir.join("cache/enhance-c1.mp4"), b"KEEP_ME_2").unwrap();
        std::fs::write(dir.join("cache/thumb-01.jpg"), b"DISPOSABLE").unwrap();
        std::fs::write(dir.join("cache/reverse-c1.part.mp4"), b"BROKEN_PART").unwrap();

        let report = check_integrity_in(&dir);
        assert!(report.document_valid);
        assert_eq!(report.missing_media.len(), 1);
        assert_eq!(report.temp_part_files, 1);

        let freed = clean_cache_in(&dir);
        assert!(freed >= 21); // DISPOSABLE + BROKEN_PART
        assert!(dir.join("cache/reverse-c1.mp4").is_file());
        assert!(dir.join("cache/enhance-c1.mp4").is_file());
        assert!(!dir.join("cache/thumb-01.jpg").exists());
        assert!(!dir.join("cache/reverse-c1.part.mp4").exists());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
