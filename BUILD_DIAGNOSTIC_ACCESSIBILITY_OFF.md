# Diagnostic build: Accessibility registration disabled

This marker records the diagnostic installation test. The AccessibilityService implementation remains in source, but its service declaration is intentionally absent from the merged AndroidManifest.xml for this build. Restore the service declaration in a later update after the device installation test.
