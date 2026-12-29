"""Puts data in the last release, updates it to this version, and checks that everything is still there. Used by phone-test.sh."""
import json, pathlib, re, subprocess, sys, time
import helper

exec(pathlib.Path("tools/drive.py").read_text().split('\nif __name__ != "__main__"')[0]) # the tools it shares with drive.py

helper.start()
sh("pm grant %s android.permission.RECORD_AUDIO" % A); sh("pm grant %s android.permission.POST_NOTIFICATIONS" % A)
p = opened(); print("last release", p.js("FH.version()"))
adb("push", "test.wav", "/data/local/tmp/test.wav"); sh("chmod 644 /data/local/tmp/test.wav; run-as %s cp /data/local/tmp/test.wav files/test.wav" % A)
sh("run-as %s sh -c 'echo http://10.0.2.2:8765 > files/drive.txt'" % A)
p.js("onShow();A.helloDone();newSetup();N.making='old recording';startRec();0"); time.sleep(8); p.js("A.rstop();A.saveRec();0"); time.sleep(2)
p.js("""(()=>{const f=(n,loc,at)=>S.inv.push({id:uid(),n,loc,at,cat:'Grains',pr:'High',store:'Test Store',note:'Test note',q:[{n:2,u:'bag',s:'Opened'}],del:0});f('Test rice','Pantry','');f('Test rice','Other','Test shelf');f('Test milk','Fridge','');
addGro('Test eggs');S.words.push('test spice');S.told=1;S.def.for=3;A.lkPal('Fig and Honey');FH.putKey('gem','TEST-google-key');
nav=[{s:'home'},{s:'idea',x:{name:'Test noodles',idea:'A plain sentence.',cuisine:'Korean',effort:'Low',foods:['Test rice']}}];A.ideaRcp();S.E[0].rcp.R.steps=[{x:'Boil for {{2 minutes}}.',l:0}];S.E[0].rcp.st='ok';S.E[0].tags=['Test Tag'];S.E[0].cat='Soups';save()})()""")
p.js("nav=[{s:'home'},{s:'settings'},{s:'backup'}];draw();A.bkIn()"); wait(p, "S.bk>0", 60)
p.js("newSetup();N.making='cut off by the update';startRec();0"); time.sleep(6); dur = p.js("R.dur"); p.js("save();0"); time.sleep(1); shot("00a-last-release")
was = saved(); old = files(); print("before", len(json.dumps(was)), "characters,", old)

print(adb("install", "-r", sys.argv[1])); p = opened(); time.sleep(2); shot("00b-updated")
print("now", p.js("FH.version()")); assert p.js("FH.version()").startswith(re.search(r'versionName "(.*?)"', pathlib.Path("app/build.gradle").read_text())[1])
back = p.js("R&&R.dur"); print("the recording it was making:", dur, "then", back); assert back and back >= dur - 6 and p.js("R.st") == "pause"
now = saved()
for k in was:
    if k in ("used",): continue
    assert now.get(k) == was[k] or k == "E", (k, was[k], now.get(k))
assert [e["id"] for e in now["E"]] == [e["id"] for e in was["E"]] and [e["title"] for e in now["E"]] == [e["title"] for e in was["E"]]
r = p.js("S.E.find(e=>e.rec).id"); assert r in files() and p.js("FH.play('%s',1,1)" % r); time.sleep(1); assert p.js("FH.playing()") > 1; p.js("FH.hush()")
assert p.js("FH.hasKey('gem')") and p.js("palNow()") == "Fig and Honey" and p.js("JSON.parse(FH.driveIs()).on") and p.js("foods().length") == 3
p.js("shut();S.inv[0].note='Changed after the update';save();0"); sh("input keyevent HOME"); time.sleep(1); p = opened()
for _ in range(40):
    if any(b"Changed after the update" in f[2] for f in helper.DRIVE.values()): break
    time.sleep(1)
else: raise AssertionError("the backup should carry on after the update")
p.js("shut();nav=[{s:'home'}];draw();0"); shot("00c-home-after-update")
print("UPDATED with nothing lost")
