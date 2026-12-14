#!/usr/bin/env python3
"""
Pre-generates the app's sentence library into MP3 files, once.

    python3 tools/voicegen/generate.py --list-voices mistral
    python3 tools/voicegen/generate.py --samples 3            # a few lines per language into tools/voicegen/out/samples
    python3 tools/voicegen/generate.py                        # everything missing, into app/src/main/assets/voice/audio
    python3 tools/voicegen/generate.py --lang el --force      # redo one language

Keys come from environment variables or tools/voicegen/.env (git-ignored):
MISTRAL_API_KEY, SUISSE_SPEECH_API_KEY, ELEVENLABS_API_KEY.
Only standard library modules are used, except for the optional local Chatterbox provider.
"""
import argparse
import base64
import json
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LINES = ROOT / "app/src/main/assets/voice/lines.json"
AUDIO = ROOT / "app/src/main/assets/voice/audio"
HERE = Path(__file__).resolve().parent


def load_env():
    env = HERE / ".env"
    if env.exists():
        for line in env.read_text().splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                os.environ.setdefault(k.strip(), v.strip())


def key(name):
    v = os.environ.get(name, "").strip()
    if not v:
        sys.exit(f"Missing {name}. Put it in tools/voicegen/.env or the environment.")
    return v


def http(method, url, headers, body=None, retries=4):
    data = json.dumps(body).encode() if body is not None else None
    for attempt in range(retries):
        req = urllib.request.Request(url, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                return r.read(), r.headers.get("Content-Type", "")
        except urllib.error.HTTPError as e:
            msg = e.read()[:500].decode(errors="replace")
            if e.code in (429, 500, 502, 503, 504) and attempt < retries - 1:
                wait = int(e.headers.get("Retry-After") or 2 ** (attempt + 1))
                print(f"  {e.code}, retrying in {wait}s")
                time.sleep(wait)
                continue
            raise SystemExit(f"HTTP {e.code} from {url}: {msg}")


# ---- providers ---------------------------------------------------------------------------

def mistral(text, cfg):
    raw, _ = http("POST", "https://api.mistral.ai/v1/audio/speech",
                  {"Authorization": "Bearer " + key("MISTRAL_API_KEY"), "Content-Type": "application/json"},
                  {"model": cfg.get("model", "voxtral-mini-tts-3-0"), "input": text,
                   "voice_id": cfg["voice"], "response_format": "mp3"})
    return base64.b64decode(json.loads(raw)["audio_data"])


def suisse(text, cfg):
    raw, ctype = http("POST", "https://api.suisse-speech.ch/v1/tts",
                      {"X-API-Key": key("SUISSE_SPEECH_API_KEY"), "Content-Type": "application/json"},
                      {"text": text, "model": cfg.get("model", "studio"), "voice": cfg.get("voice", "anna"),
                       "language": "de-CH", "dialect": cfg.get("dialect", "zurich"), "format": "mp3"})
    if "json" in ctype:
        raise SystemExit("Unexpected JSON answer from Suisse Speech: " + raw[:300].decode(errors="replace"))
    return raw


def elevenlabs(text, cfg):
    raw, _ = http("POST", f"https://api.elevenlabs.io/v1/text-to-speech/{cfg['voice']}?output_format=mp3_44100_128",
                  {"xi-api-key": key("ELEVENLABS_API_KEY"), "Content-Type": "application/json", "Accept": "audio/mpeg"},
                  {"text": text, "model_id": cfg.get("model", "eleven_multilingual_v2"),
                   "language_code": cfg.get("language_code", "el")})
    return raw


_chatterbox = None


def chatterbox(text, cfg):
    """Free, local, open-source (MIT) Chatterbox Multilingual with its built-in default voice.
    Needs `pip install chatterbox-tts` and ffmpeg. No reference clip is ever passed: no cloning."""
    global _chatterbox
    import subprocess
    import tempfile
    import wave
    from chatterbox.mtl_tts import ChatterboxMultilingualTTS
    if _chatterbox is None:
        import torch
        device = "cuda" if torch.cuda.is_available() else "cpu"
        _chatterbox = ChatterboxMultilingualTTS.from_pretrained(device=device)
    wav = _chatterbox.generate(text, language_id=cfg.get("language_id", "de"))
    with tempfile.TemporaryDirectory() as tmp:
        w = Path(tmp) / "a.wav"
        m = Path(tmp) / "a.mp3"
        # Write 16-bit PCM with the standard library (torchaudio.save needs extra codecs).
        pcm = (wav.squeeze().clamp(-1, 1) * 32767).to(dtype=__import__("torch").int16).cpu().numpy().tobytes()
        with wave.open(str(w), "wb") as f:
            f.setnchannels(1)
            f.setsampwidth(2)
            f.setframerate(_chatterbox.sr)
            f.writeframes(pcm)
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", str(w), "-b:a", "96k", str(m)], check=True)
        return m.read_bytes()


PROVIDERS = {"mistral": mistral, "suisse": suisse, "elevenlabs": elevenlabs, "chatterbox": chatterbox}


def list_voices(provider):
    """Prints one line per voice: id, name, languages, gender (and the raw JSON for other providers)."""
    if provider == "mistral":
        token, rows = None, []
        while True:
            url = "https://api.mistral.ai/v2/audio/voices?limit=100" + (f"&page_token={token}" if token else "")
            raw, _ = http("GET", url, {"Authorization": "Bearer " + key("MISTRAL_API_KEY")})
            data = json.loads(raw)
            rows += data.get("data", [])
            token = data.get("next_page_token")
            if not token:
                break
        for v in rows:
            print(f"{v.get('slug') or v.get('id')}\t{v.get('name')}\t{','.join(v.get('languages') or [])}\t{v.get('gender') or ''}\t{v.get('type')}")
        return
    if provider == "suisse":
        raw, _ = http("GET", "https://api.suisse-speech.ch/v1/tts/voices", {"X-API-Key": key("SUISSE_SPEECH_API_KEY")})
    elif provider == "elevenlabs":
        raw, _ = http("GET", "https://api.elevenlabs.io/v2/voices?page_size=100",
                      {"xi-api-key": key("ELEVENLABS_API_KEY")})
    else:
        sys.exit("unknown provider")
    print(json.dumps(json.loads(raw), indent=1, ensure_ascii=False)[:20000])


# ---- library -----------------------------------------------------------------------------

def library():
    data = json.loads(LINES.read_text())
    for step, kinds in data.items():
        if step.startswith("_"):
            continue
        for kind, langs in kinds.items():
            for lang, lines in langs.items():
                for i, text in enumerate(lines, start=1):
                    yield step, kind, lang, i, text, langs


def main():
    load_env()
    ap = argparse.ArgumentParser()
    ap.add_argument("--lang", action="append", help="only these languages (en, de, gsw, el)")
    ap.add_argument("--force", action="store_true", help="regenerate existing files")
    ap.add_argument("--samples", type=int, default=0, help="only N lines per language, into out/samples")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--list-voices", metavar="PROVIDER")
    ap.add_argument("--config", default=str(HERE / "voices.json"))
    ap.add_argument("--try-voices", action="append", default=[], metavar="LANG=ID,ID",
                    help="with --samples: generate the samples once per listed voice, to compare by ear")
    a = ap.parse_args()

    if a.list_voices:
        list_voices(a.list_voices)
        return

    cfg = json.loads(Path(a.config).read_text())
    trials = {}
    for t in a.try_voices:
        lang, ids = t.split("=", 1)
        trials[lang] = [v.strip() for v in ids.split(",") if v.strip()]
    counts, chars = {}, 0
    skipped = []
    for step, kind, lang, i, text, langs in library():
        if a.lang and lang not in a.lang:
            continue
        c = cfg.get(lang)
        if not c:
            continue
        if a.samples and (i != 1 or kind not in ("reminder", "checkback", "welldone") or counts.get(lang, 0) >= a.samples):
            continue
        if c.get("voice") == "SET_ME" and not a.dry_run and lang not in trials:
            sys.exit(f"Set a voice for '{lang}' in {a.config} first (see --list-voices).")
        # For Swiss German the source text can be the dialect draft (gsw) or the Standard German line (de).
        source = text
        if lang == "gsw" and c.get("source") == "de":
            source = langs["de"][i - 1]
        counts[lang] = counts.get(lang, 0) + 1
        voices = trials.get(lang) if a.samples and lang in trials else [c.get("voice")]
        for voice in voices:
            # A trial voice can name another provider: "chatterbox:default" or "mistral:<voice id>".
            vc = dict(c, voice=voice)
            vc.setdefault("language_id", lang if lang != "gsw" else "de")
            if voice and ":" in voice and voice.split(":", 1)[0] in PROVIDERS:
                prov, vid = voice.split(":", 1)
                vc = dict(c, provider=prov, voice=vid, language_id=lang if lang != "gsw" else "de")
                if prov != c["provider"]:
                    vc.pop("model", None)
            if a.samples:
                out_dir = HERE / "out/samples" / lang / (voice.replace(":", "-") if lang in trials else "")
            else:
                out_dir = AUDIO / lang
            out = out_dir / f"{step}.{kind}.{i}.mp3"
            if out.exists() and not a.force:
                continue
            chars += len(source)
            print(f"{lang} [{voice}] {out.name}: {source}", flush=True)
            if a.dry_run:
                continue
            try:
                audio = PROVIDERS[vc["provider"]](source, vc)
            except SystemExit as e:
                # A content filter can refuse a harmless line; skip it (the app falls back to the
                # tablet voice for that line) and report it at the end.
                if "guardrail" in str(e) or "moderation" in str(e):
                    print(f"  SKIPPED by the service's content filter: {lang} {out.name}", flush=True)
                    skipped.append(f"{lang} {out.name}: {source}")
                    continue
                raise
            out_dir.mkdir(parents=True, exist_ok=True)
            out.write_bytes(audio)
    print(f"Done. {sum(counts.values())} lines considered, {chars} characters sent.")
    if skipped:
        print(f"{len(skipped)} lines skipped by a content filter:")
        for line in skipped:
            print("  " + line)


if __name__ == "__main__":
    main()
