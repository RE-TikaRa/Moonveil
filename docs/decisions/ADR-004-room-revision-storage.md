# ADR-004 Room revision storage

## Status

Accepted

## Decision

Use [Room](https://developer.android.com/training/data-storage/room) for the document head, revision log, raw snapshot references, managed resource versions and pending preference changes. Large original files and resources live in private files. [DataStore](https://developer.android.com/topic/libraries/architecture/datastore) owns application preferences, the last start request and per-profile selections.

A document update compares the current revision, writes the new head and inserts the immutable revision in one Room transaction. Snapshot bytes are written before committing their reference. Restoration validates a separate file tree and records pending preferences in the transaction that replaces the library. The service confirms a requested runtime switch after the transaction. Recovery details are in [persistence and migration](../design/data-migration.md).

## Rationale and alternatives

One preferences blob would require rewriting the library on every small edit. Keeping imported files alone gives no transaction across a document and its history. SQLite transactions cover the database only. A separate file tree and an explicit record of remaining work allow recovery between the database and preference writes.
