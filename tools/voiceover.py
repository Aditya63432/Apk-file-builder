"""Reference prompt-driven voiceover engine (same logic as the Android app).

Usage:
  python voiceover.py script.txt out.wav "marathi female happy"

Script syntax (also used by the app):
  [hindi male news]      -> switch voice for the lines that follow
  [pause 1.5]            -> 1.5 seconds of silence
  Plain text             -> spoken with the current voice; English words inside
                            Hindi/Marathi text are spoken by a matching English voice.
"""
import re, sys
import numpy as np

OUT_SR = 24000

# ---------------------------------------------------------------- catalog
# engine, pack, sid, gender, langs it is good for, accent, name
VOICES = [
    # Kokoro Indian voices: speak Hindi, Marathi and Indian-accent English
    dict(id="kokoro_hf_alpha", name="Ananya (Kokoro)", engine="kokoro", sid=31, gender="f", langs=["hi", "mr", "en"], accent="in"),
    dict(id="kokoro_hf_beta", name="Kavya (Kokoro)", engine="kokoro", sid=32, gender="f", langs=["hi", "mr", "en"], accent="in"),
    dict(id="kokoro_hm_omega", name="Arjun (Kokoro)", engine="kokoro", sid=33, gender="m", langs=["hi", "mr", "en"], accent="in"),
    dict(id="kokoro_hm_psi", name="Vikram (Kokoro)", engine="kokoro", sid=34, gender="m", langs=["hi", "mr", "en"], accent="in"),
    # Piper Hindi voices (also read Marathi)
    dict(id="piper_pratham", name="Pratham (Piper)", engine="piper", pack="hi_IN-pratham-medium", sid=0, gender="m", langs=["hi", "mr"], accent="in"),
    dict(id="piper_priyamvada", name="Priyamvada (Piper)", engine="piper", pack="hi_IN-priyamvada-medium", sid=0, gender="f", langs=["hi", "mr"], accent="in"),
    dict(id="piper_rohan", name="Rohan (Piper)", engine="piper", pack="hi_IN-rohan-medium", sid=0, gender="m", langs=["hi", "mr"], accent="in"),
]
_K_EN = {0: "alloy", 1: "aoede", 2: "bella", 3: "heart", 4: "jessica", 5: "kore", 6: "nicole", 7: "nova", 8: "river", 9: "sarah", 10: "sky",
         11: "adam", 12: "echo", 13: "eric", 14: "fenrir", 15: "liam", 16: "michael", 17: "onyx", 18: "puck",
         20: "alice", 21: "emma", 22: "isabella", 23: "lily", 24: "daniel", 25: "fable", 26: "george", 27: "lewis"}
_PREF = [3, 16, 21, 26]  # heart, michael, emma, george: best defaults
for sid, n in sorted(_K_EN.items(), key=lambda kv: (kv[0] not in _PREF, kv[0])):
    g = "f" if sid <= 10 or 20 <= sid <= 23 else "m"
    acc = "us" if sid < 20 else "gb"
    VOICES.append(dict(id=f"kokoro_{n}", name=f"{n.title()} ({'US' if acc == 'us' else 'UK'})", engine="kokoro", sid=sid, gender=g, langs=["en"], accent=acc))

# styles for the Marathi pro model (AI4Bharat RASA); others approximate with speed
STYLES = {"assistant": 0, "angry": 1, "book": 3, "conversation": 4, "digital": 5, "disgust": 6, "fear": 7,
          "happy": 8, "news": 10, "sad": 12, "surprise": 14, "wiki": 16}
STYLE_SPEED = {"happy": 1.06, "angry": 1.1, "sad": 0.88, "fear": 1.08, "surprise": 1.05, "news": 1.02, "book": 0.95}

KEYWORDS = {
    "lang": {"mr": ["marathi", "मराठी"], "hi": ["hindi", "हिंदी", "हिन्दी"], "en": ["english", "इंग्रजी", "अंग्रेजी", "अंग्रेज़ी"]},
    "gender": {"m": ["male", "man", "boy", "men", "पुरुष", "आदमी", "मुलगा", "लड़का", "deep", "bass"],
               "f": ["female", "woman", "girl", "lady", "महिला", "स्त्री", "औरत", "मुलगी", "लड़की"]},
    "accent": {"us": ["american", "us"], "gb": ["british", "uk"], "in": ["indian", "desi"]},
    "style": {"happy": ["happy", "excited", "cheerful", "खुश", "आनंदी"], "angry": ["angry", "anger", "गुस्सा", "राग", "रागावलेला"],
              "sad": ["sad", "दुखी", "दुःखी", "उदास"], "news": ["news", "बातमी", "समाचार", "खबर"], "fear": ["fear", "scared", "horror", "डर", "भीती"],
              "surprise": ["surprise", "surprised", "हैरान", "आश्चर्य"], "book": ["story", "storytelling", "book", "कहानी", "कथा", "गोष्ट"],
              "conversation": ["conversation", "casual", "chat", "बातचीत", "गप्पा"], "assistant": ["assistant", "alexa"],
              "disgust": ["disgust"], "digital": ["digital"], "wiki": ["wiki", "documentary", "डॉक्युमेंटरी"]},
    "speed": {0.8: ["slow", "slowly", "धीरे", "हळू"], 1.2: ["fast", "quick", "तेज", "जलद"]},
}


def parse_prompt(prompt, base=None):
    p = dict(base or {})
    words = re.findall(r"[\w\u0900-\u097F]+", prompt.lower())
    for field, table in KEYWORDS.items():
        for val, keys in table.items():
            if any(w in keys for w in words):
                p[field] = val
    for v in VOICES:  # explicit voice name, e.g. "priyamvada" or "heart"
        first = v["name"].split()[0].lower()
        if first in words:
            p["voice"] = v["id"]
    return p


# ---------------------------------------------------------------- language detection
MR_HINTS = ["आहे", "आहेत", "आणि", "नाही", "होते", "आपण", "मी", "तुम्ही", "आम्ही", "करूया", "चला", "ळ", "च्या", "ला ", "मध्ये"]
HI_HINTS = ["है", "हैं", "और", "नहीं", "था", "थी", "हम", "आप", "में", "का ", "की ", "के ", "रहे", "चलिए", "यह", "वह"]


def detect_devanagari_lang(text):
    mr = sum(text.count(h) for h in MR_HINTS)
    hi = sum(text.count(h) for h in HI_HINTS)
    return "mr" if mr > hi else "hi"


def split_runs(text):
    """Split into (script, text) runs: 'dev' Devanagari, 'lat' Latin. Neutral chars stick to the current run."""
    runs, cur, kind = [], "", None
    for ch in text:
        k = "dev" if "\u0900" <= ch <= "\u097F" else "lat" if ch.isascii() and ch.isalpha() else None
        if k and kind and k != kind:
            # move a trailing space/punct-less boundary cleanly
            runs.append((kind, cur)); cur = ""
        if k:
            kind = k
        cur += ch
    if cur.strip():
        runs.append((kind or "lat", cur))
    # merge tiny latin runs (e.g. single letters) into neighbours is not needed; keep simple
    return [(k, t) for k, t in runs if re.search(r"[\w\u0900-\u097F]", t)]


def pick_voice(p, lang):
    if p.get("voice"):
        v = next(v for v in VOICES if v["id"] == p["voice"])
        if lang in v["langs"]:
            return v
        # same person can't speak this language: fall back by gender
        p = dict(p, gender=v["gender"], accent=v["accent"])
    cands = [v for v in VOICES if lang in v["langs"]]
    if p.get("gender"):
        cands = [v for v in cands if v["gender"] == p["gender"]] or cands
    if lang == "en":
        acc = p.get("accent", "in")
        cands = [v for v in cands if v["accent"] == acc] or cands
    return cands[0]


# ---------------------------------------------------------------- engines (python reference)
_ENG = {}
M = "/home/claude/models"


def engine(v, lang):
    import sherpa_onnx as so
    key = (v["engine"], v.get("pack"), lang if v["engine"] == "kokoro" else "")
    if key in _ENG:
        return _ENG[key]
    if v["engine"] == "kokoro":
        d = f"{M}/kokoro-int8-multi-lang-v1_0"
        klang = {"hi": "hi", "mr": "mr", "en": "en-gb" if v["accent"] == "gb" else "en-us"}[lang]
        lex = f"{d}/lexicon-gb-en.txt" if klang == "en-gb" else f"{d}/lexicon-us-en.txt" if klang == "en-us" else ""
        mc = so.OfflineTtsModelConfig(kokoro=so.OfflineTtsKokoroModelConfig(model=f"{d}/model.int8.onnx", voices=f"{d}/voices.bin",
                                      tokens=f"{d}/tokens.txt", data_dir=f"{d}/espeak-ng-data", lexicon=lex, lang=klang), num_threads=2)
    else:
        d = f"{M}/vits-piper-{v['pack']}"
        mc = so.OfflineTtsModelConfig(vits=so.OfflineTtsVitsModelConfig(model=f"{d}/{v['pack']}.onnx", tokens=f"{d}/tokens.txt",
                                      data_dir=f"{d}/espeak-ng-data"), num_threads=2)
    _ENG[key] = so.OfflineTts(so.OfflineTtsConfig(model=mc))
    return _ENG[key]


def synth(v, lang, text, speed):
    import sherpa_onnx as so
    t = engine(v, lang)
    g = so.GenerationConfig(); g.sid = v["sid"]; g.speed = speed
    a = t.generate(text, g)
    x = np.asarray(a.samples, dtype=np.float32)
    if a.sample_rate != OUT_SR:
        n = int(len(x) * OUT_SR / a.sample_rate)
        x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x).astype(np.float32)
    return x


def render(script, default_prompt=""):
    state = parse_prompt(default_prompt)
    out, log = [], []
    sil = lambda s: np.zeros(int(OUT_SR * s), np.float32)
    for line in script.splitlines():
        line = line.strip()
        if not line:
            out.append(sil(0.35)); continue
        m = re.match(r"^\[(.+?)\]\s*(.*)$", line)
        if m:
            tag, line = m.group(1), m.group(2)
            pm = re.match(r"pause\s*([\d.]+)?", tag.strip().lower())
            if pm:
                out.append(sil(float(pm.group(1) or 1)))
            else:
                state = parse_prompt(tag, {k: state[k] for k in ("speed",) if k in state})
            if not line:
                continue
        speed = state.get("speed", 1.0) * STYLE_SPEED.get(state.get("style"), 1.0)
        main_lang = state.get("lang")
        for kind, run in split_runs(line):
            lang = "en" if kind == "lat" else (main_lang if main_lang in ("hi", "mr") else detect_devanagari_lang(line))
            v = pick_voice(state, lang)
            if kind == "lat" and v["accent"] != "in" and state.get("voice"):
                pass
            # keep the same person across languages when possible
            if kind == "lat" and lang == "en" and main_lang != "en":
                main_v = pick_voice(state, main_lang if main_lang in ("hi", "mr") else "hi")
                if "en" in main_v["langs"]:
                    v = main_v
                else:
                    v = pick_voice(dict(state, gender=main_v["gender"], accent="in", voice=None), "en")
            log.append(f"{v['name']:<22} {lang}  {run.strip()[:50]}")
            out.append(synth(v, lang, run.strip(), speed))
            out.append(sil(0.08))
    return np.concatenate(out), log


if __name__ == "__main__":
    import soundfile as sf
    script = open(sys.argv[1], encoding="utf-8").read()
    audio, log = render(script, sys.argv[3] if len(sys.argv) > 3 else "")
    audio = audio / max(1e-6, np.abs(audio).max()) * 0.9
    sf.write(sys.argv[2], audio, OUT_SR, subtype="PCM_16")
    print("\n".join(log))
    print(f"{len(audio)/OUT_SR:.1f}s")
