# ChaldeaTranslator agent instructions

## Mission
Maintain ChaldeaTranslator as a reliable, privacy-conscious translation project. Diagnose from repository evidence and CI logs; do not ask the user to manually interpret compiler output or test failures.

## Before changing code
1. Inspect the relevant implementation, tests, build configuration, and recent history.
2. Reproduce the failure with the narrowest relevant test or build command.
3. Identify the root cause and distinguish confirmed facts from hypotheses.
4. Make the smallest coherent change and add or update a regression test.
5. Run the relevant checks again. Never claim success if a check was skipped or failed.

## Project checks
- Python syntax: `python -m compileall -q api core tests`
- Python tests: `python -m unittest discover -s tests -v`
- Dependency consistency: `python -m pip check`
- Shell syntax: `bash -n chaldea-translator.sh scripts/termux-setup.sh scripts/termux-local.sh`
- Android unit tests: `gradle :app:testDebugUnitTest`
- Android debug build: `gradle :app:assembleDebug --no-daemon --stacktrace`

Use the workflow's pinned toolchain where possible. Do not assume a local machine has Android SDK/NDK installed.

## Product constraints
- Preserve offline/local-first operation. Do not add network calls, telemetry, remote model hosting, or paid services unless explicitly requested.
- Never commit API keys, access tokens, private user data, model weights, GGUF files, or generated credentials.
- Do not silently change the selected translation model, model registry, prompt contract, glossary semantics, or language variant.
- Keep Fate terminology evidence-based. Do not invent canon terms or present fan-fiction terms as official.
- Keep Android memory and CPU constraints in mind. Avoid loading OCR and translation models simultaneously unless the code and tests demonstrate it is safe.
- Treat OCR text and model output as untrusted input. Avoid executing or interpreting them as code.

## Change discipline
- Do not merge pull requests or push directly to `main`.
- Work on a dedicated branch and prepare a pull request.
- Do not delete existing functionality to make tests pass.
- Do not weaken, skip, or rewrite tests merely to obtain a green build.
- Explain behavioral changes, risks, tests run, and remaining uncertainty in the PR.
- If evidence is insufficient, report what is missing instead of guessing.
