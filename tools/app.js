/* The phone side of the page: saving, recording, words, playing, the speech model and permissions.
   tools/page.py adds this after the page's own script. FH is the bridge to the phone. */

const STORES = ['Costco'];

/* ---------- saving ---------- */
const blank = () => ({ v: 1, hi: 0, look: null, E: [], inv: [], gro: [], known: {}, skip: {}, take: seedTake(), icats: [...INV_CATS], units: [], wheres: [], stores: [], food: { p: [], g: [], v: [] }, def: { for: 1, meas: 'cups', apps: [] }, last: ['Microwave'], apps: [...START_APPS], cats: [...START_CATS], words: [...START_WORDS], ai: 'auto', told: 0 });
const good = o => o && ['E', 'inv', 'gro', 'take', 'apps', 'cats', 'words'].every(k => Array.isArray(o[k])) && o.def && o.known;
let kept = '', edge = '';
(() => { const t = FH.load(); if (t) { try { const o = JSON.parse(t); if (!good(o)) throw 0; S = { ...blank(), ...o }; } catch { FH.broken(); } } S = S || blank(); })();
function save() {
  const { sim, perm, drive, bk, bkWait, ...o } = S, t = JSON.stringify(o); if (t !== kept && FH.save(t)) kept = t;
  if (PAL.bg && PAL.bg !== edge) FH.back(edge = PAL.bg);
}
S.sim = { net: 1, ls: 'mix', bk: 0, get: 0, model: 0 }; S.drive = ''; S.bk = S.bkWait = 0; S.perm = JSON.parse(FH.perms());
let sizes = JSON.parse(FH.sizes());
function size(e) { return sizes[e.id] ?? e.dur * 4000; }
function freeNow() { sizes = JSON.parse(FH.sizes()); return mb(sizes.free); }
function clipText(t) { return FH.copy(t) ? Promise.resolve() : new Promise(() => { }); }
function loadXL() { return window.XLSX ? Promise.resolve() : new Promise((ok, no) => { const s = document.createElement('script'); s.src = 'xlsx.js'; s.onload = ok; s.onerror = no; document.head.append(s); }); }

/* ---------- the speech model ---------- */
let MS = 'none';
function model() { const [k, p] = FH.model().split('|'), was = MS; MS = k; S.sim.model = k === 'ready' ? 1 : k === 'none' || k === 'failed' ? 0 : Math.max(.01, Math.min(.99, +p)); return was !== k; }
let MT;
function watchModel() { clearInterval(MT); if (S.sim.model > 0 && S.sim.model < 1) MT = setInterval(() => { const p = S.sim.model, ch = model(); if (ch) { if (S.sim.model === 1) toast('Speech model ready'); watchModel(); if (['home', 'list', 'model', 'settings'].includes(cur().s) && $('#sheet').hidden && !document.activeElement?.matches('input,textarea')) draw(1); if (cur().s === 'rec') words(); finished(); } else if (p !== S.sim.model) { const b = $('#mbar'); if (b) b.style.width = S.sim.model * 100 + '%'; const t = $('#mpc'); if (t) t.textContent = Math.round(S.sim.model * 100) + '%'; } }, 1000); }
A.dl = () => { FH.getModel(); model(); draw(1); watchModel(); };
const MSAY = () => ({ waiting: 'Waiting for Wi-Fi', checking: 'Checking the speech model' }[MS] || `Downloading the speech model, <span id="mpc">${Math.round(S.sim.model * 100)}%</span>`);
const bar = () => `<div class="bar"><i id="mbar" style="width:${S.sim.model * 100}%"></i></div>`;
function banners() { return (S.sim.model === 1 ? '' : `<div class="card" style="margin:2px 0 12px"><b>${S.sim.model ? MSAY() : MS === 'failed' ? 'The speech model didn’t finish downloading' : 'Speech model not downloaded'}</b><div class="sub">You can still record. Your words are written afterward.</div>${S.sim.model ? bar() : '<button class="btn o" data-a="dl">Download, 660 MB</button>'}</div>`) + (S.sim.bk ? `<div class="card" style="margin:2px 0 12px"><b class="tan">Backup hasn’t worked for 3 days</b><div class="sub">Everything is safe on this phone.</div><button class="btn o" data-a="go" data-v="backup">Open Backup</button></div>` : ''); }
V.model = () => ({ title: 'Speech Model', html: `<div class="card"><h3>Parakeet, English</h3><div class="sub" style="margin-top:6px">${S.sim.model === 1 ? 'Downloaded, 660 MB. It writes your words on the phone, with no internet.' : S.sim.model ? MSAY() + '. If it’s interrupted, it carries on where it stopped.' : (MS === 'failed' ? 'It didn’t finish downloading. ' : 'Not downloaded, ') + '660 MB. Wi-Fi only.'}</div>${S.sim.model > 0 && S.sim.model < 1 ? bar() : ''}${S.sim.model === 0 ? '<button class="btn" data-a="dl">Download</button>' : ''}</div><p class="sub" style="margin:14px 4px">Parakeet TDT 0.6B v2 by NVIDIA, converted for phones, CC BY 4.0. Runs on sherpa-onnx (Apache 2.0) with Silero VAD (MIT).</p>` });

/* ---------- permissions ---------- */
const allowed = () => { S.perm = JSON.parse(FH.perms()); };
A.allow = v => FH.allow(v);
A.allowAll = () => FH.allow(PERMS.filter(x => !S.perm[x[0]]).map(x => x[0]).join());
A.helloDone = () => { S.hi = 1; nav = nav.length > 2 ? nav.slice(0, -1) : [{ s: 'home' }]; draw(); };
window.onAllowed = () => { allowed(); if (cur().s === 'hello') draw(1); };

/* ---------- recording ---------- */
const bars = L => L.map(v => v / 100);
A.record = () => {
  allowed(); if (!S.perm.mic) { go('hello'); return FH.allow('mic'); }
  const free = JSON.parse(FH.sizes()).free, f = () => { shut(); startRec(); };
  free < 5e8 ? ask('Storage Is Low', `Only ${mb(free)} is free. An hour of recording needs about 115 MB until it’s saved. It’s safer to clear some space first.`, [['Record Anyway', '', f], ['Go Back', 'o', shut]]) : f();
};
function startRec() {
  stopPlay(); if (!FH.recStart(uid(), JSON.stringify(N))) return ask('Couldn’t Start Recording', 'Close other apps that use the microphone, then try again.', [['Close', '', shut]]);
  S.last = [...N.apps]; D = null; adopt(); nav = [{ s: 'home' }, { s: 'list' }, { s: 'rec' }]; draw();
}
/* takes in a recording that is already going, or one that was cut off */
function adopt() { const j = FH.rec(0, -1); if (!j) { R = null; return; } const o = JSON.parse(j); R = { id: o.id, setup: { for: 1, meas: 'cups', apps: [], making: '', from: 'mine', who: '', where: '', ai: S.ai, ...o.setup }, st: o.on ? 'rec' : 'pause', pos: o.pos, dur: o.dur, at: o.at, lines: o.lines || [], ver: o.v, wave: bars(o.w), play: 0, over: null }; RT = performance.now(); requestAnimationFrame(tick); return o; }
const WHYREC = { call: ['Paused for a Phone Call', 'A call came in, so the recording paused. Everything so far is safe. Press Resume when you’re ready.'], mic: ['Paused', 'Another app is using the microphone. Everything so far is safe. Press Resume when it’s free.'], full: ['Paused, Storage Is Full', 'Everything so far is safe. Save this recording, then clear some space.'] };
function sync() {
  if (!R) return; const from = R.st === 'rec' ? Math.max(0, Math.floor(R.pos * 10) - 15) : R.wave.length, j = FH.rec(from, R.ver); if (!j) { R = null; return draw(); }
  const o = JSON.parse(j); R.wave.splice(from, o.w.length, ...bars(o.w)); R.dur = o.dur; if (o.lines) { R.lines = o.lines; R.ver = o.v; }
  if (o.on) { R.pos = o.pos; R.play = 0; }
  if (o.on !== (R.st === 'rec')) { R.st = o.on ? 'rec' : 'pause'; if (!o.on) { R.pos = o.pos; R.over = null; } recBtns(); drawLive(); words(); } else if (o.lines) words();
  if (o.why) { FH.recSeen(); const w = WHYREC[o.why]; ask(w[0], w[1], [['Got It', '', shut]]); } else if (o.stop) { FH.recSeen(); A.rstop(); }
}
let RS = 0;
function tick(now) {
  if (!R) return; const dt = Math.min(.25, (now - RT) / 1000); RT = now;
  if (now - RS > 100) { RS = now; sync(); if (!R) return;
    if (R.play) { const a = FH.playing(); if (!R.pl || R.pl !== R.pos) { FH.play(R.id, R.pos, 1); } else if (a < 0) { R.play = 0; if (R.pos > R.dur - 1) R.pos = R.dur; recBtns(); } else R.pos = a; R.pl = R.pos; hearing(); } else if (R.pl) { R.pl = 0; FH.hush(); }
  } else if (R.st === 'rec') R.pos += dt; else if (R.play && R.pl === R.pos) R.pl = R.pos = Math.min(R.dur, R.pos + dt);
  paintRec(); requestAnimationFrame(tick);
}
function pauseRec() { if (!R || R.st !== 'rec') return; FH.recPause(); sync(); }
function resumeRec(over) { R.play = 0; R.over = over ? R.pos : null; FH.recResume(over ? R.pos : -1); shut(); sync(); drawLive(); }
A.rresume = () => { if (R.pos < R.dur - .3) { const p = R.pos; R.play = 0; recBtns(); ask(`Record Over From ${clock(p)}?`, 'What you say next replaces the recording and the words from that spot, for as long as you talk.', [['Record Over', '', () => { R.pos = p; resumeRec(1); }], ['Carry On From the End', 'o', () => resumeRec()], ['Cancel', 'x', shut]]); } else resumeRec(); };
A.rpause = pauseRec;
A.rstop = () => { pauseRec(); R.play = 0; R.pos = R.dur; D = D || { title: '', cat: '', tags: [] }; nav = [{ s: 'home' }, { s: 'list' }, { s: 'rec' }, { s: 'save' }]; draw(); };
function dropRec() { FH.recDiscard(); }
function dropSound(e) { stopPlay(); FH.recDelete(e.id); }
function saveRec() {
  const e = { id: R.id, title: D.title.trim(), named: !!D.title.trim(), date: R.at, dur: Math.max(1, R.dur), cat: D.cat, tags: D.tags, setup: R.setup, ai: R.setup.ai, used: '', rec: { ok: 1 }, recDel: 0, rcpDel: 0, tx: [], ans: {}, cui: '', eff: '', rcp: { st: 'wait', why: 'new', R: null } };
  if (!e.title && e.setup.making) e.title = cap(e.setup.making);
  S.sim.model === 1 ? e.busy = 1 : e.txWait = true;
  S.E.unshift(e); save(); FH.recSave(); R = null; H.tab = 'recipes'; H.q = ''; H.f = none(); nav = [{ s: 'home' }, { s: 'list' }, { s: 'recipe', id: e.id }]; draw();
}
/* the phone has finished the words of a saved recording */
function finish1(e) {
  const j = FH.recMeta(e.id), o = j && JSON.parse(j); if (!o) { delete e.busy; e.txWait = false; return; }
  if (o.st === 'small' || o.st === 'done') { e.tx = o.tx.some(l => l.x) ? o.tx : []; e.dur = Math.max(1, o.dur); delete e.busy; e.txWait = false; if (hasRcp(e) && e.rcp.st === 'wait') setTimeout(catchUp); }
  else if (S.sim.model === 1) { e.busy = 1; e.txWait = false; } else { delete e.busy; e.txWait = true; }
}
function finished() { S.E.filter(e => e.rec && (e.busy || e.txWait)).forEach(e => { finish1(e); redraw(e); }); }
window.onRec = id => { const e = E(id); sizes = JSON.parse(FH.sizes()); if (e && (e.busy || e.txWait)) { finish1(e); redraw(e); } };

/* ---------- playing ---------- */
const WAVES = {};
function ampAt(e, i) { return ((WAVES[e.id] = WAVES[e.id] || JSON.parse(FH.wave(e.id)))[i] ?? 4) / 100; }
function stopPlay() { if (P?.on || R?.play) FH.hush(); if (P) P.on = 0; P = null; }
/* the phone plays. A move along the recording or a new speed is sent to it. */
let PS = 0;
function ptick(now) {
  if (!P) return; if (!P.on) { FH.hush(); P.was = null; return; } const e = E(P.id), dt = Math.min(.25, (now - PT) / 1000); PT = now;
  if (now - PS > 120 || P.was == null) {
    PS = now; const a = P.was == null ? -1 : FH.playing();
    if (P.was !== P.pos || P.spd !== P.sp) { if (!FH.play(e.id, P.pos, P.sp)) { P.on = 0; toast('This recording can’t be played'); } P.spd = P.sp; }
    else if (a >= 0) P.pos = a;
    else if (P.pos < e.dur - 1.5) P.on = 0;
    else if (P.rep) { P.pos = 0; P.was = -1; } else { P.pos = e.dur; P.on = 0; }
    const l = lineAt(e, P.pos); if (P.on && P.skip && l?.gap && P.pos > l.t + .4 && P.pos < l.t + l.gap - .8) P.pos = l.t + l.gap - .3; else if (P.was !== -1) P.was = P.pos;
    if (P.end && P.pos >= P.end) { P.on = 0; P.end = null; }
    if (!P.on) { FH.hush(); P.was = null; pbtn(); }
  } else if (P.was === P.pos) P.was = P.pos = Math.min(e.dur, P.pos + dt * P.sp);
  ppaint(1); if (P?.on) requestAnimationFrame(ptick);
}

/* ---------- opening, coming back and the back button ---------- */
window.onBack = () => { if (!$('#sheet').hidden) return shut(); if (F.sel) return A.fSelOff(); if (H.sel) return A.selOff(); if (cur().s === 'hello') return A.helloDone(); if (nav.length > 1) return leave(); return 'exit'; };
window.onShow = () => {
  allowed(); model(); watchModel(); sizes = JSON.parse(FH.sizes()); if (cur().s === 'hello') draw(1);
  if (!R) { const o = adopt(); if (o) draw(1); } if (R) sync(); finished(); catchUp(); if (window.backIs?.()) redrawBack(); FH.driveAuto();
};
/* 30 days in the Trash are up */
(() => {
  const old = d => d && Date.now() - d > 30 * DAY;
  for (const e of S.E) { if (old(e.recDel)) { FH.recDelete(e.id); e.rec = null; e.recDel = 0; } if (old(e.rcpDel)) { e.rcp = null; e.rcpDel = 0; } }
  S.E = S.E.filter(e => e.rec || e.rcp); S.inv = S.inv.filter(i => !old(i.del) || i.used); S.take = S.take.filter(i => !old(i.del));
})();
model(); watchModel(); finished();
{
  const o = adopt();
  if (o && !o.on) { D = null; setTimeout(() => { if (o.stop) return; ask('Your Last Recording Is Safe', `The app closed before it was saved. ${clock(o.dur)} is still here.`, [['Open It', '', () => { shut(); A.rback(); }], ['Later', 'o', shut]]); }, 400); }
  if (!S.hi && !PERMS.every(x => S.perm[x[0]])) nav = [{ s: 'home' }, { s: 'hello' }];
}
