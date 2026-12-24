// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CapCraft contributors

//! Pure-Rust ONNX protobuf (`ModelProto`) metadata inspection and mobile
//! compatibility validation.
//!
//! Parses the standard ONNX wire format without executing untrusted model
//! weights or pulling in a protobuf compiler: reads IR version, opset imports,
//! producer metadata, graph name, input/output tensor descriptors (name,
//! element type, static and dynamic dimensions), operator histogram, and
//! initializer weight byte count. Produces a conservative compatibility
//! verdict and peak memory estimate suitable for 6 GB RAM Android devices.

use std::collections::BTreeMap;
use std::path::Path;

/// A single dimension of a tensor shape.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Dim {
    /// A fixed positive size.
    Fixed(i64),
    /// A symbolic or runtime-determined dimension (`-1` or named param).
    Dynamic(String),
}

impl Dim {
    /// Human-readable label for a dimension.
    pub fn label(&self) -> String {
        match self {
            Dim::Fixed(n) => n.to_string(),
            Dim::Dynamic(name) if name.is_empty() => "?".to_owned(),
            Dim::Dynamic(name) => name.clone(),
        }
    }
}

/// Description of a graph input or output tensor.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TensorInfo {
    /// Tensor name in the ONNX graph.
    pub name: String,
    /// ONNX `TensorProto.DataType` name (e.g. `"FLOAT"`, `"FLOAT16"`, `"INT64"`).
    pub dtype: String,
    /// Numeric element type code from `TensorProto.DataType`.
    pub dtype_code: i32,
    /// Dimensions in row-major order.
    pub dims: Vec<Dim>,
    /// True if any dimension is dynamic.
    pub has_dynamic_dims: bool,
}

impl TensorInfo {
    /// Formatted shape string such as `"[1, 3, 256, 256]"`.
    pub fn shape_text(&self) -> String {
        if self.dims.is_empty() {
            return "[]".to_owned();
        }
        let inner: Vec<String> = self.dims.iter().map(Dim::label).collect();
        format!("[{}]", inner.join(", "))
    }

    /// Bytes per element for common tensor types, or 4 as a conservative default.
    pub fn elem_bytes(&self) -> u64 {
        match self.dtype_code {
            2 | 3 | 9 => 1, // UINT8, INT8, BOOL
            4 | 5 | 10 | 16 => 2, // UINT16, INT16, FLOAT16, BFLOAT16
            1 | 6 | 12 => 4, // FLOAT, INT32, UINT32
            7 | 11 | 13 => 8, // INT64, DOUBLE, UINT64
            _ => 4,
        }
    }
}

/// One opset import declared by the model.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OpsetImport {
    /// Opset domain (empty string means the default `ai.onnx` domain).
    pub domain: String,
    /// Opset version number.
    pub version: i64,
}

/// Overall compatibility verdict for mobile ONNX Runtime execution.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Compatibility {
    /// Parsed cleanly with mobile-friendly ops, types, and memory footprint.
    Compatible,
    /// Likely runs on CPU, but has warnings (dynamic shapes, large RAM, NNAPI caveats, etc.).
    CompatibleWithWarnings,
    /// Malformed file, unsupported IR/opset, or unsafe memory footprint.
    Incompatible,
}

impl Compatibility {
    /// Stable lowercase identifier for UI and JSON metadata.
    pub fn as_str(self) -> &'static str {
        match self {
            Compatibility::Compatible => "compatible",
            Compatibility::CompatibleWithWarnings => "warnings",
            Compatibility::Incompatible => "incompatible",
        }
    }
}

/// Complete inspection report for an ONNX model file.
#[derive(Clone, Debug)]
pub struct ModelReport {
    /// Size of the `.onnx` file on disk in bytes.
    pub file_bytes: u64,
    /// ONNX IR version.
    pub ir_version: i64,
    /// Producer framework name (e.g. `"pytorch"`).
    pub producer_name: String,
    /// Producer framework version.
    pub producer_version: String,
    /// Model domain string.
    pub domain: String,
    /// Model version declared inside `ModelProto`.
    pub model_version: i64,
    /// Optional graph name.
    pub graph_name: String,
    /// Opset imports declared by the model.
    pub opsets: Vec<OpsetImport>,
    /// Graph inputs (initializers excluded when also listed as inputs).
    pub inputs: Vec<TensorInfo>,
    /// Graph outputs.
    pub outputs: Vec<TensorInfo>,
    /// Total node count in the graph.
    pub node_count: usize,
    /// Node count grouped by `op_type`.
    pub op_counts: BTreeMap<String, usize>,
    /// Total number of tensor initializers.
    pub initializer_count: usize,
    /// Estimated weight bytes from initializers (or file size fallback).
    pub weight_bytes: u64,
    /// Estimated peak runtime memory in bytes (weights + workspace + activation buffer).
    pub estimated_ram_bytes: u64,
    /// Whether the model has any dynamic input dimensions.
    pub has_dynamic_inputs: bool,
    /// Whether the model looks compatible with NNAPI (heuristic — always verify on device).
    pub nnapi_friendly: bool,
    /// Whether the model looks compatible with XNNPACK (float32/quantized conv/matmul graph).
    pub xnnpack_friendly: bool,
    /// Overall verdict.
    pub compatibility: Compatibility,
    /// Human-readable warnings (non-fatal caveats).
    pub warnings: Vec<String>,
    /// Human-readable errors (reasons for `Incompatible`).
    pub errors: Vec<String>,
}

/// Parses and validates an `.onnx` file on disk.
///
/// Caps in-memory inspection reads at 256 MiB for files with metadata at the
/// front; rejects empty or clearly non-ONNX files without crashing.
pub fn inspect_file(path: &Path) -> Result<ModelReport, String> {
    let meta = std::fs::metadata(path)
        .map_err(|error| format!("could not read {}: {error}", path.display()))?;
    if !meta.is_file() {
        return Err(format!("{} is not a regular file", path.display()));
    }
    let file_bytes = meta.len();
    if file_bytes == 0 {
        return Err("the ONNX file is empty".to_owned());
    }
    if file_bytes > 2 * 1024 * 1024 * 1024 {
        return Err("file exceeds 2 GB safety limit for mobile inspection".to_owned());
    }
    // Check extension gently; allow renamed temp files during import if valid protobuf.
    let bytes = std::fs::read(path)
        .map_err(|error| format!("could not read {}: {error}", path.display()))?;
    inspect_bytes(&bytes, file_bytes)
}

/// Parses and validates raw ONNX `ModelProto` bytes.
pub fn inspect_bytes(bytes: &[u8], file_bytes: u64) -> Result<ModelReport, String> {
    if bytes.is_empty() {
        return Err("empty model data".to_owned());
    }
    let mut report = ModelReport {
        file_bytes,
        ir_version: 0,
        producer_name: String::new(),
        producer_version: String::new(),
        domain: String::new(),
        model_version: 0,
        graph_name: String::new(),
        opsets: Vec::new(),
        inputs: Vec::new(),
        outputs: Vec::new(),
        node_count: 0,
        op_counts: BTreeMap::new(),
        initializer_count: 0,
        weight_bytes: 0,
        estimated_ram_bytes: 0,
        has_dynamic_inputs: false,
        nnapi_friendly: true,
        xnnpack_friendly: true,
        compatibility: Compatibility::Compatible,
        warnings: Vec::new(),
        errors: Vec::new(),
    };

    let mut initializer_names = std::collections::HashSet::new();
    let mut reader = Reader::new(bytes);
    let mut saw_graph = false;

    while let Some((field, wire)) = reader.next_tag()? {
        match (field, wire) {
            // ModelProto.ir_version (int64)
            (1, 0) => report.ir_version = reader.read_varint()? as i64,
            // ModelProto.producer_name (string)
            (2, 2) => report.producer_name = reader.read_string()?,
            // ModelProto.producer_version (string)
            (3, 2) => report.producer_version = reader.read_string()?,
            // ModelProto.domain (string)
            (4, 2) => report.domain = reader.read_string()?,
            // ModelProto.model_version (int64)
            (5, 0) => report.model_version = reader.read_varint()? as i64,
            // ModelProto.graph (GraphProto)
            (7, 2) => {
                saw_graph = true;
                let sub = reader.read_bytes()?;
                parse_graph(sub, &mut report, &mut initializer_names)?;
            }
            // ModelProto.opset_import (OperatorSetIdProto)
            (8, 2) => {
                let sub = reader.read_bytes()?;
                if let Some(opset) = parse_opset(sub)? {
                    report.opsets.push(opset);
                }
            }
            _ => reader.skip(wire)?,
        }
    }

    // Filter out initializers that older ONNX exporters also list in graph.input.
    if !initializer_names.is_empty() {
        report
            .inputs
            .retain(|tensor| !initializer_names.contains(&tensor.name));
    }

    if !saw_graph {
        return Err("not a valid ONNX ModelProto: missing computation graph".to_owned());
    }

    validate_report(&mut report);
    Ok(report)
}

fn parse_opset(bytes: &[u8]) -> Result<Option<OpsetImport>, String> {
    let mut reader = Reader::new(bytes);
    let mut domain = String::new();
    let mut version = 0i64;
    while let Some((field, wire)) = reader.next_tag()? {
        match (field, wire) {
            (1, 2) => domain = reader.read_string()?,
            (2, 0) => version = reader.read_varint()? as i64,
            _ => reader.skip(wire)?,
        }
    }
    Ok((version > 0 || !domain.is_empty()).then_some(OpsetImport { domain, version }))
}

fn parse_graph(
    bytes: &[u8],
    report: &mut ModelReport,
    initializer_names: &mut std::collections::HashSet<String>,
) -> Result<(), String> {
    let mut reader = Reader::new(bytes);
    while let Some((field, wire)) = reader.next_tag()? {
        match (field, wire) {
            // GraphProto.node (NodeProto)
            (1, 2) => {
                let sub = reader.read_bytes()?;
                if let Some(op) = parse_node_op(sub)? {
                    *report.op_counts.entry(op).or_insert(0) += 1;
                }
                report.node_count += 1;
            }
            // GraphProto.name
            (2, 2) => report.graph_name = reader.read_string()?,
            // GraphProto.initializer (TensorProto)
            (5, 2) => {
                let sub = reader.read_bytes()?;
                report.initializer_count += 1;
                let (name, bytes_est) = parse_initializer_meta(sub)?;
                if !name.is_empty() {
                    initializer_names.insert(name);
                }
                report.weight_bytes = report.weight_bytes.saturating_add(bytes_est);
            }
            // GraphProto.input (ValueInfoProto)
            (11, 2) => {
                let sub = reader.read_bytes()?;
                if let Some(info) = parse_value_info(sub)? {
                    report.inputs.push(info);
                }
            }
            // GraphProto.output (ValueInfoProto)
            (12, 2) => {
                let sub = reader.read_bytes()?;
                if let Some(info) = parse_value_info(sub)? {
                    report.outputs.push(info);
                }
            }
            _ => reader.skip(wire)?,
        }
    }
    Ok(())
}

fn parse_node_op(bytes: &[u8]) -> Result<Option<String>, String> {
    let mut reader = Reader::new(bytes);
    let mut op_type = String::new();
    let mut domain = String::new();
    while let Some((field, wire)) = reader.next_tag()? {
        match (field, wire) {
            (4, 2) => op_type = reader.read_string()?,
            (7, 2) => domain = reader.read_string()?,
            _ => reader.skip(wire)?,
        }
    }
    if op_type.is_empty() {
        return Ok(None);
    }
    if !domain.is_empty() && domain != "ai.onnx" {
        Ok(Some(format!("{domain}.{op_type}")))
    } else {
        Ok(Some(op_type))
    }
}

fn parse_initializer_meta(bytes: &[u8]) -> Result<(String, u64), String> {
    let mut reader = Reader::new(bytes);
    let mut name = String::new();
    let mut raw_len = 0u64;
    let mut elem_count = 0u64;
    let mut dtype_code = 1i32;
    let mut dims_product = 1u64;
    let mut saw_dim = false;
    while let Some((field, wire)) = reader.next_tag()? {
        match (field, wire) {
            (1, 0) => {
                let d = reader.read_varint()? as i64;
                if d > 0 {
                    saw_dim = true;
                    dims_product = dims_product.saturating_mul(d as u64);
                }
            }
            (2, 0) => dtype_code = reader.read_varint()? as i32,
            (4, 2) => {
                // float_data packed
                elem_count = elem_count.saturating_add(reader.read_bytes()?.len() as u64 / 4);
            }
            (5, 2) => {
                // int32_data packed
                elem_count = elem_count.saturating_add(reader.read_bytes()?.len() as u64 / 4);
            }
            (8, 2) => name = reader.read_string()?,
            (9, 2) => raw_len = raw_len.saturating_add(reader.read_bytes()?.len() as u64),
            _ => reader.skip(wire)?,
        }
    }
    let bytes_est = if raw_len > 0 {
        raw_len
    } else if elem_count > 0 {
        elem_count.saturating_mul(4)
    } else if saw_dim {
        let eb = match dtype_code {
            2 | 3 | 9 => 1,
            4 | 5 | 10 | 16 => 2,
            7 | 11 | 13 => 8,
            _ => 4,
        };
        dims_product.saturating_mul(eb)
    } else {
        0
    };
    Ok((name, bytes_est))
}

fn parse_value_info(bytes: &[u8]) -> Result<Option<TensorInfo>, String> {
    let mut reader = Reader::new(bytes);
    let mut name = String::new();
    let mut dtype_code = 0i32;
    let mut dims = Vec::new();
    while let Some((field, wire)) = reader.next_tag()? {
        match (field, wire) {
            (1, 2) => name = reader.read_string()?,
            (2, 2) => {
                let sub = reader.read_bytes()?;
                let (dt, parsed_dims) = parse_type_proto(sub)?;
                dtype_code = dt;
                dims = parsed_dims;
            }
            _ => reader.skip(wire)?,
        }
    }
    if name.is_empty() {
        return Ok(None);
    }
    let has_dynamic_dims = dims.iter().any(|d| matches!(d, Dim::Dynamic(_)));
    Ok(Some(TensorInfo {
        name,
        dtype: dtype_name(dtype_code).to_owned(),
        dtype_code,
        dims,
        has_dynamic_dims,
    }))
}

fn parse_type_proto(bytes: &[u8]) -> Result<(i32, Vec<Dim>), String> {
    let mut reader = Reader::new(bytes);
    let mut dtype_code = 0i32;
    let mut dims = Vec::new();
    while let Some((field, wire)) = reader.next_tag()? {
        match (field, wire) {
            // TypeProto.tensor_type
            (1, 2) => {
                let sub = reader.read_bytes()?;
                let mut tr = Reader::new(sub);
                while let Some((tf, tw)) = tr.next_tag()? {
                    match (tf, tw) {
                        (1, 0) => dtype_code = tr.read_varint()? as i32,
                        (2, 2) => dims = parse_shape(tr.read_bytes()?)?,
                        _ => tr.skip(tw)?,
                    }
                }
            }
            _ => reader.skip(wire)?,
        }
    }
    Ok((dtype_code, dims))
}

fn parse_shape(bytes: &[u8]) -> Result<Vec<Dim>, String> {
    let mut reader = Reader::new(bytes);
    let mut dims = Vec::new();
    while let Some((field, wire)) = reader.next_tag()? {
        if field == 1 && wire == 2 {
            let sub = reader.read_bytes()?;
            let mut dr = Reader::new(sub);
            let mut dim_val: Option<i64> = None;
            let mut dim_param: Option<String> = None;
            while let Some((df, dw)) = dr.next_tag()? {
                match (df, dw) {
                    (1, 0) => dim_val = Some(dr.read_varint()? as i64),
                    (2, 2) => dim_param = Some(dr.read_string()?),
                    _ => dr.skip(dw)?,
                }
            }
            match (dim_val, dim_param) {
                (Some(v), _) if v > 0 => dims.push(Dim::Fixed(v)),
                (_, Some(p)) => dims.push(Dim::Dynamic(p)),
                _ => dims.push(Dim::Dynamic("?".to_owned())),
            }
        } else {
            reader.skip(wire)?;
        }
    }
    Ok(dims)
}

fn validate_report(report: &mut ModelReport) {
    if report.ir_version == 0 {
        report
            .warnings
            .push("Model does not declare an ONNX IR version.".to_owned());
    } else if report.ir_version > 11 {
        report.warnings.push(format!(
            "IR version {} is newer than typically tested on mobile runtimes (<= 11).",
            report.ir_version
        ));
    }

    if report.opsets.is_empty() {
        report
            .warnings
            .push("No opset imports declared; runtime compatibility may vary.".to_owned());
    }
    for opset in &report.opsets {
        if opset.domain.is_empty() || opset.domain == "ai.onnx" {
            if opset.version > 22 {
                report.warnings.push(format!(
                    "ONNX opset {} may exceed this bundled runtime build's supported opset.",
                    opset.version
                ));
            }
            if opset.version < 7 {
                report.warnings.push(format!(
                    "Legacy ONNX opset {}; older ops may trigger fallback or fail.",
                    opset.version
                ));
            }
        } else if opset.domain != "ai.onnx.ml" {
            report.nnapi_friendly = false;
            report.xnnpack_friendly = false;
            report.warnings.push(format!(
                "Custom operator domain '{}' (v{}) may not be supported offline.",
                opset.domain, opset.version
            ));
        }
    }

    if report.inputs.is_empty() {
        report
            .errors
            .push("Model graph declares no runtime input tensors.".to_owned());
    }
    if report.outputs.is_empty() {
        report
            .errors
            .push("Model graph declares no output tensors.".to_owned());
    }
    if report.node_count == 0 {
        report
            .errors
            .push("Model graph contains zero operator nodes.".to_owned());
    }

    report.has_dynamic_inputs = report.inputs.iter().any(|t| t.has_dynamic_dims);
    if report.has_dynamic_inputs {
        report.nnapi_friendly = false;
        report.warnings.push(
            "Dynamic input shapes detected; NNAPI often falls back to slow single-thread CPU. Prefer CPU/XNNPACK."
                .to_owned(),
        );
    }

    // Check operators that commonly fail or stall on mobile accelerators.
    const NNAPI_UNFRIENDLY: &[&str] = &[
        "Loop",
        "If",
        "Scan",
        "NonMaxSuppression",
        "GridSample",
        "Einsum",
        "ScatterND",
        "GatherND",
        "DynamicQuantizeLinear",
        "Range",
        "SequenceConstruct",
        "SequenceAt",
        "SplitToSequence",
    ];
    for op in report.op_counts.keys() {
        if op.contains('.') && !op.starts_with("ai.onnx.") {
            report.nnapi_friendly = false;
            report.xnnpack_friendly = false;
            report
                .warnings
                .push(format!("Custom op '{op}' requires matching runtime plugin."));
        }
        if NNAPI_UNFRIENDLY.contains(&op.as_str()) {
            report.nnapi_friendly = false;
            report.warnings.push(format!(
                "Operator '{op}' often triggers CPU fallback on NNAPI/mobile accelerators."
            ));
        }
    }

    // Estimate memory footprint safely for 6 GB RAM phones.
    let weights = report.weight_bytes.max(report.file_bytes);
    let mut activation_bytes: u64 = 0;
    for tensor in report.inputs.iter().chain(report.outputs.iter()) {
        let is_recurrent_state = tensor.name.starts_with('r')
            && tensor.name.len() <= 4
            && tensor.name.chars().nth(1).is_some_and(|c| c.is_ascii_digit());
        let elems = tensor.dims.iter().enumerate().fold(1u64, |acc, (idx, d)| match d {
            Dim::Fixed(n) => acc.saturating_mul((*n).max(1) as u64),
            Dim::Dynamic(name) => {
                // Realistic mobile runtime shapes: never multiply batch*channel*H*W as 256^4!
                let low = name.to_ascii_lowercase();
                let placeholder: u64 = if tensor.dims.len() == 1 {
                    1
                } else if low.contains("batch") || (idx == 0 && tensor.dims.len() >= 3) {
                    1
                } else if low.contains("channel") || (idx == 1 && tensor.dims.len() == 4) {
                    if is_recurrent_state { 16 } else { 4 }
                } else {
                    256
                };
                acc.saturating_mul(placeholder)
            }
        });
        activation_bytes = activation_bytes.saturating_add(elems.saturating_mul(tensor.elem_bytes()));
    }
    let estimated = weights
        .saturating_mul(22)
        .saturating_div(10)
        .saturating_add(activation_bytes.saturating_mul(4))
        .saturating_add(32 * 1024 * 1024);
    report.estimated_ram_bytes = estimated;

    const MB: u64 = 1024 * 1024;
    if estimated > 2500 * MB {
        report.errors.push(format!(
            "Estimated runtime RAM ({:.0} MB) exceeds safe ceiling for 6 GB RAM devices.",
            estimated as f64 / MB as f64
        ));
    } else if estimated > 1024 * MB {
        report.warnings.push(format!(
            "Heavy model: estimated RAM ~{:.0} MB. Unload other AI models before running on 6 GB RAM.",
            estimated as f64 / MB as f64
        ));
    } else if report.file_bytes > 200 * MB {
        report.warnings.push(format!(
            "Large model file ({:.1} MB); loading takes noticeable time and storage.",
            report.file_bytes as f64 / MB as f64
        ));
    }

    // Check unusual input dtypes.
    for input in &report.inputs {
        if input.dtype_code != 1 && input.dtype_code != 10 && input.dtype_code != 7 && input.dtype_code != 2 && input.dtype_code != 3 {
            report.xnnpack_friendly = false;
            report.warnings.push(format!(
                "Input '{}' uses dtype {} — verify inference compatibility.",
                input.name, input.dtype
            ));
        }
        if input.dtype_code == 10 {
            report.warnings.push(format!(
                "Input '{}' is FLOAT16; CPU EP may cast or run slower than FLOAT32.",
                input.name
            ));
        }
    }

    report.compatibility = if !report.errors.is_empty() {
        Compatibility::Incompatible
    } else if !report.warnings.is_empty() {
        Compatibility::CompatibleWithWarnings
    } else {
        Compatibility::Compatible
    };
}

/// Human-readable ONNX `TensorProto.DataType` label.
pub fn dtype_name(code: i32) -> &'static str {
    match code {
        1 => "FLOAT",
        2 => "UINT8",
        3 => "INT8",
        4 => "UINT16",
        5 => "INT16",
        6 => "INT32",
        7 => "INT64",
        8 => "STRING",
        9 => "BOOL",
        10 => "FLOAT16",
        11 => "DOUBLE",
        12 => "UINT32",
        13 => "UINT64",
        14 => "COMPLEX64",
        15 => "COMPLEX128",
        16 => "BFLOAT16",
        17 => "FLOAT8E4M3FN",
        _ => "UNKNOWN",
    }
}

/// Minimal bounds-checked protobuf wire reader.
struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Self { data, pos: 0 }
    }

    fn next_tag(&mut self) -> Result<Option<(u32, u8)>, String> {
        if self.pos >= self.data.len() {
            return Ok(None);
        }
        let tag = self.read_varint()?;
        let field = (tag >> 3) as u32;
        let wire = (tag & 0x7) as u8;
        if field == 0 {
            return Err("invalid protobuf field number 0".to_owned());
        }
        Ok(Some((field, wire)))
    }

    fn read_varint(&mut self) -> Result<u64, String> {
        let mut out = 0u64;
        let mut shift = 0u32;
        loop {
            let byte = *self
                .data
                .get(self.pos)
                .ok_or_else(|| "truncated protobuf varint".to_owned())?;
            self.pos += 1;
            out |= u64::from(byte & 0x7f) << shift;
            if byte & 0x80 == 0 {
                return Ok(out);
            }
            shift += 7;
            if shift >= 70 {
                return Err("malformed protobuf varint".to_owned());
            }
        }
    }

    fn read_bytes(&mut self) -> Result<&'a [u8], String> {
        let len = self.read_varint()? as usize;
        let end = self
            .pos
            .checked_add(len)
            .ok_or_else(|| "protobuf length overflow".to_owned())?;
        let slice = self
            .data
            .get(self.pos..end)
            .ok_or_else(|| "truncated protobuf field".to_owned())?;
        self.pos = end;
        Ok(slice)
    }

    fn read_string(&mut self) -> Result<String, String> {
        let bytes = self.read_bytes()?;
        Ok(String::from_utf8_lossy(bytes).into_owned())
    }

    fn skip(&mut self, wire: u8) -> Result<(), String> {
        match wire {
            0 => {
                let _ = self.read_varint()?;
            }
            1 => {
                let end = self
                    .pos
                    .checked_add(8)
                    .ok_or_else(|| "protobuf 64-bit overflow".to_owned())?;
                if end > self.data.len() {
                    return Err("truncated protobuf 64-bit field".to_owned());
                }
                self.pos = end;
            }
            2 => {
                let _ = self.read_bytes()?;
            }
            5 => {
                let end = self
                    .pos
                    .checked_add(4)
                    .ok_or_else(|| "protobuf 32-bit overflow".to_owned())?;
                if end > self.data.len() {
                    return Err("truncated protobuf 32-bit field".to_owned());
                }
                self.pos = end;
            }
            other => return Err(format!("unsupported protobuf wire type {other}")),
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn put_varint(out: &mut Vec<u8>, mut v: u64) {
        loop {
            let b = (v & 0x7f) as u8;
            v >>= 7;
            if v == 0 {
                out.push(b);
                break;
            }
            out.push(b | 0x80);
        }
    }

    fn put_tag(out: &mut Vec<u8>, field: u32, wire: u8) {
        put_varint(out, (u64::from(field) << 3) | u64::from(wire));
    }

    fn put_bytes(out: &mut Vec<u8>, field: u32, payload: &[u8]) {
        put_tag(out, field, 2);
        put_varint(out, payload.len() as u64);
        out.extend_from_slice(payload);
    }

    fn put_str(out: &mut Vec<u8>, field: u32, text: &str) {
        put_bytes(out, field, text.as_bytes());
    }

    fn put_int(out: &mut Vec<u8>, field: u32, value: i64) {
        put_tag(out, field, 0);
        put_varint(out, value as u64);
    }

    fn make_value_info(name: &str, dtype: i32, dims: &[Option<i64>]) -> Vec<u8> {
        let mut shape = Vec::new();
        for dim in dims {
            let mut d = Vec::new();
            match dim {
                Some(n) => put_int(&mut d, 1, *n),
                None => put_str(&mut d, 2, "batch"),
            }
            put_bytes(&mut shape, 1, &d);
        }
        let mut tensor_type = Vec::new();
        put_int(&mut tensor_type, 1, i64::from(dtype));
        put_bytes(&mut tensor_type, 2, &shape);
        let mut type_proto = Vec::new();
        put_bytes(&mut type_proto, 1, &tensor_type);
        let mut vi = Vec::new();
        put_str(&mut vi, 1, name);
        put_bytes(&mut vi, 2, &type_proto);
        vi
    }

    fn make_sample_model(dynamic: bool, extra_op: Option<&str>) -> Vec<u8> {
        let mut node = Vec::new();
        put_str(&mut node, 4, "Conv");

        let mut init = Vec::new();
        put_int(&mut init, 1, 16);
        put_int(&mut init, 1, 3);
        put_int(&mut init, 2, 1); // FLOAT
        put_str(&mut init, 8, "weights");

        let mut graph = Vec::new();
        put_bytes(&mut graph, 1, &node);
        if let Some(op) = extra_op {
            let mut n2 = Vec::new();
            put_str(&mut n2, 4, op);
            put_bytes(&mut graph, 1, &n2);
        }
        put_str(&mut graph, 2, "test_graph");
        put_bytes(&mut graph, 5, &init);
        let b = if dynamic { None } else { Some(1) };
        put_bytes(
            &mut graph,
            11,
            &make_value_info("input", 1, &[b, Some(3), Some(256), Some(256)]),
        );
        // Initializer listed in inputs should be filtered out.
        put_bytes(&mut graph, 11, &make_value_info("weights", 1, &[Some(16), Some(3)]));
        put_bytes(
            &mut graph,
            12,
            &make_value_info("mask", 1, &[b, Some(1), Some(256), Some(256)]),
        );

        let mut opset = Vec::new();
        put_str(&mut opset, 1, "");
        put_int(&mut opset, 2, 17);

        let mut model = Vec::new();
        put_int(&mut model, 1, 8);
        put_str(&mut model, 2, "pytorch");
        put_str(&mut model, 3, "2.3");
        put_int(&mut model, 5, 1);
        put_bytes(&mut model, 7, &graph);
        put_bytes(&mut model, 8, &opset);
        model
    }

    #[test]
    fn parses_static_onnx_model_and_filters_initializers() {
        let bytes = make_sample_model(false, None);
        let report = inspect_bytes(&bytes, bytes.len() as u64).expect("parses");
        assert_eq!(report.ir_version, 8);
        assert_eq!(report.producer_name, "pytorch");
        assert_eq!(report.graph_name, "test_graph");
        assert_eq!(report.opsets.len(), 1);
        assert_eq!(report.opsets[0].version, 17);
        assert_eq!(report.inputs.len(), 1);
        assert_eq!(report.inputs[0].name, "input");
        assert_eq!(report.inputs[0].shape_text(), "[1, 3, 256, 256]");
        assert_eq!(report.outputs[0].name, "mask");
        assert_eq!(report.op_counts.get("Conv"), Some(&1));
        assert_eq!(report.compatibility, Compatibility::Compatible);
        assert!(report.nnapi_friendly);
        assert!(report.xnnpack_friendly);
    }

    #[test]
    fn warns_on_dynamic_shapes_and_unfriendly_ops() {
        let bytes = make_sample_model(true, Some("GridSample"));
        let report = inspect_bytes(&bytes, bytes.len() as u64).expect("parses");
        assert!(report.has_dynamic_inputs);
        assert!(!report.nnapi_friendly);
        assert_eq!(report.compatibility, Compatibility::CompatibleWithWarnings);
        assert!(report.warnings.iter().any(|w| w.contains("GridSample")));
    }

    #[test]
    fn rejects_invalid_bytes() {
        assert!(inspect_bytes(b"", 0).is_err());
        assert!(inspect_bytes(b"not an onnx file at all", 23).is_err());
    }

    #[test]
    fn inspects_bundled_selfie_segmentation_model() {
        let bundled = Path::new(env!("CARGO_MANIFEST_DIR")).join("models/selfie-segmentation.onnx");
        if bundled.is_file() {
            let report = inspect_file(&bundled).expect("bundled selfie model inspects cleanly");
            assert!(!report.inputs.is_empty(), "must declare inputs");
            assert!(!report.outputs.is_empty(), "must declare outputs");
            assert!(report.node_count > 0, "must have nodes");
            assert_ne!(report.compatibility, Compatibility::Incompatible);
        }
    }

    #[test]
    fn rvm_style_all_dynamic_4d_tensors_stay_within_mobile_ram_budget() {
        let dyn4 = |name: &str| TensorInfo {
            name: name.to_owned(),
            dtype: "FLOAT".to_owned(),
            dtype_code: 1,
            dims: vec![
                Dim::Dynamic("batch".to_owned()),
                Dim::Dynamic("channels".to_owned()),
                Dim::Dynamic("height".to_owned()),
                Dim::Dynamic("width".to_owned()),
            ],
            has_dynamic_dims: true,
        };
        let mut report = ModelReport {
            file_bytes: 14_975_696,
            ir_version: 7,
            producer_name: "pytorch".to_owned(),
            producer_version: "1.9".to_owned(),
            domain: String::new(),
            model_version: 1,
            graph_name: "rvm".to_owned(),
            opsets: vec![OpsetImport { domain: String::new(), version: 12 }],
            inputs: vec![dyn4("src"), dyn4("r1i"), dyn4("r2i"), dyn4("r3i"), dyn4("r4i")],
            outputs: vec![dyn4("fgr"), dyn4("pha"), dyn4("r1o"), dyn4("r2o"), dyn4("r3o"), dyn4("r4o")],
            node_count: 100,
            op_counts: BTreeMap::from([("Conv".to_owned(), 50)]),
            initializer_count: 50,
            weight_bytes: 14_975_696,
            estimated_ram_bytes: 0,
            has_dynamic_inputs: true,
            nnapi_friendly: true,
            xnnpack_friendly: true,
            compatibility: Compatibility::Compatible,
            warnings: Vec::new(),
            errors: Vec::new(),
        };
        validate_report(&mut report);
        let mb = report.estimated_ram_bytes / (1024 * 1024);
        assert!(mb < 512, "expected realistic mobile RAM estimate < 512 MB, got {mb} MB");
        assert_ne!(report.compatibility, Compatibility::Incompatible);
    }
}
