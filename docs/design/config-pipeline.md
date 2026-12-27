# Configuration pipeline

[ConfigGenerationPipeline](../../app/src/main/java/com/tikara/moonveil/core/pipeline/ConfigGenerationPipeline.kt) accepts a document ID and TUN choice. It reads the requested head and checks the expected revision when a subscription, resource or restore operation initiated the reload.

## Inputs and precedence

1. Decode and migrate the selected document. Parse native YAML or JSON, or use the graph document JSON. For a plain or Base64 list of node links, [the importer](../../app/src/main/java/com/tikara/moonveil/core/config/RawConfigImporter.kt) builds a Mihomo selector and a catch-all rule. Merges and scripts see the resulting Mihomo configuration. The snapshot retains the original list.
2. Apply the application-wide merge, enabled global document merges, application-wide script and enabled global document scripts.
3. Apply enabled profile merges, followed by enabled profile scripts. Preserve order within each collection.
4. Apply application-owned settings, including package policy, enabled address families, LAN bypass, DNS overrides, local controller credentials and TUN ownership.
5. Validate graph references, acknowledgeable capability differences and target constraints. Resolve resources and compile the graph. Native profiles retain their own core schema and receive the application overlay.
6. Generate files, run the [native validator](../../app/src/main/java/com/tikara/moonveil/core/pipeline/NativeConfigValidator.kt) and publish only valid artifacts.

Object patches follow [JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396). A nested object merges recursively, null removes a field, arrays replace the entire array and scalar members replace earlier values. The configuration root and the patch root must be objects. The input remains unchanged. A [script](script-system.md) sees the result of the preceding step.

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
        Service->>Core: Stop current core, start candidate
        alt Controller ready
            Service->>DB: Remember active request
            Service->>Service: Release previous files
        else Startup fails
            Service->>Core: Reopen previous session if present
            Service->>Service: Release rejected files
        end
    end
    Service-->>UI: RuntimeStatus
```

Staging and final directories are siblings under `noBackupFilesDir/artifacts`. Each generation uses a unique directory, even for the same revision. Native file references must survive the directory rename. Mihomo providers use relative paths. sing-box local rule sets point to stable private resource files. The Xray API socket lives in the cache directory. Session release checks the expected parent and revision prefix before removing the generated directory.

The service keeps previous files until the candidate reports running and its request has been saved. A port conflict can require stopping the old runtime before starting the new one. Startup failure and failure to reopen the previous runtime are reported separately. A process death may leave an unused directory. The saved request contains no generated path, so a restart generates a fresh candidate.

## Export and diagnostics

Exports use a separate cache directory. A plain document export returns canonical JSON or original bytes. The [native exporter](../../app/src/main/java/com/tikara/moonveil/core/pipeline/NativeExport.kt) removes app controller endpoints and secrets. A bundle includes the configuration and its referenced files. Local rule-set paths are relative to the unpacked directory. A native export contains endpoint credentials and may contain provider headers. The age export protects the document or original snapshot. It does not encrypt the whole backup.

Validation errors carry a field path, message, severity and optional capability key. Native validation errors carry the core name and command or binding error. The UI presents the failure and the runtime retains its previous session where possible. Generated paths, controller secrets, script payloads and full native configurations do not belong in diagnostic reports.
