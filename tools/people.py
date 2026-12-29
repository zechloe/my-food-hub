"""Uses the app the way a person does: finds a button on the screen, taps it, and types on the keyboard."""
import json, time

class Hand:
    """tap_at(x, y, long) in page pixels, keys(text), back() and shot(name) come from the phone, or from a browser on a computer."""
    def __init__(self, p, tap_at, keys, back, shot):
        self.p, self.tap_at, self.keys, self.go_back, self.shot, self.done = p, tap_at, keys, back, shot, []

    def js(self, c):
        return self.p.js(c)

    def see(self, code, secs=15):
        for _ in range(secs * 4):
            if self.js("!!(%s)" % code):
                return True
            time.sleep(.25)
        raise AssertionError("waited for %s on %s: %s" % (code, self.js("cur().s"), self.js("document.querySelector('#app').innerText.slice(0,600)")))

    def tap(self, sel, text=None, nth=0, long=False):
        """Presses the middle of a button. It must really be on top there, not under something else."""
        find = """(async()=>{const T=%s,N=%d,box=$('#sheet').hidden?document.querySelector('#app'):$('#sheet');
const L=[...box.querySelectorAll(%s)].filter(e=>e.offsetParent&&!e.disabled&&(T==null||e.innerText.trim().replace(/\\s+/g,' ')===T));if(!L[N])return null;
const e=L[N];e.scrollIntoView({block:'center'});await new Promise(r=>setTimeout(r,120));const r=e.getBoundingClientRect(),x=r.left+r.width/2,y=r.top+r.height/2,o=document.elementFromPoint(x,y);
return [x,y,!!o&&(e===o||e.contains(o)||o.contains(e))]})()""" % (json.dumps(text), nth, json.dumps(sel))
        for _ in range(24):
            r = self.js(find)
            if r and r[2]:
                break
            time.sleep(.25)
        assert r, "no %s %s on %s: %s" % (sel, text, self.js("cur().s"), self.js("document.querySelector('#app').innerText.slice(0,600)"))
        assert r[2], "%s %s is covered by something" % (sel, text)
        self.tap_at(r[0], r[1], long); time.sleep(.5)

    def a(self, name, v=None, text=None, nth=0, long=False):
        self.tap('[data-a="%s"]%s' % (name, "" if v is None else '[data-v=%s]' % json.dumps(v)), text, nth, long)

    def write(self, sel, text):
        self.tap(sel)
        self.js("(()=>{const e=document.activeElement;e.value='';e.dispatchEvent(new Event('input',{bubbles:true}))})()")
        self.keys(text); time.sleep(.4)
        got = self.js("document.activeElement.value"); assert got == text, "typed %r and got %r" % (text, got)
        # the box stays in sight above the keyboard
        assert self.js("(()=>{const r=document.activeElement.getBoundingClientRect();return r.top>=0&&r.bottom<=innerHeight+1})()"), sel + " is hidden while typing"

    def home(self):
        for _ in range(12):
            if self.js("cur().s=='home'&&$('#sheet').hidden"):
                return
            self.go_back(); time.sleep(.4)
            if self.js("/Leave Without Saving/.test($('#sheet').hidden?'':$('#sheet').innerText)"):
                self.a("ask", text="Discard")
        raise AssertionError("Back doesn't lead home from " + self.js("cur().s"))

    def ok(self, what):
        self.done.append(what); print("person:", what, flush=True)

def food(h):
    """Food Inventory by hand: add, edit, leave without saving, move, use up, remove and bring back, search."""
    h.home(); h.a("hub", "inv"); n = h.js("foods().length")
    h.a("food", None, "Add Food"); h.write("#fn", "Test tofu"); h.shot("30-typing-a-food")
    h.a("dd", "pr"); h.a("ddPick", text="High Priority"); h.a("feSave"); h.see("cur().s=='inv'")
    assert h.js("foods().length") == n + 1 and h.js("foods().find(f=>f.n=='Test tofu').pr") == "High"
    h.tap("[data-a=food] .t", "Test tofu"); h.write("#fn", "Something else"); h.go_back(); time.sleep(.6)
    if h.js("$('#sheet').hidden"): h.go_back(); time.sleep(.6) # the first Back only put the keyboard away
    h.see("/Leave Without Saving/.test($('#sheet').innerText)"); h.shot("31-leave-without-saving"); h.a("ask", text="Keep Editing")
    assert h.js("cur().s+$('#fn').value") == "feSomething else"
    h.a("back"); h.a("ask", text="Discard"); h.see("cur().s=='inv'"); assert h.js("!!foods().find(f=>f.n=='Test tofu')")
    h.tap("[data-a=food] .t", "Test tofu"); h.a("qStep", "0|1"); h.a("feSave"); h.see("cur().s=='inv'"); assert h.js("foods().find(f=>f.n=='Test tofu').q[0].n") == 2
    h.write("#fq", "tofo"); h.see("/Test tofu/.test($('#fres').innerText)"); h.write("#fq", "zzzz"); h.see("/Nothing matches/.test($('#fres').innerText)"); h.write("#fq", "test tofu")
    h.tap('[data-hold]', long=True); h.see("F.sel&&F.sel.size==1"); h.a("fMove"); h.a("ddPick", text="Freezer"); assert h.js("foods().find(f=>f.n=='Test tofu').loc") == "Freezer"
    h.tap("[data-a=food] .t", "Test tofu"); h.a("feMenu"); h.a("ask", text="Remove"); assert not h.js("!!foods().find(f=>f.n=='Test tofu')")
    h.home(); h.a("go", "settings"); h.a("go", "trash"); h.a("restore"); assert h.js("!!foods().find(f=>f.n=='Test tofu')")
    h.home(); h.a("hub", "inv"); h.tap("[data-a=food] .t", "Test tofu"); h.a("feMenu"); h.a("ask", text="Used Up"); h.home()
    h.a("hub", "gro"); h.see("/Test tofu/.test($('#view').innerText)"); h.ok("food inventory")

def groceries(h):
    """Grocery List: add by typing, add a recommended one, tick, put away."""
    h.home(); h.a("hub", "gro"); h.write("#gadd", "Test eggs"); h.a("gAdd"); assert h.js("S.gro.some(g=>g.n=='Test eggs')")
    h.a("gRec", h.js("S.inv.find(i=>i.n=='Test tofu').id")); h.shot("32-groceries")
    for n in ("Test eggs", "Test tofu"):
        h.a("gTick", h.js("S.gro.find(g=>g.n=='%s').id" % n))
    h.a("gDone"); h.see("cur().s=='away'"); h.shot("33-put-away"); h.a("awSave"); h.see("cur().s=='gro'")
    assert h.js("!S.gro.length&&['Test eggs','Test tofu'].every(n=>foods().some(f=>f.n==n))"), "both should be in the inventory"; h.ok("grocery list")

def wheel(h):
    """Meal Wheel and My Takeout List."""
    h.home(); h.a("hub", "wheel"); h.a("spin"); h.see("!W.busy&&!$('#sheet').hidden", 20); h.shot("34-wheel-result"); print("the wheel said", h.js("$('#sheet').innerText.split('\\n').join(' | ')"))
    h.go_back(); h.a("wSrc", "take"); h.a("go", "takeout"); h.a("take", None, "Add Takeout"); h.write("#tn", "Test noodle shop"); h.a("teM", "B"); h.a("teSave"); h.see("cur().s=='takeout'")
    assert h.js("takes().some(t=>t.n=='Test noodle shop'&&t.m=='BLD')"); h.write("#tkq", "noodle shop"); h.see("/Test noodle shop/.test($('#tkres').innerText)"); h.ok("meal wheel and takeout")

def eat(h, online=True):
    """What Should I Eat: all three tabs, then Add as Recipe."""
    h.home(); h.a("hub", "eat")
    for m in ("take", "use", "pick"):
        h.a("qMode", m)
        if m == "use": h.write("#uq", "tofu, rice"); h.a("useAdd"); assert h.js("Q.use.length") == 2
        if m == "take": h.write("#mood", "something warm")
        if m == "pick": h.tap("[data-a=qP]"); assert h.js("Q.p.length") == 1
        h.a("ideas"); h.see("cur().s=='ideas'&&!Q.out.busy", 60)
        if not online:
            assert h.js("!!Q.out.why"), "it should say why"; print("no internet:", h.js("Q.out.why")); h.shot("41-no-internet"); h.a("toWheel"); h.see("cur().s=='wheel'"); return h.ok("ideas with no internet")
        assert h.js("Q.out.L.length") == 5; h.a("idea", "0")
        if m == "pick":
            n = h.js("S.E.length"); h.a("ideaRcp"); h.see("cur().s=='recipe'"); assert h.js("S.E.length") == n + 1 and h.js("here().idea") == 1
        else:
            h.go_back(); h.go_back(); h.see("cur().s=='eat'")
    h.a("edit", "steps"); h.a("edAdd"); h.write("textarea[data-ed]", "Stir it well."); h.a("edSave"); h.see("cur().s=='recipe'"); assert h.js("here().rcp.R.steps[0].x") == "Stir it well."
    h.a("confirm"); assert h.js("here().rcp.st") == "ok"; h.ok("what should I eat, and an idea as a recipe")

def recipe(h, i):
    """A recipe with open questions: a quick answer, a typed answer, an edit by hand, and every item on its menu."""
    h.home(); h.a("hub", "list"); h.a("open", i); h.see("cur().s=='recipe'"); assert h.js("openQ(here()).length") >= 2, h.js("JSON.stringify(openQ(here()))"); h.shot("35-questions")
    for _ in range(8):
        k = h.js("(()=>{const q=openQ(here())[0];return !q?0:q.miss?3:q.o.length?2:1})()")
        if not k: break
        if k == 3: h.write("[data-miss]", "1 cup"); h.a("missSave")
        elif k == 2 and _ % 2 == 0: h.a("qAns")
        else: h.write("[data-qi]", "12 minutes"); h.a("qType")
        time.sleep(.3)
        if not h.js("$('#sheet').hidden"): h.a("ask", text="Not Now")
    assert h.js("openQ(here()).length") == 0; h.a("edit", "ing"); h.write('[data-ed="0|a"]', "3 cups"); h.a("edSave"); assert h.js("here().rcp.R.ing[0].a") == "3 cups"
    h.a("confirm"); time.sleep(.6)
    if not h.js("$('#sheet').hidden"): h.a("ask", text="Close")
    assert h.js("here().rcp.st") == "ok"; h.shot("36-confirmed")
    h.a("rcpMenu"); names = h.js("[...$('#sheet').querySelectorAll('.t')].map(e=>e.innerText.trim())"); print("the menu:", names); assert names[-1] == "Delete Recipe"; h.shot("37-recipe-menu"); h.go_back()
    goes = {"Share": "cur().s=='export'&&X.ids.has('%s')" % i, "Export": "cur().s=='export'", "Trim Recording": "cur().s=='trim'", "Details": "cur().s=='details'", "Rename": "!!$('#rn')&&!$('#sheet').hidden", "Copy as Text": "$('#sheet').hidden",
            "Make Recipe Again": "/Make Recipe Again/.test($('#sheet').innerText)", "Delete Recording Only": "/Delete This Recording/.test($('#sheet').innerText)", "Delete Recipe": "/Delete This Recipe/.test($('#sheet').innerText)", "Go Back to the Previous Version": "$('#sheet').hidden"}
    for n in names:
        h.a("rcpMenu"); h.a("ask", text=n); h.see(goes[n])
        if n.startswith("Copy") and not h.js("/Copied/.test($('#toast').innerText)"): time.sleep(7) # the phone shows its own message for a while
        for _ in range(3):
            if h.js("cur().s=='recipe'&&$('#sheet').hidden"): break
            h.go_back(); time.sleep(.5)
        assert h.js("cur().s=='recipe'&&here().id=='%s'" % i), "Back from " + n
        if n.startswith("Go Back"): h.a("rcpMenu"); h.a("ask", text=n) # and to the newest again
    assert h.js("here().rcp.st") == "ok" and h.js("here().rcp.R.ing[0].a") == "3 cups"; h.ok("recipe, questions and its whole menu")

def sorting(h, i):
    """Tags, category, sort, filter, Select, search on Home, Trash and back."""
    h.home(); h.a("hub", "list"); h.a("open", i); h.a("eTags"); h.write("#tq", "Test tag"); h.a("tNew"); h.a("shut"); assert "Test Tag" in h.js("here().tags")
    h.a("eCat"); h.a("ask", text="Soups"); time.sleep(.3); assert h.js("here().cat") == "Soups"
    h.go_back(); h.see("cur().s=='list'"); h.a("sort"); h.a("ask", text="Name, A to Z"); assert h.js("H.sort") == "name"
    h.a("filter"); h.a("fl", "tags|Test Tag"); h.a("shut"); time.sleep(.3); assert h.js("document.querySelectorAll('#res [data-a=open]').length") == 1; h.shot("38-filtered"); h.a("unf")
    h.a("open", i, long=True); h.see("H.sel&&H.sel.size==1"); h.a("selCat"); h.a("ask", text="Potatoes"); time.sleep(.3); assert h.js("E('%s').cat" % i) == "Potatoes"
    h.a("open", i); h.a("rcpMenu"); h.a("ask", text="Delete Recipe"); h.a("ask", text="Delete"); h.see("cur().s=='list'"); assert not h.js("!!document.querySelector('[data-a=open][data-v=\"%s\"]')" % i)
    h.home(); h.a("go", "settings"); h.a("go", "trash"); h.a("restore", i + "|rcp"); assert h.js("E('%s').rcpDel" % i) == 0
    h.home(); h.write("#gq", "test tag"); h.see("$('#gres').querySelector('[data-a=tagOpen]')"); h.write("#gq", "potatos"); h.see("$('#gres').querySelector('[data-a=openR]')"); h.shot("39-search-home")
    h.tap("#gres [data-a=openR]"); h.see("cur().s=='recipe'"); h.js("G='';0"); h.ok("tags, filter, sort, select, search and trash")

def settings(h):
    """Settings by hand. What it chose is checked again after the app is closed and opened."""
    h.home(); h.a("go", "settings"); h.a("go", "look"); h.a("lkPal", "Blueberry and Cream"); h.shot("40-blueberry"); h.go_back()
    h.a("go", "defaults"); h.a("dFor", "1"); h.a("dMeas", "metric"); h.go_back(); h.a("go", "words"); h.write("#nw", "test spice"); h.a("wAdd"); h.go_back(); h.home(); h.ok("settings")
def kept(h):
    assert h.js("palNow()") == "Blueberry and Cream" and h.js("S.def.meas") == "metric" and h.js("S.words.includes('test spice')"), "settings should stay"; h.ok("settings stay after closing the app")
