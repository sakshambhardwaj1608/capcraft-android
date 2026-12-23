// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 CapCraft contributors

//! Native device hardware snapshot and memory budget tuning for mobile editing.
//!
//! Reads CPU architecture, logical thread count, instruction-set extensions
//! (via `concat_host::machine`), and physical RAM (via `concat_host::memory`)
//! so the UI and adaptive performance layer can tune caches and AI concurrency
//! for devices such as 6 GB RAM ARM64 phones.

/// Hardware and memory summary returned by the Rust engine.
#[derive(Debug, Clone, uniffi::Record)]
pub struct NativeDeviceInfo {
    /// Target OS reported at compile time (e.g. `"android"`).
    pub os: String,
    /// CPU architecture (e.g. `"aarch64"`, `"x86_64"`).
    pub arch: String,
    /// Logical CPU core / thread count.
    pub cpu_threads: u32,
    /// Human-readable CPU description including SIMD features.
    pub cpu_summary: String,
    /// Total physical RAM in bytes (0 if unknown).
    pub total_ram_bytes: u64,
    /// Recommended memory thumbnail cache budget in bytes.
    pub recommended_thumb_cache_bytes: u64,
    /// Recommended maximum concurrent heavy AI sessions (always 1 on <= 8 GB RAM).
    pub max_concurrent_ai_models: u32,
    /// Recommended preview scale factor (0.5, 0.75, or 1.0).
    pub recommended_preview_scale: f32,
    /// Performance tier label: `"entry"`, `"balanced"`, or `"flagship"`.
    pub tier: String,
    /// Build version string.
    pub engine_build: String,
}

/// Returns the native hardware snapshot and safe mobile tuning profile.
#[uniffi::export]
pub fn native_device_info() -> NativeDeviceInfo {
    let total_ram_bytes = concat_host::memory::total().unwrap_or(0);
    let ram_gb = total_ram_bytes as f64 / (1024.0 * 1024.0 * 1024.0);
    let threads = std::thread::available_parallelism()
        .map(|n| n.get() as u32)
        .unwrap_or(1);

    let (tier, thumb_mb, preview_scale, max_ai) = if ram_gb > 0.0 && ram_gb <= 4.5 {
        ("entry", 24u64, 0.5f32, 1u32)
    } else if ram_gb == 0.0 || ram_gb <= 7.5 {
        // Tuned specifically for 6 GB RAM Android 15 devices.
        ("balanced", 48u64, 0.75f32, 1u32)
    } else {
        ("flagship", 64u64, 1.0f32, 1u32)
    };

    NativeDeviceInfo {
        os: std::env::consts::OS.to_owned(),
        arch: std::env::consts::ARCH.to_owned(),
        cpu_threads: threads,
        cpu_summary: concat_host::machine::cpu(),
        total_ram_bytes,
        recommended_thumb_cache_bytes: thumb_mb * 1024 * 1024,
        max_concurrent_ai_models: max_ai,
        recommended_preview_scale: preview_scale,
        tier: tier.to_owned(),
        engine_build: concat_host::machine::build(),
    }
}
