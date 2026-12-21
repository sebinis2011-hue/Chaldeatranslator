import re

from core.batch import format_batch_source


CONTENT_PROFILES = {
    "dialogue": {
        "genre": "video-game dialogue",
        "note": (
            "Render the exchange as natural spoken dialogue. Preserve each "
            "speaker's individual voice, social register, sarcasm, irony, "
            "humor, subtext, emotional intent, and conversational rhythm."
        ),
    },
    "narration": {
        "genre": "literary video-game narration",
        "note": (
            "Use fluent literary prose. Preserve atmosphere, imagery, pacing, "
            "descriptive detail, and narrative continuity; avoid flat or "
            "mechanical phrasing."
        ),
    },
    "thought": {
        "genre": "a character's internal thoughts",
        "note": (
            "Preserve the character's inner voice, uncertainty, emotion, "
            "contradictions, self-corrections, and subtext."
        ),
    },
    "ability": {
        "genre": "a fantasy-game ability description",
        "note": (
            "Use precise Fate terminology. Preserve mechanics, conditions, "
            "limitations, causal relationships, and the distinction between "
            "game effects and narrative description."
        ),
    },
}

BASE_HARD_CONSTRAINTS = [
    (
        "Translate the complete source faithfully. Do not add, omit, "
        "summarize, duplicate, or explain information."
    ),
    (
        "Do not invent events, motives, lore, relationships, or interpretations "
        "that are not supported by the source."
    ),
    (
        "Preserve sentence order, speaker turns, line breaks, paragraph "
        "boundaries, and meaningful formatting."
    ),
    (
        "Keep established character names, locations, titles, and proper "
        "names unchanged unless an explicit glossary mapping says otherwise."
    ),
]

BASE_SOFT_NOTES = [
    (
        "Target language: natural, neutral Latin American Spanish (es-419). "
        "Avoid Spain-specific vocabulary, pronouns, and idioms."
    ),
    (
        "Prefer idiomatic Spanish over word-for-word calques, but never change "
        "the source meaning, characterization, or emotional intensity."
    ),
    (
        "When the source is ambiguous, preserve that ambiguity instead of "
        "guessing or adding an explanation."
    ),
]


def _contains_source(text, source):
    """Check a source term without accepting partial ASCII word matches."""
    if not isinstance(source, str) or not source:
        return False

    if source.isascii():
        pattern = r"(?<!\w)" + re.escape(source) + r"(?!\w)"
        return re.search(pattern, text, flags=re.IGNORECASE) is not None

    return source.casefold() in text.casefold()


def _as_source_list(value):
    if isinstance(value, str):
        return [value]
    if isinstance(value, list):
        return [item for item in value if isinstance(item, str) and item]
    return []


def _single_line(value):
    return " ".join(str(value).split())


def select_relevant_terms(glossary, source_text=None):
    """Return only glossary entries whose source term occurs in the input.

    source_text=None retains the legacy behavior of returning every valid
    entry, for callers that use this helper outside prompt construction.
    """
    if not isinstance(glossary, dict):
        return []

    terms = glossary.get("terms", [])
    if not isinstance(terms, list):
        return []

    if source_text is None:
        return [term for term in terms if isinstance(term, dict)]

    if not isinstance(source_text, str) or not source_text:
        return []

    selected = []
    for term in terms:
        if not isinstance(term, dict):
            continue
        sources = _as_source_list(term.get("source", []))
        if any(_contains_source(source_text, item) for item in sources):
            selected.append(term)

    return selected


def _build_glossary_constraints(glossary, source_text=None):
    """Separate mandatory glossary mappings from context-sensitive guidance."""
    if not isinstance(glossary, dict):
        return [], []

    rules = glossary.get("rules", {})
    if not isinstance(rules, dict):
        rules = {}

    preserve_fixed = rules.get("preserve_fixed_terms", True)
    respect_context = rules.get("respect_context", True)
    hard_constraints = []
    soft_notes = []

    if rules.get("do_not_translate_proper_names", True):
        hard_constraints.append(
            "Preserve established proper names; apply an explicit glossary "
            "mapping only when one is provided."
        )

    if (
        preserve_fixed
        and rules.get("do_not_replace_with_synonyms", True)
    ):
        hard_constraints.append(
            "Do not replace fixed Fate/FGO glossary translations with synonyms."
        )

    if rules.get("canon_only", False):
        soft_notes.append(
            "Use established Fate/FGO canon terminology. Do not import "
            "fan-fiction terminology or assumptions."
        )

    for term in select_relevant_terms(glossary, source_text):
        mode = term.get("mode")
        target = term.get("target")
        sources = _as_source_list(term.get("source", []))

        if not target or not sources:
            continue

        source_label = ", ".join(sources)
        term_id = term.get("id") or source_label

        if mode in ("fixed", "preserve") and preserve_fixed:
            for source_term in sources:
                hard_constraints.append(
                    f"Terminology mapping: {source_term} -> {target}. "
                    "Keep the target spelling exactly as written."
                )
        elif mode == "contextual" and respect_context:
            soft_notes.append(
                f"Context-sensitive term ({term_id}): {source_label}. "
                f"Prefer {target} only when the Fate/FGO context supports "
                "that sense; do not force it in unrelated meanings."
            )
        else:
            continue

        note = term.get("notes")
        if note:
            soft_notes.append(
                f"Glossary note for {term_id}: {_single_line(note)}"
            )

    return hard_constraints, soft_notes


def build_glossary_rules(glossary, source_text=None):
    """Return readable glossary instructions, preserving the legacy helper."""
    hard, notes = _build_glossary_constraints(glossary, source_text)
    return hard + notes


def _build_constraint_sections(
    text,
    glossary=None,
    content_type="dialogue",
    context=None,
    character=None,
    extra_hard_constraints=(),
):
    """Build the numbered [Hard Constraint]/[Note] lines for one prompt."""
    if content_type not in CONTENT_PROFILES:
        raise ValueError(f"Perfil desconocido: {content_type}")

    profile = CONTENT_PROFILES[content_type]
    hard_constraints = list(BASE_HARD_CONSTRAINTS)
    soft_notes = list(BASE_SOFT_NOTES)
    soft_notes.append(profile["note"])

    if glossary is not None:
        glossary_hard, glossary_notes = _build_glossary_constraints(
            glossary,
            source_text=text,
        )
        hard_constraints.extend(glossary_hard)
        soft_notes.extend(glossary_notes)

    hard_constraints.extend(extra_hard_constraints)

    if character:
        speaker = _single_line(character)
        soft_notes.append(
            f"Main speaker/character: {speaker}. Preserve the established "
            "voice of this character; do not invent personality traits."
        )

    if context:
        reference = _single_line(context)
        soft_notes.append(
            "Narrative reference context (use only to resolve continuity, "
            f"pronouns, and meaning; do not translate or reproduce it): {reference}"
        )

    constraints = [
        *(f"{index}. [Hard Constraint] {rule}"
          for index, rule in enumerate(hard_constraints, start=1)),
        *(f"{index}. [Note] {note}"
          for index, note in enumerate(
              soft_notes,
              start=len(hard_constraints) + 1,
          )),
    ]
    return profile, constraints


def build_translation_prompt(
    text,
    glossary=None,
    content_type="dialogue",
    context=None,
    character=None,
):
    """Build an Index-Translate instTrans-style constrained translation prompt."""
    if not isinstance(text, str) or not text.strip():
        raise ValueError("El texto que se va a traducir esta vacio.")

    profile, constraints = _build_constraint_sections(
        text,
        glossary=glossary,
        content_type=content_type,
        context=context,
        character=character,
    )

    return (
        f"Please translate the following {profile['genre']} into Spanish "
        "and strictly follow all constraints.\n\n"
        "[Source]\n"
        f"{text}\n\n"
        "[Constraints]\n"
        + "\n".join(constraints)
        + "\n\nOutput only the translation without any explanation."
    )


BATCH_BLOCK_CONSTRAINT = (
    "The source is divided into numbered blocks, each starting with a "
    "marker such as [[OCR_001]]. Return exactly one translated block for "
    "every marker: repeat the same marker immediately before each "
    "translation, keep the original block order, translate each block "
    "independently, and never merge, split, reorder, or omit blocks."
)


def build_batch_translation_prompt(
    blocks,
    glossary=None,
    content_type="dialogue",
    context=None,
    character=None,
):
    """Build one instTrans-style prompt for several OCR blocks.

    ``blocks`` is a sequence of ``(index, text)`` tuples whose indices
    are consecutive starting at 1. The glossary is selected from the
    union of all block texts so terminology rules cover every block.

    Returns ``(prompt, source_text)`` where ``source_text`` is the
    concatenated block text used for glossary selection (useful for
    tests and diagnostics).
    """
    source = format_batch_source(blocks)
    union_text = "\n\n".join(text.strip() for _, text in blocks)

    profile, constraints = _build_constraint_sections(
        union_text,
        glossary=glossary,
        content_type=content_type,
        context=context,
        character=character,
        extra_hard_constraints=(BATCH_BLOCK_CONSTRAINT,),
    )

    prompt = (
        f"Please translate the following {profile['genre']} into Spanish "
        "and strictly follow all constraints.\n\n"
        "[Source]\n"
        f"{source}\n\n"
        "[Constraints]\n"
        + "\n".join(constraints)
        + "\n\nOutput every translation prefixed by its own marker "
          "([[OCR_001]], [[OCR_002]], ...) without any explanation."
    )
    return prompt, union_text
