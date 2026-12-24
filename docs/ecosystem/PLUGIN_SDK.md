# CapCraft Pro — Declarative Plugin SDK (API v1)

CapCraft Pro plugins are **declarative only** in API v1. Developers can extend templates, assets, LUTs/effects (over verified engine ops), metadata workflows, and schema presets **without modifying the core application** and **without executing untrusted code**.

## Forbidden in API v1
- Arbitrary `.dex` / `.jar` bytecode loading
- Arbitrary native `.so` / `.dll` / `.dylib` libraries
- Unrestricted filesystem access or internal Rust pointers
- Embedded scripts (`.js`, `.py`, `.sh`, `.wasm` — WASM is deferred pending security/perf review)

## Supported `entry_type` Values
1. `asset_pack` — Bundled fonts, LUTs, stickers, overlays, sound effects
2. `template_helper` — Reusable parameterized templates referencing allowlisted engine transitions/filters
3. `supported_effect` — Declarative effect/LUT definitions mapped to verified `concat-effects` IDs
4. `importer_extension` — Declarative external template mapping schema *(privileged)*
5. `exporter_extension` — Declarative export preset config *(privileged)*
6. `metadata_workflow` — Tagging, category, and attribution presets

## Permissions Model
| Permission | Privileged | Requirement |
|---|---|---|
| `read_project_metadata` | No | User consent |
| `read_selected_media` | No | User consent |
| `write_template_draft` | No | User consent |
| `register_effect` | No | User consent |
| `register_importer` | **Yes** | Trusted Ed25519 signature + explicit consent |
| `register_exporter` | **Yes** | Trusted Ed25519 signature + explicit consent |
| `network_access` | **Yes** | Trusted Ed25519 signature + explicit consent |

## Lifecycle
`DISCOVERED → VALIDATED → AWAITING_CONSENT → INSTALLED → ENABLED / DISABLED → UPDATE / UNINSTALL`

## Sample Declarative Plugins
- `docs/ecosystem/samples/sample-wedding-pack/plugin.json` (`asset_pack`)
- `docs/ecosystem/samples/sample-hindi-festive-template/plugin.json` (`template_helper`)

## Packaging & Validation Workflow
1. Compute SHA-256 of each content file (`sha256sum assets/*`).
2. Populate `plugin.json` with `plugin_api_version: 1`, `entry_type`, allowlisted `permissions`, `dependencies`, `content_files`, `checksums`, and `license`.
3. Pack with `PackageArchive.pack(...)` into a `.ccpkg` archive.
4. Validate with `PackageArchive.inspectAndExtract(...)` and `PluginValidator.validateJson(...)`.

## Troubleshooting
- **Rejected `entry_type`**: Use one of the 6 declarative values above (no `dex`/`native_so`/`script`).
- **Checksum mismatch**: Recompute `sha256sum` after editing any file; line endings matter.
- **Privileged permission rejected**: Remove `network_access`/`register_importer`/`register_exporter` for community unsigned packages, or sign with a trusted Ed25519 publisher key.
