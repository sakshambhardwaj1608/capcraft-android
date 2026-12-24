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

/// Result of running a custom `.onnx` model on a real photo frame.
#[derive(Debug, Clone, uniffi::Record)]
pub struct CustomOnnxRunResult {
    /// Written PNG file path.
    pub output_path: String,
    /// Output image width in pixels.
    pub width: u32,
    /// Output image height in pixels.
    pub height: u32,
    /// Mode used (`"enhance"` or `"cutout"`).
    pub mode_used: String,
    /// Actual execution provider used.
    pub provider_used: String,
    /// Model load time in ms.
    pub load_ms: f64,
    /// Inference execution time in ms.
    pub inference_ms: f64,
}

/// Executes a validated custom single-input/single-output `.onnx` model on a
/// photo offline (`mode`: `"auto"`, `"enhance"`, or `"cutout"`), saving an
/// atomic PNG to `output_path`. Unloads all cached AI sessions before loading
/// and drops this session immediately after inference to protect 6 GB RAM.
#[uniffi::export]
pub fn run_custom_onnx_on_image(
    model_path: String,
    model_id: String,
    image_path: String,
    output_path: String,
    provider: String,
    mode: String,
) -> Result<CustomOnnxRunResult, MobileError> {
    unload_ai_models();

    // Built-in engine models have specialized multi-input/recurrent or tiled pipelines;
    // route them to their real native concat_vision runners instead of the generic 1-input runner.
    match model_id.as_str() {
        "engine.slimsam-77-encoder" | "engine.slimsam-77-decoder" => {
            return Err(MobileError::Failed(
                "SlimSAM requires both Encoder and Decoder — use it inside Editor → Remove BG → Smart Brush."
                    .to_owned(),
            ));
        }
        "builtin.selfie-256" | "engine.rvm-mobilenetv3" | "engine.isnet-1024" => {
            let load_start = std::time::Instant::now();
            let seg = match model_id.as_str() {
                "builtin.selfie-256" => concat_vision::Segmenter::selfie(),
                "engine.rvm-mobilenetv3" => concat_vision::Segmenter::person(Path::new(&model_path)),
                _ => concat_vision::Segmenter::object(Path::new(&model_path)),
            }
            .map_err(MobileError::Failed)?;
            let load_ms = load_start.elapsed().as_secs_f64() * 1000.0;

            let mut frame = concat_host::media::still_at(&image_path, 0.0, 1024)
                .map_err(MobileError::Failed)?;
            let infer_start = std::time::Instant::now();
            seg.begin();
            let mask = seg.mask(&frame).map_err(MobileError::Failed)?;
            concat_vision::apply::cut(&mut frame, &mask, &concat_vision::apply::Mapping::IDENTITY);
            let inference_ms = infer_start.elapsed().as_secs_f64() * 1000.0;
            drop(seg);

            let pic = crate::Picture::of(frame);
            write_png_atomic(Path::new(&output_path), pic.width, pic.height, &pic.rgba)?;
            return Ok(CustomOnnxRunResult {
                output_path,
                width: pic.width,
                height: pic.height,
                mode_used: "cutout".to_owned(),
                provider_used: "cpu".to_owned(),
                load_ms,
                inference_ms,
            });
        }
        "engine.realesr-general-x4v3" => {
            let load_start = std::time::Instant::now();
            let enhancer = concat_vision::enhance::Enhancer::load(Path::new(&model_path))
                .map_err(MobileError::Failed)?;
            let load_ms = load_start.elapsed().as_secs_f64() * 1000.0;

            let frame = concat_host::media::still_at(&image_path, 0.0, 640)
                .map_err(MobileError::Failed)?;
            let factor = concat_vision::enhance::factor_for(frame.width(), frame.height());
            let infer_start = std::time::Instant::now();
            let enhanced = enhancer.enhance(&frame, factor).map_err(MobileError::Failed)?;
            let inference_ms = infer_start.elapsed().as_secs_f64() * 1000.0;
            drop(enhancer);

            let pic = crate::Picture::of(enhanced);
            write_png_atomic(Path::new(&output_path), pic.width, pic.height, &pic.rgba)?;
            return Ok(CustomOnnxRunResult {
                output_path,
                width: pic.width,
                height: pic.height,
                mode_used: "enhance".to_owned(),
                provider_used: "cpu".to_owned(),
                load_ms,
                inference_ms,
            });
        }
        _ => {}
    }

    let report = inspect::inspect_file(Path::new(&model_path)).map_err(MobileError::Failed)?;
    if report.compatibility == Compatibility::Incompatible {
        return Err(MobileError::Failed(report.errors.join("; ")));
    }
    let input = report
        .inputs
        .iter()
        .find(|t| t.dtype_code == 1 && t.dims.len() == 4)
        .ok_or_else(|| {
            MobileError::Failed(
                "Custom photo runner expects a 4D FLOAT32 NCHW image input tensor ([1, 3, H, W])."
                    .to_owned(),
            )
        })?;
    let output_name = report
        .outputs
        .first()
        .ok_or_else(|| MobileError::Failed("Model declares no output tensors.".to_owned()))?
        .name
        .clone();

    let (in_h, in_w) = match (input.dims.get(2), input.dims.get(3)) {
        (Some(concat_vision::inspect::Dim::Fixed(h)), Some(concat_vision::inspect::Dim::Fixed(w))) => {
            ((*h).clamp(16, 1024) as u32, (*w).clamp(16, 1024) as u32)
        }
        _ => (256u32, 256u32),
    };
    let channels = match input.dims.get(1) {
        Some(concat_vision::inspect::Dim::Fixed(c)) if *c == 3 => 3usize,
        Some(concat_vision::inspect::Dim::Fixed(c)) => {
            return Err(MobileError::Failed(format!(
                "Expected 3 RGB input channels, model requires {c}."
            )));
        }
        _ => 3usize,
    };

    // Decode photo via engine decoder and resize to exact model input size.
    let frame = concat_host::media::still_at(&image_path, 0.0, in_w.max(in_h).max(256))
        .map_err(MobileError::Failed)?;
    let pic = crate::Picture::of(frame);
    let resized = resize_rgba(&pic.rgba, pic.width, pic.height, in_w, in_h);

    let plane = (in_w as usize) * (in_h as usize);
    let mut nchw = vec![0.0f32; channels * plane];
    for i in 0..plane {
        let p = i * 4;
        nchw[i] = f32::from(resized[p]) / 255.0;
        nchw[plane + i] = f32::from(resized[p + 1]) / 255.0;
        nchw[2 * plane + i] = f32::from(resized[p + 2]) / 255.0;
    }

    let ep = Provider::parse(&provider);
    let load_start = std::time::Instant::now();
    let (mut model, used, _) = runtime::Model::from_file_with_provider(Path::new(&model_path), ep)
        .map_err(MobileError::Failed)?;
    let load_ms = load_start.elapsed().as_secs_f64() * 1000.0;

    let infer_start = std::time::Instant::now();
    let out_vec = model
        .run(
            vec![runtime::Input {
                name: &input.name,
                dims: vec![1, channels, in_h as usize, in_w as usize],
                data: runtime::Data::F32(nchw),
            }],
            &[&output_name],
        )
        .map_err(MobileError::Failed)?;
    let inference_ms = infer_start.elapsed().as_secs_f64() * 1000.0;
    drop(model); // Immediately release session RAM.

    let out = out_vec
        .into_iter()
        .next()
        .ok_or_else(|| MobileError::Failed("Model produced no output tensor.".to_owned()))?;
    let (out_c, out_h, out_w) = match out.dims.as_slice() {
        [1, c, h, w] => (*c, *h, *w),
        [1, h, w] => (1, *h, *w),
        [c, h, w] if *c == 1 || *c == 3 => (*c, *h, *w),
        other => {
            return Err(MobileError::Failed(format!(
                "Unsupported output tensor shape {other:?}; expected [1,1,H,W] or [1,3,H,W]."
            )));
        }
    };
    if out_h == 0 || out_w == 0 || out_h > 4096 || out_w > 4096 {
        return Err(MobileError::Failed(format!(
            "Output spatial dimensions {out_w}x{out_h} are outside safe mobile limits."
        )));
    }

    let req_mode = mode.to_ascii_lowercase();
    let is_mask = req_mode == "cutout" || (req_mode == "auto" && out_c == 1);
    let mode_used = if is_mask { "cutout" } else { "enhance" };
    let out_plane = out_h * out_w;

    let mut rgba_out = vec![255u8; out_plane * 4];
    if is_mask {
        let base = if out_w as u32 == in_w && out_h as u32 == in_h {
            resized
        } else {
            resize_rgba(&pic.rgba, pic.width, pic.height, out_w as u32, out_h as u32)
        };
        let min_v = out.data.iter().copied().fold(f32::INFINITY, f32::min);
        let max_v = out.data.iter().copied().fold(f32::NEG_INFINITY, f32::max);
        let needs_sigmoid = min_v < -0.05 || max_v > 1.05;
        for i in 0..out_plane {
            let raw = *out.data.get(i).unwrap_or(&0.0);
            let alpha = if needs_sigmoid {
                1.0 / (1.0 + (-raw).exp())
            } else {
                raw
            }
            .clamp(0.0, 1.0);
            let p = i * 4;
            rgba_out[p] = base[p];
            rgba_out[p + 1] = base[p + 1];
            rgba_out[p + 2] = base[p + 2];
            rgba_out[p + 3] = (alpha * 255.0).round() as u8;
        }
    } else if out_c >= 3 {
        let min_v = out.data.iter().copied().fold(f32::INFINITY, f32::min);
        let signed = min_v < -0.05;
        for i in 0..out_plane {
            let r = *out.data.get(i).unwrap_or(&0.0);
            let g = *out.data.get(out_plane + i).unwrap_or(&0.0);
            let b = *out.data.get(2 * out_plane + i).unwrap_or(&0.0);
            let norm = |v: f32| {
                let s = if signed { (v + 1.0) * 0.5 } else { v };
                (s.clamp(0.0, 1.0) * 255.0).round() as u8
            };
            let p = i * 4;
            rgba_out[p] = norm(r);
            rgba_out[p + 1] = norm(g);
            rgba_out[p + 2] = norm(b);
            rgba_out[p + 3] = 255;
        }
    } else {
        return Err(MobileError::Failed(
            "Model returned 1 channel; choose 'cutout' mode for mask models.".to_owned(),
        ));
    }

    write_png_atomic(Path::new(&output_path), out_w as u32, out_h as u32, &rgba_out)?;

    if model_id.starts_with("custom.")
        && let Ok(mut registry) = load_registry()
        && let Some(entry) = registry.iter_mut().find(|m| m.id == model_id)
    {
        entry.last_load_ms = load_ms;
        entry.last_inference_ms = inference_ms;
        entry.provider = ep.as_str().to_owned();
        entry.updated_ms = now_ms();
        let _ = save_registry(&registry);
    }

    Ok(CustomOnnxRunResult {
        output_path,
        width: out_w as u32,
        height: out_h as u32,
        mode_used: mode_used.to_owned(),
        provider_used: used.to_owned(),
        load_ms,
        inference_ms,
    })
}

fn resize_rgba(src: &[u8], sw: u32, sh: u32, dw: u32, dh: u32) -> Vec<u8> {
    if sw == dw && sh == dh && src.len() >= (sw as usize) * (sh as usize) * 4 {
        return src[..(sw as usize) * (sh as usize) * 4].to_vec();
    }
    let mut dst = vec![0u8; (dw as usize) * (dh as usize) * 4];
    if sw == 0 || sh == 0 || dw == 0 || dh == 0 {
        return dst;
    }
    let sx_scale = sw as f32 / dw as f32;
    let sy_scale = sh as f32 / dh as f32;
    for y in 0..dh {
        let fy = ((y as f32 + 0.5) * sy_scale - 0.5).clamp(0.0, (sh - 1) as f32);
        let y0 = fy.floor() as usize;
        let y1 = (y0 + 1).min(sh as usize - 1);
        let wy = fy - y0 as f32;
        for x in 0..dw {
            let fx = ((x as f32 + 0.5) * sx_scale - 0.5).clamp(0.0, (sw - 1) as f32);
            let x0 = fx.floor() as usize;
            let x1 = (x0 + 1).min(sw as usize - 1);
            let wx = fx - x0 as f32;
            let di = ((y * dw + x) as usize) * 4;
            for c in 0..4 {
                let p00 = f32::from(*src.get((y0 * sw as usize + x0) * 4 + c).unwrap_or(&0));
                let p10 = f32::from(*src.get((y0 * sw as usize + x1) * 4 + c).unwrap_or(&0));
                let p01 = f32::from(*src.get((y1 * sw as usize + x0) * 4 + c).unwrap_or(&0));
                let p11 = f32::from(*src.get((y1 * sw as usize + x1) * 4 + c).unwrap_or(&0));
                let top = p00 + (p10 - p00) * wx;
                let bot = p01 + (p11 - p01) * wx;
                dst[di + c] = (top + (bot - top) * wy).round().clamp(0.0, 255.0) as u8;
            }
        }
    }
    dst
}

fn write_png_atomic(path: &Path, width: u32, height: u32, rgba: &[u8]) -> Result<(), MobileError> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).map_err(|e| format!("could not create output dir: {e}"))?;
    }
    let part = path.with_extension("png.part");
    let file =
        std::fs::File::create(&part).map_err(|e| format!("could not create {}: {e}", part.display()))?;
    let mut encoder = png::Encoder::new(std::io::BufWriter::new(file), width, height);
    encoder.set_color(png::ColorType::Rgba);
    encoder.set_depth(png::BitDepth::Eight);
    let mut writer = encoder
        .write_header()
        .map_err(|e| format!("could not write PNG header: {e}"))?;
    writer
        .write_image_data(rgba)
        .map_err(|e| format!("could not encode PNG pixels: {e}"))?;
    drop(writer);
    std::fs::rename(&part, path).map_err(|e| format!("could not save PNG: {e}"))?;
    Ok(())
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

static MODEL_DOWNLOAD_CANCEL: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

/// Progress callback for in-app engine ONNX model downloads from Hugging Face / upstream mirrors.
#[uniffi::export(with_foreign)]
pub trait ModelDownloadListener: Send + Sync {
    /// Called with fraction `0.0..=1.0` as bytes arrive.
    fn on_progress(&self, fraction: f32);
}

/// Downloads one built-in on-demand engine model into `<app data>/cutout-models/` with
/// resumable `.part` staging, `hf-mirror.com`/upstream fallback, and strict SHA-256 verification.
#[uniffi::export]
pub fn download_engine_model(
    id: String,
    listener: std::sync::Arc<dyn ModelDownloadListener>,
) -> Result<String, MobileError> {
    use std::sync::atomic::Ordering;

    let raw_name = id.strip_prefix("engine.").unwrap_or(id.as_str());
    let spec = MODELS
        .iter()
        .find(|m| m.id.name() == raw_name || m.file == raw_name)
        .ok_or_else(|| MobileError::Failed(format!("Unknown downloadable engine model: {id}")))?;

    let dir = models_dir(&context()?.dirs.data);
    std::fs::create_dir_all(&dir)
        .map_err(|e| MobileError::Failed(format!("Could not create model dir: {e}")))?;
    let dest = dir.join(spec.file);
    let partial = dir.join(format!("{}.part", spec.file));

    MODEL_DOWNLOAD_CANCEL.store(false, Ordering::Relaxed);
    concat_host::models::fetch(
        spec.file,
        spec.upstream,
        &partial,
        spec.bytes,
        spec.sha256,
        &MODEL_DOWNLOAD_CANCEL,
        "Download cancelled.",
        &mut |received, total| {
            let denom = total.max(spec.bytes).max(1) as f32;
            listener.on_progress((received as f32 / denom).clamp(0.0, 1.0));
        },
    )
    .map_err(MobileError::Failed)?;

    std::fs::rename(&partial, &dest).map_err(|e| {
        let _ = std::fs::remove_file(&partial);
        MobileError::Failed(format!("Could not finalize downloaded model: {e}"))
    })?;
    listener.on_progress(1.0);
    Ok(dest.to_string_lossy().into_owned())
}

/// Cancels any active in-app engine model download (partial file kept for HTTP Range resume).
#[uniffi::export]
pub fn cancel_engine_model_download() {
    MODEL_DOWNLOAD_CANCEL.store(true, std::sync::atomic::Ordering::Relaxed);
}

/// Deletes a downloaded on-demand engine model from `<app data>/cutout-models/` to free storage.
#[uniffi::export]
pub fn delete_engine_model(id: String) -> Result<(), MobileError> {
    let raw_name = id.strip_prefix("engine.").unwrap_or(id.as_str());
    let spec = MODELS
        .iter()
        .find(|m| m.id.name() == raw_name || m.file == raw_name)
        .ok_or_else(|| MobileError::Failed(format!("Unknown downloadable engine model: {id}")))?;

    unload_ai_models();
    let dir = models_dir(&context()?.dirs.data);
    let dest = dir.join(spec.file);
    let partial = dir.join(format!("{}.part", spec.file));
    if dest.exists() {
        std::fs::remove_file(&dest)
            .map_err(|e| MobileError::Failed(format!("Could not remove model file: {e}")))?;
    }
    if partial.exists() {
        let _ = std::fs::remove_file(&partial);
    }
    Ok(())
}

