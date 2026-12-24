# CapCraft Pro — `.ccpkg` Content Package Format Specification (v1)

This format is shared across Android and future Windows/Linux desktop builds.

## Archive Structure

A `.ccpkg` file is a deterministic ZIP archive (sorted entries, fixed UTC timestamp `2026-01-01T00:00:00Z`):

```text
my-template.ccpkg
├── manifest.json          # Required, generated canonically with SHA-256 for every file
├── template.json          # Template / project definition (or plugin.json for plugins)
├── previews/              # Optional low-res preview images/clips
├── thumbnails/            # Optional card thumbnail (jpg/png/webp)
├── assets/                # Permitted fonts (.ttf/.otf), LUTs (.cube), audio, stickers
├── LICENSE.txt            # Required license notice
└── NOTICE.md              # Optional attribution notices
```

## Security Limits (Enforced by `PackageArchive.kt`)

| Control | Default Limit |
|---|---|
| Max archive size | 50 MB |
| Max entry count | 256 |
| Max single uncompressed file | 20 MB |
| Max total uncompressed size | 100 MB |
| Max compression ratio (zip-bomb guard) | 20:1 (after 1 MB) |
| Allowed extensions | `.json`, `.txt`, `.md`, `.png`, `.jpg`, `.jpeg`, `.webp`, `.ttf`, `.otf`, `.cube`, `.mp3`, `.wav`, `.ogg`, `.m4a` |
| Blocked extensions | `.dex`, `.jar`, `.apk`, `.aab`, `.so`, `.dll`, `.exe`, `.dylib`, `.sh`, `.bat`, `.cmd`, `.ps1`, `.py`, `.js`, `.mjs`, `.wasm`, `.php`, `.pl`, `.rb`, `.svg`, `.html`, `.htm` |
| Magic-byte sniffing | Rejects `ELF`, `DEX`, `MZ` (PE), `Mach-O`/`CAFEBABE`, and `#!` shebangs even if renamed |
| Path validation | Rejects `..`, leading `/`, `\`, drive letters, null bytes, and canonical directory escape |
| Integrity | Per-file SHA-256 + byte-size match; rejects undeclared extra files |
| Signatures | Ed25519 over canonical `manifest.json` (minus `signature`); honest status (`VERIFIED`, `UNSIGNED`, `UNTRUSTED_KEY`, `INVALID`, `UNSUPPORTED`) |
| User media | Excluded by default (`includesUserMedia: false`); requires explicit opt-in to pack |

## Portability & Determinism

- All object keys in `manifest.json` are alphabetically sorted (`SchemaMigration.stringifyCanonical`).
- Schema version is `1`. Legacy documents using `"transition"` instead of `"transitionIn"` are migrated automatically by `SchemaMigration.migrateTemplateDocument`.
