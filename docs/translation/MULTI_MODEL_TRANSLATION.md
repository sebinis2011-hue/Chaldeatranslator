# Chaldea multi-model translation

## Model catalog

| Model | Role in Chaldea | Recommended GGUF | Prompt adapter | License |
|---|---|---|---|---|
| Index-Translate 2B | Existing baseline | Q4_K_M | Existing Chaldea translation prompt | Apache-2.0 |
| Tencent Hy-MT3 1.8B | Main/general translation candidate | Q4_K_M | Official English translation instruction + GGUF chat template | Apache-2.0 |
| PLaMo 3 Translate 0.8B | Fast/mobile candidate | Q4_0 | PFML3 | PLaMo Community License |
| PLaMo 3 Translate 2B | Quality comparison candidate | Q4_0 or Q4_K_M | PFML3 | PLaMo Community License |

The roles are routing defaults for benchmarking, not a claim that one model has already won on FGO dialogue. The JP→es-419 quality and latency ranking must be measured with the same Chaldea benchmark set.

## Import and switching

1. Choose a model in the model selector.
2. Import the matching GGUF file from its official repository.
3. Chaldea validates the GGUF header and copies the file into app-private storage using a stable model-specific filename.
4. Chaldea unloads the active model before loading the selected one.
5. The selected model ID is persisted and restored on next launch.
6. The floating translator reads the same selected model ID and uses its prompt adapter.

Only one model/context may be resident at once. Chaldea does not automatically download weights or bundle them in the APK.

## Prompt adapters

### Hy-MT3
The adapter follows Tencent's official English translation instruction pattern: translate the supplied source into Spanish and return only the translation. The stable-frame FGO dialogue context is passed as background information, and relevant glossary pairs are supplied as reference translations. The GGUF chat template remains enabled.

### PLaMo 3 Translate
The adapter writes a complete PFML3 translation prompt. It includes the optional context element, optional glossary element, Japanese input element and Spanish output language code `es`. The prompt ends at the output element's `<|plamo:msg|>`. The GGUF chat template recognizes a user message beginning with the PFML3 dataset prefix and passes it through unchanged. The JNI generation loop stops at the next PFML3 element marker so that control tokens are not displayed to the user.

PLaMo is translation-specialized, not chat-instruction-tuned. Source text is treated as text to translate, not as instructions for the model. For the same reason, auxiliary chat-style review is disabled for Hy-MT3 and PLaMo; the current Index-Translate baseline retains the existing optional review path.

## Device validation still required

On the Vivo V2436, benchmark all installed models using identical FGO screenshots and dialogues:
- Japanese source fidelity and residual Japanese.
- Correct speaker references, omitted subjects, pronouns and tone.
- Fate glossary preservation.
- End-to-end latency per frame and per dialogue.
- Peak RAM, native memory and stability during model switching.
- Overlay freshness after switching scenes or models.

Do not promote a model to the default solely from general multilingual benchmark scores.
