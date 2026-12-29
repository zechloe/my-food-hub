/* Share and Export, Trim, and the backup in the owner's own Google Drive. tools/page.py adds this after tools/ai.js. */

/* ---------- share and export ---------- */
let JOB = 0, JN = null; const day = () => new Date().toLocaleDateString('en-CA');
const b64 = b => new Promise((ok, no) => { const r = new FileReader(); r.onload = () => ok(r.result.split(',')[1]); r.onerror = no; r.readAsDataURL(b); });
async function rcpFile(n, L, type, tx) { return type === 'PDF' ? { n, pdf: L.map(e => blocks(e, tx)) } : type === 'Word' ? { n, data: await b64(docx(L, tx)) } : { n, text: L.map(e => asText(e, tx)).join('\n\n\n') }; }
async function runX(how, ok) {
  sizes = JSON.parse(FH.sizes()); const rec = X.k === 'rec', all = xList(), L = rec ? all.filter(e => sizes[e.id]) : all, many = L.length + (rec ? L.length * (X.tx + X.rc) : 0);
  if (!L.length) return toast(all.length ? 'That recording isn’t on this phone yet' : 'Choose something first');
  if (!ok && how === 'share' && !X.zip && (rec || !X.one) && many > 10) return ask('That’s a Lot of Files', 'Your phone may not share this many at once. A zip puts them in one file.', [['Zip Them', '', () => { X.zip = 1; shut(); draw(1); runX(how, 1); }], ['Share Separately', 'o', () => { shut(); runX(how, 1); }]]);
  const files = []; let zipName = '';
  if (rec) {
    const N = fnames(L, ''); L.forEach((e, i) => files.push({ n: N[i] + '.mp3', rec: e.id }));
    if (X.tx) L.forEach((e, i) => { if (e.tx.length) files.push({ n: N[i] + ' Transcript.txt', text: `${name(e)}\n${dDate(e.date)}, ${dTime(e.date)}\n\n${txLines(e).join('\n')}` }); });
    if (X.rc) for (const [i, e] of L.entries()) if (hasRcp(e) && e.rcp.R) files.push(await rcpFile(N[i] + ' Recipe.pdf', [e], 'PDF', 0));
    if (X.zip) zipName = `Recordings ${day()}.zip`;
  } else {
    const ext = { PDF: '.pdf', Word: '.docx', Text: '.txt' }[X.type], N = fnames(L, ext);
    if (L.length === 1 || X.one) files.push(await rcpFile(L.length === 1 ? N[0] : `Recipes ${day()}${ext}`, L, X.type, X.tx));
    else { for (const [i, e] of L.entries()) files.push(await rcpFile(N[i], [e], X.type, X.tx)); if (X.zip) zipName = `Recipes ${day()}.zip`; }
  }
  JN = { id: ++JOB, how, L: files, left: all.length - L.length }; stopPlay();
  if (rec) { onShut = () => { if (JN) { JN = null; FH.outStop(); toast('Cancelled. Your recordings are untouched.'); } }; asks = [shut]; sheet(`<h3>${zipName ? 'Making Your Zip' : 'Converting to MP3'}</h3><p id="cv">1 of ${files.length}</p><div class="bar"><i id="cb" style="width:0"></i></div><button class="btn o" data-a="ask" data-v="0">Cancel</button>`); } else toast('Making your file…');
  FH.out(JOB, JSON.stringify({ files, zip: zipName }));
}
window.onOut = (id, st, i, part) => {
  if (st === 'saved') return toast(i > 1 ? `${i} files saved` : 'Saved'); if (st === 'notsaved') return toast('Not saved');
  if (!JN || JN.id !== id) return;
  if (st === 'busy') { const f = JN.L[i], t = $('#cv'), b = $('#cb'); if (t && b && f) { t.textContent = `${i + 1} of ${JN.L.length}: ${f.n}`; b.style.width = Math.round((i + part) / JN.L.length * 100) + '%'; } return; }
  const j = JN; JN = null; onShut = null; if (!$('#sheet').hidden) shut();
  if (st === 'ready') { if (j.left) toast(`${plur(j.left, 'recording')} not on this phone yet`); FH.outGive(j.how === 'share'); } else if (st === 'failed') ask('Couldn’t Make the File', 'Nothing was changed. Check that there’s free space, then try again.', [['Close', '', shut]]);
};

/* ---------- trim ---------- */
async function trimSound(e, id, a, z) {
  if (e.busy || !FH.cut(e.id, id, a, z)) return false;
  delete WAVES[id]; sizes = JSON.parse(FH.sizes()); return true;
}

/* ---------- backup ---------- */
let BK = {};
function backIs() { const t = FH.driveIs(), b = JSON.parse(t), was = JSON.stringify(BK); BK = b; S.drive = b.on ? b.email || 'Google' : ''; S.bk = b.last; S.bkWait = b.wait; S.sim.bk = b.bad ? 1 : 0; S.sim.get = b.get; return was !== t; }
function redrawBack() { if (['backup', 'settings', 'home'].includes(cur().s) && $('#sheet').hidden && !document.activeElement?.matches('input,textarea')) draw(1); }
let byHand = '';
const goDrive = (op, say) => { if (byHand) return toast('One moment'); byHand = op; if (say) toast(say); FH.drive(op); };
A.bkIn = () => goDrive('connect', 'Opening Google…');
A.bkNow = () => { save(); goDrive('backup', 'Backing up…'); };
A.bkOut = () => ask('Sign Out?', 'Daily backups stop until you sign in again. Backups already in your Drive stay there.', [['Sign Out', '', () => { FH.driveOff(); backIs(); shut(); draw(1); }], ['Cancel', 'o', shut]]);
const doRestore = () => { sheet('<h3>Restoring</h3><p>Getting your last backup…</p><div class="bar"><i style="width:40%"></i></div>'); goDrive('restore'); };
A.bkRestore = () => ask('Restore From Google Drive?', 'This brings back everything from the last backup. Anything newer on this phone is kept.', [['Restore', '', doRestore], ['Cancel', 'o', shut]]);
const bare = () => !S.E.length && !S.inv.length && !S.gro.length;
window.onDrive = (op, ok, info) => {
  const hand = byHand === op; if (hand) byHand = ''; backIs();
  if (op === 'rec') { delete WAVES[info]; sizes = JSON.parse(FH.sizes()); if (cur().id === info || cur().s === 'backup') redraw({ id: info }), redrawBack(); if (ok && !S.sim.get) toast('Your recordings are back'); return; }
  if (!hand) return redrawBack();
  if (!ok) { if (op === 'restore') shut(); redrawBack(); return toast(info || 'Google Drive can’t be reached'); }
  if (op === 'connect') {
    redrawBack(); if (!info) { toast('Signed in'); save(); return A.bkNow(); }
    return ask(bare() ? 'Restore Your Backup?' : 'There’s a Backup in Your Drive', bare() ? 'It brings back your recipes, lists and settings, then your recordings.' : 'Restoring adds what’s in it to this phone. Anything newer on this phone is kept.', [['Restore', '', doRestore], ['Not Now', 'o', () => { FH.driveKeep(); shut(); backIs(); draw(1); }]]);
  }
  if (op === 'backup') { redrawBack(); return toast(info === 'empty' ? 'There’s nothing to back up yet' : S.bkWait ? 'Backed up. Recordings follow on Wi-Fi.' : 'Backed up'); }
  let o = null; try { o = JSON.parse(FH.driveData()); } catch { } if (!good(o)) { shut(); return toast('That backup couldn’t be read'); }
  const n = merge(o); shut(); save(); nav = [{ s: 'home' }]; if (PAL.bg) recolour(); draw(); FH.driveWant(S.E.filter(e => e.rec).map(e => e.id).join()); backIs();
  toast(S.sim.get ? 'Your recipes are back. Recordings come next, on Wi-Fi.' : n ? 'Everything is back' : 'Everything was already here');
};
/* puts a backup back without touching anything that's on this phone */
function merge(o) {
  o = { ...blank(), ...o }; const fresh = bare(); let n = 0;
  /* the same food made on two phones has two ids. Each one here answers for one in the backup, so two alike both come back */
  const add = (k, same) => {
    const ids = new Set(S[k].map(y => y.id)), its = new Set(o[k].map(x => x.id)), free = S[k].filter(y => !its.has(y.id)), rest = o[k].filter(x => !ids.has(x.id)), q = x => JSON.stringify([x.q, x.note]);
    const left = rest.filter(x => { const i = free.findIndex(y => same(x, y) && q(x) === q(y)); if (i >= 0) free.splice(i, 1); return i < 0; });
    for (const x of left) { const i = free.findIndex(y => same(x, y)); if (i >= 0) free.splice(i, 1); else { S[k].push(x); n++; } }
  };
  if (fresh) S.take = []; add('E', () => 0); S.E.sort((a, b) => b.date - a.date); for (const e of S.E) if (e.rcp) delete e.rcp.busy;
  add('inv', (x, y) => fold(x.n) === fold(y.n) && x.loc === y.loc && fold(x.at) === fold(y.at) && !!x.del === !!y.del); add('gro', (x, y) => fold(x.n) === fold(y.n)); add('take', (x, y) => fold(x.n) === fold(y.n));
  for (const k of ['icats', 'units', 'wheres', 'stores', 'apps', 'cats', 'words']) for (const x of o[k] || []) if (!S[k].some(y => fold(y) === fold(x))) S[k].push(x);
  for (const k of ['known', 'skip', 'food']) S[k] = k === 'food' ? Object.fromEntries(['p', 'g', 'v'].map(g => [g, [...new Set([...(S.food[g] || []), ...(o.food?.[g] || [])])]])) : { ...o[k], ...S[k] };
  if (fresh) for (const k of ['look', 'def', 'last', 'ai', 'model', 'model2', 'told', 'used']) if (o[k] !== undefined) S[k] = o[k];
  return n;
}
backIs(); FH.driveAuto();
