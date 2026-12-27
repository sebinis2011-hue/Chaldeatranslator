# GitHub Copilot instructions for ChaldeaTranslator

Read `/AGENTS.md` before starting work. Follow its project constraints and verification rules.

## Working style
- Act as an autonomous debugging and implementation agent: inspect the repository, trace the failure across modules, run the relevant checks, and propose a tested fix. Do not make the user restate errors already present in CI logs or issue reports.
- Start from the failing test, stack trace, workflow run, or reproducible behavior. Search for the owning implementation and its callers before editing.
- Separate root cause, contributing factors, and symptoms. Cite file paths and line numbers in explanations.
- Prefer minimal, reviewable patches with regression tests. Do not make unrelated refactors.
- Keep the user-facing explanation in clear Spanish when writing issues or PR descriptions.

## Architecture awareness
- This repository contains Android application code plus Python API/core tooling, scripts, glossary data, and tests. Verify which subsystem a report concerns before choosing commands.
- Python validation is defined in `.github/workflows/python-ci.yml`.
- Android validation is defined in `.github/workflows/android.yml`.
- Read the README and relevant docs before changing setup, runtime, API, or translation behavior.

## Translation and glossary safety
- Preserve the current model and prompt contracts unless the task explicitly requests a change.
- Do not add a term to the official Fate glossary without a trustworthy source and clear evidence of its canonical form and meaning.
- Keep Japanese source text, Spanish translation, and glossary metadata distinct. Do not silently translate proper names or override fixed terminology.
- Add tests for normalization, context selection, required terms, and fallback behavior when changing glossary or prompt logic.

## Runtime and privacy
- Preserve local-first behavior and loopback-only defaults. Do not expose local services to the LAN or internet.
- Never log source screenshots, personal content, tokens, or full user data.
- For Android changes, consider low-memory devices, model lifecycle, OCR capture timing, overlay identity, and 16 KB native-library alignment.
- Never download, commit, or package model weights unless explicitly requested and licensing/storage are verified.

## Completion report
Every task report must state: root cause, files changed, tests/builds executed, exact outcomes, and any unverified assumptions. Never report a build as passing unless the corresponding command or CI run actually passed.
