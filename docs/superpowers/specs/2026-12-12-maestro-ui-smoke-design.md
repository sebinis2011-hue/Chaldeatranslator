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
- The standard GitHub-hosted Linux runner is x86_64. API 35 `google_apis` x86_64 emulator images have reported ARM64 native-code translation support, but compatibility must be verified against this app's packaged native libraries in our own workflow.

## Approaches considered

1. **Maestro Cloud / hosted device service:** simple device coverage, but introduces a paid service or trial dependency. Rejected because the target is a free workflow.
2. **Build a separate x86_64 APK:** possible, but requires every native dependency (llama.cpp, OpenCV and ONNX Runtime) to package and run for x86_64. It adds build complexity and can mask ABI-specific behavior. Defer unless the arm64 emulator path fails.
3. **Test the existing arm64 APK on API 35 `google_apis` x86_64 using ARM translation:** recommended first experiment. Community reports show this can work with `arm64-v8a` APKs on API 35 Google APIs images. This is not a guarantee; the first workflow must record install/launch and native-library load diagnostics. If it fails, only then evaluate a CI-only x86_64 variant.

## Design

- Add a separate GitHub Actions UI smoke job that starts an API 35 `google_apis` x86_64 emulator with KVM and ARM native-code translation, then first attempts to install the existing arm64 debug APK. Record `ro.product.cpu.abilist`, `adb install` output, app launch result and linker/native-load errors.
- Install a pinned open-source Maestro CLI version and run the repository's Maestro YAML flows only after installation and launch pass.
- Do not change `abiFilters` or create an x86_64 build for the first attempt. If ARM translation fails, preserve diagnostics and only then evaluate a separate x86_64 test variant, requiring all native dependencies to support it.
- Keep the existing arm64 build, 16 KB alignment checks, and APK artifact job intact.
- First flow should launch the app and verify only stable visible UI elements confirmed from the actual Compose screens. Add navigation/settings checks only where the current app exposes reliable labels or accessibility text.
- Always upload Maestro output, screenshots, emulator logcat, and test APK with `if: always()` so failed runs remain diagnosable.
- Use least-privilege workflow permissions (`contents: read`) and pin third-party GitHub Actions to stable major versions or immutable SHAs according to repository conventions.

## Acceptance criteria

- Existing arm64 APK build and native alignment checks remain unchanged in behavior.
- The existing arm64 APK installs and launches on the API 35 Google APIs x86_64 emulator through ARM translation, or the workflow records a reproducible blocker before any ABI change.
- Maestro runs at least one real UI smoke flow on the emulator after launch succeeds.
- A failed Maestro run still uploads diagnostic artifacts.
- No paid cloud service, model download, or change to the Termux installation is introduced.
- Workflow results are readable through the GitHub connector for follow-up analysis.
