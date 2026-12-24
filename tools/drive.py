"""Drives the real app on the emulator through its page, with a computer voice. Used by phone-test.sh."""
import json, re, subprocess, time, urllib.request
import websocket

A = "app.myfoodhub"
def adb(*c):
    return subprocess.run(["adb", *c], capture_output=True, text=True).stdout.strip()
def sh(c):
    return adb("shell", c)

class Page:
    def __init__(self, want):
        for _ in range(60):
            pid = sh("pidof " + A)
            if pid:
                adb("forward", "tcp:9333", "localabstract:webview_devtools_remote_" + pid)
                try:
                    pages = json.load(urllib.request.urlopen("http://localhost:9333/json"))
                except Exception:
                    pages = []
                for p in pages:
                    if want(p["url"]):
                        self.ws = websocket.create_connection(p["webSocketDebuggerUrl"], suppress_origin=True, timeout=120)
                        self.n = 0
                        time.sleep(1)
                        return
            time.sleep(1)
        raise AssertionError("no page")
    def js(self, code):
        self.n += 1
        self.ws.send(json.dumps({"id": self.n, "method": "Runtime.evaluate", "params": {"expression": code, "awaitPromise": True, "returnByValue": True}}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get("id") == self.n:
                r = m["result"]
                assert "exceptionDetails" not in r, r
                return r["result"].get("value")

def shot(name):
    time.sleep(1.5)
    with open("screens/%s.png" % name, "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
def top():
    return sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'")
def saved():
    return json.loads(sh("run-as %s cat files/data/state.json" % A))
def main_page():
    return Page(lambda u: u.endswith("index.html"))

def wait(p, code, secs, every=1):
    for _ in range(int(secs / every)):
        if p.js(code):
            return time.time()
        time.sleep(every)
    raise AssertionError("waited %s seconds for %s" % (secs, code))
def files():
    return sh("run-as %s ls -l files/rec" % A)
def note():
    return sh("dumpsys notification --noredact | grep -E 'pkg=%s|android.title|actions=|\\] \"' | head -20" % A)

p = main_page()
time.sleep(3)
shot("01-first-open")
assert p.js("cur().s") == "hello"
print("permissions", p.js("FH.perms()"))
for x in ("RECORD_AUDIO", "POST_NOTIFICATIONS"):
    sh("pm grant %s android.permission.%s" % (A, x))
p.js("onShow();A.helloDone()")
shot("02-home")
print("version", p.js("FH.version()"), "free", p.js("freeNow()"))
adb("push", "test.wav", "/data/local/tmp/test.wav")
sh("chmod 644 /data/local/tmp/test.wav; run-as %s cp /data/local/tmp/test.wav files/test.wav" % A)
assert "test.wav" in sh("run-as %s ls files" % A)

# recording before the speech model is here: it waits, and is finished by itself later
p.js("newSetup();N.making='first test';startRec()")
time.sleep(12)
print("first", p.js("JSON.stringify([R.pos,R.st,R.wave.length])"))
shot("03-recording-without-model")
p.js("A.dl()")
time.sleep(5)
print("model", p.js("FH.model()"))
p.js("A.rstop();A.saveRec()")
time.sleep(2)
shot("04-waiting-for-model")
assert p.js("!!S.E[0].txWait"), "should be waiting"
t = time.time()
for _ in range(180):
    m = p.js("FH.model()")
    if m.startswith("ready"):
        break
    if _ % 6 == 0:
        print("model", m, flush=True)
    assert not m.startswith("failed"), "the download failed"
    time.sleep(5)
print("model ready after", round(time.time() - t), "s")
assert m.startswith("ready")
t = time.time()
wait(p, "S.E[0].tx.length>0", 120)
print("first words after", round(time.time() - t, 1), "s:", p.js("JSON.stringify(S.E[0].tx)"))
shot("05-first-finished")

# live words, in the background and with the screen off
p.js("newSetup();N.making='creamy pasta';startRec()")
time.sleep(9)
shot("06-live-words")
live = p.js("R.lines.filter(l=>l.x).length")
print("live lines at", p.js("R.pos"), live)
assert live >= 1, "no live words"
print(note())
sh("cmd statusbar expand-notifications"); shot("07-notification"); sh("cmd statusbar collapse")
sh("input keyevent HOME"); time.sleep(1); sh("input keyevent SLEEP"); time.sleep(12)
sh("input keyevent WAKEUP"); sh("wm dismiss-keyguard"); sh("am start -n %s/.MainActivity" % A); time.sleep(2)
p = main_page()
pos = p.js("R.pos")
print("after sleeping", pos, p.js("JSON.stringify(R.lines)"))
assert pos > 20, "it stopped with the screen off"

# paused, played back, recorded over
time.sleep(5)
p.js("pauseRec()")
wait(p, "R.st=='pause'", 5)
time.sleep(4)
shot("08-paused")
before = p.js("JSON.stringify([R.dur,R.lines])")
print("paused", before)
p.js("R.pos=3;A.rplay()"); time.sleep(3)
print("playing at", p.js("R.pos"), p.js("FH.playing()"))
assert 4 < p.js("R.pos") < 8, "playing back while paused"
p.js("A.rplay()")
p.js("R.pos=9;resumeRec(1)"); time.sleep(4)
p.js("pauseRec()"); time.sleep(3)
print("recorded over", p.js("JSON.stringify([R.pos,R.dur,R.lines])"))
assert abs(p.js("R.dur") - json.loads(before)[0]) < .2, "recording over changed the length"
p.js("resumeRec()"); time.sleep(3)

# Pause, Resume and Stop in the notification, with the app in the background
def title():
    return sh("dumpsys notification --noredact | grep 'android.title='")
def press(what):
    print(what, sh("su 0 am start-foreground-service -n %s/.RecordService -a %s" % (A, what)).replace("\n", " "))
    for _ in range(8):
        time.sleep(1)
        print("  ", title().split("\n")[0].strip(), files().split("\n")[1:2])
sh("input keyevent HOME"); time.sleep(1)
press("pause"); assert "Paused at" in title(), title()
press("resume"); assert "(Recording)" in title(), title()
press("stop"); assert "Stopped at" in title(), title()
sh("am start -n %s/.MainActivity" % A); time.sleep(3)
p = main_page()
assert p.js("cur().s") == "save", p.js("cur().s")
p.js("A.keepRec()"); time.sleep(2)
assert p.js("R.st+cur().s") == "recrec"

# the app is killed in the middle: the recording is still there
dur = p.js("R.dur")
sh("run-as %s kill -9 $(pidof %s)" % (A, A)); time.sleep(2)
sh("am start -W -n %s/.MainActivity" % A); time.sleep(3)
p = main_page()
time.sleep(1)
shot("09-came-back")
back = p.js("R.dur")
print("killed at", dur, "came back with", back)
assert back >= dur - .5 and p.js("R.st") == "pause"
p.js("shut();A.rback();A.rstop()")
shot("10-save")
p.js("D.title='Test Pasta';A.saveRec()")
t = time.time()
shot("11-finishing")
wait(p, "!S.E[0].busy&&S.E[0].tx.length>0", 180)
print("finished after", round(time.time() - t, 1), "s:", p.js("JSON.stringify(S.E[0].tx)"))
said = p.js("S.E[0].tx.map(l=>l.x||'').join(' ').toLowerCase()")
assert "pasta" in said and "cup" in said, said
for _ in range(60):
    if json.loads(p.js("FH.recMeta(S.E[0].id)"))["st"] == "done":
        break
    time.sleep(1)
print(files())
print(p.js("JSON.stringify([S.E.map(e=>[e.id,e.dur,size(e)]),JSON.parse(FH.recMeta(S.E[0].id)).st])"))
assert ".wav" not in files() or ".wave" in files() and not re.search(r"\.wav\b", files()), "the full-size sound should be gone"

# playing a saved recording
i = p.js("S.E[0].id")
for at in (0, 5.3, 12.7):
    p.js("FH.play(%r,%s,1)" % (i, at)); time.sleep(1)
    print("asked for", at, "then a second later", p.js("FH.playing()"))
p.js("FH.hush()")
p.js("A.word(0,{dataset:{w:S.E[0].tx.findIndex(l=>l.x)+'|2'}})"); time.sleep(1); shot("12-playing")
print("P", p.js("JSON.stringify(P)"))
assert p.js("P.on") == 1
p.js("A.pp()")
ogg = subprocess.run(["adb", "exec-out", "run-as", A, "cat", "files/rec/%s.ogg" % i], capture_output=True).stdout
import base64
print("OGG", base64.b64encode(ogg).decode())

# recipes, a second listen and ideas, with the test's own answers in Google's and the PC's place
import helper, wave, io
helper.start()
sh("run-as %s sh -c 'echo http://10.0.2.2:8765/v1beta/models/ > files/google.txt'" % A)
assert "10.0.2.2" in sh("run-as %s cat files/google.txt" % A)
print("waiting recipes", p.js("JSON.stringify(S.E.map(e=>e.rcp))"))
assert p.js("S.E[0].rcp.st+S.E[0].rcp.why") == "waitnokey"
p.js("A.go('ai');A.aiKey('gem')"); p.js("$('#aik').value='bad-key'"); p.js("A.ask(0)")
wait(p, "/Didn.t Accept/.test($('#sheet').textContent)", 20)
p.js("A.ask(0)"); p.js("$('#aik').value='TEST-google-key'"); shot("12a-key"); p.js("A.ask(0)")
wait(p, "/Your Words and Google/.test($('#sheet').textContent)", 20); p.js("A.ask(0)")
wait(p, "S.E.every(e=>e.rcp&&e.rcp.st=='draft')", 60)
path, head, body = [x for x in helper.LOG if x[0].endswith(":generateContent")][0]
print("asked", path, len(body), {k: v for k, v in head.items() if k.lower() not in ("x-goog-api-key",)})
assert "cup" in body.decode().lower() and head.get("x-goog-api-key") == "TEST-google-key"
keys = sh("run-as %s cat shared_prefs/keys.xml" % A)
assert "TEST-google-key" not in keys and "gem" in keys, "the key must be locked"
assert "TEST-google-key" not in sh("run-as %s cat files/data/state.json" % A)
p.js("shut();nav=[{s:'home'},{s:'recipe',id:S.E[0].id}];draw()"); shot("12b-recipe")
print("recipe screen", p.js("cur().s"), p.js("JSON.stringify(S.E[0].rcp.R)"))
q = p.js("""(()=>{const b=[...document.querySelectorAll('[data-a=listen2]')][0];if(!b)return 0;b.click();return 1})()""")
assert q, "no Second Listen button"
p.js("A.ask(0)"); wait(p, "S.E[0].rcp.R.qs.some(q=>q.heard)", 30)
clip = json.loads(helper.LOG[-1][2])["contents"][0]["parts"][1]["inlineData"]
w = wave.open(io.BytesIO(base64.b64decode(clip["data"])))
print("clip", clip["mimeType"], w.getframerate(), w.getnchannels(), round(w.getnframes() / w.getframerate(), 2), "s")
import numpy
x = numpy.frombuffer(w.readframes(w.getnframes()), dtype="int16"); print("loudest", abs(x.astype(int)).max())
assert 1 < len(x) / w.getframerate() < 60 and abs(x.astype(int)).max() > 1000, "the clip should have sound in it"
time.sleep(1); shot("12c-second-listen")
# the free limit is used up, so the PC writes it
helper.MODE["gem"] = "limit"
p.js("S.pc='http://10.0.2.2:8765';FH.putKey('pc','TEST-pc-key');Q.mode='use';Q.use=['Tofu'];getIdeas();0")
wait(p, "Q.out&&!Q.out.busy", 60); print("ideas", p.js("JSON.stringify([Q.out.L&&Q.out.L.length,Q.out.why,S.used])")); shot("12d-ideas")
assert p.js("Q.out.L.length") == 5 and "PC" in p.js("S.used")
assert helper.LOG[-1][1].get("Authorization") == "Bearer TEST-pc-key"
p.js("nav=[{s:'home'}];draw()")

# closed and opened again, everything is still there
sh("am force-stop " + A)
sh("am start -W -n %s/.MainActivity" % A)
p = main_page()
assert p.js("S.E.length+','+S.E[0].title") == "2,Test Pasta"
p.js("A.hub('wheel')"); shot("13-wheel")
sh("input keyevent BACK"); time.sleep(1); assert p.js("cur().s") == "home"
p.js("A.lkPal('Fig and Honey')"); shot("14-another-palette")
# lists come in from a file
p.js("""importLists(new File([JSON.stringify({inventory:[{item:'Test beans',location:'Pantry',quantity:'2 unopened cans'}],takeout:[],stores:['Test Store']})],'x.json'))""")
time.sleep(1); p.js("A.ask(0)")
assert p.js("foods().length+storesNow().join()") == "1Costco,Test Store"
p.js("loadXL()"); time.sleep(2); assert p.js("typeof XLSX") == "object"
p.js("A.hub('settings')"); shot("15-settings"); p.js("$('#view').scrollTop=9999"); shot("16-settings-end")
# deleting for good removes the sound too
p.js("S.E[0].recDel=Date.now();A.purge(S.E[0].id+'|rec');A.ask(0)"); time.sleep(1)
assert i not in files(), "the sound should be deleted"
sh("input keyevent HOME"); time.sleep(2); sh("input swipe 540 1900 540 400 200"); time.sleep(2); shot("17-app-icon")
