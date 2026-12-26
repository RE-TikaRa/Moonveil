# Persistence, migration and restoration

## Data ownership

[MoonveilDatabase](../../app/src/main/java/com/tikara/moonveil/core/config/ConfigDatabase.kt) uses explicit Room migrations. Schema version 4 contains the following records.

| Table | Key and contents |
| --- | --- |
| `config_documents` | Document ID, schema, revision, name, target, current JSON and update time |
| `config_revisions` | Document ID and revision, immutable JSON, source and creation time |
| `raw_config_snapshots` | Snapshot ID, document ID, core, private file path, digest, source and creation time |
| `managed_resources` | Resource ID, source, HTTP metadata, current content and status |
| `managed_resource_revisions` | Resource ID and revision, file, digest, creation time and error |
| `pending_preferences` | Singleton preference snapshot committed with a restored library |

DataStore contains settings, WebDAV credentials, Android package policy, the last request, resume state and proxy selections. Runtime logs are bounded JSON Lines. Generated session files live in the no-backup directory. See [ADR-004](../decisions/ADR-004-room-revision-storage.md).

## Upgrade paths

The legacy preferences store contains ordered IDs and per-profile keys. Read the name, source, core, interval, update time and original file reference. Migrate one profile at a time under a mutex. Preserve original bytes even if a native parser cannot normalize them. Store an explicit migration flag after Room commits. Existing source records and files remain available to the preceding application version. If interrupted after the commit, the next pass recognizes the existing subscription. A conflicting local document retains its identity. Failed records remain eligible for another migration attempt.

Document schema and Room database versions are independent. [ConfigMigration](../../app/src/main/java/com/tikara/moonveil/core/config/ConfigMigration.kt) adds merge and acknowledgement collections to schema 1. Schema 2 upgrades Shadowsocks cipher and HTTP or SOCKS username fields. Future schemas fail decoding. The library isolates records with an unreadable payload, mismatched ID or mismatched revision. Their revision list is available independently. Restoring an older entry writes a new revision.

Room migrations add managed resource and snapshot tables, ensure the raw snapshot table exists and add the pending preferences table. Schema changes must be tested against databases created at each supported version, following [Room migration guidance](https://developer.android.com/training/data-storage/room/migrating-db-versions).

## Archive format

[BackupArchive](../../app/src/main/java/com/tikara/moonveil/core/backup/BackupArchive.kt) writes ZIP format 2. `manifest.json` holds the format version, creation time and SHA-256 of `library.json`. The index contains all document revisions, raw snapshot descriptors, managed resources, their history and a selected settings snapshot. `content/<sha256>` stores one binary entry per distinct digest. A new private folder supplies restored relative paths. The input archive cannot nominate destination paths.

Backups contain subscription URLs, scripts, provider headers and endpoint credentials. The selected preference set excludes WebDAV credentials, controller secrets, runtime selections and age identity files. ZIP contents are unencrypted. A digest checks integrity against the index. It cannot authenticate the archive’s author. Only trusted archives should be restored.

The legacy directory ZIP lacks a revision manifest and is rejected. Individual native YAML and JSON files can be imported separately. A portable native configuration bundle is intended for a core and uses a different layout from the application backup.

## Commit and confirmation

```mermaid
sequenceDiagram
    participant User
    participant Backup as BackupRepository
    participant Files
    participant Room
    participant Settings as DataStore
    participant Service as VPN service
    User->>Backup: Choose archive and whether to restore settings
    Backup->>Files: Validate index, references, digests and available space
    Backup->>Files: Extract into a new library directory
    Backup->>Files: Save pre-restore archive
    Backup->>Room: Replace records and stage settings in one transaction
    Backup->>Settings: Apply selected settings and reconcile jobs
    Backup->>Room: Clear pending preferences
    opt Running session
        Backup->>Service: Apply restored revision or stop removed profile
        Backup->>Backup: Release restore lock before waiting
        Service-->>Backup: Confirm switch, stop or report failure
    end
    Backup-->>User: Report data and runtime outcomes
```

1. Reject missing, duplicate or extra archive entries, unsupported versions, invalid digests, missing snapshot references and insufficient capacity. The archive must decode and validate before the database changes.
2. Keep the staged files only after a successful transaction. A failed transaction leaves the previous library active. When settings are excluded, stage the current selection of local preferences.
3. After commit, reapply pending preferences, reconcile profile and resource jobs, configure daily backup and clear the marker. Application launch, boot, scheduled work and service startup perform recovery. Interrupted work before the database commit cannot expose a partially imported library.
4. A running service receives the exact prior session and restored revision. A deleted active profile is stopped. A different active session rejects the stale request. The consumer waits up to 90 seconds for confirmation outside the restore mutex. A timeout leaves the final runtime state unconfirmed.
5. A failed activation leaves the restored library in Room. The service tries to reopen the previous runtime. The UI identifies the pre-restore archive for an explicit data rollback. Database rollback and runtime rollback are separate operations. After a process death the saved request is evaluated against the committed library.

## Local and WebDAV history

Local archives are sorted by modification time. The automatic job creates a daily local archive within Android scheduling constraints. A file URL selects a single remote ZIP. A collection URL ends in a slash and uses timestamped archive names plus `moonveil-index.json`.

The [WebDAV client](../../app/src/main/java/com/tikara/moonveil/core/backup/WebDavClient.kt) reads the collection index before uploading and validates file names and uniqueness. A missing index returns HTTP 404. An existing empty JSON array is a valid index. The client sends a conditional create for each collection archive, uses `If-None-Match: *` to create a missing index and uses the observed ETag with `If-Match` to replace a versioned index. Redirects are disabled. The displayed history is scoped to the directory and account used for the request.

HTTP 412 reports a conflict and prompts a history refresh. A server without ETags cannot guarantee concurrent index updates. An interrupted index update can leave an uploaded archive outside the list. The local archive is retained. [Protocol tests](../../app/src/test/java/com/tikara/moonveil/core/backup/WebDavClientTest.kt) exercise these HTTP contracts on loopback. Real-server verification must cover the selected WebDAV implementation, credentials and TLS policy.
