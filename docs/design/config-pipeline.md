# Configuration pipeline

[ConfigGenerationPipeline](../../app/src/main/java/com/tikara/moonveil/core/pipeline/ConfigGenerationPipeline.kt) accepts a document ID and TUN choice. It reads the requested head and checks the expected revision for reloads triggered by a subscription, resource, Mihomo setting, connection rule or restore operation.

## Inputs and precedence

1. Decode and migrate the selected document. Parse native YAML or JSON, or use the graph document JSON. For a plain or Base64 list of node links, [the importer](../../app/src/main/java/com/tikara/moonveil/core/config/RawConfigImporter.kt) builds a Mihomo selector and a catch-all rule. Merges and scripts see the resulting Mihomo configuration. The snapshot retains the original list.
2. Apply the application-wide merge, enabled global document merges, application-wide script and enabled global document scripts.
3. Apply enabled profile merges, followed by enabled profile scripts. Preserve order within each collection.
4. Apply application-owned settings, including package policy, enabled address families, LAN bypass, DNS overrides, local controller credentials and TUN ownership.
5. Validate graph references, required acknowledgements and target constraints. Resolve resources and compile the graph. Native profiles retain their own core schema and receive the application overlay.
6. Generate files, run the [native validator](../../app/src/main/java/com/tikara/moonveil/core/pipeline/NativeConfigValidator.kt) and publish only valid artifacts.

Object patches follow [JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396). A nested object merges recursively, null removes a field, arrays replace the entire array and scalar members replace earlier values. The configuration root and the patch root must be objects. The input remains unchanged. A [script](script-system.md) sees the result of the preceding step.

## Platform and file precedence

The [network policy](runtime-control.md) combines the document policy and Android settings for a VPN session. Local mode skips the VPN package check. The pipeline copies attachments, resolves managed providers and bound Geo data, then adds local Geo imports to vacant paths for Mihomo. Before native validation, Mihomo receives any missing [bundled data](resource-management.md) for the effective Geo mode. Native export skips the app’s global Geo imports and bundled assets.

| Input | DNS behavior |
| --- | --- |
| Graph | Explicit document servers take precedence. With an empty server list, shared DNS or VPN mode can supply defaults. |
| Native profile | Enabling shared DNS replaces the native DNS block. Xray and sing-box VPN sessions also receive defaults when the profile omits DNS. |
| Mihomo | [Field overrides](../../app/src/main/java/com/tikara/moonveil/core/generator/MihomoSettingsApplier.kt) apply to the resulting object. A native profile without enabled DNS uses the built-in policy unless an explicit override changes the choice. Selecting the built-in policy skips other DNS field overrides and includes system DNS. |

Validation uses a disposable directory under the app cache. For a subscription, validation can prefetch eligible HTTP providers after checking the original paths. Live generation binds those providers to stable per-profile cache files. A published Mihomo session carries the effective DNS summary, group health checks, subtitle pattern and a callback to read the selected age identity when required. The original snapshot keeps its source bytes.

## Publication and rollback

```mermaid
sequenceDiagram
    participant UI
    participant Service as MoonveilVpnService
    participant Pipeline
    participant DB as Room and DataStore
    participant Core as Core runtime
    UI->>Service: Request profile and mode
    Service->>Pipeline: Generate candidate
    Pipeline->>DB: Read revision, settings and resources
    Pipeline->>Pipeline: Transform, validate, compile
    Pipeline->>Core: Check staging configuration
    alt Check fails
        Pipeline-->>Service: Error before stopping the live core
    else Check succeeds
        Pipeline->>Pipeline: Rename staging directory atomically
        Pipeline-->>Service: Candidate session
        alt Reusable Mihomo runtime
            Service->>Core: Apply candidate and restart monitoring
        else Different runtime or VPN policy
            Service->>Core: Stop current core and start candidate
        end
        alt Activation succeeds
            Service->>DB: Persist the request after readiness
            Service->>Service: Release previous files
        else Activation or request persistence fails
            Service->>Core: Reopen previous session if present
            Service->>Service: Release rejected files
        end
    end
    Service-->>UI: RuntimeStatus
```

Staging and final directories are siblings under `noBackupFilesDir/artifacts`. Each generation uses a unique directory, even for the same revision. Native file references must survive the directory rename. Managed Mihomo providers use relative paths. Native Mihomo HTTP providers use absolute private cache paths in the live configuration. sing-box local rule sets point to stable private resource files. The Xray API socket lives in the cache directory. Session release checks the expected parent and revision prefix before removing the generated directory.

The service keeps previous files until the candidate reports running and its request has been saved. Mihomo can reuse its runtime when the connection mode matches and the effective VPN policy is unchanged. In local mode the VPN policy comparison is unnecessary. A successful in-place reload preserves the original session start time. Startup failure and failure to reopen the previous runtime are reported separately. A process death may leave an unused directory. The saved request contains no generated path, so a restart generates a fresh candidate.

## Export and diagnostics

Exports use a separate cache directory. A document export returns graph JSON or the main snapshot bytes. A generated native export requires a graph with no subscription source. Converting a native profile with attached files is blocked because the graph copy cannot retain them. The [native exporter](../../app/src/main/java/com/tikara/moonveil/core/pipeline/NativeExport.kt) removes app controller endpoints and secrets. A bundle includes the configuration and resolved local files. Single-file generation rejects a result that needs separate files. Local rule-set paths are relative to the unpacked directory. A native export contains endpoint credentials and may contain provider headers. The age export protects the document or original snapshot. It does not encrypt the whole backup.

Validation errors carry a field path, message, severity and optional capability key. Native validation errors carry the core name and command or binding error. The UI presents the failure and the runtime retains its previous session where possible. Generated paths, controller secrets, script payloads and full native configurations do not belong in diagnostic reports.
