"""Bundle the 4x4 native Compose fixture renders for offline review."""
from pathlib import Path
import base64

ROOT = Path(__file__).resolve().parents[1]
GALLERY = ROOT / "app/build/gallery"
DEST = ROOT / "docs/UI-REVIEW.html"
MODES = dict(music="Μουσική", mic="Μικρόφωνο", local="Τοπικό clip", route="Απώλεια εξόδου")
VIEWS = dict(air="On Air", kiosk="Kiosk", studio="Studio", health="System · Health")


def render():
    head = """<!doctype html><html lang="el"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Cave FM · 16 καταστάσεις</title>
<style>
*{box-sizing:border-box}body{margin:auto;max-width:1650px;padding:3vw;background:#0b0f14;color:#edf4fa;font:16px/1.5 system-ui}
strong{color:#76dcff}h1{letter-spacing:-.04em;margin:8px 0;font-size:clamp(28px,4vw,48px)}
p{color:#a9bacb;max-width:73ch}small{font:13px monospace;letter-spacing:1px;color:#d8f999}
button{color:#edf4fa;background:#101822;border:1px solid #2a3848;border-radius:8px;padding:12px 18px;font:inherit;cursor:pointer}
button[aria-pressed=true]{color:#08222d;background:#76dcff}button:focus-visible{outline:3px solid #ffcc82}
nav{display:flex;flex-wrap:wrap;gap:8px;margin:22px 0}
section{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,290px),1fr));gap:18px}
section[hidden]{display:none}figure{margin:0}img{border-radius:16px;max-width:100%;border:1px solid #2a3848}
figcaption{font-weight:600;margin-bottom:8px}
</style><small>CAVE FM　/　ANDROID　·　15.12.2026</small>
<h1>Τέσσερις όψεις <strong>του σταθμού</strong></h1>
<p>Στιγμιότυπα των στοιχείων Compose σε Robolectric με ελεγχόμενα δεδομένα, χωρίς τις μπάρες πλοήγησης.
Οι χρόνοι και τα ονόματα είναι δείγματα. Δεν πρόκειται για μετρήσεις του S22.</p>"""
    result = [head, '<nav aria-label="Κατάσταση">']
    for mode, label in MODES.items():
        result.append(f'<button data-mode="{mode}" aria-pressed="{str(mode=="music").lower()}">{label}</button>')
    result.append('</nav>')
    for mode, label in MODES.items():
        result.append(f'<section id="{mode}" {"" if mode=="music" else "hidden"}>')
        for view, title in VIEWS.items():
            raw = (GALLERY / f"{view}_{mode}.png").read_bytes()
            assert raw[:8] == b"\x89PNG\r\n\x1a\n"
            encoded = base64.b64encode(raw).decode("ascii")
            result.append(f'<figure><figcaption>{title}</figcaption><img alt="{title} · {label}" src="data:image/png;base64,{encoded}"></figure>')
        result.append('</section>')
    result.append("""<script>
const buttons=document.querySelectorAll('button')
buttons.forEach(b=>b.onclick=()=>{
 buttons.forEach(c=>c.setAttribute('aria-pressed',String(c===b)))
 document.querySelectorAll('section').forEach(p=>p.hidden=p.id!==b.dataset.mode)
})
</script></html>""")
    DEST.write_text("\n".join(result),encoding="utf-8")


if __name__ == "__main__":
    render()
