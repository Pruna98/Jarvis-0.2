# Jarvis 0.5 — Unified UI and 3D Integration Specification

Status: implementation baseline for branch `jarvis-3d-unified-ui`. This document is a checklist, not a claim that every item has passed runtime validation.

## Product boundaries

- The app is private and targets the owner's Android device.
- The local coordinator remains the authority for routing, permissions, archive access, and action approval.
- Model providers are peers. Gemma E2B and Gemma E4B are local model variants under LiteRT-LM. Gemini, Groq, and GPT are cloud providers with equal task permissions when enabled; GPT is normally disabled and enabled manually.
- No model receives direct access to the Room database, complete archive, or unrestricted file system. The coordinator supplies only task-scoped context.
- No archive fragment is sent to a cloud model without explicit user permission.
- A model must not expand its own permissions or perform sensitive actions without the required user confirmation.
- Device thermal warnings are informational. Jarvis reports temperature and Android thermal throttling; it does not attempt to cool the phone or automatically cancel work solely because of a warning.

## Screen map

### Home / Core
- Central 3D core is the visual anchor.
- No humanoid figure on the home screen.
- Voice status, waveform, conversation, and text command input remain accessible.
- Archive entry is available from the home screen and voice command.
- Horizontal navigation from the home page: swipe right to Statistics (page 0), swipe left to Analytics (page 2).

### Statistics (first information screen)
Purpose: answer "What is the current state of Jarvis and the phone?"
- Live device metrics where Android exposes them: CPU/process load, available and total RAM, battery percentage and charging state, temperature/thermal status, app storage availability.
- Runtime state of Gemma E2B, Gemma E4B, Gemini, Groq, and GPT.
- Voice service, microphone permission, accessibility readiness, network state.
- No task-quality assessments, development recommendations, skill proposals, or permission-expansion proposals belong here.

### Analytics (second information screen)
Purpose: answer "How well is Jarvis working and what should improve?"
- Completed task history and user ratings.
- Accuracy, success/failure, recurring errors, strengths, weaknesses.
- Proposals for new prompt skills.
- Proposals for expanding permissions/capabilities, presented for user review only.
- Problems and unresolved issues.
- GPT enable/disable and credential controls belong here, not in Statistics.

### Archive entry and browser
- Archive entry uses a distinct transition into the archive environment.
- Separate day (gold) and night (cyan) archive cabinets.
- Date shelves, calendar filtering, calls and important items.
- Playback must remain bound to the selected Room entry; transcript and audio must never silently refer to different records.
- Player state and position should survive UI recomposition and orientation changes.
- Archive storage is app-scoped and protected; never imply that the app can capture both sides of cellular calls on ordinary Android without privileged access.

## 3D scene resources

Three GLB assets are generated reproducibly by `tools/generate_jarvis_3d_assets.py` and embedded in the APK:
- `models/jarvis_core.glb`
- `models/jarvis_hologram_android.glb`
- `models/jarvis_archive_chamber.glb`

The CI validator decompresses each resource and verifies GLB v2 headers and declared lengths inside the final APK. This proves packaging and file integrity, not visual correctness on the target device.

## Device and model readiness

- Target test device: OnePlus Nord 6, Android 16, 12 GB RAM.
- Gemma E2B and E4B are separate downloadable model assets. Do not load both simultaneously during ordinary operation; comparative benchmarking may load/test them sequentially or under a controlled test.
- Before a heavy task, inspect available RAM, CPU load, temperature/thermal status, battery and storage where supported.
- If resources are insufficient, explain the limitation and propose chunking or a later retry; do not pretend the task completed.
- When cloud models are disabled or unavailable, report the actual reason: capability/technical limitation, model uncertainty, or device resource limitation.

## Release acceptance gates

1. Source and dependency checks pass.
2. News Core and app unit tests pass.
3. APK builds reproducibly.
4. APK contains all three valid GLB resources.
5. Compose screens compile; CI runs a UiAutomator screenshot flow on an Android emulator for home, Statistics, Analytics, and Archive. The test stores screenshots and a window-hierarchy dump even when an assertion fails. A green run proves those automated navigation checks on the emulator, not visual fidelity on the owner's phone.
6. Install and launch on the OnePlus Nord 6; inspect each screen in portrait and landscape.
7. Verify gestures, archive entry, Room-backed statistics/analytics, audio selection, model state and permission boundaries.
8. Only after these checks may the APK be described as ready for owner testing. CI cannot prove device runtime behavior.

## Known Android limitations

- Android does not allow an ordinary third-party app to record both sides of cellular calls using public APIs; privileged `CAPTURE_AUDIO_OUTPUT` access is not available to normal apps.
- Microphone foreground-service and boot-start behavior is constrained by Android version and user-visible permission requirements.
- CPU frequency and hardware thermal controls are not freely controllable by ordinary apps.
