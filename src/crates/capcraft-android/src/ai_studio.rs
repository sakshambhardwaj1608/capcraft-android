// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CapCraft contributors

//! ONNX AI Studio bridge: inspect, validate, version, enable/disable, benchmark,
//! and safely unload ONNX Runtime Mobile models (both built-in/downloadable and
//! user-imported custom `.onnx` files).

use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use concat_vision::inspect::{self, Compatibility};
use concat_vision::models::{MODELS, models_dir};
use concat_vision::runtime::{self, Provider};
use serde::{Deserialize, Serialize};

use crate::{MobileError, context};

const STUDIO_DIR: &str = "ai-studio";
const CUSTOM_MODELS_DIR: &str = "models";
const REGISTRY_FILE: &str = "registry.json";

/// One tensor descriptor exposed to Kotlin.
#[derive(Debug, Clone, uniffi::Record)]
pub struct OnnxTensorView {
    /// Tensor name in the ONNX graph.
    pub name: String,
    /// Element data type (`FLOAT`, `FLOAT16`, `INT64`, etc.).
    pub dtype: String,
    /// Shape formatted as `[1, 3, 256, 256]`.
    pub shape: String,
    /// True if any dimension is dynamic.
    pub dynamic_dims: bool,
}

/// Complete inspection report returned by [`inspect_onnx_model`].
#[derive(Debug, Clone, uniffi::Record)]
pub struct OnnxInspectionView {
    /// File size on disk in bytes.
    pub file_bytes: u64,
    /// ONNX IR version.
    pub ir_version: i64,
    /// Producer framework name.
    pub producer: String,
    /// Model version inside `ModelProto`.
    pub model_version: i64,
    /// Graph name.
    pub graph_name: String,
    /// Formatted opset imports (e.g. `["ai.onnx v17"]`).
    pub opsets: Vec<String>,
    /// Input tensor descriptors.
    pub inputs: Vec<OnnxTensorView>,
    /// Output tensor descriptors.
    pub outputs: Vec<OnnxTensorView>,
    /// Total node count.
    pub node_count: u32,
    /// Top operator counts (`["Conv: 42", "Relu: 38"]`).
    pub top_ops: Vec<String>,
    /// Initializer count.
    pub initializer_count: u32,
    /// Estimated weight bytes.
    pub weight_bytes: u64,
    /// Estimated peak runtime memory bytes.
    pub estimated_ram_bytes: u64,
    /// Whether the model has dynamic input dimensions.
    pub has_dynamic_inputs: bool,
    /// Heuristic: likely NNAPI-friendly (always verify on device).
    pub nnapi_friendly: bool,
    /// Heuristic: likely XNNPACK-friendly.
    pub xnnpack_friendly: bool,
    /// `"compatible"`, `"warnings"`, or `"incompatible"`.
    pub compatibility: String,
    /// Non-fatal warnings.
    pub warnings: Vec<String>,
    /// Fatal errors preventing safe use.
    pub errors: Vec<String>,
}

/// One model entry in the ONNX AI Studio catalogue (built-in or custom).
#[derive(Debug, Clone, uniffi::Record)]
pub struct AiModelRecord {
    /// Unique identifier.
    pub id: String,
    /// Display name.
    pub name: String,
    /// Category: `"background_removal"`, `"portrait"`, `"enhancement"`, `"upscaling"`, `"face"`, `"animation"`, `"custom"`.
    pub category: String,
    /// Version tag (e.g. `"1.0.0"`).
    pub version: String,
    /// `"builtin"` | `"downloadable"` | `"custom"`.
    pub source: String,
    /// File path on disk, if installed.
    pub path: String,
    /// Whether the model bytes are present locally.
    pub installed: bool,
    /// Whether the user has enabled this model.
    pub enabled: bool,
    /// Size on disk in bytes (or expected download size when not yet installed).
    pub size_bytes: u64,
    /// Licence label.
    pub licence: String,
    /// Preferred execution provider (`"cpu"`, `"xnnpack"`, `"nnapi"`).
    pub provider: String,
    /// Compatibility status (`"compatible"`, `"warnings"`, `"incompatible"`, `"unknown"`).
    pub compatibility: String,
    /// Last benchmark load time in ms (0 if never tested).
    pub last_load_ms: f64,
    /// Last benchmark inference time in ms (0 if never tested).
    pub last_inference_ms: f64,
    /// Optional notes or last test summary.
    pub notes: String,
    /// Unix timestamp (ms) when imported or updated.
    pub updated_ms: i64,
}

/// Result of a real load + forward pass smoke test on an ONNX model.
#[derive(Debug, Clone, uniffi::Record)]
pub struct OnnxTestResultView {
    /// Requested provider.
    pub provider_requested: String,
    /// Actual provider registered.
    pub provider_used: String,
    /// Session initialization time in ms.
    pub load_ms: f64,
    /// Dummy forward-pass inference time in ms.
    pub inference_ms: f64,
    /// Output tensor dtype summaries.
    pub outputs: Vec<String>,
    /// Compatibility / fallback note.
    pub note: String,
}

/// Storage breakdown for AI Studio models.
#[derive(Debug, Clone, uniffi::Record)]
pub struct AiStorageSummary {
    /// Bytes used by downloaded built-in engine models.
    pub builtin_bytes: u64,
    /// Bytes used by user-imported custom `.onnx` models.
    pub custom_bytes: u64,
    /// Total AI model storage in bytes.
    pub total_bytes: u64,
    /// Count of installed custom models.
    pub custom_count: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct StoredModel {
    id: String,
    name: String,
    category: String,
    version: String,
    file_name: String,
    enabled: bool,
    size_bytes: u64,
    provider: String,
    compatibility: String,
    last_load_ms: f64,
    last_inference_ms: f64,
    notes: String,
    updated_ms: i64,
}

fn studio_root() -> Result<PathBuf, MobileError> {
    let root = context()?.dirs.data.join(STUDIO_DIR);
    std::fs::create_dir_all(root.join(CUSTOM_MODELS_DIR))
        .map_err(|e| format!("could not create AI Studio dir: {e}"))?;
    Ok(root)
}

fn load_registry() -> Result<Vec<StoredModel>, MobileError> {
    let path = studio_root()?.join(REGISTRY_FILE);
    if !path.is_file() {
        return Ok(Vec::new());
    }
    let bytes = std::fs::read(&path).map_err(|e| format!("could not read registry: {e}"))?;
    Ok(serde_json::from_slice(&bytes).unwrap_or_default())
}

fn save_registry(entries: &[StoredModel]) -> Result<(), MobileError> {
    let path = studio_root()?.join(REGISTRY_FILE);
    let part = path.with_extension("json.part");
    let bytes = serde_json::to_vec_pretty(entries)
        .map_err(|e| format!("could not encode registry: {e}"))?;
    std::fs::write(&part, bytes).map_err(|e| format!("could not write registry: {e}"))?;
    std::fs::rename(&part, &path).map_err(|e| format!("could not commit registry: {e}"))?;
    Ok(())
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Inspects an `.onnx` file on disk using the pure-Rust protobuf parser.
#[uniffi::export]
pub fn inspect_onnx_model(path: String) -> Result<OnnxInspectionView, MobileError> {
    let report = inspect::inspect_file(Path::new(&path)).map_err(MobileError::Failed)?;
    let mut ops: Vec<(String, usize)> = report.op_counts.into_iter().collect();
    ops.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    let top_ops = ops
        .into_iter()
        .take(12)
        .map(|(op, count)| format!("{op}: {count}"))
        .collect();
    let producer = if report.producer_version.is_empty() {
        report.producer_name
    } else {
        format!("{} {}", report.producer_name, report.producer_version)
            .trim()
            .to_owned()
    };
    let opsets = report
        .opsets
        .into_iter()
        .map(|o| {
            let domain = if o.domain.is_empty() {
                "ai.onnx"
            } else {
                o.domain.as_str()
            };
            format!("{domain} v{}", o.version)
        })
        .collect();

    Ok(OnnxInspectionView {
        file_bytes: report.file_bytes,
        ir_version: report.ir_version,
        producer,
        model_version: report.model_version,
        graph_name: report.graph_name,
        opsets,
        inputs: report
            .inputs
            .into_iter()
            .map(|t| {
                let shape = t.shape_text();
                OnnxTensorView {
                    name: t.name,
                    dtype: t.dtype,
                    shape,
                    dynamic_dims: t.has_dynamic_dims,
                }
            })
            .collect(),
        outputs: report
            .outputs
            .into_iter()
            .map(|t| {
                let shape = t.shape_text();
                OnnxTensorView {
                    name: t.name,
                    dtype: t.dtype,
                    shape,
                    dynamic_dims: t.has_dynamic_dims,
                }
            })
            .collect(),
        node_count: report.node_count as u32,
        top_ops,
        initializer_count: report.initializer_count as u32,
        weight_bytes: report.weight_bytes,
        estimated_ram_bytes: report.estimated_ram_bytes,
        has_dynamic_inputs: report.has_dynamic_inputs,
        nnapi_friendly: report.nnapi_friendly,
        xnnpack_friendly: report.xnnpack_friendly,
        compatibility: report.compatibility.as_str().to_owned(),
        warnings: report.warnings,
        errors: report.errors,
    })
}

/// Lists all built-in, downloadable, and user-imported custom ONNX models.
#[uniffi::export]
pub fn list_ai_models() -> Result<Vec<AiModelRecord>, MobileError> {
    let data = &context()?.dirs.data;
    let mut records = Vec::new();

    // Compiled-in offline selfie segmentation model.
    records.push(AiModelRecord {
        id: "builtin.selfie-256".to_owned(),
        name: "Selfie Segmentation (256)".to_owned(),
        category: "portrait".to_owned(),
        version: "1.0.0".to_owned(),
        source: "builtin".to_owned(),
        path: String::new(),
        installed: true,
        enabled: true,
        size_bytes: 462_352,
        licence: "Apache-2.0".to_owned(),
        provider: "cpu".to_owned(),
        compatibility: "compatible".to_owned(),
        last_load_ms: 0.0,
        last_inference_ms: 0.0,
        notes: "Compiled into the app for offline portrait background removal.".to_owned(),
        updated_ms: 0,
    });

    // Engine's downloadable ONNX models.
    for spec in &MODELS {
        let file = models_dir(data).join(spec.file);
        let installed = std::fs::metadata(&file).is_ok_and(|m| m.is_file() && m.len() > 0);
        let (name, category, notes) = match spec.id {
            concat_vision::ModelId::Person => (
                "RVM MobileNetV3 Matting",
                "portrait",
                "Temporal portrait segmentation with soft alpha hair edges.",
            ),
            concat_vision::ModelId::Object => (
                "IS-Net General Object",
                "background_removal",
                "Salient object cutout for products, pets, and scenes (~179 MB).",
            ),
            concat_vision::ModelId::BrushEncoder => (
                "SlimSAM Brush Encoder",
                "background_removal",
                "Image encoder for smart cutout brush selection.",
            ),
            concat_vision::ModelId::BrushDecoder => (
                "SlimSAM Brush Decoder",
                "background_removal",
                "Prompt decoder for smart cutout brush selection.",
            ),
            concat_vision::ModelId::Enhance => (
                "Real-ESRGAN Compact x4v3",
                "upscaling",
                "AI image & video super-resolution and denoising.",
            ),
        };
        records.push(AiModelRecord {
            id: format!("engine.{}", spec.id.name()),
            name: name.to_owned(),
            category: category.to_owned(),
            version: "1.0.0".to_owned(),
            source: "downloadable".to_owned(),
            path: if installed {
                file.to_string_lossy().into_owned()
            } else {
                String::new()
            },
            installed,
            enabled: installed,
            size_bytes: if installed {
                std::fs::metadata(&file).map_or(spec.bytes, |m| m.len())
            } else {
                spec.bytes
            },
            licence: spec.licence.to_owned(),
            provider: "cpu".to_owned(),
            compatibility: "compatible".to_owned(),
            last_load_ms: 0.0,
            last_inference_ms: 0.0,
            notes: notes.to_owned(),
            updated_ms: 0,
        });
    }

    // User-imported custom models.
    let models_folder = studio_root()?.join(CUSTOM_MODELS_DIR);
    for entry in load_registry()? {
        let full = models_folder.join(&entry.file_name);
        let installed = full.is_file();
        records.push(AiModelRecord {
            id: entry.id,
            name: entry.name,
            category: entry.category,
            version: entry.version,
            source: "custom".to_owned(),
            path: full.to_string_lossy().into_owned(),
            installed,
            enabled: entry.enabled && installed,
            size_bytes: std::fs::metadata(&full).map_or(entry.size_bytes, |m| m.len()),
            licence: "User-supplied".to_owned(),
            provider: entry.provider,
            compatibility: entry.compatibility,
            last_load_ms: entry.last_load_ms,
            last_inference_ms: entry.last_inference_ms,
            notes: entry.notes,
            updated_ms: entry.updated_ms,
        });
    }

    Ok(records)
}

/// Validates and imports a custom `.onnx` model file into AI Studio storage.
#[uniffi::export]
pub fn import_custom_onnx_model(
    source_path: String,
    display_name: String,
    category: String,
    version: String,
    notes: String,
) -> Result<AiModelRecord, MobileError> {
    let report = inspect::inspect_file(Path::new(&source_path)).map_err(MobileError::Failed)?;
    if report.compatibility == Compatibility::Incompatible {
        return Err(MobileError::Failed(format!(
            "Model validation failed: {}",
            report.errors.join("; ")
        )));
    }
    let clean_name = display_name.trim();
    if clean_name.is_empty() {
        return Err(MobileError::Failed("Provide a name for the model.".to_owned()));
    }
    let clean_version = if version.trim().is_empty() {
        "1.0.0".to_owned()
    } else {
        version.trim().to_owned()
    };
    let clean_category = if category.trim().is_empty() {
        "custom".to_owned()
    } else {
        category.trim().to_owned()
    };

    let stamp = now_ms();
    let id = format!("custom.{stamp}");
    let slug = concat_host::projects::folder_name(clean_name);
    let file_name = format!("{slug}-{stamp}.onnx");
    let dst = studio_root()?.join(CUSTOM_MODELS_DIR).join(&file_name);
    let part = dst.with_extension("onnx.part");
    std::fs::copy(&source_path, &part).map_err(|e| format!("could not copy model: {e}"))?;
    std::fs::rename(&part, &dst).map_err(|e| format!("could not finalize model: {e}"))?;

    let size_bytes = std::fs::metadata(&dst).map_or(report.file_bytes, |m| m.len());
    let compat = report.compatibility.as_str().to_owned();
    let summary_notes = if notes.trim().is_empty() {
        if report.warnings.is_empty() {
            format!(
                "Validated {} nodes, ~{} MB est. RAM.",
                report.node_count,
                report.estimated_ram_bytes / (1024 * 1024)
            )
        } else {
            report.warnings.join(" | ")
        }
    } else {
        notes.trim().to_owned()
    };

    let mut registry = load_registry()?;
    registry.push(StoredModel {
        id: id.clone(),
        name: clean_name.to_owned(),
        category: clean_category.clone(),
        version: clean_version.clone(),
        file_name,
        enabled: true,
        size_bytes,
        provider: "cpu".to_owned(),
        compatibility: compat.clone(),
        last_load_ms: 0.0,
        last_inference_ms: 0.0,
        notes: summary_notes.clone(),
        updated_ms: stamp,
    });
    save_registry(&registry)?;

    Ok(AiModelRecord {
        id,
        name: clean_name.to_owned(),
        category: clean_category,
        version: clean_version,
        source: "custom".to_owned(),
        path: dst.to_string_lossy().into_owned(),
        installed: true,
        enabled: true,
        size_bytes,
        licence: "User-supplied".to_owned(),
        provider: "cpu".to_owned(),
        compatibility: compat,
        last_load_ms: 0.0,
        last_inference_ms: 0.0,
        notes: summary_notes,
        updated_ms: stamp,
    })
}

/// Enables/disables a custom model or updates its version/provider preference.
#[uniffi::export]
pub fn update_custom_model(
    id: String,
    enabled: bool,
    version: String,
    provider: String,
) -> Result<(), MobileError> {
    let mut registry = load_registry()?;
    let entry = registry
        .iter_mut()
        .find(|m| m.id == id)
        .ok_or_else(|| MobileError::Failed("Custom model not found.".to_owned()))?;
    entry.enabled = enabled;
    if !version.trim().is_empty() {
        entry.version = version.trim().to_owned();
    }
    entry.provider = Provider::parse(&provider).as_str().to_owned();
    entry.updated_ms = now_ms();
    save_registry(&registry)
}

/// Deletes a custom imported model from disk and unregisters it.
#[uniffi::export]
pub fn delete_custom_model(id: String) -> Result<(), MobileError> {
    let mut registry = load_registry()?;
    let Some(pos) = registry.iter().position(|m| m.id == id) else {
        return Err(MobileError::Failed("Custom model not found.".to_owned()));
    };
    let removed = registry.remove(pos);
    let file = studio_root()?.join(CUSTOM_MODELS_DIR).join(&removed.file_name);
    if file.is_file() {
        let _ = std::fs::remove_file(file);
    }
    save_registry(&registry)
}

/// Runs a real ONNX Runtime load + dummy forward-pass test on `path` using the
/// requested execution provider (`"cpu"`, `"xnnpack"`, `"nnapi"`). Unloads
/// cached AI sessions first to protect 6 GB RAM phones and drops the test
/// session immediately afterward.
#[uniffi::export]
pub fn test_onnx_model(
    path: String,
    model_id: String,
    provider: String,
) -> Result<OnnxTestResultView, MobileError> {
    // Never keep multiple heavy models loaded simultaneously.
    unload_ai_models();
    let ep = Provider::parse(&provider);
    let result = runtime::Model::smoke_test(Path::new(&path), ep).map_err(MobileError::Failed)?;

    if model_id.starts_with("custom.")
        && let Ok(mut registry) = load_registry()
        && let Some(entry) = registry.iter_mut().find(|m| m.id == model_id)
    {
        entry.provider = ep.as_str().to_owned();
        entry.last_load_ms = result.load_ms;
        entry.last_inference_ms = result.inference_ms;
        entry.notes = format!(
            "Tested OK ({}) · load {:.0}ms · infer {:.0}ms",
            result.provider_used, result.load_ms, result.inference_ms
        );
        entry.updated_ms = now_ms();
        let _ = save_registry(&registry);
    }

    Ok(OnnxTestResultView {
        provider_requested: result.provider_requested,
        provider_used: result.provider_used,
        load_ms: result.load_ms,
        inference_ms: result.inference_ms,
        outputs: result.outputs,
        note: result.note,
    })
}

/// Releases all cached AI sessions (cutout, brush, super-resolution) and trims
/// monitor frame buffers to recover memory immediately.
#[uniffi::export]
pub fn unload_ai_models() {
    if let Ok(c) = crate::cutout::cutouts() {
        c.unload();
    }
    if let Ok(b) = crate::cutout::brushes() {
        b.unload();
    }
    if let Ok(e) = crate::enhance::enhancers() {
        e.unload();
    }
    crate::trim_memory();
}

/// Returns disk storage used by built-in downloaded models vs custom models.
#[uniffi::export]
pub fn ai_storage_summary() -> Result<AiStorageSummary, MobileError> {
    let data = &context()?.dirs.data;
    let builtin_bytes = dir_bytes(&models_dir(data));
    let custom_dir = studio_root()?.join(CUSTOM_MODELS_DIR);
    let custom_bytes = dir_bytes(&custom_dir);
    let custom_count = load_registry()?.len() as u32;
    Ok(AiStorageSummary {
        builtin_bytes,
        custom_bytes,
        total_bytes: builtin_bytes.saturating_add(custom_bytes),
        custom_count,
    })
}

fn dir_bytes(dir: &Path) -> u64 {
    std::fs::read_dir(dir)
        .map(|entries| {
            entries
                .filter_map(Result::ok)
                .map(|entry| match entry.file_type() {
                    Ok(ft) if ft.is_dir() => dir_bytes(&entry.path()),
                    Ok(_) => entry.metadata().map_or(0, |m| m.len()),
                    Err(_) => 0,
                })
                .sum()
        })
        .unwrap_or(0)
}
