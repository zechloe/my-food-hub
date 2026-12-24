"""Makes the app's page from the working page.

Usage: python3 tools/page.py folder-of-the-working-page
Leaves out everything marked as sample and every comment, and adds the phone side of the page: tools/app.js, ai.js and out.js.
"""
import pathlib, re, sys

here = pathlib.Path(__file__).parent
src = pathlib.Path(sys.argv[1])

def read(name):
    s = (src / name).read_text(encoding="utf-8")
    assert s.count("/*<sample>*/") == s.count("/*</sample>*/"), name
    s = re.sub(r"/\*<sample>\*/.*?/\*</sample>\*/", "", s, flags=re.S)
    s = re.sub(r"<!--sample-->.*?<!--/sample-->", "", s, flags=re.S)
    return s

def tidy(s):
    s = re.sub(r"(?:(?<=\s)|^)/\* .*? \*/", "", s, flags=re.S | re.M)
    s = re.sub(r"[ \t]+// [^\n]*", "", s)
    return re.sub(r"\n\s*\n+", "\n", s).strip() + "\n"

app = read("app.js")
app, n = re.subn(r'<div class="ver">[^<]*</div>', '<div class="ver">My Food Hub ${FH.version()}</div>', app)
assert n == 1
js = [tidy(read(f)) for f in ("data.js", "fooddata.js", "logos.js")]
js += ["let PAL = {};\n", "let S;\n", tidy(app), tidy(read("food.js")), (here / "app.js").read_text(encoding="utf-8"), (here / "ai.js").read_text(encoding="utf-8"), (here / "out.js").read_text(encoding="utf-8"), tidy(read("look.js"))]
page = f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>My Food Hub</title>
<style>
{tidy((src / "style.css").read_text(encoding="utf-8"))}</style>
</head><body>
<div id="app">
  <div id="live" hidden></div>
  <header id="top"></header>
  <main id="view" tabindex="-1"></main>
  <footer id="foot"></footer>
  <div id="shade" hidden></div>
  <div id="sheet" role="dialog" aria-modal="true" hidden></div>
  <div id="toast" role="status"></div>
</div>
""" + "".join(f"<script>\n{s}</script>\n" for s in js) + "</body></html>\n"
assert page.count("</script>") == len(js)
for bad in ("For Testing", "For testing", "Sample", "sample", "pretend", "Pretend", "made-up", "Made-up", "real app", "window.claude", "Claude", "MY_FOOD", "localStorage", "cdnjs", "https://", "@"):
    hits = [m.start() for m in re.finditer(re.escape(bad), page)]
    if bad == "@":
        hits = [i for i in hits if not re.match(r"@(media|keyframes|font-face|supports)", page[i:])]
    if bad == "https://":  # the page only completes an address that was typed
        hits = [i for i in hits if not page[i:].startswith("https://' + a")]
    assert not hits, (bad, page[max(0, hits[0] - 80):hits[0] + 80])
out = here.parent / "app/src/main/assets/index.html"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(page, encoding="utf-8")
print("page:", len(page), "characters")
