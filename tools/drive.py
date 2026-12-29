"""Drives the real app on the emulator through its page, with a computer voice. Used by phone-test.sh."""
import json, re, subprocess, time, urllib.request
import websocket
import people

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

def screen(want):
    """Where something with these words is on the phone's own screens."""
    for _ in range(12):
        sh("uiautomator dump /sdcard/u.xml"); u = sh("cat /sdcard/u.xml")
        m = re.search(r'(?:text|resource-id)="(?:%s)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % want, u)
        if m:
            return (int(m[1]) + int(m[3])) // 2, (int(m[2]) + int(m[4])) // 2
        time.sleep(1)
    raise AssertionError("no %s in %s" % (want, u[:2000]))
def hand(p):
    """A finger and a keyboard for the page. Real taps and real keys, through the phone."""
    m = re.search(r"WebView\{\S+ \S+ \S+ (\d+),(\d+)-", sh("dumpsys activity top | grep 'webkit.WebView{'")); x0, y0 = int(m[1]), int(m[2]); d = p.js("devicePixelRatio")
    def tap(x, y, long):
        x, y = int(x0 + x * d), int(y0 + y * d); sh("input swipe %d %d %d %d 700" % (x, y, x, y) if long else "input tap %d %d" % (x, y))
    def keys(t):
        sh("input text '%s'" % t.replace(" ", "%s")); time.sleep(.5)
    def back():
        if "mInputShown=true" in sh("dumpsys input_method | grep mInputShown"):
            sh("input keyevent BACK"); time.sleep(.8) # that one only puts the keyboard away
        sh("input keyevent BACK"); time.sleep(.5)
    return people.Hand(p, tap, keys, back, shot)
def opened(p=None):
    sh("am start -W -n %s/.MainActivity" % A); time.sleep(2); return main_page()
def again():
    sh("am force-stop " + A); return opened()

if __name__ != "__main__":
    raise ImportError
p = main_page()
time.sleep(3)
shot("01-first-open")
assert p.js("cur().s") == "hello"
print("permissions", p.js("FH.perms()"))
# saying no to the microphone: it explains, and doesn't record
sh("settings put secure show_ime_with_hard_keyboard 1")
h = hand(p); h.a("helloDone"); h.see("cur().s=='home'"); h.a("new"); h.a("record"); time.sleep(2); shot("01b-asks-for-the-microphone")
sh("input tap %d %d" % screen("[^\"]*permission_deny[^\"]*")); time.sleep(2); shot("01c-said-no")
assert p.js("cur().s") == "hello" and not p.js("S.perm.mic") and p.js("R===null"); h.ok("saying no to the microphone")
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
tries = 0
t = time.time()
for _ in range(180):
    m = p.js("FH.model()")
    if m.startswith("ready"):
        break
    if _ % 6 == 0:
        print("model", m, flush=True)
    if m.startswith("failed"): # the server is sometimes busy, so press Download again, like a person would
        tries += 1; print("download failed, again", flush=True); assert tries < 5, "the download failed"
        time.sleep(20); p.js("A.dl()")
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
wait(p, "R.lines.filter(l=>l.x).length>0", 45) # the test phone is sometimes slow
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

# sharing and saving
import soundfile
def pull(path):
    b = subprocess.run(["adb", "exec-out", "run-as", A, "cat", path], capture_output=True).stdout
    if b[:5] == b"cat: ": # some versions of adb split a name at its spaces
        b = subprocess.run(["adb", "exec-out", "run-as %s cat '%s'" % (A, path)], capture_output=True).stdout
    assert b[:5] != b"cat: ", b
    return b
def made():
    return [x for x in sh("run-as %s ls cache/out" % A).split("\n") if x]
def back():
    sh("input keyevent BACK"); time.sleep(2)
def make(code):
    """Makes the files, and stops before the phone's own menus open."""
    p.js("window.__o='';window.__was=window.__was||onOut;window.onOut=(j,s,i,x)=>{if(s!='busy')__o=s;if(s=='failed')__was(j,s,i,x);else if(s=='ready'){JN=null;onShut=null;if(!$('#sheet').hidden)shut()}}")
    t = time.time(); p.js(code); wait(p, "__o", 120, .3); assert p.js("__o") == "ready", p.js("__o"); print("made", made(), round(time.time() - t, 1), "s")
def sound(name):
    b = pull("cache/out/%s" % name); print(name, len(b), b[:12].hex(), flush=True)
    open("sound.mp3", "wb").write(b)
    try:
        x, r = soundfile.read("sound.mp3")
    except Exception as e: # read it with the computer's own player instead
        import base64; print("can't read it:", e); print("MP3", base64.b64encode(b).decode()); raise
    print(r, round(len(x) / r, 2), "s, loudest", round(float(abs(x).max()), 2)); return x, r
    x, r = soundfile.read(io.BytesIO(pull("cache/out/%s" % name))); print(name, r, round(len(x) / r, 2), "s, loudest", round(float(abs(x).max()), 2)); return x, r
i = p.js("S.E[0].id"); dur = p.js("S.E[0].dur")
make("newX('rec',[S.E[0].id]);X.tx=X.rc=1;runX('share')")
assert len(made()) == 3
x, r = sound([n for n in made() if n.endswith(".mp3")][0])
assert abs(len(x) / r - dur) < .6 and abs(x).max() > .05, "the MP3 should be whole"
p.js("window.onOut=__was;runX('share')"); wait(p, "$('#sheet').hidden&&!JN", 60); shot("12e-share"); print(top()); assert "hooser" in top() or "esolver" in top(), top(); back(); p = main_page()
p.js("""S.E[0].rcp.R.ing=Array.from({length:30},(_,i)=>({a:'½ cup',n:'Test ingredient number '+i+', 김치찌개, crème fraîche, with a long name that has to go onto a second line',l:0}));0""")
for t in ("PDF", "Word", "Text"):
    make("newX('rcp',S.E.map(e=>e.id));X.type='%s';X.tx=1;runX('save')" % t)
    f = made()[0]; b = pull("cache/out/%s" % f); print(f, len(b)); open("screens/export" + f[f.rindex("."):], "wb").write(b)
    if t == "PDF":
        import fitz
        d = fitz.open("pdf", b); print("pages", len(d)); assert len(d) >= 3
        for k in range(2):
            d[k].get_pixmap(dpi=80).save("screens/export-page-%d.png" % (k + 1))
        assert "김치찌개" in d[0].get_text() and "Test ingredient number 29" in d[0].get_text() + d[1].get_text()
make("newX('rec',S.E.map(e=>e.id));X.zip=1;runX('save')")
import zipfile
z = zipfile.ZipFile(io.BytesIO(pull("cache/out/%s" % made()[0]))); print(z.namelist(), z.testzip()); assert len(z.namelist()) == 2 and z.testzip() is None
p.js("window.onOut=__was;newX('rcp',[S.E[0].id]);runX('save')"); time.sleep(5); shot("12f-save"); print(top())
sh("uiautomator dump /sdcard/u.xml"); u = sh("cat /sdcard/u.xml"); m = re.search(r'text="(?:SAVE|Save)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', u)
assert m, u[:2000]
sh("input tap %d %d" % ((int(m[1]) + int(m[3])) / 2, (int(m[2]) + int(m[4])) / 2)); time.sleep(4); p = main_page(); shot("12g-saved")
print("downloads", sh("ls -l /sdcard/Download")); assert ".pdf" in sh("ls /sdcard/Download")

# trimming: a new copy, then the original
p.js("nav=[{s:'home'},{s:'list'},{s:'rec1',id:'%s'}];draw();A.trim();TR.a=3;TR.b=12;draw();0" % i); shot("12h-trim"); p.js("A.trSave();0")
wait(p, "cur().s=='rec1'&&here().id!='%s'" % i, 20); shot("12i-trimmed"); print("trimmed", p.js("JSON.stringify([here().dur,here().tx,FH.wave(here().id).length])"))
n = p.js("here().id"); make("newX('rec',['%s']);runX('share')" % n); x, r = sound(made()[0]); assert abs(len(x) / r - 9) < .5 and abs(x).max() > .05
assert p.js("FH.play('%s',2,1)" % n); time.sleep(1); print("playing the copy", p.js("FH.playing()")); assert p.js("FH.playing()") > 2; p.js("FH.hush()")
p.js("nav=[{s:'home'},{s:'list'},{s:'rec1',id:'%s'}];draw();A.trim();TR.a=0;TR.b=5;TR.copy=0;draw();A.trSave();A.ask(0);0" % n); wait(p, "E('%s').dur==5" % n, 20)

# backup in the test's own Google Drive
sh("run-as %s sh -c 'echo http://10.0.2.2:8765 > files/drive.txt'" % A)
p.js("S.pc='http://10.0.2.2:8765';save();nav=[{s:'home'},{s:'settings'},{s:'backup'}];draw();A.bkIn()")
wait(p, "S.bk>0&&!S.bkWait", 90); time.sleep(1); shot("12j-backup")
have = {f[0]: f[2] for f in helper.DRIVE.values()}; print("in drive", {k: len(v) for k, v in have.items()}, "cut", helper.CUT)
b = [v for k, v in have.items() if k.startswith("backup-")]; assert len(b) == 1 and helper.CUT
kept = json.loads(b[0]); assert "pc" not in kept and "TEST" not in b[0].decode() and len(kept["E"]) == 3
assert len([k for k in have if k.endswith(".ogg")]) == 3 and len([k for k in have if k.endswith(".wave")]) == 3
for k, v in have.items():
    if k.endswith(".ogg"):
        assert v == pull("files/rec/%s.ogg" % k.split("-")[1]), "every recording arrives whole"
p.js("A.bkNow()"); time.sleep(4); assert len(helper.DRIVE) == 8, "nothing goes up twice"
print("jobs", sh("dumpsys jobscheduler | grep -E 'JOB #u0a[0-9]+/7[123]'"))
print(sh("cmd jobscheduler run -f %s 71" % A))
assert "/74" not in sh("dumpsys jobscheduler | grep 'JOB #u0a'"), "nothing should wait yet"
p.js("S.E=S.E.filter(e=>e.id!='%s');nav=[{s:'home'}];draw()" % n)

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

# by hand: every tool, with real taps and the real keyboard
helper.MODE["gem"] = "ok"
p.js("S.limit={};S.def.meas='cups';nav=[{s:'home'}];write(S.E[0],1);draw();0"); wait(p, "!S.E[0].rcp.busy&&S.E[0].rcp.st=='draft'&&openQ(S.E[0]).length>1", 60)
h = hand(p)
for f in (people.food, people.groceries, people.wheel, people.eat):
    f(h)
people.recipe(h, i)
h.home(); h.tap("#gq"); sh("input keyevent 279"); time.sleep(1); print("copied:", p.js("$('#gq').value.slice(0,60)")); assert "Serves" in p.js("$('#gq').value"), "Copy as Text should copy the recipe"; h.js("G='';draw();0")
people.sorting(h, i); people.settings(h)
p = again(); h = hand(p); people.kept(h)
assert p.js("foods().some(f=>f.n=='Test tofu')&&E('%s').cat=='Potatoes'&&E('%s').rcp.st=='ok'" % (i, i)), "what was done by hand should stay"

# no internet at all
sh("svc wifi disable"); sh("svc data disable"); time.sleep(4); p = again(); h = hand(p); shot("42-opens-with-no-internet")
people.eat(h, False)
h.home(); h.a("hub", "inv"); h.write("#fq", "tofu"); h.see("/Test tofu/.test($('#fres').innerText)")
p.js("nav=[{s:'home'},{s:'settings'},{s:'backup'}];draw();0"); h.a("bkNow"); time.sleep(6); shot("43-backup-with-no-internet"); assert p.js("cur().s") == "backup"
sh("svc wifi enable"); sh("svc data enable")
for _ in range(40):
    if "bytes from" in sh("ping -c 1 -W 2 10.0.2.2"): break
    time.sleep(2)

# a change later the same day goes to Drive too, and nothing goes up when nothing changed
def today_backup():
    return [json.loads(f[2]) for f in helper.DRIVE.values() if f[0].startswith("backup-") and not f[3]][-1]
p = again(); h = hand(p); p.js("nav=[{s:'home'}];draw();A.hub('inv');0")
p.js("for(const [at,n] of [['Test shelf',1],['Test drawer',1],['Test drawer',2]])S.inv.push({id:uid(),n:'Test rice',loc:'Other',at,cat:'',pr:'Low',store:'',note:'',q:[{n,u:'',s:''}],del:0});save();0")
sh("input keyevent HOME"); time.sleep(3)
print("jobs", sh("dumpsys jobscheduler | grep -E 'JOB #u0a[0-9]+/7[1234]'")); assert re.search(r"JOB #u0a\d+/74", sh("dumpsys jobscheduler | grep 'JOB #u0a'")), "leaving the app should plan a backup"
print(sh("cmd jobscheduler run -f %s 74" % A))
for _ in range(60):
    if sum(f["n"] == "Test rice" for f in today_backup()["inv"]) == 3: break
    time.sleep(1)
assert sum(f["n"] == "Test rice" for f in today_backup()["inv"]) == 3, "the change should be in Drive the same day"
assert len([1 for f in helper.DRIVE.values() if f[0].startswith("backup-") and not f[3]]) == 1, "it replaces today's file"
sent = len(helper.SENT); sh("cmd jobscheduler run -f %s 71" % A); time.sleep(8); assert len(helper.SENT) == sent, "nothing changed, so nothing goes up"
print("same day: sent", sent, "times in all")

# files from an old export go when the app opens, and new ones stay
sh("run-as %s sh -c 'mkdir -p cache/out; echo x > cache/out/old.txt; echo x > cache/out/new.txt; touch -t 202601010000 cache/out/old.txt'" % A)
p = again(); time.sleep(1); print("export files", made()); assert "old.txt" not in made() and "new.txt" in made()

# a recording of an hour that was cut off: the app opens without waiting for its waveform
sh("am force-stop " + A); sh("run-as %s dd if=/dev/zero of=files/rec/longone.wav bs=1048576 count=110" % A)
t = sh("am start -W -n %s/.MainActivity" % A); print("opening with an hour cut off:", re.findall(r"TotalTime: \d+", t)); p = main_page()
wait(p, "R&&R.id=='longone'", 10); wait(p, "R.wave.length>=Math.floor(R.dur*10)-1", 60); print("its length", p.js("R.dur"), "waveform", p.js("R.wave.length")); shot("44-an-hour-came-back")
p.js("shut();FH.recDiscard();R=null;D=null;nav=[{s:'home'}];draw();0"); time.sleep(1); assert "longone" not in files()

p.js("nav=[{s:'home'},{s:'settings'},{s:'backup'}];draw();0"); was = p.js("S.bk"); p.js("A.bkNow();0"); wait(p, "S.bk>%s" % was, 60); time.sleep(1)
want = json.loads(p.js("JSON.stringify([S.E.length,S.E.filter(e=>e.rec).length,S.inv.length,S.gro.length])")); print("before the new phone", want)
# deleting for good removes the sound too
p.js("nav=[{s:'home'}];draw();E('%s').recDel=Date.now();A.purge('%s|rec');A.ask(0)" % (i, i)); time.sleep(1)
assert i not in files(), "the sound should be deleted"
sh("input keyevent HOME"); time.sleep(2); sh("input swipe 540 1900 540 400 200"); time.sleep(2); shot("17-app-icon")

# a new phone: everything comes back from the backup
sh("pm clear " + A); time.sleep(1)
sh("run-as %s sh -c 'mkdir -p files; echo http://10.0.2.2:8765 > files/drive.txt'" % A)
sh("am start -W -n %s/.MainActivity" % A); p = main_page(); time.sleep(2)
assert p.js("S.E.length+S.inv.length") == 0
p.js("S.hi=1;nav=[{s:'home'},{s:'settings'},{s:'backup'}];draw();A.bkIn()"); wait(p, "/Restore Your Backup/.test($('#sheet').textContent)", 30); shot("18-restore")
p.js("A.ask(0)"); wait(p, "S.E.length==%d&&!S.sim.get" % want[0], 90); time.sleep(1); shot("19-restored")
print("back", p.js("JSON.stringify([S.E.map(e=>[name(e),e.dur,size(e)]),S.take.length,hasKey=FH.hasKey('gem')])"), files())
assert files().count(".ogg") == want[1] and files().count(".wave") == want[1]
assert p.js("S.inv.length") == want[2] and p.js("S.inv.filter(f=>f.n=='Test rice').length") == 3, "foods with the same name all come back"
assert p.js("palNow()") == "Blueberry and Cream"
x = p.js("S.E.find(e=>e.rec).id"); assert p.js("FH.play('%s',1,1)" % x); time.sleep(1); assert p.js("FH.playing()") > 1; p.js("FH.hush()")
assert p.js("E('%s').tx.length>0&&S.E.some(e=>e.rcp&&e.rcp.R)" % x)
assert len([1 for f in helper.DRIVE.values() if f[0].startswith("backup-")]) <= 2

# with nothing to do, the part that writes words sleeps until it is needed
sh("input keyevent HOME"); time.sleep(8); pid = sh("pidof " + A)
def woke():
    return re.findall(r"speech|\d+", sh("run-as %s sh -c 'for t in /proc/%s/task/*; do if grep -qx speech $t/comm; then cat $t/comm; grep ^voluntary $t/status; fi; done'" % (A, pid)))
a = woke(); time.sleep(14); b = woke(); print("speech part woke", a, b); assert a and a == b, "it should sleep"
print("BY HAND:", "; ".join(h.done))
