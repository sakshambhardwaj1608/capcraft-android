// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! One ONNX model, loaded and ready to run.
//!
//! A thin coat over ONNX Runtime: a session with the platform's
//! accelerator registered ahead of the CPU - CoreML on Apple, DirectML on
//! Windows, NNAPI on Android - and one call that takes named `f32`
//! tensors and gives named `f32` tensors back. Every model this crate
//! runs is a picture in and a picture out, so that is all the surface it
//! needs; what each model's tensors mean lives beside the model.

use ort::session::Session;
use ort::value::Tensor;

/// A tensor by name: its dimensions and its values, row-major.
pub struct Input<'a> {
    /// The graph's input name.
    pub name: &'a str,
    /// The tensor's shape.
    pub dims: Vec<usize>,
    /// The values, `dims` product of them.
    pub data: Data,
}

/// A tensor's values. Pictures and probabilities are `f32`; the brush
/// model's point labels are `i64`.
pub enum Data {
    /// Floating point values.
    F32(Vec<f32>),
    /// Integer values.
    I64(Vec<i64>),
}

impl From<Vec<f32>> for Data {
    fn from(values: Vec<f32>) -> Data {
        Data::F32(values)
    }
}

impl From<Vec<i64>> for Data {
    fn from(values: Vec<i64>) -> Data {
        Data::I64(values)
    }
}

/// An `f32` tensor a model answered with.
#[derive(Clone, Debug)]
pub struct Output {
    /// The tensor's shape.
    pub dims: Vec<usize>,
    /// The values, row-major.
    pub data: Vec<f32>,
}

/// Makes ONNX Runtime ready for a first session, or says why it cannot
/// run here. Every session goes through here first, Chatterbox's too, and
/// so does every model download: a gigabyte fetched for a runtime that
/// cannot run it is a gigabyte wasted.
///
/// Only an Intel Mac has anything to do. Its runtime is loaded now rather
/// than at launch (see [`crate::onnx`]), and not at all on a macOS older
/// than the one it is built for, where loading it is what closed the app.
/// The answer is kept: neither changes while the process runs.
pub fn ready() -> Result<(), String> {
    #[cfg(all(target_os = "macos", target_arch = "x86_64"))]
    {
        static LOADED: std::sync::OnceLock<Result<(), String>> = std::sync::OnceLock::new();
        LOADED
            .get_or_init(|| {
                if let Some(why) = crate::onnx::unavailable() {
                    return Err(why.to_string());
                }
                let library = crate::onnx::library();
                // `commit` is false when an environment is already set,
                // which is nothing to report: the library is loaded.
                let _ = ort::init_from(&library)
                    .map_err(|error| format!("could not load ONNX Runtime: {error}"))?
                    .commit();
                Ok(())
            })
            .clone()
    }
    #[cfg(not(all(target_os = "macos", target_arch = "x86_64")))]
    Ok(())
}

/// Execution provider requested for an ONNX session.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Provider {
    /// Multi-threaded ONNX Runtime CPU provider (safe default on Android).
    Cpu,
    /// XNNPACK execution provider when compiled into the runtime; falls back to CPU.
    Xnnpack,
    /// Android NNAPI execution provider (opt-in compatibility testing only; deprecated on Android 15).
    Nnapi,
}

impl Provider {
    /// Parse a provider name from UI/settings.
    pub fn parse(name: &str) -> Self {
        match name.to_ascii_lowercase().as_str() {
            "xnnpack" => Provider::Xnnpack,
            "nnapi" => Provider::Nnapi,
            _ => Provider::Cpu,
        }
    }

    /// Canonical lowercase name.
    pub fn as_str(self) -> &'static str {
        match self {
            Provider::Cpu => "cpu",
            Provider::Xnnpack => "xnnpack",
            Provider::Nnapi => "nnapi",
        }
    }
}

/// Result of running a real load + dummy inference test on a model.
#[derive(Clone, Debug)]
pub struct TestResult {
    /// Requested provider.
    pub provider_requested: String,
    /// Provider actually registered without error (falls back to `"cpu"` when unavailable).
    pub provider_used: String,
    /// Time to build the ONNX Runtime session, in milliseconds.
    pub load_ms: f64,
    /// Time to execute one dummy forward pass, in milliseconds.
    pub inference_ms: f64,
    /// Output tensor summaries (`name: dtype [shape]`).
    pub outputs: Vec<String>,
    /// Optional note explaining fallbacks or dynamic-shape clamping.
    pub note: String,
}

/// A loaded model.
pub struct Model {
    session: Session,
}

impl Model {
    /// Loads a model from its bytes.
    pub fn from_bytes(bytes: &[u8]) -> Result<Model, String> {
        Model::build(bytes, &[], accelerators())
    }

    /// Loads a model from a file using the requested execution provider.
    ///
    /// If XNNPACK or NNAPI is unavailable on this build/device, falls back
    /// cleanly to multi-threaded CPU and reports which provider was used.
    pub fn from_file_with_provider(
        path: &std::path::Path,
        provider: Provider,
    ) -> Result<(Model, &'static str, String), String> {
        let bytes = std::fs::read(path)
            .map_err(|error| format!("could not read {}: {error}", path.display()))?;
        let (providers, used, note) = match provider {
            Provider::Cpu => (
                vec![ort::ep::CPU::default().build()],
                "cpu",
                "Using multi-threaded ONNX Runtime CPU provider.".to_owned(),
            ),
            Provider::Xnnpack => {
                #[cfg(feature = "xnnpack")]
                {
                    (
                        vec![
                            ort::ep::XNNPACK::default().build(),
                            ort::ep::CPU::default().build(),
                        ],
                        "xnnpack+cpu",
                        "XNNPACK requested with multi-threaded CPU fallback for unsupported ops."
                            .to_owned(),
                    )
                }
                #[cfg(not(feature = "xnnpack"))]
                {
                    (
                        vec![ort::ep::CPU::default().build()],
                        "cpu",
                        "XNNPACK EP is not compiled in this runtime build; using multi-threaded CPU."
                            .to_owned(),
                    )
                }
            }
            Provider::Nnapi => {
                #[cfg(target_os = "android")]
                {
                    (
                        vec![
                            ort::ep::NNAPI::default().build(),
                            ort::ep::CPU::default().build(),
                        ],
                        "nnapi+cpu",
                        "NNAPI test mode enabled (deprecated on Android 15; CPU fallback active)."
                            .to_owned(),
                    )
                }
                #[cfg(not(target_os = "android"))]
                {
                    (
                        vec![ort::ep::CPU::default().build()],
                        "cpu",
                        "NNAPI is Android-only; ran with multi-threaded CPU provider.".to_owned(),
                    )
                }
            }
        };
        let model = Model::build(&bytes, &[], providers)?;
        Ok((model, used, note))
    }

    /// Runs a real load + zero-filled forward pass using inspected input descriptors.
    pub fn smoke_test(path: &std::path::Path, provider: Provider) -> Result<TestResult, String> {
        let report = crate::inspect::inspect_file(path)?;
        if report.compatibility == crate::inspect::Compatibility::Incompatible {
            return Err(report.errors.join("; "));
        }
        let load_start = std::time::Instant::now();
        let (mut model, used, mut note) = Model::from_file_with_provider(path, provider)?;
        let load_ms = load_start.elapsed().as_secs_f64() * 1000.0;

        let mut fed: Vec<(
            std::borrow::Cow<'static, str>,
            ort::session::SessionInputValue<'_>,
        )> = Vec::with_capacity(report.inputs.len());
        let mut clamped_dynamic = false;
        for info in &report.inputs {
            let is_rvm_state = matches!(info.name.as_str(), "r1i" | "r2i" | "r3i" | "r4i");
            let dims: Vec<usize> = info
                .dims
                .iter()
                .enumerate()
                .map(|(i, d)| match d {
                    crate::inspect::Dim::Fixed(n) => (*n).max(1) as usize,
                    crate::inspect::Dim::Dynamic(_) => {
                        clamped_dynamic = true;
                        if is_rvm_state {
                            1
                        } else if i == 0 {
                            1
                        } else if i == 1 && info.dims.len() == 4 {
                            3
                        } else if info.dims.len() == 4 {
                            256
                        } else {
                            1
                        }
                    }
                })
                .collect();
            let elems = dims
                .iter()
                .try_fold(1usize, |acc, &d| acc.checked_mul(d))
                .ok_or_else(|| format!("input '{}' tensor size overflow", info.name))?;
            if elems > 64 * 1024 * 1024 {
                return Err(format!(
                    "input '{}' ({elems} elements) is too large for a safe dummy test",
                    info.name
                ));
            }
            let f32_fill = if info.name == "downsample_ratio" { 1.0f32 } else { 0.0f32 };
            let value: ort::session::SessionInputValue<'_> = match info.dtype_code {
                1 => Tensor::from_array((dims, vec![f32_fill; elems]))
                    .map_err(|e| format!("input {}: {e}", info.name))?
                    .into(),
                7 => Tensor::from_array((dims, vec![0i64; elems]))
                    .map_err(|e| format!("input {}: {e}", info.name))?
                    .into(),
                6 => Tensor::from_array((dims, vec![0i32; elems]))
                    .map_err(|e| format!("input {}: {e}", info.name))?
                    .into(),
                2 => Tensor::from_array((dims, vec![0u8; elems]))
                    .map_err(|e| format!("input {}: {e}", info.name))?
                    .into(),
                3 => Tensor::from_array((dims, vec![0i8; elems]))
                    .map_err(|e| format!("input {}: {e}", info.name))?
                    .into(),
                9 => Tensor::from_array((dims, vec![false; elems]))
                    .map_err(|e| format!("input {}: {e}", info.name))?
                    .into(),
                other => {
                    return Err(format!(
                        "input '{}' dtype {} (code {other}) is not yet supported by automated smoke test",
                        info.name, info.dtype
                    ));
                }
            };
            fed.push((info.name.clone().into(), value));
        }

        if clamped_dynamic {
            note.push_str(" Dynamic dims clamped to safe mobile test shape.");
        }

        let infer_start = std::time::Instant::now();
        let outputs = model
            .session
            .run(fed)
            .map_err(|e| format!("inference test failed: {e}"))?;
        let inference_ms = infer_start.elapsed().as_secs_f64() * 1000.0;

        let output_summaries = outputs
            .iter()
            .map(|(name, value)| format!("{name}: {}", value.dtype()))
            .collect();

        // Session drops here, freeing memory immediately.
        Ok(TestResult {
            provider_requested: provider.as_str().to_owned(),
            provider_used: used.to_owned(),
            load_ms,
            inference_ms,
            outputs: output_summaries,
            note,
        })
    }

    /// Loads a model whose input is always one size: its free dimensions
    /// fixed by name, and on Apple's machines CoreML asked for Apple's
    /// newer MLProgram format with the shape known up front, which is what
    /// lets it put the whole network on the GPU. Without that it took only
    /// what its older format could, and gave the rest to the CPU: Enhance
    /// ran at 27 seconds a 1080p frame through it, and 1.8 like this.
    pub fn from_file_fixed(path: &std::path::Path, dims: &[(&str, i64)]) -> Result<Model, String> {
        let bytes = std::fs::read(path)
            .map_err(|error| format!("could not read {}: {error}", path.display()))?;
        Model::build(&bytes, dims, fixed_accelerators())
    }

    fn build(
        bytes: &[u8],
        dims: &[(&str, i64)],
        providers: Vec<ort::ep::ExecutionProviderDispatch>,
    ) -> Result<Model, String> {
        ready()?;
        let mut builder = Session::builder().map_err(|error| format!("onnx runtime: {error}"))?;
        for (name, size) in dims {
            builder = builder
                .with_dimension_override(*name, *size)
                .map_err(|error| format!("onnx runtime: {error}"))?;
        }
        builder = builder
            .with_execution_providers(providers)
            .map_err(|error| format!("onnx runtime: {error}"))?;
        // Every core on one frame at a time: the models are convolutional
        // and a frame fills a machine on its own.
        let threads = std::thread::available_parallelism()
            .map(|count| count.get())
            .unwrap_or(1)
            .clamp(1, 8);
        builder = builder
            .with_intra_threads(threads)
            .map_err(|error| format!("onnx runtime: {error}"))?;
        let session = builder
            .commit_from_memory(bytes)
            .map_err(|error| format!("cutout model: {error}"))?;
        Ok(Model { session })
    }

    /// Loads a model from a file.
    pub fn from_file(path: &std::path::Path) -> Result<Model, String> {
        let bytes = std::fs::read(path)
            .map_err(|error| format!("could not read {}: {error}", path.display()))?;
        Model::from_bytes(&bytes)
    }

    /// Runs the model on `inputs` and returns the named outputs, in the
    /// order asked for.
    pub fn run(&mut self, inputs: Vec<Input<'_>>, outputs: &[&str]) -> Result<Vec<Output>, String> {
        let mut fed: Vec<(
            std::borrow::Cow<'static, str>,
            ort::session::SessionInputValue<'_>,
        )> = Vec::with_capacity(inputs.len());
        for input in inputs {
            let value: ort::session::SessionInputValue<'_> = match input.data {
                Data::F32(data) => Tensor::from_array((input.dims, data))
                    .map_err(|error| format!("cutout input {}: {error}", input.name))?
                    .into(),
                Data::I64(data) => Tensor::from_array((input.dims, data))
                    .map_err(|error| format!("cutout input {}: {error}", input.name))?
                    .into(),
            };
            fed.push((input.name.to_owned().into(), value));
        }
        let answered = self
            .session
            .run(fed)
            .map_err(|error| format!("cutout: {error}"))?;
        outputs
            .iter()
            .map(|name| {
                let value = answered
                    .get(*name)
                    .ok_or_else(|| format!("cutout: the model has no output {name:?}"))?;
                let (shape, data) = value
                    .try_extract_tensor::<f32>()
                    .map_err(|error| format!("cutout output {name}: {error}"))?;
                Ok(Output {
                    dims: shape.iter().map(|&d| d.max(0) as usize).collect(),
                    data: data.to_vec(),
                })
            })
            .collect()
    }
}

/// The platform's accelerators, ahead of the CPU. A provider the machine
/// cannot supply is skipped, not an error, so the same build runs on a
/// box without one.
fn accelerators() -> Vec<ort::ep::ExecutionProviderDispatch> {
    platform_accelerator()
        .into_iter()
        .chain(std::iter::once(ort::ep::CPU::default().build()))
        .collect()
}

#[cfg(target_vendor = "apple")]
fn platform_accelerator() -> Option<ort::ep::ExecutionProviderDispatch> {
    Some(ort::ep::CoreML::default().build())
}

/// [`accelerators`] for a model of one fixed shape; see
/// [`Model::from_file_fixed`]. The GPU rather than the Neural Engine:
/// measured on an M5, CoreML ran Enhance's network four times faster on
/// the GPU than on the Neural Engine with the CPU.
fn fixed_accelerators() -> Vec<ort::ep::ExecutionProviderDispatch> {
    #[cfg(target_vendor = "apple")]
    {
        use ort::ep::coreml::{ComputeUnits, ModelFormat, SpecializationStrategy};
        vec![
            ort::ep::CoreML::default()
                .with_model_format(ModelFormat::MLProgram)
                .with_static_input_shapes(true)
                .with_specialization_strategy(SpecializationStrategy::FastPrediction)
                .with_compute_units(ComputeUnits::CPUAndGPU)
                .build(),
            ort::ep::CPU::default().build(),
        ]
    }
    #[cfg(not(target_vendor = "apple"))]
    {
        accelerators()
    }
}

#[cfg(target_os = "android")]
fn platform_accelerator() -> Option<ort::ep::ExecutionProviderDispatch> {
    // None: NNAPI (deprecated since Android 15) put the models on its own
    // CPU fallback, nnapi-reference, which runs on one thread with no vector
    // code - on a Galaxy S25 Ultra a frame took seconds, and asking NNAPI to
    // leave its CPU out did not keep the work off it. ONNX Runtime's own
    // CPU provider runs on every core.
    None
}

// Not DirectML on Windows: the bundle ships Microsoft's CPU build of the
// runtime, which has no DirectML, and asking it for one crashed the second
// session a process opened - an object cutout after a person one (#399).
#[cfg(not(any(target_vendor = "apple", target_os = "android")))]
fn platform_accelerator() -> Option<ort::ep::ExecutionProviderDispatch> {
    None
}
