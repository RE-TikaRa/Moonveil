# ADR-007 Material 3 adaptive UI

## Status

Accepted

## Decision

Use [NavigationSuiteScaffold](https://developer.android.com/develop/ui/compose/layouts/adaptive/build-adaptive-navigation) with Home, Proxies, Profiles, Tools and Settings. Profiles and Tools each retain their selected tab. Use the [adaptive list-detail layout](https://developer.android.com/develop/ui/compose/layouts/adaptive/list-detail) for documents and their editors. Follow the [project design rules](../UI_GUIDELINES.md) for components, interaction states and motion.

## Rationale and alternatives

A separate top-level destination for every editor makes phone navigation crowded. A fixed two-pane layout cannot adapt to posture or window resizing. The Material suite selects the navigation surface from the current window and posture. The list-detail navigator owns pane history. The full-window text editor and settings subpages handle dismissal within their own screens. Shared view models retain the running service state across page changes.

## Verification

Exercise narrow and expanded windows, folding and unfolding, font scaling, TalkBack semantics, permission denial and activity recreation while selecting a document. Verify that closing the editor or scanner returns to its source, that unsaved subscription changes can be retained and that [startup diagnostics](../design/connections-and-diagnostics.md) are accessible before the profile library loads.
