# Maestro Android UI Smoke Tests Design

Date: 2026-12-12
Repository: `sebinis2011-hue/Chaldeatranslator`
Implementation branch: `test/maestro-ui-smoke`
Base: `feature/android-translation-assistant`

## Intent

Add a small, free-to-run Android UI smoke-test lane for the experimental native ChaldeaTranslator app. GitHub Actions should build the app, run Maestro flows against an Android emulator, and preserve screenshots and logs as workflow artifacts so ChatGPT can inspect failures. This is intended to catch launch, navigation, and basic screen regressions before asking the user to install a new APK on the Vivo.

## Goals

- Keep all work isolated from `main`, PR #11, PR #12, and the Termux project.
- Use the open-source Maestro CLI, not Maestro Cloud.
- Exercise app launch and stable, user-visible navigation/settings surfaces.
- Save Maestro output, screenshots, and relevant logcat output as GitHub Actions artifacts.
- Keep the phone APK build targeting `arm64-v8a`; do not silently replace its ABI or release artifact.
- Make the CI workflow manually runnable and trigger it for changes on this branch / its pull request.

## Non-goals

- Do not claim the emulator test validates GGUF model loading, translation quality, OCR accuracy, screen capture permissions, overlay behavior, or Vivo performance.
- Do not download or bundle a GGUF model.
- Do not alter translation prompts, model selection, native inference behavior, PR #11, PR #12, or Termux scripts.
- Do not require paid Maestro Cloud, BrowserStack, TestMu, or Firebase Test Lab.

## Current repository facts

- Android app ID / namespace: `com.sebinis2011.chaldeatranslator`.
- Android `minSdk = 28`, `targetSdk = 35`.
- Current native ABI filter is only `arm64-v8a`.
- Current Android workflow runs JVM unit tests, assembles an arm64 APK, verifies 16 KB native ELF / APK alignment, and uploads the APK.
- Current workflow already supports `workflow_dispatch`.
- The standard GitHub-hosted Linux runner is x86_64. An arm64-only APK cannot be assumed installable on its Android x86_64 emulator.

## Approaches considered

1. **Maestro Cloud / hosted device service:** simple device coverage, but introduces a paid service or trial dependency. Rejected because the target is a free workflow.
2. **Only add Maestro flows but run them on the existing arm64 APK:** does not solve the ABI mismatch on the normal x86_64 GitHub runner. Rejected unless a compatible ARM emulator runner is proven available at no cost.
3. **Use a CI-only x86_64 debug build for the emulator, while retaining the arm64 phone APK build:** recommended. Keep the production/device artifact unchanged, build a separate x86_64 debug APK for the hosted emulator, run Maestro against it, and upload test reports/screenshots/logs. This isolates test ABI from the user's phone build.

## Design

- Add a CI-selectable ABI setting for the debug test build (default remains `arm64-v8a`; CI UI lane explicitly requests `x86_64`). Confirm all packaged native dependencies support x86_64 before enabling the emulator lane. If any dependency does not, stop and report the blocker rather than weakening native packaging checks or changing the phone APK.
- Add a separate GitHub Actions UI smoke job that starts an x86_64 Android emulator at API 35, installs the x86_64 debug APK, installs a pinned Maestro CLI version, and runs the repository's Maestro YAML flows.
- Keep the existing arm64 build, 16 KB alignment checks, and APK artifact job intact.
- First flow should launch the app and verify only stable visible UI elements confirmed from the actual Compose screens. Add navigation/settings checks only where the current app exposes reliable labels or accessibility text.
- Always upload Maestro output, screenshots, emulator logcat, and test APK with `if: always()` so failed runs remain diagnosable.
- Use least-privilege workflow permissions (`contents: read`) and pin third-party GitHub Actions to stable major versions or immutable SHAs according to repository conventions.

## Acceptance criteria

- Existing arm64 APK build and native alignment checks remain unchanged in behavior.
- A separate x86_64 test APK is produced only for the emulator lane.
- Maestro runs at least one real UI smoke flow on the emulator.
- A failed Maestro run still uploads diagnostic artifacts.
- No paid cloud service, model download, or change to the Termux installation is introduced.
- Workflow results are readable through the GitHub connector for follow-up analysis.
