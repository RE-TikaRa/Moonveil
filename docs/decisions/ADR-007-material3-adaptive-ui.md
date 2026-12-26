# ADR-007 Material 3 adaptive UI

## Status

Accepted

## Decision

Use [NavigationSuiteScaffold](https://developer.android.com/develop/ui/compose/layouts/adaptive/build-adaptive-navigation) with Home, Configuration and Tools. Each destination owns a set of scrollable Material tabs. Use the [adaptive list-detail layout](https://developer.android.com/develop/ui/compose/layouts/adaptive/list-detail) for documents and their editors. Follow the [project design rules](../UI_GUIDELINES.md) for components, interaction states and motion.

## Rationale and alternatives

A separate top-level destination for every editor makes phone navigation crowded. A fixed two-pane layout cannot adapt to posture or window resizing. The Material suite selects the navigation surface and the pane navigator owns back navigation. Shared view models retain the running service state across page changes.

## Verification

Exercise narrow and expanded windows, folding and unfolding, font scaling, TalkBack semantics, permission denial and activity recreation while selecting a document. Selection, error feedback and form actions must stay reachable.
