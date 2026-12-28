# Profiles, providers and Geo resources

## Sources and versions

[ProfileRepository](../../app/src/main/java/com/tikara/moonveil/core/profile/ProfileRepository.kt) updates configuration documents that have a source. The document owns the target core and revision. Its source holds the location, refresh interval, User-Agent, proxy preference and time of the last refresh that changed the content. The file picker requests persistent read access when the storage provider supports it. Restoring a content URI on another device may require selecting the file again.

A URL update uses the configured User-Agent and can use a running local HTTP or mixed listener. An authenticated listener may require credentials that the update client does not provide. A TUN-only session may have no such port. The [network security configuration](../../app/src/main/res/xml/network_security_config.xml) permits cleartext on loopback. Remote sources should use HTTPS.

[Applying a source](../../app/src/main/java/com/tikara/moonveil/core/profile/ProfileRepository.kt) reads and validates a new subscription before saving it. A new address, identity file, User-Agent or proxy preference also triggers a fresh read and validation. If the content matches the previous snapshot, the new source can reuse its ID. Editing only the title or interval saves the profile without a download. Validation failure leaves the previous head and the editable form available.

An ordinary refresh compares the decoded content to the saved main snapshot. Identical content with unchanged metadata needs no write. Changed usage, quota or expiry can create a revision without reloading the session. A new snapshot must pass native validation for the current mode. A concurrent edit invalidates the revision token. Batch refresh visits remote sources in display order and reports errors by document ID.

On the first remote download an empty interval permits the server’s `Profile-Update-Interval` in hours. An explicit zero selects manual updates. `Subscription-Userinfo` supplies upload, download, total bytes and expiry. Encrypted content is decrypted with the selected age identity before comparison. The source retains the file URI and the local snapshot holds the plaintext.

## Attached files and native provider caches

[ProfileDocumentsProvider](../../app/src/main/java/com/tikara/moonveil/core/config/ProfileDocumentsProvider.kt) presents the main file and a tree of relative paths through the system picker. Remote subscription originals are read-only. Local main-file writes use a temporary draft and validate changed content on close. An attachment edit creates a snapshot. Changing or removing a directory updates the affected path map in one revision. Restoring a revision can recover the previous tree.

[ConfigRepository](../../app/src/main/java/com/tikara/moonveil/core/config/ConfigRepository.kt) resolves HTTP providers under `noBackupFilesDir/providers/<profile-id>`. The cache key covers section, provider name, URL, headers and any matching attachment ID. An explicit relative path supplies the displayed path. Otherwise the app uses `providers/proxies/<encoded-name>.yaml` or `providers/rules/<encoded-name>.<format>`.

The picker and file page derive visible caches from the saved native source. They show existing files with valid, nonconflicting paths. Browsing does not run scripts or fetch data. Providers introduced only by a transformation may therefore be absent. A cached resource can be exported, replaced or edited into an independent attachment. Automatic downloads and directories containing them have no rename or delete action. Encrypted cache entries retain their downloaded bytes.

Subscription validation can prefetch missing HTTP resources with their headers and size limit. Requests with a provider proxy or a bundle path are left to the core. When a matching attachment exists, it seeds a separate cache on the next generation. The running session keeps its own path. Deleting the profile removes its provider cache.

## Managed files

[ResourceRepository](../../app/src/main/java/com/tikara/moonveil/core/resource/ResourceRepository.kt) owns proxy providers, rule providers and Geo data. A record stores an ID, kind, format, URL, name, headers, interval, HTTP validators, server version, SHA-256 digest, local path, last success, last error and modification time. Revision rows retain the path and digest used by that version.

```mermaid
flowchart TD
    Schedule[Manual or scheduled refresh] --> HTTP[Conditional GET]
    HTTP -->|304 and local file exists| Metadata[Update success metadata]
    HTTP -->|New response| Temp[Write private temporary file]
    Temp --> Check[Validate format and compute digest]
    Check -->|Valid| File[Publish by digest]
    File --> DB[Compare modification time and commit metadata]
    DB -->|Content changed| Event[Notify active service]
    Event -->|Resource in running session| Generate[Validate and reload expected revision]
    Check -->|Invalid| Error[Record error and retain prior file]
    HTTP -->|Error| Error
```

Proxy YAML requires a proxies array, rule YAML requires a payload array, JSON source rules require a rules array, and SRS requires its signature. Downloaded Geo files receive a nonempty and non-HTML check. Manual imports use the [embedded verifier](../../native/bridge/bridge.go). It checks MMDB readability and requires a usable `CN` entry for each DAT type. Actual schema support depends on the target core when the resource is used. The content hash detects changes and archive corruption. It does not attest to publisher identity.

Mihomo copies managed providers under `providers/` using relative paths. Xray loads supported Geo files from its asset directory. sing-box uses local source or binary rule sets. A provider with a required request header must have a local copy for a target that cannot express the header. Core-native URL providers and app-managed resources have different update owners.

## File types and target selection

| Resource | Representation |
| --- | --- |
| Proxy provider | Mihomo YAML with a `proxies` array |
| Mihomo rule provider | YAML or text with `domain`, `ipcidr` or `classical` behavior. MRS supports domain and IP prefix rules. |
| sing-box rule set | JSON source or SRS binary |
| GeoIP and GeoSite | DAT assets for Mihomo and Xray. Each file name can appear only once per configuration. |
| Country and ASN | MMDB files for Mihomo. The country database and GeoIP DAT are alternative lookup sources. |

The document stores rule behavior on the provider reference. This allows two profiles to use different sets of rules. The editor offers formats appropriate to the resource kind and the target validator checks the selected combination against the [Mihomo provider options](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/constant/provider/interface.go). For MRS, the core checks the compressed header and encoded behavior during [native parsing](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/rules/provider/mrs_reader.go).

Mihomo [selects the GeoIP database](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/component/geodata/init.go) with `geodata-mode`. The generator sets it for DAT and clears it for MMDB. The loader verifies the configured file and can request a replacement if the file is missing or invalid. Xray looks up [geoip.dat and geosite.dat](https://github.com/XTLS/Xray-core/blob/v26.12.22/common/geodata/rule_parser.go) under the asset directory. To verify a local import, use a known test prefix and confirm the core reads the supplied file.

Selecting a valid history entry makes it active and discards previous HTTP validators. A resource cannot be deleted while the active session or a current document references it. A historical document may need its resources restored separately.

## Bundled Mihomo data

[Gradle](../../app/build.gradle.kts) runs [build-geo.ps1](../../scripts/build-geo.ps1) with the upstream commit and SHA-256 values in [geo.properties](../../gradle/geo.properties). Each ABI package includes the five assets. During validation and live generation, the app fills missing files in a separate working directory for each operation.

| Effective setting or use | Working file |
| --- | --- |
| `geodata-mode: true` | `geoip.dat` |
| `geodata-mode: false` | `geoip.metadb` unless a supported database such as `country.mmdb` or `geoip.db` is present |
| Site and ASN lookups | `geosite.dat` and `ASN.mmdb`, the latter from `GeoLite2-ASN.mmdb` |
| A rule provider specifies `path-in-bundle` | `BundleMRS.7z`, for example `geo/geosite/cn.mrs` inside the archive |

Attachments and bound resources are staged first. Local imports fill vacant filenames before the bundled data. A rule provider can load a cached file or extract an available archive entry before attempting a network fetch. Offline use still requires a saved profile and any other referenced resources. The app does not automatically include these assets in graph exports, backups or other cores’ sessions.

## Scheduling and failure behavior

[ProfileScheduler](../../app/src/main/java/com/tikara/moonveil/core/profile/ProfileScheduler.kt) uses persisted [JobScheduler](https://developer.android.com/reference/android/app/job/JobScheduler) jobs keyed by kind and object ID. URL and resource updates require network connectivity. File sources and local backup do not. Zero disables the job. Positive intervals respect Android’s minimum period, and the system can defer execution.

The job checks the current object before refreshing, propagates cancellation and records failures in the runtime journal. Scheduling is reconciled on profile initialization, boot, package replacement and restore. A changed resource emits an in-process update. Only a referencing session can reload, and the expected document revision must still match. A later edit requires explicit reload. The [runtime service](runtime-control.md) serializes these actions with stop and switch commands.
