# Profiles, providers and Geo resources

## Sources and versions

[ProfileRepository](../../app/src/main/java/com/tikara/moonveil/core/profile/ProfileRepository.kt) updates configuration documents that have a source. The document owns the target core and revision. Its source holds the location, refresh interval, User-Agent, proxy preference and time of the last refresh that changed the content. The file picker requests persistent read access when the storage provider supports it. Restoring a content URI on another device may require selecting the file again.

A URL update uses the configured User-Agent and can use a running local HTTP or mixed listener. An authenticated listener may require credentials that the update client does not provide. A TUN-only session may have no such port. The [network security configuration](../../app/src/main/res/xml/network_security_config.xml) permits cleartext on loopback. Remote sources should use HTTPS.

Changes to a source create a revision. Updates compare the downloaded bytes with the current snapshot. A new snapshot is validated for the running mode before saving. A concurrent edit invalidates the revision token. An identical download leaves the revision history and running connections unchanged. Failed updates preserve the previous snapshot. A batch refresh visits only remote sources in display order and reports errors by document ID.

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

Proxy YAML requires a proxies array, rule YAML requires a payload array, JSON source rules require a rules array, and SRS requires its signature. A Geo file receives a basic nonempty and non-HTML check. Actual schema support depends on the target core when the resource is used. The content hash detects changes and archive corruption. It does not attest to publisher identity.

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

## Scheduling and failure behavior

[ProfileScheduler](../../app/src/main/java/com/tikara/moonveil/core/profile/ProfileScheduler.kt) uses persisted [JobScheduler](https://developer.android.com/reference/android/app/job/JobScheduler) jobs keyed by kind and object ID. URL and resource updates require network connectivity. File sources and local backup do not. Zero disables the job. Positive intervals respect Android’s minimum period, and the system can defer execution.

The job checks the current object before refreshing, propagates cancellation and records failures in the runtime journal. Scheduling is reconciled on profile initialization, boot and restore. A changed resource emits an in-process update. Only a referencing session can reload, and the expected document revision must still match. A later edit requires explicit reload. The [runtime service](runtime-control.md) serializes these actions with stop and switch commands.
