package io.github.artcraftandroid.capcraft.ui.ai

/** Verified upstream direct link + Hugging Face/GitHub source page for an engine model. */
data class EngineModelLink(
    val modelId: String,
    val directUrl: String,
    val repoUrl: String,
    val sourceLabel: String,
    val ramTier: String,
    val note: String,
)

/** Verified Hugging Face hub repo where users can browse and download compatible `.onnx` models. */
data class HuggingFaceModelEntry(
    val id: String,
    val name: String,
    val category: String,
    val sizeHint: String,
    val ramTier: String,
    val license: String,
    val fileHint: String,
    val url: String,
    val directDownloadable: Boolean = false,
)

/**
 * Exact verified model URLs matching `src/crates/concat-vision/src/models.rs` and
 * `src/crates/concat-speech/src/transcribe.rs`, plus live verified Hugging Face ONNX repos.
 */
object ModelDownloadCatalog {
    val ENGINE_LINKS: Map<String, EngineModelLink> = mapOf(
        "engine.rvm-mobilenetv3" to EngineModelLink(
            modelId = "engine.rvm-mobilenetv3",
            directUrl = "https://github.com/PeterL1n/RobustVideoMatting/releases/download/v1.0.0/rvm_mobilenetv3_fp32.onnx",
            repoUrl = "https://github.com/PeterL1n/RobustVideoMatting",
            sourceLabel = "GitHub (RVM)",
            ramTier = "6 GB Safe (15 MB)",
            note = "Recommended portrait video matting model.",
        ),
        "engine.isnet-1024" to EngineModelLink(
            modelId = "engine.isnet-1024",
            directUrl = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/isnet-general-use.onnx",
            repoUrl = "https://github.com/danielgatis/rembg",
            sourceLabel = "GitHub (IS-Net)",
            ramTier = "Heavy (179 MB)",
            note = "Large general cutout model — heavy on 6 GB RAM.",
        ),
        "engine.slimsam-77-encoder" to EngineModelLink(
            modelId = "engine.slimsam-77-encoder",
            directUrl = "https://huggingface.co/Xenova/slimsam-77-uniform/resolve/5850ab45f587c112167512ffef949107115e26a0/onnx/vision_encoder.onnx",
            repoUrl = "https://huggingface.co/Xenova/slimsam-77-uniform",
            sourceLabel = "Hugging Face",
            ramTier = "Medium (23.3 MB)",
            note = "Smart brush image encoder (pair with Decoder).",
        ),
        "engine.slimsam-77-decoder" to EngineModelLink(
            modelId = "engine.slimsam-77-decoder",
            directUrl = "https://huggingface.co/Xenova/slimsam-77-uniform/resolve/5850ab45f587c112167512ffef949107115e26a0/onnx/prompt_encoder_mask_decoder.onnx",
            repoUrl = "https://huggingface.co/Xenova/slimsam-77-uniform",
            sourceLabel = "Hugging Face",
            ramTier = "Medium (16.6 MB)",
            note = "Smart brush prompt decoder (pair with Encoder).",
        ),
        "engine.realesr-general-x4v3" to EngineModelLink(
            modelId = "engine.realesr-general-x4v3",
            directUrl = "https://huggingface.co/CoderViking/realesr-general-x4v3-onnx/resolve/c6a971706797c7502945a2b4c4274fce4900d4ab/realesr-general-x4v3.onnx",
            repoUrl = "https://huggingface.co/CoderViking/realesr-general-x4v3-onnx",
            sourceLabel = "Hugging Face",
            ramTier = "6 GB Safe (4.9 MB)",
            note = "Fast, lightweight 4× photo/video upscaler & denoiser.",
        ),
    )

    /** Curated verified Hugging Face repositories for importing custom `.onnx` (and Whisper caption) models. */
    val HUGGING_FACE_HUB: List<HuggingFaceModelEntry> = listOf(
        HuggingFaceModelEntry(
            id = "hf.realesrgan-x4v3",
            name = "Real-ESRGAN General x4v3 (ONNX)",
            category = "Upscaling / Enhance",
            sizeHint = "~4.9 MB",
            ramTier = "6 GB Safe",
            license = "BSD-3-Clause",
            fileHint = "realesr-general-x4v3.onnx (also one-tap Download in Studio above)",
            url = "https://huggingface.co/CoderViking/realesr-general-x4v3-onnx",
            directDownloadable = true,
        ),
        HuggingFaceModelEntry(
            id = "hf.modnet",
            name = "MODNet Portrait Matting (ONNX)",
            category = "Portrait / BG Removal",
            sizeHint = "6.6–25.9 MB",
            ramTier = "6 GB Safe (pick uint8 / fp16)",
            license = "Apache-2.0",
            fileHint = "Prefer onnx/model_uint8.onnx (6.6 MB) or onnx/model_fp16.onnx (13 MB), then tap + .onnx",
            url = "https://huggingface.co/Xenova/modnet/tree/main/onnx",
        ),
        HuggingFaceModelEntry(
            id = "hf.slimsam",
            name = "SlimSAM-77 Uniform (ONNX)",
            category = "Smart Cutout Brush",
            sizeHint = "23.3 + 16.6 MB",
            ramTier = "Medium",
            license = "Apache-2.0",
            fileHint = "vision_encoder.onnx + prompt_encoder_mask_decoder.onnx (also one-tap Download above)",
            url = "https://huggingface.co/Xenova/slimsam-77-uniform",
            directDownloadable = true,
        ),
        HuggingFaceModelEntry(
            id = "hf.heliosoph-realesrgan",
            name = "Real-ESRGAN x4v3 Mirror (Heliosoph)",
            category = "Upscaling / Enhance",
            sizeHint = "~5 MB",
            ramTier = "6 GB Safe",
            license = "BSD-3-Clause",
            fileHint = "Backup Hugging Face mirror if primary link is slow",
            url = "https://huggingface.co/Heliosoph/realesrgan-onnx",
        ),
        HuggingFaceModelEntry(
            id = "hf.gfpgan-onnx",
            name = "Real-ESRGAN + GFPGAN (ONNX)",
            category = "Face Restoration",
            sizeHint = "Varies (FP32)",
            ramTier = "Heavy — inspect before import",
            license = "Check repo card",
            fileHint = "Browse repo files; verify RAM estimate inside Import Sheet before loading",
            url = "https://huggingface.co/smile-forge/real-esrgan-gfpgan-onnx",
        ),
        HuggingFaceModelEntry(
            id = "hf.rmbg-14",
            name = "BRIA RMBG-1.4 (ONNX)",
            category = "Background Removal",
            sizeHint = "~88–176 MB",
            ramTier = "Heavy (non-commercial license!)",
            license = "bria-rmbg-1.4 (Non-Commercial)",
            fileHint = "Prefer onnx/model_fp16.onnx; commercial use requires a BRIA license",
            url = "https://huggingface.co/briaai/RMBG-1.4/tree/main/onnx",
        ),
        HuggingFaceModelEntry(
            id = "hf.whisper",
            name = "Whisper.cpp GGML Captions",
            category = "Auto Captions (Offline)",
            sizeHint = "78 MB (tiny) / 148 MB (base)",
            ramTier = "6 GB Safe (tiny recommended)",
            license = "MIT",
            fileHint = "Auto-downloaded inside Editor → Captions; not an .onnx file",
            url = "https://huggingface.co/ggerganov/whisper.cpp/tree/main",
        ),
    )

    fun linkFor(modelId: String): EngineModelLink? = ENGINE_LINKS[modelId]
}
