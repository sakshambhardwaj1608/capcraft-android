// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CapCraft contributors

//! Template Studio bridge: reusable video templates over `concat_host::templates`.
//!
//! Supports creating custom templates (9:16, 16:9, 1:1 with 20-100 photo/video
//! placeholders), duplicating, renaming, deleting, importing/exporting JSON
//! template bundles, backup/restore, replacing slots without rebuilding the
//! timeline (`Command::FillSlot`), and generating the built-in
//! **"December 2026 Romantic Memories"** starter template offline.

use std::path::{Path, PathBuf};

use concat_host::projects;
use concat_host::templates::{self, SlotFill};
use concat_project::Command;
use concat_project::model::MediaKind;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::library::even;
use crate::session::MobileSession;
use crate::{MobileError, context, micros};

const MANIFEST: &str = "template.json";
const META: &str = "meta.json";
const POSTER: &str = "poster.jpg";
const ASSETS: &str = "assets";

/// Summary metadata for a template in the Template Studio gallery.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TemplateCard {
    /// Bundle folder path on disk.
    pub path: String,
    /// Display name.
    pub name: String,
    /// Category label (e.g. `"Romantic"`, `"Memories"`, `"Custom"`).
    pub category: String,
    /// Short description shown in the preview card.
    pub description: String,
    /// Canvas width in pixels.
    pub width: u32,
    /// Canvas height in pixels.
    pub height: u32,
    /// Aspect label (`"9:16"`, `"16:9"`, `"1:1"`, or `"W:H"`).
    pub aspect_label: String,
    /// Frame rate numerator.
    pub rate_num: i64,
    /// Frame rate denominator.
    pub rate_den: i64,
    /// Total duration of the template timeline in microseconds.
    pub duration_us: i64,
    /// Number of placeholder slots to fill.
    pub slot_count: u32,
    /// Ordered placeholder slots.
    pub slots: Vec<TemplateSlot>,
    /// Poster path if one exists on disk.
    pub poster_path: Option<String>,
    /// Whether this template is a built-in starter template.
    pub built_in: bool,
    /// Total bundle size in bytes.
    pub size_bytes: u64,
}

/// One placeholder slot inside a template.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TemplateSlot {
    /// Placeholder media id inside `template.json`.
    pub media_id: String,
    /// Human-readable slot label (e.g. `"Memory 1"`).
    pub name: String,
    /// `"image"`, `"video"`, or `"audio"`.
    pub kind: String,
    /// Duration covered on the timeline, in microseconds.
    pub duration_us: i64,
}

/// Options for creating a custom reusable template from scratch.
#[derive(Debug, Clone, uniffi::Record)]
pub struct CustomTemplateSpec {
    /// Template title.
    pub name: String,
    /// Category (e.g. `"Romantic"`, `"Travel"`, `"Custom"`).
    pub category: String,
    /// Description.
    pub description: String,
    /// Canvas width in pixels (e.g. 1080).
    pub width: u32,
    /// Canvas height in pixels (e.g. 1920).
    pub height: u32,
    /// Frames per second (24, 30, 60).
    pub fps: u32,
    /// Number of photo placeholders (clamped to 1..=100; UI defaults to 20..=100).
    pub photo_count: u32,
    /// Seconds each photo stays on screen.
    pub seconds_per_photo: f64,
    /// Transition effect package id (empty for hard cuts).
    pub transition_id: String,
    /// Transition overlap duration in seconds.
    pub transition_seconds: f64,
    /// Optional filter package id applied as a layer over the edit.
    pub filter_id: String,
    /// Optional opening title text.
    pub opening_title: String,
    /// Optional closing title text.
    pub closing_title: String,
    /// Include an optional audio/music placeholder slot.
    pub include_music_slot: bool,
}

/// A filled slot mapping passed from Android when instantiating a template.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TemplateSlotInput {
    /// Placeholder `media_id`.
    pub media_id: String,
    /// Path to the user's photo, video, or audio file.
    pub file_path: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct TemplateMeta {
    #[serde(default)]
    category: String,
    #[serde(default)]
    description: String,
    #[serde(default)]
    built_in: bool,
}

/// Portable JSON wrapper used for single-template export/import and backups.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct PortableTemplate {
    format: String,
    version: u32,
    name: String,
    meta: TemplateMeta,
    document: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct TemplateBackup {
    format: String,
    version: u32,
    templates: Vec<PortableTemplate>,
}

/// Ensures the built-in offline starter template pack exists in the user's
/// local template library:
/// 1. **December 2026 Romantic Memories** (24 slots, 9:16)
/// 2. **Cinematic Travel Reel** (20 slots, 16:9)
/// 3. **Fast Beat-Sync Montage** (30 slots, 9:16)
/// 4. **Minimal Square Gallery** (20 slots, 1:1)
#[uniffi::export]
pub fn ensure_starter_templates() -> Result<(), MobileError> {
    let config = &context()?.dirs.config;
    let dir = templates::templates_dir(config);
    std::fs::create_dir_all(&dir)
        .map_err(|error| format!("could not create {}: {error}", dir.display()))?;

    let starters: &[(&str, CustomTemplateSpec, &[&str])] = &[
        (
            "December 2026 Romantic Memories",
            CustomTemplateSpec {
                name: "December 2026 Romantic Memories".to_owned(),
                category: "Romantic".to_owned(),
                description: "24-photo vertical love story with soft dissolve, heart, and film-burn transitions, warm dreamy colour grade, chapter titles, and music slot.".to_owned(),
                width: 1080,
                height: 1920,
                fps: 30,
                photo_count: 24,
                seconds_per_photo: 2.5,
                transition_id: "concat.blur-dissolve".to_owned(),
                transition_seconds: 0.7,
                filter_id: "concat.daydream".to_owned(),
                opening_title: "December 2026\nRomantic Memories".to_owned(),
                closing_title: "Forever Us ♥\nDec 2026".to_owned(),
                include_music_slot: true,
            },
            &[
                "capcraft.soft-mix",
                "concat.blur-dissolve",
                "capcraft.heart",
                "concat.film-burn",
                "concat.dissolve",
            ],
        ),
        (
            "Cinematic Travel Reel",
            CustomTemplateSpec {
                name: "Cinematic Travel Reel".to_owned(),
                category: "Travel".to_owned(),
                description: "20-shot widescreen 16:9 adventure reel with whip-pan, zoom blur, and light-leak transitions plus teal-orange cinema grade.".to_owned(),
                width: 1920,
                height: 1080,
                fps: 30,
                photo_count: 20,
                seconds_per_photo: 2.2,
                transition_id: "concat.whip-pan".to_owned(),
                transition_seconds: 0.5,
                filter_id: "concat.teal-orange".to_owned(),
                opening_title: "THE JOURNEY\n2026".to_owned(),
                closing_title: "Until Next Time".to_owned(),
                include_music_slot: true,
            },
            &[
                "concat.whip-pan",
                "concat.zoom-blur-transition",
                "concat.light-leak-transition",
                "concat.dissolve",
            ],
        ),
        (
            "Fast Beat-Sync Montage",
            CustomTemplateSpec {
                name: "Fast Beat-Sync Montage".to_owned(),
                category: "Beat-Sync".to_owned(),
                description: "30-slot high-energy Reels/Shorts cut with flash-zoom, RGB split wipe, and camera-shake transitions for punchy music edits.".to_owned(),
                width: 1080,
                height: 1920,
                fps: 60,
                photo_count: 30,
                seconds_per_photo: 1.0,
                transition_id: "concat.zoom-transition".to_owned(),
                transition_seconds: 0.25,
                filter_id: "capcraft.neon-night".to_owned(),
                opening_title: "READY?".to_owned(),
                closing_title: "CAPCRAFT PRO".to_owned(),
                include_music_slot: true,
            },
            &[
                "concat.zoom-transition",
                "capcraft.flash-zoom",
                "concat.rgb-split-wipe",
                "capcraft.camera-shake",
            ],
        ),
        (
            "Minimal Square Gallery",
            CustomTemplateSpec {
                name: "Minimal Square Gallery".to_owned(),
                category: "Minimal".to_owned(),
                description: "20-photo 1:1 editorial carousel with clean dissolve, push, slide, and fade-white transitions under a classic film grade.".to_owned(),
                width: 1080,
                height: 1080,
                fps: 30,
                photo_count: 20,
                seconds_per_photo: 2.0,
                transition_id: "concat.dissolve".to_owned(),
                transition_seconds: 0.5,
                filter_id: "concat.film".to_owned(),
                opening_title: "2026 Highlights".to_owned(),
                closing_title: "End.".to_owned(),
                include_music_slot: true,
            },
            &[
                "concat.dissolve",
                "concat.push",
                "concat.slide",
                "concat.fade-white",
            ],
        ),
    ];

    for (name, spec, cycle) in starters {
        let folder = dir.join(projects::folder_name(name));
        if !folder.join(MANIFEST).is_file() {
            write_custom_bundle(config, spec, true, cycle)?;
        }
    }
    Ok(())
}

/// Lists all available templates in the local Template Studio library.
#[uniffi::export]
pub fn list_templates() -> Result<Vec<TemplateCard>, MobileError> {
    let _ = ensure_starter_templates();
    let config = &context()?.dirs.config;
    let infos = templates::list(config);
    let mut cards: Vec<TemplateCard> = infos
        .into_iter()
        .filter_map(|info| card_from_path(Path::new(&info.path)).ok())
        .collect();
    // Built-in showcase first, then alphabetical.
    cards.sort_by(|a, b| b.built_in.cmp(&a.built_in).then_with(|| a.name.cmp(&b.name)));
    Ok(cards)
}

/// Creates a custom reusable template with 1..=100 photo placeholders (designed
/// for 20-100 photo templates in 9:16, 16:9, or 1:1).
#[uniffi::export]
pub fn create_custom_template(spec: CustomTemplateSpec) -> Result<TemplateCard, MobileError> {
    let config = &context()?.dirs.config;
    let path = write_custom_bundle(config, &spec, false, &[])?;
    card_from_path(&path)
}

/// Saves an open project as a reusable template bundle.
#[uniffi::export]
pub fn save_project_as_template(
    session: std::sync::Arc<MobileSession>,
    name: String,
    category: String,
    description: String,
) -> Result<TemplateCard, MobileError> {
    let clean = name.trim();
    if clean.is_empty() {
        return Err(MobileError::Failed("A template needs a name.".to_owned()));
    }
    let config = &context()?.dirs.config;
    let info = session.with_session(|s| {
        let settings = s.settings();
        let doc = s.document();
        templates::save(config, &doc, &settings, s.path(), clean).map_err(MobileError::Failed)
    })?;
    let meta = TemplateMeta {
        category: if category.trim().is_empty() {
            "Custom".to_owned()
        } else {
            category.trim().to_owned()
        },
        description: description.trim().to_owned(),
        built_in: false,
    };
    let root = PathBuf::from(&info.path);
    write_meta(&root, &meta)?;
    card_from_path(&root)
}

/// Duplicates an existing template under a new name.
#[uniffi::export]
pub fn duplicate_template(path: String, new_name: String) -> Result<TemplateCard, MobileError> {
    let src = validate_template_dir(&path)?;
    let clean = new_name.trim();
    if clean.is_empty() {
        return Err(MobileError::Failed("A template needs a name.".to_owned()));
    }
    let lib = templates::templates_dir(&context()?.dirs.config);
    let dst = free_template_dir(&lib, clean);
    copy_dir_all(&src, &dst).map_err(|e| format!("could not duplicate template: {e}"))?;

    let mut doc = read_json(&dst.join(MANIFEST))?;
    doc["name"] = Value::String(clean.to_owned());
    write_json(&dst.join(MANIFEST), &doc)?;

    let mut meta = read_meta(&dst);
    meta.built_in = false;
    write_meta(&dst, &meta)?;
    card_from_path(&dst)
}

/// Renames an existing template.
#[uniffi::export]
pub fn rename_template(path: String, new_name: String) -> Result<TemplateCard, MobileError> {
    let dir = validate_template_dir(&path)?;
    let clean = new_name.trim();
    if clean.is_empty() {
        return Err(MobileError::Failed("A template needs a name.".to_owned()));
    }
    let mut doc = read_json(&dir.join(MANIFEST))?;
    doc["name"] = Value::String(clean.to_owned());
    write_json(&dir.join(MANIFEST), &doc)?;
    card_from_path(&dir)
}

/// Deletes a template bundle from the local library.
#[uniffi::export]
pub fn delete_template(path: String) -> Result<(), MobileError> {
    let config = &context()?.dirs.config;
    templates::delete(config, &path).map_err(MobileError::Failed)
}

/// Exports a single template into a portable `.json` bundle file at `dest_path`.
#[uniffi::export]
pub fn export_template_bundle(path: String, dest_path: String) -> Result<String, MobileError> {
    let dir = validate_template_dir(&path)?;
    let document = read_json(&dir.join(MANIFEST))?;
    let name = document
        .get("name")
        .and_then(Value::as_str)
        .unwrap_or("Template")
        .to_owned();
    let portable = PortableTemplate {
        format: "capcraft-template".to_owned(),
        version: 1,
        name,
        meta: read_meta(&dir),
        document,
    };
    let bytes = serde_json::to_vec_pretty(&portable)
        .map_err(|e| format!("could not encode template: {e}"))?;
    if let Some(parent) = Path::new(&dest_path).parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    std::fs::write(&dest_path, bytes).map_err(|e| format!("could not write export: {e}"))?;
    Ok(dest_path)
}

/// Imports a portable template `.json` bundle into the local library.
#[uniffi::export]
pub fn import_template_bundle(source_path: String) -> Result<TemplateCard, MobileError> {
    let bytes =
        std::fs::read(&source_path).map_err(|e| format!("could not read template file: {e}"))?;
    let portable: PortableTemplate = serde_json::from_slice(&bytes)
        .map_err(|e| format!("not a valid CapCraft template bundle: {e}"))?;
    if portable.format != "capcraft-template" {
        return Err(MobileError::Failed(
            "Unsupported template bundle format.".to_owned(),
        ));
    }
    let config = &context()?.dirs.config;
    let lib = templates::templates_dir(config);
    std::fs::create_dir_all(&lib).map_err(|e| format!("could not create library: {e}"))?;
    let dir = free_template_dir(&lib, &portable.name);
    std::fs::create_dir_all(dir.join(ASSETS))
        .map_err(|e| format!("could not create template assets: {e}"))?;

    // Validate the document parses through concat-project before saving.
    let mut doc = portable.document;
    if concat_project::from_document(&doc).is_none() {
        return Err(MobileError::Failed(
            "Template document is incompatible with this engine version.".to_owned(),
        ));
    }
    doc["name"] = Value::String(portable.name.clone());
    write_json(&dir.join(MANIFEST), &doc)?;
    let mut meta = portable.meta;
    meta.built_in = false;
    write_meta(&dir, &meta)?;
    card_from_path(&dir)
}

/// Backs up all templates in the local library to a single portable JSON archive.
#[uniffi::export]
pub fn backup_all_templates(dest_path: String) -> Result<u32, MobileError> {
    let cards = list_templates()?;
    let mut entries = Vec::with_capacity(cards.len());
    for card in cards {
        let dir = Path::new(&card.path);
        if let Ok(document) = read_json(&dir.join(MANIFEST)) {
            entries.push(PortableTemplate {
                format: "capcraft-template".to_owned(),
                version: 1,
                name: card.name,
                meta: read_meta(dir),
                document,
            });
        }
    }
    let count = entries.len() as u32;
    let backup = TemplateBackup {
        format: "capcraft-templates-backup".to_owned(),
        version: 1,
        templates: entries,
    };
    let bytes = serde_json::to_vec_pretty(&backup)
        .map_err(|e| format!("could not serialize backup: {e}"))?;
    if let Some(parent) = Path::new(&dest_path).parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    std::fs::write(&dest_path, bytes).map_err(|e| format!("could not write backup: {e}"))?;
    Ok(count)
}

/// Restores templates from a backup JSON archive created by [`backup_all_templates`].
#[uniffi::export]
pub fn restore_templates_backup(source_path: String) -> Result<u32, MobileError> {
    let bytes = std::fs::read(&source_path).map_err(|e| format!("could not read backup: {e}"))?;
    let backup: TemplateBackup =
        serde_json::from_slice(&bytes).map_err(|e| format!("invalid template backup: {e}"))?;
    if backup.format != "capcraft-templates-backup" {
        return Err(MobileError::Failed(
            "Unsupported template backup format.".to_owned(),
        ));
    }
    let lib = templates::templates_dir(&context()?.dirs.config);
    std::fs::create_dir_all(&lib).map_err(|e| format!("could not create library: {e}"))?;
    let mut restored = 0u32;
    for entry in backup.templates {
        if concat_project::from_document(&entry.document).is_none() {
            continue;
        }
        let target = lib.join(projects::folder_name(&entry.name));
        let dest = if target.join(MANIFEST).is_file() {
            free_template_dir(&lib, &entry.name)
        } else {
            target
        };
        if std::fs::create_dir_all(dest.join(ASSETS)).is_err() {
            continue;
        }
        let mut doc = entry.document;
        doc["name"] = Value::String(entry.name.clone());
        if write_json(&dest.join(MANIFEST), &doc).is_ok() {
            let _ = write_meta(&dest, &entry.meta);
            restored += 1;
        }
    }
    Ok(restored)
}

/// Instantiates a template into a brand-new CapCraft project using the user's
/// media files. Every placeholder slot is filled via `Command::FillSlot` in a
/// single atomic engine batch. Unfilled slots may be left out when a user picks
/// fewer photos than a 24–100 slot template holds (the remaining slots cycle
/// through the selected photos gracefully so the timeline is always playable!).
#[uniffi::export]
pub fn instantiate_template(
    template_path: String,
    project_name: String,
    fills: Vec<TemplateSlotInput>,
    cycle_remaining: bool,
) -> Result<String, MobileError> {
    let dir = validate_template_dir(&template_path)?;
    let card = card_from_path(&dir)?;
    let projects_root = &context()?.projects;

    let visual_inputs: Vec<&TemplateSlotInput> = fills
        .iter()
        .filter(|f| !f.file_path.is_empty() && Path::new(&f.file_path).is_file())
        .collect();
    if visual_inputs.is_empty() {
        return Err(MobileError::Failed(
            "Select at least one photo or video to fill the template.".to_owned(),
        ));
    }

    let mut probed_cache = std::collections::HashMap::<String, concat_project::commands::NewMedia>::new();
    let mut slot_fills = Vec::new();
    let mut cycle_idx = 0usize;

    for slot in &card.slots {
        let chosen = fills
            .iter()
            .find(|f| f.media_id == slot.media_id && Path::new(&f.file_path).is_file())
            .or_else(|| {
                if slot.kind == "audio" {
                    None
                } else if cycle_remaining {
                    let pick = visual_inputs[cycle_idx % visual_inputs.len()];
                    cycle_idx += 1;
                    Some(pick)
                } else {
                    None
                }
            });
        if let Some(input) = chosen {
            let item = if let Some(cached) = probed_cache.get(&input.file_path) {
                cached.clone()
            } else {
                let info = concat_host::media::probe(&input.file_path)
                    .map_err(|e| MobileError::Failed(format!("could not read media: {e}")))?;
                let media = info.to_new_media();
                probed_cache.insert(input.file_path.clone(), media.clone());
                media
            };
            slot_fills.push(SlotFill {
                media_id: slot.media_id.clone(),
                item,
            });
        }
    }

    // `concat_host::templates::instantiate` requires every placeholder in the
    // template document to have a fill; if optional audio was omitted, instantiate
    // via a temporary document without the unfilled optional audio slot.
    let unfilled_ids: Vec<String> = card
        .slots
        .iter()
        .filter(|s| !slot_fills.iter().any(|f| f.media_id == s.media_id))
        .map(|s| s.media_id.clone())
        .collect();

    if unfilled_ids.is_empty() {
        let project = templates::instantiate(
            &dir.to_string_lossy(),
            &projects_root.to_string_lossy(),
            project_name.trim(),
            slot_fills,
        )
        .map_err(MobileError::Failed)?;
        return Ok(project.path);
    }

    // Prepare a working copy in scratch without unfilled optional slots.
    let scratch = context()?
        .cache
        .join(format!("tpl-work-{}", std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis())));
    copy_dir_all(&dir, &scratch).map_err(|e| format!("could not prepare template: {e}"))?;
    let mut doc = read_json(&scratch.join(MANIFEST))?;
    if let Some(media) = doc.get_mut("media").and_then(Value::as_array_mut) {
        media.retain(|m| {
            m.get("id")
                .and_then(Value::as_str)
                .is_none_or(|id| !unfilled_ids.contains(&id.to_owned()))
        });
    }
    if let Some(timelines) = doc.get_mut("timelines").and_then(Value::as_array_mut) {
        for tl in timelines {
            if let Some(clips) = tl.get_mut("clips").and_then(Value::as_array_mut) {
                clips.retain(|c| {
                    c.get("mediaId")
                        .and_then(Value::as_str)
                        .is_none_or(|id| !unfilled_ids.contains(&id.to_owned()))
                });
            }
        }
    }
    if let Some(clips) = doc.get_mut("clips").and_then(Value::as_array_mut) {
        clips.retain(|c| {
            c.get("mediaId")
                .and_then(Value::as_str)
                .is_none_or(|id| !unfilled_ids.contains(&id.to_owned()))
        });
    }
    write_json(&scratch.join(MANIFEST), &doc)?;
    let result = templates::instantiate(
        &scratch.to_string_lossy(),
        &projects_root.to_string_lossy(),
        project_name.trim(),
        slot_fills,
    );
    let _ = std::fs::remove_dir_all(&scratch);
    let project = result.map_err(MobileError::Failed)?;
    Ok(project.path)
}

#[uniffi::export]
impl MobileSession {
    /// Replaces a placeholder media slot in the open project without rebuilding
    /// the timeline, as a single undoable `Command::FillSlot`.
    pub fn fill_slot(
        &self,
        media_id: String,
        path: String,
    ) -> Result<crate::session::TimelineView, MobileError> {
        let info = concat_host::media::probe(&path)?;
        let item = info.to_new_media();
        self.run(vec![Command::FillSlot { media_id, item }])
    }
}

fn write_custom_bundle(
    config: &Path,
    spec: &CustomTemplateSpec,
    built_in: bool,
    transition_cycle: &[&str],
) -> Result<PathBuf, MobileError> {
    let clean = spec.name.trim();
    if clean.is_empty() {
        return Err(MobileError::Failed("A template needs a name.".to_owned()));
    }
    let width = even(spec.width.max(360));
    let height = even(spec.height.max(360));
    let fps = i64::from(spec.fps.clamp(24, 60));
    let count = spec.photo_count.clamp(1, 100);
    let per = spec.seconds_per_photo.clamp(0.8, 15.0);
    let trans_sec = spec.transition_seconds.clamp(0.0, (per * 0.45).max(0.2));

    let lib = templates::templates_dir(config);
    std::fs::create_dir_all(&lib).map_err(|e| format!("could not create library: {e}"))?;
    let dir = if built_in {
        lib.join(projects::folder_name(clean))
    } else {
        free_template_dir(&lib, clean)
    };
    std::fs::create_dir_all(dir.join(ASSETS))
        .map_err(|e| format!("could not create template assets: {e}"))?;

    let mut media = Vec::with_capacity(count as usize + 1);
    let mut clips = Vec::new();
    let mut tracks = vec![json!({
        "id": "T1",
        "name": "Main",
        "visible": true,
        "muted": false
    })];

    let mut cursor = 0.0f64;
    for i in 0..count {
        let mid = format!("slot_{}", i + 1);
        media.push(json!({
            "id": mid,
            "path": "",
            "name": format!("Memory {}", i + 1),
            "duration": per,
            "kind": "image",
            "width": width,
            "height": height,
            "hasAudio": false,
            "placeholder": true
        }));

        let transition = if i == 0 || trans_sec <= 0.0 {
            Value::Null
        } else {
            let tid = if !transition_cycle.is_empty() {
                transition_cycle[(i as usize - 1) % transition_cycle.len()]
            } else {
                spec.transition_id.as_str()
            };
            if tid.is_empty() {
                Value::Null
            } else {
                json!({
                    "id": tid,
                    "duration": trans_sec,
                    "params": {}
                })
            }
        };

        clips.push(json!({
            "id": format!("c_{}", i + 1),
            "trackId": "T1",
            "mediaId": mid,
            "name": format!("Photo {}", i + 1),
            "kind": "image",
            "start": cursor,
            "duration": per,
            "sourceStart": 0.0,
            "volume": 0.0,
            "fadeIn": 0.0,
            "fadeOut": 0.0,
            "scale": 1.0,
            "offsetX": 0.0,
            "offsetY": 0.0,
            "rotation": 0.0,
            "opacity": 1.0,
            "speed": 1.0,
            "preservePitch": true,
            "transitionIn": transition,
            "filters": [],
            "videoEffects": []
        }));
        cursor += per;
    }

    let total_duration = cursor;

    // Optional look/filter layer spanning the whole edit.
    if !spec.filter_id.trim().is_empty() {
        tracks.push(json!({
            "id": "T_FILTER",
            "name": "Filter",
            "visible": true,
            "muted": false
        }));
        clips.push(json!({
            "id": "c_filter_layer",
            "trackId": "T_FILTER",
            "mediaId": "",
            "name": "Colour Grade",
            "kind": "layer",
            "start": 0.0,
            "duration": total_duration,
            "sourceStart": 0.0,
            "volume": 0.0,
            "fadeIn": 0.3,
            "fadeOut": 0.5,
            "scale": 1.0,
            "offsetX": 0.0,
            "offsetY": 0.0,
            "rotation": 0.0,
            "opacity": 0.72,
            "speed": 1.0,
            "preservePitch": true,
            "filters": [],
            "videoEffects": [{
                "id": spec.filter_id.trim(),
                "params": {}
            }]
        }));
    }

    // Optional opening and closing title overlays.
    if !spec.opening_title.trim().is_empty() || !spec.closing_title.trim().is_empty() {
        tracks.push(json!({
            "id": "T_TEXT",
            "name": "Titles",
            "visible": true,
            "muted": false
        }));
        if !spec.opening_title.trim().is_empty() {
            clips.push(json!({
                "id": "c_title_open",
                "trackId": "T_TEXT",
                "mediaId": "",
                "name": "Opening Title",
                "kind": "text",
                "start": 0.2,
                "duration": (per * 1.6).min(total_duration),
                "sourceStart": 0.0,
                "volume": 0.0,
                "fadeIn": 0.4,
                "fadeOut": 0.4,
                "scale": 1.0,
                "offsetX": 0.0,
                "offsetY": 0.0,
                "rotation": 0.0,
                "opacity": 1.0,
                "speed": 1.0,
                "preservePitch": true,
                "text": {
                    "content": spec.opening_title.trim(),
                    "fontFamily": "DM Serif Display",
                    "fontSize": 0.072,
                    "color": [255, 244, 232, 255],
                    "align": "center"
                },
                "filters": [],
                "videoEffects": []
            }));
        }
        if !spec.closing_title.trim().is_empty() && total_duration > 3.0 {
            let close_dur = (per * 1.8).min(total_duration);
            clips.push(json!({
                "id": "c_title_close",
                "trackId": "T_TEXT",
                "mediaId": "",
                "name": "Closing Title",
                "kind": "text",
                "start": (total_duration - close_dur).max(0.0),
                "duration": close_dur,
                "sourceStart": 0.0,
                "volume": 0.0,
                "fadeIn": 0.5,
                "fadeOut": 0.6,
                "scale": 1.0,
                "offsetX": 0.0,
                "offsetY": 0.0,
                "rotation": 0.0,
                "opacity": 1.0,
                "speed": 1.0,
                "preservePitch": true,
                "text": {
                    "content": spec.closing_title.trim(),
                    "fontFamily": "DM Serif Display",
                    "fontSize": 0.072,
                    "color": [255, 230, 236, 255],
                    "align": "center"
                },
                "filters": [],
                "videoEffects": []
            }));
        }
    }

    // Optional background music placeholder.
    if spec.include_music_slot {
        media.push(json!({
            "id": "slot_music",
            "path": "",
            "name": "Background Music",
            "duration": total_duration,
            "kind": "audio",
            "hasAudio": true,
            "placeholder": true
        }));
        tracks.push(json!({
            "id": "T_AUDIO",
            "name": "Music",
            "visible": true,
            "muted": false
        }));
        clips.push(json!({
            "id": "c_music",
            "trackId": "T_AUDIO",
            "mediaId": "slot_music",
            "name": "Soundtrack",
            "kind": "audio",
            "start": 0.0,
            "duration": total_duration,
            "sourceStart": 0.0,
            "volume": 0.85,
            "fadeIn": 1.0,
            "fadeOut": 1.5,
            "scale": 1.0,
            "offsetX": 0.0,
            "offsetY": 0.0,
            "rotation": 0.0,
            "opacity": 1.0,
            "speed": 1.0,
            "preservePitch": true,
            "filters": [],
            "videoEffects": []
        }));
    }

    let document = json!({
        "concat": "0.1.0",
        "version": 1,
        "name": clean,
        "video": {
            "width": width,
            "height": height,
            "rateNum": fps,
            "rateDen": 1
        },
        "media": media,
        "tracks": tracks,
        "clips": clips
    });

    // Verify through the real concat-project reader before persisting.
    if concat_project::from_document(&document).is_none() {
        let _ = std::fs::remove_dir_all(&dir);
        return Err(MobileError::Failed(
            "Generated template failed engine document validation.".to_owned(),
        ));
    }

    write_json(&dir.join(MANIFEST), &document)?;
    write_meta(
        &dir,
        &TemplateMeta {
            category: if spec.category.trim().is_empty() {
                "Custom".to_owned()
            } else {
                spec.category.trim().to_owned()
            },
            description: spec.description.trim().to_owned(),
            built_in,
        },
    )?;
    Ok(dir)
}

fn card_from_path(root: &Path) -> Result<TemplateCard, MobileError> {
    let doc = read_json(&root.join(MANIFEST))?;
    let meta = read_meta(root);
    let name = doc
        .get("name")
        .and_then(Value::as_str)
        .unwrap_or("Template")
        .to_owned();
    let video = doc
        .get("video")
        .ok_or_else(|| MobileError::Failed("template has no video block".to_owned()))?;
    let width = video.get("width").and_then(Value::as_u64).unwrap_or(1080) as u32;
    let height = video.get("height").and_then(Value::as_u64).unwrap_or(1920) as u32;
    let rate_num = video.get("rateNum").and_then(Value::as_i64).unwrap_or(30);
    let rate_den = video.get("rateDen").and_then(Value::as_i64).unwrap_or(1);

    let project = concat_project::from_document(&doc)
        .ok_or_else(|| MobileError::Failed("unreadable template document".to_owned()))?;
    let clips = project
        .timelines
        .iter()
        .find(|t| t.id == project.active_timeline_id)
        .or_else(|| project.timelines.first())
        .map(|t| t.clips.as_slice())
        .unwrap_or(&[]);

    let duration_sec = clips
        .iter()
        .map(|c| c.start + c.duration)
        .fold(0.0f64, f64::max);

    let mut ordered: Vec<(f64, TemplateSlot)> = Vec::new();
    for item in &project.media {
        if !item.placeholder {
            continue;
        }
        let mut first = f64::MAX;
        let mut total = 0.0;
        for clip in clips.iter().filter(|c| c.media_id == item.id) {
            first = first.min(clip.start);
            total += clip.duration;
        }
        let kind = match item.kind {
            MediaKind::Image => "image",
            MediaKind::Video => "video",
            MediaKind::Audio => "audio",
        };
        ordered.push((
            first,
            TemplateSlot {
                media_id: item.id.clone(),
                name: item.name.clone(),
                kind: kind.to_owned(),
                duration_us: micros(total),
            },
        ));
    }
    ordered.sort_by(|a, b| a.0.total_cmp(&b.0));
    let slots: Vec<TemplateSlot> = ordered.into_iter().map(|(_, s)| s).collect();

    let aspect_label = match (width, height) {
        (w, h) if w * 16 == h * 9 => "9:16".to_owned(),
        (w, h) if w * 9 == h * 16 => "16:9".to_owned(),
        (w, h) if w == h => "1:1".to_owned(),
        (w, h) => format!("{w}:{h}"),
    };
    let poster = root.join(POSTER);
    Ok(TemplateCard {
        path: root.to_string_lossy().into_owned(),
        name,
        category: if meta.category.is_empty() {
            "Custom".to_owned()
        } else {
            meta.category
        },
        description: meta.description,
        width,
        height,
        aspect_label,
        rate_num,
        rate_den,
        duration_us: micros(duration_sec),
        slot_count: slots.len() as u32,
        slots,
        poster_path: poster.is_file().then(|| poster.to_string_lossy().into_owned()),
        built_in: meta.built_in,
        size_bytes: dir_size(root),
    })
}

fn validate_template_dir(path: &str) -> Result<PathBuf, MobileError> {
    let lib = std::fs::canonicalize(templates::templates_dir(&context()?.dirs.config))
        .map_err(|e| format!("template library unavailable: {e}"))?;
    let target = std::fs::canonicalize(path)
        .map_err(|e| format!("template not found: {e}"))?;
    if target.starts_with(&lib) && target != lib && target.join(MANIFEST).is_file() {
        Ok(target)
    } else {
        Err(MobileError::Failed("That is not a valid template.".to_owned()))
    }
}

fn free_template_dir(lib: &Path, name: &str) -> PathBuf {
    let base = projects::folder_name(name);
    let first = lib.join(&base);
    if !first.exists() {
        return first;
    }
    (2..)
        .map(|n| lib.join(format!("{base}-{n}")))
        .find(|p| !p.exists())
        .unwrap_or(first)
}

fn read_json(path: &Path) -> Result<Value, MobileError> {
    let bytes = std::fs::read(path).map_err(|e| format!("could not read {}: {e}", path.display()))?;
    serde_json::from_slice(&bytes).map_err(|e| MobileError::Failed(format!("invalid JSON: {e}")))
}

fn write_json(path: &Path, value: &Value) -> Result<(), MobileError> {
    let bytes = serde_json::to_vec_pretty(value)
        .map_err(|e| MobileError::Failed(format!("could not encode JSON: {e}")))?;
    let part = path.with_extension("json.part");
    std::fs::write(&part, bytes).map_err(|e| format!("could not write {}: {e}", part.display()))?;
    std::fs::rename(&part, path).map_err(|e| format!("could not save {}: {e}", path.display()))?;
    Ok(())
}

fn read_meta(dir: &Path) -> TemplateMeta {
    std::fs::read(dir.join(META))
        .ok()
        .and_then(|bytes| serde_json::from_slice(&bytes).ok())
        .unwrap_or_default()
}

fn write_meta(dir: &Path, meta: &TemplateMeta) -> Result<(), MobileError> {
    let bytes = serde_json::to_vec_pretty(meta)
        .map_err(|e| MobileError::Failed(format!("could not encode meta: {e}")))?;
    std::fs::write(dir.join(META), bytes)
        .map_err(|e| MobileError::Failed(format!("could not write meta: {e}")))
}

fn copy_dir_all(from: &Path, to: &Path) -> std::io::Result<()> {
    std::fs::create_dir_all(to)?;
    for entry in std::fs::read_dir(from)? {
        let entry = entry?;
        let src = entry.path();
        let dst = to.join(entry.file_name());
        if entry.file_type()?.is_dir() {
            copy_dir_all(&src, &dst)?;
        } else {
            std::fs::copy(&src, &dst)?;
        }
    }
    Ok(())
}

fn dir_size(dir: &Path) -> u64 {
    std::fs::read_dir(dir)
        .map(|entries| {
            entries
                .filter_map(Result::ok)
                .map(|entry| match entry.file_type() {
                    Ok(ft) if ft.is_dir() => dir_size(&entry.path()),
                    Ok(_) => entry.metadata().map_or(0, |m| m.len()),
                    Err(_) => 0,
                })
                .sum()
        })
        .unwrap_or(0)
}
