# Jarvis 0.5 — 3D room and swipe release candidate

This commit contains the integrated 3D room navigation candidate.
- Home has no archive button; archive is reached by horizontal swipe.
- Pager order: archive, device statistics, home/core, analytics.
- The core sphere is positioned above screen center.
- A perspective floor grid and dark horizon are rendered on the home scene.
- Application ID restored to com.example.jarvis; versionCode is 8.
- AccessibilityService registration remains absent from the manifest; Kotlin implementation remains in source.
