"""Runs real FGO sample lines through Hy-MT3 (llama-server) with the repo's glossary prompt.

CI-only simulation: prints the prompt glossary hits, the model output and timing.
Not the Android app: same model family and prompt builder (core/prompts.py), server CPU.
"""
import json, sys, time, urllib.request
sys.path.insert(0, ".")
from core.prompts import build_translation_prompt

LINES = [
    "カルデアのマスターは、レイシフトで特異点へ向かう。",
    "聖杯戦争に召喚されたサーヴァントは、宝具を解放する。",
    "アルトリアは約束された勝利の剣を放った。",
    "Master, the Servant is ready to use her Noble Phantasm.",
]
glossary = json.load(open("glossary/fate.json"))
for text in LINES:
    prompt = build_translation_prompt(text, glossary)
    body = json.dumps({"messages": [{"role": "user", "content": prompt}],
                       "temperature": 0, "max_tokens": 160}).encode()
    req = urllib.request.Request("http://127.0.0.1:8080/v1/chat/completions", body,
                                 {"Content-Type": "application/json"})
    t0 = time.time()
    out = json.load(urllib.request.urlopen(req, timeout=300))
    dt = time.time() - t0
    print(f"\nORIGEN : {text}\nESPAÑOL: {out['choices'][0]['message']['content'].strip()}\n({dt:.1f} s)", flush=True)
