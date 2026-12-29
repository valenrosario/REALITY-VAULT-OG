(() => {
const S = { site:{}, db:null, user:null, owner:false, titles:[], banners:[], loaded:{t:false,b:false}, noDb:false,
  route:'home', q:'', genre:'', heroIdx:0, heroTimer:null,
  adminTab:'resumen', adminFilter:'', catalogFilter:'todo', catalogPicker:false, quick:false, qt:null, editing:null, editorTab:'info', dirty:false, openSeasons:new Set() };
const app = document.getElementById('app');
const overlayRoot = document.getElementById('overlayRoot');

/* ---------- utils ---------- */
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const uid = p => (p||'') + Date.now().toString(36) + Math.random().toString(36).slice(2,8);
const hue = s => { let h=0; for (const c of String(s)) h = (h*31 + c.charCodeAt(0)) % 997; return [330,345,300,15,280,355,320][h%7]; };
const codeOf = t => 'RV-' + String(t.code || 0).padStart(3,'0');
const clone = o => JSON.parse(JSON.stringify(o));
const safeUrl = u => /^https?:\/\//i.test(u||'') ? u : '';
let toastT;
function toast(msg, err){
  document.querySelector('.toast')?.remove();
  const d = document.createElement('div'); d.className = 'toast' + (err?' err':''); d.setAttribute('role','status'); d.textContent = msg;
  document.body.appendChild(d); clearTimeout(toastT); toastT = setTimeout(()=>d.remove(), 2600);
}

/* ---------- media (Supabase Storage) ---------- */
function mediaUrl(ref){
  if (!ref) return Promise.resolve(null);
  if (/^(https?:|data:|blob:)/i.test(ref)) return Promise.resolve(ref);
  return Promise.resolve(null);
}
const mqMobile = window.matchMedia('(max-width:640px)');
const isMobile = () => mqMobile.matches;
function hydrate(root){
  root.querySelectorAll('[data-src]').forEach(el => {
    const ref = (isMobile() && el.getAttribute('data-src-m')) || el.getAttribute('data-src'); el.dataset.srcDone = el.getAttribute('data-src'); el.removeAttribute('data-src'); el.removeAttribute('data-src-m');
    mediaUrl(ref).then(u => { if (u){ el.style.backgroundImage = `url("${u}")`; el.classList.add('has-img','filled'); } });
  });
  root.querySelectorAll('img[data-img]').forEach(el => {
    const ref = el.getAttribute('data-img'); el.dataset.imgDone = ref; el.removeAttribute('data-img');
    const showFb = () => { const fb = el.nextElementSibling; if (fb?.classList.contains('logo-fallback')) fb.hidden = false; el.remove(); };
    el.onerror = showFb;
    mediaUrl(ref).then(u => { if (u) { el.src = u; el.hidden = false; } else showFb(); });
  });
  if (root.querySelector('.pillseg')) syncPillSegs(true);
}
function syncPillSegs(first){
  document.querySelectorAll('.pillseg').forEach(seg => {
    const pill = seg.querySelector('.pillseg-pill');
    const btn = seg.querySelector('button[aria-pressed="true"]') || seg.querySelector('button');
    if (!pill || !btn) return;
    if (first) pill.style.transition = 'none';
    const sr = seg.getBoundingClientRect(), r = btn.getBoundingClientRect();
    pill.style.width = r.width + 'px'; pill.style.transform = `translateX(${r.left - sr.left - 4}px)`;
    if (first) requestAnimationFrame(() => requestAnimationFrame(() => { pill.style.transition = ''; }));
  });
}
const webpOK = (() => { try { const c=document.createElement('canvas'); c.width=c.height=1; return c.toDataURL('image/webp').startsWith('data:image/webp'); } catch { return false; } })();
async function processImage(file, maxW, maxH, alpha){
  if (file.type === 'image/gif' || file.type === 'image/svg+xml') return file;
  let src;
  try { src = await createImageBitmap(file); }
  catch {
    src = await new Promise((res, rej) => { const i = new Image(); i.onload=()=>res(i); i.onerror=rej; i.src = URL.createObjectURL(file); });
  }
  const scale = Math.min(1, maxW/src.width, maxH/src.height);
  const c = document.createElement('canvas');
  c.width = Math.max(1, Math.round(src.width*scale)); c.height = Math.max(1, Math.round(src.height*scale));
  const x = c.getContext('2d');
  const type = webpOK ? 'image/webp' : (alpha ? 'image/png' : 'image/jpeg');
  if (!alpha && type==='image/jpeg'){ x.fillStyle = '#000'; x.fillRect(0,0,c.width,c.height); }
  x.drawImage(src,0,0,c.width,c.height);
  return await new Promise((res, rej) => c.toBlob(bl => bl ? res(bl) : rej(new Error('No se pudo procesar la imagen')), type, .88));
}
const IMG_SPECS = { tv:[1920,1080,false], frow:[1000,1480,false], mobilebanner:[1350,1700,false], mobile:[1600,1000,false], sitelogo:[1400,460,true], poster:[1200,1800,false], backdrop:[2560,1440,false], logo:[1400,560,true], thumb:[1280,720,false], face:[400,400,false], banner:[3000,1000,false] };
const BUCKET = 'media';
async function uploadImage(file, kind){
  const [w,h,alpha] = IMG_SPECS[kind] || IMG_SPECS.backdrop;
  const blob = await processImage(file, w, h, alpha);
  const ext = ({'image/webp':'webp','image/png':'png','image/jpeg':'jpg','image/gif':'gif','image/svg+xml':'svg'})[blob.type] || 'img';
  // todo va a Cloudflare R2 (Supabase Storage tiene un cupo de transferencia chico y se bloqueaba el proyecto)
  return r2Put(blob, ext, blob.type || 'application/octet-stream');
}
/** Sube un archivo a Cloudflare R2 con un enlace firmado que da la función "r2-upload" (solo el admin). */
/* ---------- subidas a Cloudflare R2 ----------
   Archivos chicos: un solo envío. Desde 64 MB: por partes (16 MB o más), 4 a la vez, y cada parte se reintenta
   sola si se corta la conexión, así un MKV de varios GB no se pierde por un corte. */
const R2_MPU_MIN = 64 * 1048576;
const upSleep = ms => new Promise(r => setTimeout(r, ms));
async function r2Fn(body){
  const r = await S.sb.functions.invoke('r2-upload', { body });
  if (r.error){ let m = ''; try { m = (await r.error.context?.json?.())?.error || ''; } catch(_){} throw new Error(m || 'No se pudo conectar con Cloudflare R2. Probá de nuevo en un rato.'); }
  return r.data || {};
}
function xhrPut(url, blob, type, onBytes, signal){
  return new Promise((ok, ko) => {
    const x = new XMLHttpRequest(); x.open('PUT', url); if (type) x.setRequestHeader('Content-Type', type);
    x.upload.onprogress = ev => { if (onBytes) onBytes(ev.loaded); };
    x.onload = () => x.status >= 200 && x.status < 300 ? ok() : ko(Object.assign(new Error('Cloudflare respondió ' + x.status), { status: x.status }));
    x.onerror = () => ko(new Error('Se cortó la conexión con Cloudflare (revisá internet o el CORS del bucket R2).'));
    x.onabort = () => ko(new DOMException('Subida cancelada', 'AbortError'));
    if (signal){ if (signal.aborted){ x.abort(); return; } signal.addEventListener('abort', () => x.abort(), { once: true }); }
    x.send(blob);
  });
}
async function upRetry(fn, n, signal){
  for (let i = 0; ; i++){
    try { return await fn(); }
    catch(e){ if (e.name === 'AbortError' || signal?.aborted || i >= n) throw e; await upSleep(Math.min(15000, 900 * 2 ** i)); }
  }
}
async function r2Put(blob, ext, type, onProgress, opts = {}){
  const { signal } = opts, total = blob.size || 1;
  const report = loaded => { if (onProgress) onProgress(Math.min(100, Math.round(loaded / total * 100)), loaded, total); };
  if (blob.size >= R2_MPU_MIN){
    let mp = null; try { mp = await r2Fn({ action: 'mpu-create', ext, type }); } catch(_){}
    if (mp && mp.uploadId) return r2Multipart(blob, mp, report, signal);
  }
  return upRetry(async () => {
    const r2 = await r2Fn({ ext, type }); if (!r2.uploadUrl) throw new Error('No se pudo conectar con Cloudflare R2. Probá de nuevo en un rato.');
    await xhrPut(r2.uploadUrl, blob, type, report, signal);
    return r2.publicUrl;
  }, 2, signal);
}
async function r2Multipart(blob, mp, report, signal){
  const size = blob.size, MB = 1048576;
  const ps = Math.max(16 * MB, Math.ceil(size / 9000 / MB) * MB), n = Math.ceil(size / ps);
  const got = new Float64Array(n + 1), urls = {};
  const sum = () => { let s = 0; for (let i = 1; i <= n; i++) s += got[i]; return s; };
  let signing = null;   // un solo pedido de enlaces a la vez (los demás esperan ese)
  const sign = async k => { if (signing) await signing; if (urls[k]) return;
    const want = []; for (let i = k; i <= n && want.length < 40; i++) if (!urls[i]) want.push(i);
    signing = r2Fn({ action: 'mpu-sign', key: mp.key, uploadId: mp.uploadId, parts: want }).then(r => { Object.assign(urls, r.urls || {}); }).finally(() => { signing = null; });
    await signing; };
  let next = 1;
  const worker = async () => {
    while (next <= n){
      const k = next++;
      await upRetry(async () => {
        if (!urls[k]) await sign(k);
        const part = blob.slice((k - 1) * ps, Math.min(size, k * ps));
        try { await xhrPut(urls[k], part, '', l => { got[k] = l; report(sum()); }, signal); }
        catch(e){ got[k] = 0; report(sum()); if (e.status === 403) delete urls[k]; throw e; }
        got[k] = part.size; report(sum());
      }, 6, signal);
    }
  };
  try {
    await Promise.all(Array.from({ length: Math.min(4, n) }, worker));
    const r = await upRetry(() => r2Fn({ action: 'mpu-complete', key: mp.key, uploadId: mp.uploadId, count: n }), 3, signal);
    return r.publicUrl || mp.publicUrl;
  } catch(e){ r2Fn({ action: 'mpu-abort', key: mp.key, uploadId: mp.uploadId }).catch(() => {}); throw e; }
}
/* bandeja de subidas (abajo a la derecha): nombre, barra, velocidad, tiempo que falta, cancelar y copiar el enlace */
const upFmt = b => b >= 1073741824 ? (b / 1073741824).toFixed(2).replace('.', ',') + ' GB' : (b / 1048576).toFixed(b >= 104857600 ? 0 : 1).replace('.', ',') + ' MB';
const upEta = s => !isFinite(s) || s <= 0 ? '' : s < 60 ? `faltan ${Math.ceil(s)} s` : s < 3600 ? `faltan ${Math.ceil(s / 60)} min` : `faltan ${Math.floor(s / 3600)} h ${Math.round(s % 3600 / 60)} min`;
let upActive = 0;
window.addEventListener('beforeunload', e => { if (upActive > 0){ e.preventDefault(); e.returnValue = ''; } });
function upTray(){
  let t = document.getElementById('upTray');
  if (!t){ t = document.createElement('div'); t.id = 'upTray'; t.className = 'up-tray';
    t.innerHTML = `<div class="up-hd"><strong>Subidas</strong><span class="up-sum"></span><button class="up-min" aria-label="Achicar">–</button><button class="up-close" aria-label="Cerrar" hidden>✕</button></div><div class="up-list"></div>`;
    t.querySelector('.up-min').onclick = () => t.classList.toggle('min');
    t.querySelector('.up-close').onclick = () => t.remove();
    document.body.appendChild(t); }
  return t;
}
function upTraySum(){
  const t = document.getElementById('upTray'); if (!t) return;
  const rows = [...t.querySelectorAll('.up-it')], run = rows.filter(r => r.dataset.st === 'run' || r.dataset.st === 'wait').length;
  t.querySelector('.up-sum').textContent = run ? `${run} en curso` : 'listo';
  t.querySelector('.up-close').hidden = !!run;
}
function upTask(name, size){
  const t = upTray(), row = document.createElement('div'); row.className = 'up-it'; row.dataset.st = 'wait';
  row.innerHTML = `<div class="up-n" title="${esc(name)}">${esc(name)}</div><div class="up-bar"><i></i></div><div class="up-meta"><span class="up-s">En espera · ${upFmt(size)}</span><button class="up-x">Cancelar</button></div>`;
  t.querySelector('.up-list').appendChild(row); t.classList.remove('min'); upTraySum();
  const ctl = new AbortController(); let t0 = 0, lastT = 0, lastB = 0, rate = 0, active = false;
  row.querySelector('.up-x').onclick = () => { if (row.dataset.st === 'run' || row.dataset.st === 'wait') ctl.abort(); };
  const end = (st, html) => { if (active){ active = false; upActive--; } row.dataset.st = st; row.querySelector('.up-s').innerHTML = html; row.querySelector('.up-x').remove(); upTraySum(); };
  return {
    signal: ctl.signal,
    start(){ if (!active){ active = true; upActive++; } row.dataset.st = 'run'; t0 = lastT = performance.now(); row.querySelector('.up-s').textContent = 'Subiendo…'; upTraySum(); },
    prog(p, loaded, total){
      const now = performance.now(), dt = (now - lastT) / 1000;
      if (dt >= .7){ const r = Math.max(0, (loaded - lastB) / dt); rate = rate ? rate * .7 + r * .3 : r; lastT = now; lastB = loaded; }
      row.querySelector('.up-bar i').style.width = p + '%';
      row.querySelector('.up-s').textContent = `${p}% · ${upFmt(loaded)} de ${upFmt(total)}${rate ? ` · ${upFmt(rate)}/s · ${upEta((total - loaded) / rate)}` : ''}`;
    },
    ok(url, note){ row.querySelector('.up-bar i').style.width = '100%';
      end('ok', `✓ ${esc(note || 'Subido')}${url ? ` <button class="up-copy" data-u="${esc(url)}">Copiar enlace</button>` : ''}`);
      row.querySelector('.up-copy')?.addEventListener('click', ev => { navigator.clipboard?.writeText(ev.target.dataset.u).then(() => { ev.target.textContent = 'Copiado'; }); }); },
    fail(msg){ end(ctl.signal.aborted ? 'off' : 'err', esc(ctl.signal.aborted ? 'Cancelado' : msg || 'No se pudo subir')); }
  };
}
async function dataUrlToStorage(dataUrl, kind){
  const blob = await (await fetch(dataUrl)).blob();
  return uploadImage(new File([blob], 'img', { type: blob.type }), kind || 'backdrop');
}
function storagePathOf(url){
  const m = String(url||'').match(/\/storage\/v1\/object\/public\/media\/(.+)$/);
  return m ? decodeURIComponent(m[1]) : null;
}
function removeMedia(urls){
  const paths = urls.map(storagePathOf).filter(Boolean);
  if (paths.length) S.sb.storage.from(BUCKET).remove(paths).catch(()=>{});
}
/* --- crop before upload --- */
// [aspect ratio, output width]; logos are not cropped (they keep their transparent edges)
const CROP_SPECS = { tv:[16/9,1920], frow:[3/4.45,900], poster:[2/3,1200], backdrop:[16/9,2560], banner:[3,3000], mobilebanner:[9/16,1080], mobile:[9/10,1080], thumb:[16/9,1280], face:[1,400] };
// Cómo se ve cada imagen en la app: se dibuja encima del recorte, en vivo, para ver qué tapan el logo, el texto y los botones
const CROP_LIVE = {
  mobilebanner: { label:'Portada del inicio (celular)', html:'<i class="cl-top"></i><i class="cl-fade" style="top:48%"></i><div class="cl-stack" style="bottom:7%;align-items:center;text-align:center"><b class="cl-logo" style="width:56%"></b><b class="cl-line" style="width:72%"></b><b class="cl-line" style="width:54%"></b><b class="cl-btn" style="width:86%"></b></div>' },
  mobile: { label:'Ficha del título (celular)', html:'<i class="cl-fade" style="top:38%"></i><div class="cl-stack" style="bottom:6%;align-items:center;text-align:center"><b class="cl-logo" style="width:60%"></b><b class="cl-line" style="width:44%"></b><b class="cl-btn" style="width:90%"></b></div>' },
  banner: { label:'Banner (computadora)', html:'<i class="cl-left"></i><i class="cl-fade" style="top:62%"></i><div class="cl-stack" style="left:4%;bottom:12%;width:34%"><b class="cl-logo" style="width:70%"></b><b class="cl-line" style="width:90%"></b><b class="cl-line" style="width:70%"></b><b class="cl-btn" style="width:46%"></b></div>' },
  tv: { label:'Pantalla de la TV', html:'<i class="cl-left"></i><i class="cl-fade" style="top:66%"></i><div class="cl-stack" style="left:5%;bottom:14%;width:34%"><b class="cl-logo" style="width:70%"></b><b class="cl-line" style="width:90%"></b><b class="cl-line" style="width:70%"></b><b class="cl-btn" style="width:40%"></b></div>' },
  backdrop: { label:'Fondo de la ficha', html:'<i class="cl-left"></i><i class="cl-fade" style="top:66%"></i><div class="cl-stack" style="left:5%;bottom:14%;width:34%"><b class="cl-logo" style="width:70%"></b><b class="cl-line" style="width:90%"></b><b class="cl-btn" style="width:40%"></b></div>' }
};
function cropImage(file, aspect, outW, kind){
  return new Promise(async (resolve, reject) => {
    const src = URL.createObjectURL(file);
    const img = new Image();
    try { await new Promise((ok, bad) => { img.onload = ok; img.onerror = bad; img.src = src; }); } catch { URL.revokeObjectURL(src); reject(new Error('No se pudo abrir la imagen')); return; }
    const iw = img.naturalWidth, ih = img.naturalHeight;
    const root = document.createElement('div');
    root.className = 'crop-modal';
    const live = CROP_LIVE[kind];
    const ratioTxt = aspect >= 1 ? `${Math.round(aspect*100)/100}:1` : `1:${Math.round(100/aspect)/100}`;
    root.innerHTML = `<div class="crop-card" role="dialog" aria-modal="true" aria-label="Recortar imagen">
      <h3>Elegí qué parte se ve</h3>
      <p class="crop-hint">Arrastrá la imagen para moverla y usá la barra (o la rueda del mouse) para acercar.</p>
      <div class="crop-frame" style="aspect-ratio:${aspect};width:min(100%, calc(58vh * ${aspect}))"><img class="crop-img" alt="" draggable="false"><span class="crop-grid" aria-hidden="true"></span>${live ? `<div class="crop-live" aria-hidden="true">${live.html}</div>` : ''}</div>
      ${live ? `<label class="crop-live-toggle"><input type="checkbox" checked> Ver cómo queda en la app: ${live.label} (logo, texto y botones de ejemplo)</label>` : ''}
      <div class="crop-zoom-row"><span>−</span><input type="range" class="crop-zoom" min="1" max="4" step="0.01" value="1" aria-label="Acercar"><span>+</span></div>
      <div class="crop-actions"><button class="btn btn-line" data-c="cancel" type="button">Cancelar</button><button class="btn btn-line" data-c="full" type="button">Usar sin recortar</button><button class="btn btn-primary" data-c="ok" type="button">Usar recorte</button></div>
    </div>`;
    document.body.appendChild(root);
    const frame = root.querySelector('.crop-frame'), el = root.querySelector('.crop-img'), zoomIn = root.querySelector('.crop-zoom');
    el.src = src;
    root.querySelector('.crop-live-toggle input')?.addEventListener('change', ev => frame.classList.toggle('nolive', !ev.target.checked));
    let W, H, base, z = 1, x = 0, y = 0;
    const clamp = () => { const dw = iw*base*z, dh = ih*base*z; x = Math.min(0, Math.max(W - dw, x)); y = Math.min(0, Math.max(H - dh, y)); };
    const paint = () => { el.style.width = (iw*base*z) + 'px'; el.style.height = (ih*base*z) + 'px'; el.style.transform = `translate(${x}px,${y}px)`; };
    const measure = () => { const r = frame.getBoundingClientRect(); const pw = W; W = r.width; H = r.height; base = Math.max(W/iw, H/ih); if (!pw){ x = (W - iw*base)/2; y = (H - ih*base)/2; } else { x = x * W / pw; y = y * W / pw; } clamp(); paint(); };
    requestAnimationFrame(measure);
    const ro = new ResizeObserver(() => W && measure()); ro.observe(frame);
    const setZoom = (nz, cx = W/2, cy = H/2) => {
      nz = Math.min(4, Math.max(1, nz));
      const k = nz / z; x = cx - (cx - x) * k; y = cy - (cy - y) * k; z = nz; zoomIn.value = z; clamp(); paint();
    };
    zoomIn.addEventListener('input', () => setZoom(+zoomIn.value));
    frame.addEventListener('wheel', ev => { ev.preventDefault(); const r = frame.getBoundingClientRect(); setZoom(z * (ev.deltaY < 0 ? 1.08 : 1/1.08), ev.clientX - r.left, ev.clientY - r.top); }, { passive:false });
    const pts = new Map(); let last = null, pinch = null;
    frame.addEventListener('pointerdown', ev => { frame.setPointerCapture(ev.pointerId); pts.set(ev.pointerId, { x:ev.clientX, y:ev.clientY }); last = { x:ev.clientX, y:ev.clientY }; if (pts.size === 2){ const [a,b] = [...pts.values()]; pinch = { d: Math.hypot(a.x-b.x, a.y-b.y), z }; } });
    frame.addEventListener('pointermove', ev => {
      if (!pts.has(ev.pointerId)) return;
      pts.set(ev.pointerId, { x:ev.clientX, y:ev.clientY });
      if (pts.size === 2 && pinch){ const [a,b] = [...pts.values()]; const r = frame.getBoundingClientRect(); setZoom(pinch.z * Math.hypot(a.x-b.x, a.y-b.y) / pinch.d, (a.x+b.x)/2 - r.left, (a.y+b.y)/2 - r.top); return; }
      x += ev.clientX - last.x; y += ev.clientY - last.y; last = { x:ev.clientX, y:ev.clientY }; clamp(); paint();
    });
    const up = ev => { pts.delete(ev.pointerId); pinch = null; const rest = [...pts.values()][0]; if (rest) last = { ...rest }; };
    frame.addEventListener('pointerup', up); frame.addEventListener('pointercancel', up);
    const finish = val => { ro.disconnect(); root.remove(); URL.revokeObjectURL(src); document.removeEventListener('keydown', onKey); resolve(val); };
    const onKey = ev => { if (ev.key === 'Escape') finish(null); };
    document.addEventListener('keydown', onKey);
    root.addEventListener('click', ev => {
      const c = ev.target.closest('[data-c]')?.dataset.c; if (!c) return;
      if (c === 'cancel') return finish(null);
      if (c === 'full') return finish(file);
      const sc = base * z, sx = -x / sc, sy = -y / sc, sw = W / sc, sh = H / sc;
      const ow = Math.round(Math.min(outW, sw)), oh = Math.round(ow / aspect);
      const cv = document.createElement('canvas'); cv.width = ow; cv.height = oh;
      const g = cv.getContext('2d'); g.imageSmoothingQuality = 'high'; g.drawImage(img, sx, sy, sw, sh, 0, 0, ow, oh);
      const type = webpOK ? 'image/webp' : 'image/jpeg';
      cv.toBlob(b => finish(b ? new File([b], 'recorte.' + (type === 'image/webp' ? 'webp' : 'jpg'), { type }) : file), type, .9);
    });
  });
}
function pickFile(accept){
  return new Promise(res => {
    const inp = document.getElementById('filePick'); inp.value='';
    inp.accept = accept || 'image/*';
    inp.onchange = () => res(inp.files[0] || null);
    inp.click();
  });
}

/* ---------- derived ---------- */
const published = () => S.titles.filter(t => t.status !== 'borrador');
const byId = id => S.titles.find(t => t.id === id);
function epCount(t){ return (t.seasons||[]).reduce((n,s)=>n+(s.episodes||[]).length,0); }
function metaLine(t){
  const bits = [];
  if (t.year) bits.push(`<span>${esc(t.year)}</span>`);
  if (t.rating) bits.push(`<span class="rating">${esc(t.rating)}</span>`);
  if (t.type === 'serie'){ const n=(t.seasons||[]).length; if(n) bits.push(`<span>${n} temporada${n>1?'s':''}</span>`); }
  else if (t.duration) bits.push(`<span>${esc(t.duration)}</span>`);
  if ((t.genres||[]).length) bits.push(`<span>${esc(t.genres.slice(0,3).join(' · '))}</span>`);
  bits.push(...fmtBadges(t));
  return bits.join('');
}
// Insignias de formato (4K / HDR / Dolby Atmos / 5.1), estilo Netflix.
const DOLBY_ATMOS_LOGO = "data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' width='52' height='22' viewBox='0 0 52 22'%3E%3Cpath fill='%23ebebf5' d='m12.114 14.87 3.014 7.085h-1.423l-.653-1.62H10.02l-.632 1.62H7.993l3.044-7.084zm8.386 0v1.101h-2.144v5.984H17.11v-5.984h-2.144v-1.1zm3.5 0 1.818 5.034h.03l1.798-5.033h1.956v7.084h-1.235v-5.693h-.02l-2.124 5.693h-.87l-2.094-5.693h-.02v5.693h-1.186v-7.084zm10.652 0q.78 0 1.438.248.658.247 1.138.705t.748 1.11q.267.651.268 1.46 0 .792-.268 1.444a3.3 3.3 0 0 1-.748 1.123q-.48.471-1.138.733a3.9 3.9 0 0 1-1.438.262q-.772 0-1.425-.262a3.35 3.35 0 0 1-1.128-.733 3.4 3.4 0 0 1-.743-1.123 3.8 3.8 0 0 1-.268-1.443q0-.81.268-1.462a3.2 3.2 0 0 1 .743-1.11 3.3 3.3 0 0 1 1.128-.704 4 4 0 0 1 1.425-.247zm7.359.012q.506 0 1.026.18t.905.541l-.769.854a1.44 1.44 0 0 0-.53-.412 1.57 1.57 0 0 0-1.101-.114 1.3 1.3 0 0 0-.375.161.9.9 0 0 0-.277.285.8.8 0 0 0-.107.422.76.76 0 0 0 .093.39.9.9 0 0 0 .258.275q.165.113.398.2.235.084.516.17.319.105.66.237.343.133.63.352.285.218.468.55t.183.826q0 .541-.197.944a1.94 1.94 0 0 1-.525.67 2.3 2.3 0 0 1-.769.399 3.2 3.2 0 0 1-.928.132 3.4 3.4 0 0 1-1.265-.242q-.619-.241-1.013-.717l.844-.797a1.7 1.7 0 0 0 .651.541q.408.2.802.2.206 0 .422-.053.215-.051.389-.175a1 1 0 0 0 .28-.309.9.9 0 0 0 .109-.46.76.76 0 0 0-.122-.442 1.1 1.1 0 0 0-.328-.303q-.206-.129-.488-.223l-.59-.2q-.3-.094-.6-.228-.3-.132-.54-.35a1.7 1.7 0 0 1-.388-.537q-.15-.318-.15-.793 0-.513.21-.883.212-.369.554-.612.342-.242.778-.36.435-.12.886-.12zm-7.35 1.14a2.08 2.08 0 0 0-1.592.687 2.3 2.3 0 0 0-.447.751 2.7 2.7 0 0 0-.159.934q0 .522.159.957.158.435.452.756.294.32.696.5c.402.18.566.178.891.178q.489 0 .896-.179a2.1 2.1 0 0 0 .7-.499q.294-.321.453-.756.158-.435.158-.957a2.7 2.7 0 0 0-.158-.934 2.3 2.3 0 0 0-.448-.75 2.1 2.1 0 0 0-.696-.505 2.2 2.2 0 0 0-.905-.183m-23.12.35-1.097 2.882h2.174zM46.325 3.15l1.993 4.537 1.993-4.537h1.671l-3.962 8.966a1.973 1.973 0 0 1-2.612 1.017l-.53-.24h-.003l.19-.432.427-.972.22.1a.813.813 0 0 0 1.077-.42l.004-.01.613-1.402.02-.044.056-.125-2.828-6.438zM36.392.002v10.23h-1.53V.002zm2.818 0v3.784a3.45 3.45 0 0 1 2-.638c1.928 0 3.496 1.588 3.496 3.54s-1.568 3.542-3.496 3.542a3.45 3.45 0 0 1-2-.639v.64h-1.532V.002zm-8.834 3.146c1.928 0 3.496 1.588 3.496 3.54s-1.568 3.541-3.496 3.541c-1.929 0-3.497-1.588-3.497-3.54s1.568-3.541 3.497-3.541M1.489 0c2.78 0 5.045 2.295 5.045 5.11s-2.266 5.11-5.045 5.11H0V0zm12.867 0v10.22h-1.488c-2.78 0-5.046-2.295-5.046-5.11S10.088 0 12.868 0zm6.7 0c2.783 0 5.047 2.292 5.047 5.11s-2.264 5.11-5.046 5.11h-3.645V0zm9.32 4.54c-1.157 0-2.109.95-2.109 2.135 0 1.172.939 2.135 2.109 2.135 1.157 0 2.108-.95 2.108-2.135 0-1.171-.951-2.135-2.108-2.135m10.834 0c-.927 0-1.72.61-2 1.462a2.15 2.15 0 0 0 0 1.346 2.11 2.11 0 0 0 2 1.463c1.157 0 2.108-.95 2.108-2.135 0-1.172-.951-2.135-2.108-2.135zM21.057 1.55h-2.115v7.12h2.115c1.937 0 3.516-1.599 3.516-3.56s-1.58-3.56-3.516-3.56'/%3E%3C/svg%3E";
const DOLBY_VISION_LOGO = "data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' width='52' height='22' viewBox='0 0 52 22'%3E%3Cpath fill='%23ebebf5' d='m9.72 14.87 1.927 5.454h.04l1.946-5.453h1.344l-2.806 7.084h-1.077l-2.767-7.084zm7.839 0v7.085h-1.245v-7.084zm9.369 0v7.085h-1.245v-7.084zm5.227 0q.78 0 1.438.248.658.247 1.138.705t.748 1.11.268 1.46q0 .792-.268 1.444a3.3 3.3 0 0 1-.748 1.123q-.48.471-1.138.733a3.9 3.9 0 0 1-1.438.262q-.773 0-1.425-.262a3.35 3.35 0 0 1-1.128-.733 3.4 3.4 0 0 1-.743-1.123 3.8 3.8 0 0 1-.268-1.443q0-.81.268-1.462.267-.651.743-1.109.474-.458 1.128-.705.652-.247 1.425-.247zm6.985 0 3.25 5.304h.02v-5.303h1.245v7.084h-1.58l-3.32-5.473h-.02v5.473h-1.246v-7.084zm-17.28.002q.506 0 1.026.18.416.145.746.405l.159.137-.769.854a1.44 1.44 0 0 0-.53-.413 1.57 1.57 0 0 0-1.1-.114 1.3 1.3 0 0 0-.376.162.9.9 0 0 0-.276.284.8.8 0 0 0-.108.423.76.76 0 0 0 .351.664q.164.114.399.2.234.085.515.17.32.105.661.238.343.133.628.351c.285.218.347.33.469.55q.183.333.183.826 0 .541-.197.945a1.94 1.94 0 0 1-.525.67 2.2 2.2 0 0 1-.769.398 3.2 3.2 0 0 1-.928.133 3.4 3.4 0 0 1-1.265-.242 2.5 2.5 0 0 1-.875-.565l-.138-.152.844-.797q.243.342.652.54.407.2.801.2.206 0 .422-.052a1.1 1.1 0 0 0 .389-.176 1 1 0 0 0 .281-.308.9.9 0 0 0 .108-.46.76.76 0 0 0-.122-.442 1.1 1.1 0 0 0-.328-.304q-.207-.128-.488-.223l-.59-.2q-.3-.093-.6-.227-.3-.133-.54-.351a1.7 1.7 0 0 1-.388-.537q-.15-.318-.15-.792 0-.513.21-.883.212-.37.554-.612.342-.243.778-.361.435-.12.886-.119m10.304 1.15q-.498 0-.9.183-.402.184-.692.504a2.3 2.3 0 0 0-.447.751 2.7 2.7 0 0 0-.159.934q0 .523.159.957.158.435.452.756.294.32.696.5c.402.18.566.178.891.178q.489 0 .895-.179c.406-.179.505-.285.701-.499q.294-.321.453-.756.158-.435.158-.957a2.7 2.7 0 0 0-.158-.934 2.3 2.3 0 0 0-.448-.75 2.1 2.1 0 0 0-.697-.505 2.2 2.2 0 0 0-.904-.183M46.325 3.15l1.993 4.536 1.993-4.536h1.671l-3.962 8.966a1.975 1.975 0 0 1-2.47 1.075l-.142-.058-.53-.24h-.003l.19-.431.428-.973.219.1a.81.81 0 0 0 1.025-.32l.052-.1.004-.01.613-1.402.02-.044.057-.125-2.829-6.438zM39.21.002v3.784a3.45 3.45 0 0 1 2-.638c1.928 0 3.496 1.588 3.496 3.541s-1.568 3.54-3.496 3.54a3.45 3.45 0 0 1-2-.638v.64h-1.532V.002zm-2.818 0v10.23h-1.53V.002zm-6.016 3.146c1.928 0 3.496 1.588 3.496 3.54 0 1.953-1.568 3.541-3.496 3.541-1.929 0-3.497-1.588-3.497-3.54 0-1.953 1.568-3.541 3.497-3.541M21.057 0c2.782 0 5.046 2.292 5.046 5.11s-2.264 5.11-5.046 5.11h-3.645V0zm-6.7 0v10.22h-1.49c-2.78 0-5.045-2.295-5.045-5.11 0-2.743 2.151-4.992 4.833-5.105L12.868 0zM1.488 0c2.78 0 5.046 2.295 5.046 5.11 0 2.743-2.152 4.991-4.833 5.105l-.213.004h-1.49V0zm39.72 4.541c-.926 0-1.719.61-1.999 1.461a2.15 2.15 0 0 0 0 1.346 2.11 2.11 0 0 0 2 1.463c1.157 0 2.108-.95 2.108-2.135 0-1.172-.951-2.135-2.108-2.135zm-10.833 0c-1.157 0-2.109.95-2.109 2.134 0 1.172.939 2.135 2.109 2.135 1.157 0 2.108-.95 2.108-2.135 0-1.171-.951-2.135-2.108-2.135zm-9.32-2.992h-2.114V8.67h2.115c1.937 0 3.516-1.599 3.516-3.56s-1.58-3.56-3.516-3.56z'/%3E%3C/svg%3E";
const FOURK_LOGO = "data:image/svg+xml;charset=utf-8,%3Csvg xmlns='http://www.w3.org/2000/svg' width='26' height='15' viewBox='0 0 26 15'%3E%3Cpath fill='%23ebebf5' fill-rule='evenodd' d='M2.737 0h20.528A2.73 2.73 0 0 1 26 2.727v9.545A2.73 2.73 0 0 1 23.265 15H2.737A2.73 2.73 0 0 1 0 12.272V2.727A2.73 2.73 0 0 1 2.737 0m7.078 11.6H11.5v-1.5h1.1V8.681h-1.1v-5.53H9a56 56 0 0 0-3.39 5.442V10.1h4.205zM7.162 8.686A40 40 0 0 1 9.815 4.4h.035v4.333H7.162zm8.273 2.914V9.02l.791-.949 2.507 3.529h2.114L17.5 6.9l3.13-3.749h-1.968l-3.174 3.854h-.053V3.151h-1.769V11.6z'/%3E%3C/svg%3E";
function fmtBadges(t){
  // en la web se muestran SOLO las insignias marcadas en "Formato y calidad · en la web" (las de la TV son aparte)
  const f = t.formatsWeb || {};
  const out = [];
  if (f.hd) out.push('<span class="fmt-badge">HD</span>');
  if (f.uhd4k) out.push(`<img class="fmt-logo" src="${FOURK_LOGO}" alt="4K Ultra HD">`);
  if (f.hdr) out.push(`<img class="fmt-logo" src="${DOLBY_VISION_LOGO}" alt="Dolby Vision">`);
  if (f.atmos) out.push(`<img class="fmt-logo" src="${DOLBY_ATMOS_LOGO}" alt="Dolby Atmos">`);
  if (f.surround51) out.push('<span class="fmt-badge">5.1</span>');
  return out;
}
function genBlock(t, label, logo){
  const lg = logo === undefined ? t.logo : logo;
  return `<div class="gen ${lg?'has-logo':''}" style="--h:${hue(t.title||t.id)}">${label?`<span class="g-code">${esc(label)}</span>`:'<span></span>'}<span class="g-title">${esc(t.title||'Sin título')}</span>${lg?`<img class="g-logo" alt="" data-img="${esc(lg)}" hidden>`:''}</div>`;
}
const hoyAr = () => new Date().toLocaleDateString('en-CA', { timeZone: 'America/Argentina/Buenos_Aires' });
// con fecha exacta (releaseAt) y video cargado, el título se habilita solo ese día
const relReady = t => /^\d{4}-\d\d-\d\d$/.test(t.releaseAt || '') && t.releaseAt <= hoyAr() && conVideo(t);
function isSoon(t){ return t.availability === 'proximamente' && !relReady(t); }
function seasonSoon(se){ return se && se.availability === 'proximamente'; }
function episodeSoon(e){ return e && e.availability === 'proximamente'; }
function itemSoon(t, se, e){ return isSoon(t) || seasonSoon(se) || episodeSoon(e); }
function soonLabel(t){ const d = fechaDe(t); return 'Próximamente' + (d ? (d === hoyAr() ? ' · Hoy' : d > hoyAr() ? ' · ' + fechaLarga(d) : '') : t.releaseDate ? ' · ' + t.releaseDate : ''); }
function watchLink(t){
  if (isSoon(t)) return '';
  if (t.type === 'serie'){
    for (const s of t.seasons||[]) for (const e of s.episodes||[]) if (safeUrl(e.url)) return e.url;
    return '';
  }
  return safeUrl(t.url);
}

/* ---------- public views ---------- */
function card(t){
  return `<button class="card" data-open="${esc(t.id)}" aria-label="${esc(t.title)}">
    <div class="poster" ${t.poster?`data-src="${esc(t.poster)}"`:''}>${isSoon(t)?'<span class="badge">Próximamente</span>':''}${genBlock(t)}</div>
  </button>`;
}
// tarjeta de fila que se abre al pasar el mouse (como en la app de la tele): el póster se estira a 16:9,
// se funde con el fondo del título, aparece el logo y después el video de vista previa (sin sonido)
function xCard(t){
  const bd = t.backdrop || t.bannerImage || t.thumbWide || '';
  const v = safeUrl(t.previewVideo || '');
  return `<button class="card xc" data-open="${esc(t.id)}" aria-label="${esc(t.title)}" ${bd ? `data-bd="${esc(bd)}"` : ''} ${v ? `data-pv="${esc(v)}"` : ''}>
    <div class="poster" ${t.poster?`data-src="${esc(t.poster)}"`:''}>${isSoon(t)?'<span class="badge">Próximamente</span>':''}${genBlock(t)}</div>
    <span class="xc-open" aria-hidden="true"><span class="xc-bd"></span><span class="xc-sh"></span>${t.logo ? `<img class="xc-logo" alt="" data-lg="${esc(t.logo)}">` : `<b class="xc-name">${esc(t.title)}</b>`}</span>
  </button>`;
}
function row(title, list, href){
  if (!list.length) return '';
  return `<section class="row"><div class="row-head"><h2>${esc(title)}</h2><span class="count">${list.length}</span>${href ? `<a class="see-all" href="${href}">Ver todo ›</a>` : ''}</div>
    <div class="row-wrap"><button class="rail-btn l" data-scroll="-1" aria-label="Anterior">‹</button>
    <div class="rail rail-x">${list.map(xCard).join('')}</div>
    <button class="rail-btn r" data-scroll="1" aria-label="Siguiente">›</button></div></section>`;
}
(function xCards(){
  if (!matchMedia('(hover:hover) and (pointer:fine)').matches) return;
  let cur = null, tOpen = 0, tVid = 0, tShut = 0;
  const sibs = c => [...c.parentElement.children];
  const shift = (rail, idx) => [...rail.children].forEach((x, i) => x.classList.toggle('xs', idx >= 0 && i > idx));
  const stopVid = c => { const v = c?.querySelector('video'); if (v){ try { v.pause(); } catch {} v.remove(); } };
  const close = c => { if (!c) return; c.classList.remove('open'); stopVid(c); };
  const prep = c => {
    const bd = c.querySelector('.xc-bd'); if (bd && !bd.style.backgroundImage && c.dataset.bd) bd.style.backgroundImage = `url("${c.dataset.bd}")`;
    const lg = c.querySelector('.xc-logo[data-lg]'); if (lg){ lg.src = lg.dataset.lg; lg.removeAttribute('data-lg'); lg.onerror = () => lg.remove(); }
  };
  const open = c => {
    clearTimeout(tShut);
    const rail = c.parentElement;
    if (cur && cur !== c){ close(cur); if (cur.parentElement !== rail) shift(cur.parentElement, -1); }
    cur = c; prep(c);
    shift(rail, sibs(c).indexOf(c));
    c.classList.add('open');
    // si no entra entera, la fila se corre para mostrarla
    const r = c.getBoundingClientRect(), rr = rail.getBoundingClientRect(), need = r.left + 405 - rr.right;
    if (need > 0) rail.scrollBy({ left: need + 8, behavior: 'smooth' });
    clearTimeout(tVid);
    if (c.dataset.pv) tVid = setTimeout(() => {
      if (cur !== c || !c.classList.contains('open') || c.querySelector('video')) return;
      const v = document.createElement('video'); v.className = 'xc-vid'; v.muted = true; v.defaultMuted = true; v.loop = true; v.playsInline = true; v.setAttribute('muted', ''); v.setAttribute('playsinline', ''); v.preload = 'auto'; v.src = c.dataset.pv;
      v.addEventListener('playing', () => v.classList.add('on'), { once: true });
      v.addEventListener('error', () => v.remove());
      c.querySelector('.xc-open').insertBefore(v, c.querySelector('.xc-sh'));
      v.play().catch(() => v.remove());
    }, 1100);
  };
  const shut = () => { const c = cur; if (!c) return; close(c); shift(c.parentElement, -1); cur = null; };
  // precarga la imagen grande apenas el mouse entra a la fila, así al abrirse ya está
  app.addEventListener('mouseover', e => {
    const c = e.target.closest('.xc'); if (!c) return;
    prep(c);
    if (c === cur){ clearTimeout(tShut); return; }
    clearTimeout(tOpen); clearTimeout(tShut);
    const quick = cur && cur.parentElement === c.parentElement;
    tOpen = setTimeout(() => open(c), quick ? 40 : 200);
  });
  app.addEventListener('mouseout', e => {
    const c = e.target.closest('.xc'); if (!c) return;
    const to = e.relatedTarget?.closest?.('.xc');
    if (to && to.parentElement === c.parentElement) return;
    if (c.contains(e.relatedTarget)) return;
    clearTimeout(tOpen);
    tShut = setTimeout(shut, 120);
  });
})();
/* ---------- orden variable y recomendaciones (como las plataformas de streaming) ---------- */
// Cambia en cada visita, pero no salta mientras navegás.
S.seed = (Math.random() * 2**31) >>> 0;
function strHash(s){ let h = 2166136261; for (const c of String(s)) { h ^= c.charCodeAt(0); h = Math.imul(h, 16777619); } return h >>> 0; }
function rng(key){ let a = (S.seed ^ strHash(key)) >>> 0; return () => { a = (a + 0x6D2B79F5) >>> 0; let t = a; t = Math.imul(t ^ t >>> 15, t | 1); t ^= t + Math.imul(t ^ t >>> 7, t | 61); return ((t ^ t >>> 14) >>> 0) / 4294967296; }; }
function shuffled(list, key){ const r = rng(key), a = list.slice(); for (let i = a.length - 1; i > 0; i--){ const j = Math.floor(r() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; } return a; }
// Títulos que abrió en este navegador (para recomendar aunque no tenga cuenta)
const openedKey = () => 'rv-opened' + (S.profile && S.profile.id !== 'main' ? '.' + S.profile.id : '');
function recentOpened(){ try { return JSON.parse(localStorage.getItem(openedKey()) || '[]'); } catch { return []; } }
function rememberOpened(tid){ try { const l = recentOpened().filter(x => x !== tid); l.unshift(tid); localStorage.setItem(openedKey(), JSON.stringify(l.slice(0, 40))); } catch {} }
// Cuánto le gusta cada género según lo que vio, guardó y abrió
function tasteProfile(){
  const g = new Map(), add = (tid, w) => { const t = byId(tid); if (!t) return; (t.genres||[]).forEach(x => g.set(x, (g.get(x)||0) + w)); };
  [...S.progress.keys()].forEach(id => add(id, 3));
  [...S.myList].forEach(id => add(id, 2));
  recentOpened().forEach((id, i) => add(id, i < 10 ? 1 : .5));
  (S.profile?.likes || []).forEach(id => add(id, 4));
  return g;
}
function tasteScore(t, prof){ return (t.genres||[]).reduce((s, x) => s + (prof.get(x) || 0), 0); }
// Ordena por gusto del usuario con un poco de azar; sin historial, al azar
function byTaste(list, key, prof = tasteProfile()){
  if (!prof.size) return shuffled(list, key);
  const r = rng(key); const max = Math.max(1, ...[...prof.values()]);
  return list.map(t => ({ t, s: tasteScore(t, prof) / max + r() * .6 })).sort((a, b) => b.s - a.s).map(x => x.t);
}
function heroSlides(){
  const pub = published();
  const act = S.banners.filter(b => b.active !== false);
  const pinned = act.filter(b => b.pinned).sort((a,b)=>(a.order||0)-(b.order||0));
  let slides = [...pinned, ...shuffled(act.filter(b => !b.pinned), 'banners')]
    .map(b => ({ b, t: b.channelId ? null : byId(b.titleId) })).filter(x => x.b.channelId ? lvWebChannels().some(c => c.id === x.b.channelId) : !x.b.titleId || (x.t && x.t.status!=='borrador'));   // un canal apagado o sin programas no sale
  if (!slides.length) slides = shuffled(pub.filter(t=>t.featured), 'featban').slice(0,5).map(t => ({ b:{}, t }));
  return slides;
}
/* El encuadre del destacado (se arma en Panel → Banners → "Encuadrar"): la foto queda quieta y se ve igual en cualquier pantalla. */
// 0 es un valor válido (foto pegada al borde): no se puede usar "|| 50"
const frN = (v, d) => (v === null || v === undefined || v === '' || !isFinite(+v)) ? d : +v;
const bLogo = (b, t) => b.logoOff ? '' : (safeUrl(b.logo || '') || (!b.headline ? (heroChan(b)?.logo || t?.logo || '') : ''));
/* Banner de un canal en vivo: se vincula al canal en vez de a un título. De fondo va la foto de lo que está al aire. */
const heroChan = b => b && b.channelId ? (S.live?.channels || []).find(c => c.id === b.channelId) || null : null;
function heroChanNow(ch){
  const it = liveNow(ch)?.b?.it || null, t = it && byId(it.titleId);
  const img = t?.backdrop || t?.bannerImage || (it && (it.thumb || lvThumb(it))) || '';
  // sin foto (videos sueltos): la miniatura del canal, desenfocada, porque ya trae el logo dibujado
  return { it, img: img || ch.guideImage || '', imgM: t?.bannerImageMobile || t?.backdropMobile || '', blur: !img && !!ch.guideImage, now: it ? [lvName(it) === ch.name ? '' : lvName(it), lvSub(it)].filter(Boolean).join(' · ') : '' };
}
function heroBgHtml(b, t, img, imgM, blur){
  const fr = b.frame;
  if (fr && +fr.ar > 0 && img) return `<div class="hero-bg framed ${t?'':'wide'}" style="--fx:${frN(fr.x, 50)};--fy:${frN(fr.y, 50)};--fz:${+fr.z||1};--far:${+fr.ar}"><span class="hero-img" data-src="${esc(img)}" ${imgM?`data-src-m="${esc(imgM)}"`:''}></span>${t?genBlock(t):''}</div>`;
  return `<div class="hero-bg ${t?'':'wide'} ${blur?'blur':''}" ${img||imgM?`data-src="${esc(img||imgM)}"`:''} ${imgM?`data-src-m="${esc(imgM)}"`:''}>${t?genBlock(t):''}</div>`;
}
function heroSlideHtml(b, t, i, n){
      const ch = heroChan(b), cn = ch && heroChanNow(ch);
      const img = b.image || cn?.img || t?.bannerImage || t?.backdrop || t?.poster;
      const imgM = b.imageMobile || (!b.image && cn?.imgM) || t?.bannerImageMobile || '';
      const headline = b.headline || ch?.name || t?.title || '';
      const text = b.text || (cn?.now ? 'Ahora: ' + cn.now : '') || t?.description || '';
      const tag = t?.tagline || '';
      const target = t ? playTarget(t) : null;
      const link = t ? (target ? target.url : '') : safeUrl(b.link);
      const vid = safeUrl(b.video || t?.previewVideo || ''), vidM = safeUrl(b.videoMobile || t?.previewVideoMobile || '');
      const fr = b.frame || null;
      return `<div class="hero-slide ${i===S.heroIdx?'on':''} ${fr ? 'framed' : ''}" ${fr ? `style="--ls:${+fr.ls||1};--lx:${+fr.lx||0};--ly:${+fr.ly||0}"` : ''} data-slide="${i}" ${vid?`data-video="${esc(vid)}"`:''} ${vidM?`data-video-m="${esc(vidM)}"`:''} ${i===S.heroIdx?'':'aria-hidden="true"'}>
        ${heroBgHtml(b, t, img, imgM, cn?.blur && !b.image)}
        ${t ? `<button class="hero-tap" data-open="${esc(t.id)}" aria-label="Ver ${esc(t.title)}"></button>` : ch ? `<button class="hero-tap" data-lvw-watch="${esc(ch.id)}" aria-label="Ver ${esc(ch.name)}"></button>` : ''}
        
        <div class="hero-copy">
          ${ch ? '<span class="hero-live"><i></i><b>EN VIVO</b></span>' : ''}
          ${b.eyebrow ? `<span class="eyebrow">${esc(b.eyebrow)}</span>` : ''}
          ${bLogo(b, t) ? `<img class="hero-logo" alt="${esc(ch?.name || t?.title || headline)}" data-img="${esc(bLogo(b, t))}" hidden><h1 class="logo-fallback" hidden>${esc(headline)}</h1>` : `<h1>${esc(headline)}</h1>`}
          ${tag ? `<div class="hero-tag">${esc(tag)}</div>` : ''}
          ${t ? `<div class="hero-m-info"><span class="g">${esc((t.genres||[]).slice(0,2).join(', '))}</span><span class="cnt">${i+1} <i>·</i> ${n}</span></div>` : ch ? `<div class="hero-m-info"><span class="g">${esc(text)}</span><span class="cnt">${i+1} <i>·</i> ${n}</span></div>` : ''}
          ${t ? `<div class="meta fx-eye">${fxEye(t)}</div><div class="meta-m">${t.rating ? `<span class="rating">${esc(t.rating)}</span>` : ''}${esc([t.year, (t.genres||[])[0]].filter(Boolean).join(' • '))}${fmtBadges(t).join('')}</div>` : ''}
          ${text ? `<p>${esc(text.length>220 ? text.slice(0,217)+'…' : text)}</p>` : ''}
          <div class="hero-actions">
            ${ch ? `<button class="btn btn-primary hero-play" data-lvw-watch="${esc(ch.id)}"><span class="lbl-d">▶ ${esc(b.cta || 'Ver en vivo')}</span><span class="lbl-m">${ICONS.play} Ver en vivo</span></button>` : t && isSoon(t) ? `<span class="btn btn-soon">${esc(soonLabel(t))}</span>` : link ? `<a class="btn btn-primary hero-play" ${t ? watchAttrs(t, target?.season, target?.episode) : 'data-watch'} href="${esc(t ? watchHref(t, target?.season, target?.episode) : link)}" ${t ? '' : 'target="_blank" rel="noopener"'}><span class="lbl-d">▶ ${esc(target?.cont ? target.label : (b.cta || 'Ver ahora'))}</span><span class="lbl-m">${ICONS.play} ${target?.cont ? 'Continuar' : 'Reproducir'}</span></a>` : ''}
            ${t ? `<div class="fx-grp">${listBtn(t.id,'fx-ib')}<i class="fx-dv"></i><button class="fx-ib" data-open="${esc(t.id)}" aria-label="Más información" title="Más información">${FX_INFO}</button></div>${listWide(t.id)}` : ''}
          </div>
        </div></div>`;
}
function renderHero(){
  const slides = heroSlides();
  if (!slides.length){
    return `<section class="hero-empty"><div><div class="vault" aria-hidden="true"></div>
      <h1>La bóveda está cerrada</h1>
      <p>${S.owner ? 'Todavía no hay títulos publicados. Cargá tu primera serie o película desde el panel de control.' : 'Pronto vas a encontrar acá series y películas. Volvé en un rato.'}</p>
      ${S.owner ? '<a class="btn btn-primary" href="/admin">Abrir el panel</a>' : ''}</div></section>`;
  }
  S.heroIdx = S.heroIdx % slides.length;
  return `<section class="hero" aria-roledescription="carrusel">
    <div class="hero-track" style="transform:translateX(-${S.heroIdx*100}%)">
    ${slides.map(({b,t},i) => heroSlideHtml(b, t, i, slides.length)).join('')}
    </div>
    ${slides.length>1 ? `<button class="hero-arrow l" data-hero-step="-1" aria-label="Anterior">‹</button><button class="hero-arrow r" data-hero-step="1" aria-label="Siguiente">›</button>` : ''}
    ${slides.length>1 ? `<div class="hero-ctl"><button class="hero-pause" data-hero-pause aria-label="${S.heroPaused ? 'Reanudar' : 'Pausar'}" aria-pressed="${!!S.heroPaused}">${S.heroPaused ? HERO_PLAY_I : HERO_PAUSE_I}</button><div class="hero-dots">${slides.map((_,i)=>`<button data-dot="${i}" aria-label="Destacado ${i+1}" aria-current="${i===S.heroIdx}"><i></i></button>`).join('')}</div></div>` : ''}
  </section>`;
}
const HERO_PAUSE_I = '<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><rect x="5" y="3" width="5" height="18" rx="1.6"/><rect x="14" y="3" width="5" height="18" rx="1.6"/></svg>';
const HERO_PLAY_I = '<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M7 4.5v15l12.5-7.5z"/></svg>';
// barrita del destacado actual: se llena con el tiempo (o con el video, si tiene)
function heroBar(){ return app.querySelector('.hero-dots [aria-current="true"] i'); }
function heroBarRun(ms){ const i = heroBar(); if (!i) return; i.style.animation = 'none'; i.style.width = '0'; void i.offsetWidth; i.style.width = ''; i.style.animation = ms ? `heroFill ${ms}ms linear forwards` : 'none'; }
// color principal de una foto: gana el más vivo, y la piel y los cremas pesan menos. 'gris' = foto sin color; null = no se pudo leer
const heroColors = new Map();
function heroColor(url){
  const src = url.replace('/t/p/original/', '/t/p/w300/');   // de TMDB, la versión chica: la grande ya cargada no se deja leer
  if (heroColors.has(src)) return heroColors.get(src);
  const pr = new Promise(res => {
    const im = new Image(); im.crossOrigin = 'anonymous'; im.onerror = () => res(null);
    im.onload = () => { try {
      const c = document.createElement('canvas'); c.width = c.height = 48; const g = c.getContext('2d'); g.drawImage(im, 0, 0, 48, 48);
      const d = g.getImageData(0, 0, 48, 48).data, W = new Array(24).fill(0), H = new Array(24).fill(0), Z = new Array(24).fill(0);
      for (let i = 0; i < d.length; i += 4){
        const r = d[i] / 255, v = d[i + 1] / 255, b = d[i + 2] / 255, mx = Math.max(r, v, b), dl = mx - Math.min(r, v, b); if (dl < .1) continue;
        const h = ((mx === r ? (v - b) / dl : mx === v ? (b - r) / dl + 2 : (r - v) / dl + 4) * 60 + 360) % 360, sat = dl / mx, k = Math.floor(h / 15) % 24;
        const w = dl * dl * (h >= 8 && h <= 45 && sat < .62 ? .35 : 1); W[k] += w; H[k] += h * w; Z[k] += sat * w;
      }
      const near = k => W[k] + (W[(k + 23) % 24] + W[(k + 1) % 24]) / 2; let k = 0; for (let q = 1; q < 24; q++) if (near(q) > near(k)) k = q;
      if (!W[k]) return res('gris');
      let h = H[k] / W[k]; const s = Z[k] / W[k]; if (h > 44 && h < 68) h = 44;   // el amarillo oscuro se ve verde: va a dorado
      res(`hsl(${Math.round(h)},${Math.round(Math.min(75, Math.max(40, s * 90)))}%,27%)`);
    } catch { res(null); } };
    im.src = src;
  });
  heroColors.set(src, pr); return pr;
}
// el fondo de la página toma el color de cada destacado: la foto desenfocada y, encima, su color principal
function homeTint(){
  const fx = app.querySelector('.home-bgfx'); if (!fx) return;
  const s = app.querySelectorAll('.hero-slide')[S.heroIdx]; const el = s?.querySelector('.hero-img') || s?.querySelector('.hero-bg');   // con encuadre, la foto está en .hero-img
  const u = el && (el.dataset.srcDone || el.getAttribute('data-src') || el.style.backgroundImage.replace(/^url\(["']?|["']?\)$/g, ''));
  if (!u || fx.dataset.u === u) return; fx.dataset.u = u;
  const t = heroSlides()[S.heroIdx]?.t;
  const l = document.createElement('b'), i = document.createElement('i'), im = new Image(), mine = () => fx.isConnected && fx.dataset.u === u;
  const show = () => { if (!mine() || l.isConnected) return;
    l.appendChild(i); fx.appendChild(l);
    requestAnimationFrame(() => requestAnimationFrame(() => l.classList.add('on')));
    setTimeout(() => { while (l.previousElementSibling) l.previousElementSibling.remove(); }, 1400); };
  im.onload = () => { i.style.backgroundImage = `url("${u}")`; show(); requestAnimationFrame(() => requestAnimationFrame(() => i.classList.add('on'))); }; im.onerror = show; im.src = u;
  // si un sitio no deja leer su foto, el color sale del fondo o del póster del mismo título
  (async () => { for (const x of [u, t?.backdrop, t?.poster]){ const c = x && await heroColor(x); if (!mine()) return; if (!c) continue;
    if (c !== 'gris') { l.style.setProperty('--hc', c); l.classList.add('c'); show(); } return; } })();
}
function setHero(i){
  const slides = app.querySelectorAll('.hero-slide'); if (!slides.length) return;
  S.heroIdx = (i + slides.length) % slides.length;
  const track = app.querySelector('.hero-track');
  if (track){ track.style.transition = ''; track.style.transform = `translateX(-${S.heroIdx*100}%)`; }
  slides.forEach((s,k)=>{ s.classList.toggle('on', k===S.heroIdx); s.toggleAttribute('aria-hidden', k!==S.heroIdx); });
  homeTint();
  app.querySelectorAll('[data-dot]').forEach((d,k)=>{ d.setAttribute('aria-current', k===S.heroIdx); const b = d.firstElementChild; if (b){ b.style.animation = 'none'; b.style.width = ''; } });
}
// swipe with the finger (or drag with the mouse) to change banner
(function heroSwipe(){
  let st = null, dragged = false;
  app.addEventListener('pointerdown', e => {
    const track = e.target.closest('.hero-track'); if (!track || e.button > 0) return;
    if (track.children.length < 2) return;
    st = { x:e.clientX, y:e.clientY, w:track.getBoundingClientRect().width, track, id:e.pointerId, horiz:null };
    dragged = false;
  });
  app.addEventListener('pointermove', e => {
    if (!st || e.pointerId !== st.id) return;
    const dx = e.clientX - st.x, dy = e.clientY - st.y;
    if (st.horiz === null){ if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return; st.horiz = Math.abs(dx) > Math.abs(dy); if (st.horiz){ clearInterval(S.heroTimer); try { st.track.setPointerCapture(e.pointerId); } catch {} } }
    if (!st.horiz) return;
    dragged = true;
    const n = st.track.children.length;
    let off = dx; if ((S.heroIdx === 0 && dx > 0) || (S.heroIdx === n-1 && dx < 0)) off = dx / 3;
    st.track.style.transition = 'none';
    st.track.style.transform = `translateX(calc(-${S.heroIdx*100}% + ${off}px))`;
  });
  const end = e => {
    if (!st || e.pointerId !== st.id) return;
    const dx = e.clientX - st.x, n = st.track.children.length;
    if (st.horiz){
      let next = S.heroIdx;
      if (Math.abs(dx) > st.w * 0.15) next = dx < 0 ? Math.min(n-1, S.heroIdx + 1) : Math.max(0, S.heroIdx - 1);
      setHero(next); startHero();
    }
    st = null;
  };
  app.addEventListener('pointerup', end); app.addEventListener('pointercancel', end);
  // a drag must not count as a tap on the banner
  app.addEventListener('click', e => { if (dragged && e.target.closest('.hero')){ e.preventDefault(); e.stopPropagation(); dragged = false; } }, true);
  app.addEventListener('click', e => { const b = e.target.closest('[data-hero-step]'); if (b){ setHero(S.heroIdx + +b.dataset.heroStep); startHero(); } });
})();
/* banner: the image shows for a few seconds, then the preview video fades in */
const HERO_IMG_MS = 3500, HERO_STILL_MS = 7500;
const MUTE_ICON = on => on
  ? '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 9.5h3.5L12 5.5v13l-4.5-4H4z"/><path d="m16 9.5 5 5m0-5-5 5"/></svg>'
  : '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 9.5h3.5L12 5.5v13l-4.5-4H4z"/><path d="M15.5 9a4.5 4.5 0 0 1 0 6M18 6.5a8 8 0 0 1 0 11"/></svg>';
function heroVideoSrc(slide){
  if (!slide) return '';
  return (matchMedia('(max-width:640px)').matches && slide.dataset.videoM) || slide.dataset.video || slide.dataset.videoM || '';
}
function heroEls(){ return app.querySelectorAll('.hero-slide'); }
function heroNext(){ if (heroEls().length > 1){ setHero(S.heroIdx + 1); startHero(); } }
function stopHeroVideo(keep){
  clearTimeout(S.heroVidT);
  const v = S.heroVid;
  if (v && v !== keep){ try { v.pause(); } catch {} v.removeAttribute('src'); v.load?.(); v.remove(); S.heroVid = null; }
  app.querySelectorAll('.hero-slide.vid-on').forEach(s => { if (!keep || !s.contains(keep)) s.classList.remove('vid-on'); });
}
function startHero(){
  clearTimeout(S.heroTimer); clearInterval(S.heroTimer);
  if (S.route !== 'home'){ stopHeroVideo(); return; }
  homeTint();
  const slide = heroEls()[S.heroIdx];
  if (!slide || matchMedia('(prefers-reduced-motion: reduce)').matches){ stopHeroVideo(); return; }
  app.querySelector('.hero')?.classList.toggle('paused', !!S.heroPaused);
  if (S.heroPaused){ clearTimeout(S.heroVidT); try { S.heroVid?.pause(); } catch {} return; }
  const src = heroVideoSrc(slide);
  // a render while the video plays (live updates) keeps the same video going
  const v = S.heroVid;
  if (src && v && v.dataset.src === src && !v.ended && v.isConnected === false){
    stopHeroVideo(v);
    slide.querySelector('.hero-bg')?.appendChild(v);
    if (v.classList.contains('shown')) slide.classList.add('vid-on');
    v.play().catch(()=>{});
    syncMute(slide);
    return;
  }
  stopHeroVideo();
  if (!src){ if (heroEls().length > 1){ S.heroTimer = setTimeout(heroNext, HERO_STILL_MS); heroBarRun(HERO_STILL_MS); } return; }
  heroBarRun(0);
  S.heroVidT = setTimeout(() => playHeroVideo(slide, src), HERO_IMG_MS);
}
function playHeroVideo(slide, src){
  if (!slide.isConnected || !slide.classList.contains('on')) return;
  const bg = slide.querySelector('.hero-bg'); if (!bg) return;
  const v = document.createElement('video');
  v.className = 'hero-vid'; v.dataset.src = src;
  v.muted = true; v.defaultMuted = true; // el video del destacado va siempre sin sonido v.playsInline = true;
  v.setAttribute('playsinline',''); v.setAttribute('muted',''); v.setAttribute('aria-hidden','true');
  v.preload = 'auto'; v.disablePictureInPicture = true;
  v.src = src;
  S.heroVid = v;
  let failed = false;
  const fail = () => {
    if (failed || S.heroVid !== v) return; failed = true;
    v.remove(); S.heroVid = null;
    const s = v.closest?.('.hero-slide') || slide; s.classList.remove('vid-on');
    if (heroEls().length > 1){ S.heroTimer = setTimeout(heroNext, 4000); heroBarRun(4000); }
  };
  v.addEventListener('playing', () => {
    if (S.heroVid !== v) return;
    v.classList.add('shown');
    const s = v.closest('.hero-slide'); if (s){ s.classList.add('vid-on'); syncMute(s); }
  });
  v.addEventListener('ended', () => {
    if (S.heroVid !== v) return;
    const s = v.closest('.hero-slide'); s?.classList.remove('vid-on'); v.classList.remove('shown');
    // fade back to the image, then move on (or replay later if it is the only banner)
    S.heroTimer = setTimeout(() => {
      if (S.heroVid !== v) return;
      if (heroEls().length > 1) heroNext();
      else { v.currentTime = 0; S.heroTimer = setTimeout(() => { if (S.heroVid === v) v.play().catch(fail); }, HERO_STILL_MS); }
    }, 1200);
  });
  v.addEventListener('timeupdate', () => { if (S.heroVid !== v || !v.duration) return; const i = heroBar(); if (i){ i.style.animation = 'none'; i.style.width = (v.currentTime / v.duration * 100).toFixed(2) + '%'; } });
  v.addEventListener('error', fail);
  bg.appendChild(v);
  const p = v.play(); if (p && p.catch) p.catch(fail);
}
function syncMute(slide){
  const b = slide?.querySelector('.hero-mute'); if (!b) return;
  const muted = S.heroMuted !== false;
  b.innerHTML = MUTE_ICON(muted);
  b.setAttribute('aria-label', muted ? 'Activar sonido' : 'Silenciar');
  b.setAttribute('aria-pressed', String(!muted));
}
app.addEventListener('click', e => {
  const b = e.target.closest('[data-hero-pause]'); if (!b) return;
  e.preventDefault(); e.stopPropagation();
  S.heroPaused = !S.heroPaused;
  b.innerHTML = S.heroPaused ? HERO_PLAY_I : HERO_PAUSE_I; b.setAttribute('aria-pressed', String(S.heroPaused)); b.setAttribute('aria-label', S.heroPaused ? 'Reanudar' : 'Pausar');
  if (S.heroPaused){ clearTimeout(S.heroTimer); clearTimeout(S.heroVidT); try { S.heroVid?.pause(); } catch {} app.querySelector('.hero')?.classList.add('paused'); }
  else { app.querySelector('.hero')?.classList.remove('paused'); const v = S.heroVid; if (v && v.classList.contains('shown') && !v.ended) v.play().catch(()=>{}); else startHero(); }
});
app.addEventListener('click', e => {
  const b = e.target.closest('[data-hero-mute]'); if (!b) return;
  e.preventDefault(); e.stopPropagation();
  S.heroMuted = !(S.heroMuted !== false);
  if (S.heroVid){ S.heroVid.muted = S.heroMuted; if (!S.heroMuted) S.heroVid.volume = 1; }
  syncMute(b.closest('.hero-slide'));
});
document.addEventListener('visibilitychange', () => {
  const v = S.heroVid; if (!v) return;
  if (document.hidden) v.pause(); else if (!S.heroPaused && v.classList.contains('shown') && !v.ended) v.play().catch(()=>{});
});
function logoFallbacks(root){
  root.querySelectorAll('.hero-logo').forEach(img => {
    const fb = img.nextElementSibling;
    const obs = new MutationObserver(()=>{ if(!img.hidden && fb?.classList.contains('logo-fallback')) fb.hidden = true; });
    obs.observe(img,{attributes:true,attributeFilter:['hidden']});
  });
}

let chipPrev = null;
// movimiento tipo Apple: los dos bordes del óvalo son resortes separados. El borde que va adelante
// es más firme y sale primero; el de atrás lo sigue más blando, así el óvalo se estira en el camino,
// rebota apenas al llegar y se vuelve a cerrar (como el toggle de iOS).
// El recorrido se calcula entero de antemano y se le pasa al navegador como animación de transform
// (dos tapas redondas + un centro que se estira), así corre en la placa de video y no se traba
// mientras la página nueva se arma.
const SPRING_LEAD = { k: 520, c: 2 * .72 * Math.sqrt(520) }, SPRING_TRAIL = { k: 250, c: 2 * .82 * Math.sqrt(250) };
function pillMarkup(cls){ return `<span class="${cls} sp-pill" aria-hidden="true"><i class="sp-l"></i><i class="sp-m"></i><i class="sp-r"></i></span>`; }
function pillDraw(pill, l, r){
  const h = pill.offsetHeight || 38, w = Math.max(0, r - l - h);
  return [`translateX(${l}px)`, `translateX(${l + h / 2}px) scaleX(${w / 100})`, `translateX(${Math.max(l, r - h)}px)`];
}
// st = { l, r, vl, vr } (lo que quedó de la vez anterior); devuelve el estado nuevo
function pillTo(pill, st, l, r){
  const parts = [...pill.children];
  pill.getAnimations({ subtree: true }).forEach(x => x.cancel());
  const set = (L, R) => pillDraw(pill, L, R).forEach((t, i) => parts[i].style.transform = t);
  if (!st || matchMedia('(prefers-reduced-motion: reduce)').matches){ set(l, r); return { l, r, vl: 0, vr: 0 }; }
  const right = l > st.l, dt = 1 / 120;
  const L = { x: st.l, v: st.vl || 0, to: l, s: right ? SPRING_TRAIL : SPRING_LEAD };
  const R = { x: st.r, v: st.vr || 0, to: r, s: right ? SPRING_LEAD : SPRING_TRAIL };
  const frames = [[L.x, R.x]];
  for (let n = 0; n < 240; n++){   // hasta 2 s, pero casi siempre se acomoda en ~0,5 s
    for (const e of [L, R]){ const acc = -e.s.k * (e.x - e.to) - e.s.c * e.v; e.v += acc * dt; e.x += e.v * dt; }
    frames.push([L.x, R.x]);
    if (Math.abs(L.x - l) < .25 && Math.abs(R.x - r) < .25 && Math.abs(L.v) < 3 && Math.abs(R.v) < 3) break;
  }
  frames.push([l, r]);
  const kf = frames.map(([a, b]) => pillDraw(pill, a, b));
  const dur = frames.length * dt * 1000, t0 = performance.now();
  parts.forEach((p, i) => { p.style.transform = kf[kf.length - 1][i]; p.animate(kf.map(f => ({ transform: f[i] })), { duration: dur, easing: 'linear' }); });
  // si lo vuelven a tocar a mitad de camino, arranca desde donde iba y con la velocidad que llevaba
  return { l, r, vl: 0, vr: 0, frames, t0, dt, get now(){
    const i = Math.min(frames.length - 1, Math.floor((performance.now() - t0) / 1000 / dt));
    if (i >= frames.length - 1) return { l, r, vl: 0, vr: 0 };
    const [a, b] = frames[i], [a2, b2] = frames[Math.min(i + 1, frames.length - 1)];
    return { l: a, r: b, vl: (a2 - a) / dt, vr: (b2 - b) / dt };
  } };
}
function slideChips(){
  const bar = document.querySelector('.m-chips .t-tabs'); if (!bar) return;
  const pill = bar.querySelector('.t-tabs-pill'), tab = bar.querySelector('.t-tab.on');
  if (!pill || !tab){ if (pill) pill.style.visibility = 'hidden'; return; }
  const tl = tab.offsetLeft, tr = tl + tab.offsetWidth, from = chipPrev && (chipPrev.now || chipPrev);
  const sc = bar.parentElement; if (sc) sc.scrollTo({ left: Math.max(0, tl - 56), behavior: from ? 'smooth' : 'auto' });
  chipPrev = pillTo(pill, from && from.l === tl && from.r === tr ? null : from, tl, tr);
}
// barra de arriba en compu: el mismo óvalo amarillo detrás de la sección en la que estás
let navPrev = null;
function slideNav(){
  const nav = document.querySelector('header .nav'); if (!nav) return;
  let pill = nav.querySelector('.nav-pill');
  if (!pill){ nav.insertAdjacentHTML('afterbegin', pillMarkup('nav-pill')); pill = nav.querySelector('.nav-pill'); }
  const a = nav.querySelector('a[aria-current="page"]:not([hidden])');
  if (!a || !a.offsetWidth){ pill.style.visibility = 'hidden'; navPrev = null; return; }
  pill.style.visibility = ''; pill.style.top = a.offsetTop + 'px'; pill.style.height = a.offsetHeight + 'px';
  const l = a.offsetLeft, r = l + a.offsetWidth, from = navPrev && (navPrev.now || navPrev);
  if (navPrev && navPrev.l === l && navPrev.r === r) return;   // ya va (o ya está) ahí
  navPrev = pillTo(pill, from, l, r);
}
// arranca apenas tocás, sin esperar a que se arme la página nueva
document.addEventListener('click', e => {
  const a = e.target.closest?.('header .nav a[data-r]'); if (!a || e.button || e.metaKey || e.ctrlKey || e.shiftKey) return;
  a.parentElement.querySelectorAll('a').forEach(x => x === a ? x.setAttribute('aria-current', 'page') : x.removeAttribute('aria-current'));
  slideNav();
}, true);
// reparte las filas destacadas y las colecciones entre las filas comunes, en lugares al azar (fijos durante
// la visita): cada una va después de una fila común distinta, así nunca quedan dos especiales seguidas
document.addEventListener('click', e => { const x = e.target.closest('[data-tvs-close]'); if (!x) return; try { localStorage.setItem('rv-tvstrip', '0'); } catch {} x.closest('.tvstrip, .tvpromo')?.remove(); });
S.br = { q: '', genre: '', dec: '', sort: '' };
const BR_SORTS = [['', 'Al azar'], ['new', 'Más nuevas'], ['old', 'Más viejas'], ['az', 'De la A a la Z']];
function brBase(kind){ return shuffled(published().filter(t => kind==='series' ? t.type==='serie' : t.type!=='serie'), 'browse-' + kind); }
function brList(kind){
  const f = S.br, q = srchNorm(f.q);
  let list = brBase(kind).filter(t => (!f.genre || (t.genres||[]).includes(f.genre)) && (!f.dec || String(Math.floor((+t.year||0)/10)*10) === f.dec) && (!q || srchNorm([t.title, ...(t.cast||[]).map(c=>c.name)].join(' ')).includes(q)));
  if (f.sort === 'new') list.sort((a,b) => (+b.year||0) - (+a.year||0));
  else if (f.sort === 'old') list.sort((a,b) => (+a.year||9999) - (+b.year||9999));
  else if (f.sort === 'az') list.sort((a,b) => String(a.title).localeCompare(String(b.title), 'es'));
  return list;
}
function brGrid(kind){
  const list = brList(kind);
  return list.length ? nOrden(list).map(nAfiche).join('') : `<p class="np-n">${S.br.q || S.br.genre || S.br.dec ? 'No hay títulos con esos filtros.' : `Todavía no hay ${kind==='series'?'series':'películas'} publicadas.`}</p>`;
}
const DD_CARET = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg>';
function ddMenu(key, cur, opts){
  const lab = (opts.find(o => o[0] === cur) || opts[0])[1];
  return `<div class="dd"><button class="dd-btn ${cur ? 'set' : ''}" data-dd aria-haspopup="listbox" aria-expanded="false">${cur ? '<i class="dd-dot"></i>' : ''}<span>${esc(lab)}</span>${DD_CARET}</button>
    <div class="dd-menu" role="listbox">${opts.map(([v, l]) => `<button role="option" data-ddv="${esc(key)}" data-v="${esc(v)}" aria-selected="${v === cur}" class="${v === cur ? 'on' : ''}"><span class="fx-ck">${v === cur ? '✓' : ''}</span>${esc(l)}</button>`).join('')}</div></div>`;
}
/* ---------- búsqueda: sin acentos, tolera errores de tipeo y ordena por relevancia ---------- */
const srchNorm = s => String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9\s]/g, ' ').replace(/\s+/g, ' ').trim();
function levMax(a, b, max){
  if (Math.abs(a.length - b.length) > max) return max + 1;
  let prev = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++){
    const cur = [i]; let rmin = i;
    for (let j = 1; j <= b.length; j++){ cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1)); if (cur[j] < rmin) rmin = cur[j]; }
    if (rmin > max) return max + 1;
    prev = cur;
  }
  return prev[b.length];
}
function wordScore(qw, words){
  let best = 0;
  for (const w of words){
    if (!w) continue;
    if (w === qw) best = Math.max(best, 10);
    else if (w.startsWith(qw)) best = Math.max(best, 8);
    else if (qw.length >= 3 && w.includes(qw)) best = Math.max(best, 5);
    else if (qw.length >= 4){
      const max = qw.length >= 7 ? 2 : 1;
      const d = Math.min(levMax(qw, w, max), levMax(qw, w.slice(0, qw.length), max));
      if (d <= max) best = Math.max(best, 6 - d);
    }
  }
  return best;
}
function searchScore(t, qn, qws){
  const f = [[srchNorm(t.title), 6], [(t.genres || []).map(srchNorm).join(' '), 2.5], [(t.tags || []).map(srchNorm).join(' '), 2.5],
    [(t.cast || []).map(c => srchNorm(c.name)).join(' '), 3], [srchNorm(t.director), 2]];
  const long = srchNorm([t.tagline, t.description].join(' '));
  let total = 0;
  for (const qw of qws){
    let best = 0;
    for (const [txt, w] of f){ if (!txt) continue; const s = wordScore(qw, txt.split(' ')) * w / 6; if (s > best) best = s; }
    if (!best && long.includes(qw)) best = 1;
    if (!best) return 0;
    total += best;
  }
  const tt = srchNorm(t.title);
  if (tt.startsWith(qn)) total += 20; else if (tt.includes(qn)) total += 10;
  return total;
}
function searchTitles(q){
  const qn = srchNorm(q); if (!qn) return [];
  const qws = qn.split(' ');
  return published().map(t => ({ t, s: searchScore(t, qn, qws) })).filter(x => x.s > 0).sort((a, b) => b.s - a.s).map(x => x.t);
}
function renderSearch(){
  const list = searchTitles(S.q);
  const more = [...published()].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0)).slice(0, 12);
  return `<main><div class="page-head"><h1>“${esc(S.q)}”</h1><p>${list.length} resultado${list.length===1?'':'s'}</p></div>
    ${list.length ? `<div class="grid">${list.map(card).join('')}</div>` : `<p class="empty-note">No encontramos nada con “${esc(S.q.trim())}”. Probá con otra palabra, el nombre de un participante o un género.</p>${row('Mientras tanto, lo más nuevo', more)}`}</main>`;
}

/* ---------- búsqueda (como Peacock): página propia con el texto grande ---------- */
function srPopular(){
  const pub = published(), seen = new Set(), out = [];
  const add = t => { if (t && !seen.has(t.id) && t.status !== 'borrador' && out.length < 12){ seen.add(t.id); out.push(t); } };
  S.top10.map(byId).forEach(add);
  pub.filter(t => t.featured).forEach(add);
  [...pub].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0)).forEach(add);
  return out;
}
function srResults(){
  const q = S.q.trim();
  if (!q) return `<h2 class="sr-h">Búsquedas populares</h2>${nBusca(nOrden(srPopular()))}`;
  const list = searchTitles(q);
  return `<h2 class="sr-h y">Resultados</h2>${list.length ? `${nBusca(list)}`
    : `<p class="sr-empty">No encontramos nada con “${esc(q)}”. Probá con otra palabra, el nombre de un participante o un género.</p>`}${pedirHint()}`;
}
function srRefresh(){
  const r = document.getElementById('srRes'); if (!r) return;
  r.innerHTML = srResults(); hydrate(r); logoFallbacks(r);
  const x = document.querySelector('[data-sr-clear]'); if (x) x.hidden = !S.q;
  frRun();
}
document.addEventListener('input', e => { if (e.target.id === 'sq'){ S.q = e.target.value; clearTimeout(S.srT); S.srT = setTimeout(srRefresh, 90); } });
document.addEventListener('click', e => { if (!e.target.closest('.dd')) document.querySelectorAll('.dd.open').forEach(w => w.classList.remove('open')); });
app.addEventListener('input', e => { const i = e.target; if (i.id !== 'brq') return; S.br.q = i.value; const g = document.getElementById('brGrid'); if (g){ g.innerHTML = brGrid(i.dataset.kind); hydrate(g); } });
document.addEventListener('click', e => { if (!e.target.closest('.fx-season')) document.querySelectorAll('.fx-season.open').forEach(w => { w.classList.remove('open'); w.firstElementChild.setAttribute('aria-expanded', 'false'); }); });
document.addEventListener('keydown', e => { if (e.key === 'Escape') document.querySelectorAll('.fx-season.open,.dd.open').forEach(w => w.classList.remove('open')); });
document.addEventListener('click', e => { if (e.target.closest('[data-sr-clear]')){ S.q = ''; const i = document.getElementById('sq'); if (i){ i.value = ''; i.focus(); } srRefresh(); } });

/* ---------- detail ---------- */
let detailSeason = 0;
function showDetail(id, seasonIdx){
  const t = byId(id); if (!t) return;
  S._detailId = id;
  detailSeason = seasonIdx ?? 0;
  const seasons = (t.seasons||[]).slice().sort((a,b)=>(a.number||0)-(b.number||0));
  if (detailSeason >= seasons.length) detailSeason = 0;
  const s = seasons[detailSeason];
  const link = watchLink(t);
  const similar = published().filter(x => x.id!==t.id && (x.genres||[]).some(g => (t.genres||[]).includes(g))).slice(0,6);
  const initials = n => String(n||'?').split(/\s+/).map(w=>w[0]).slice(0,2).join('').toUpperCase();
  overlayRoot.innerHTML = `<div class="overlay" data-close-bg><article class="sheet" role="dialog" aria-modal="true" aria-label="${esc(t.title)}">
    <div class="sheet-hero wide" ${t.backdrop||t.poster?`data-src="${esc(t.backdrop||t.poster)}"`:''}>${genBlock(t)}
      <button class="sheet-close" data-close aria-label="Cerrar">✕</button>
      <div class="sheet-title">
        <span class="eyebrow">${t.type==='serie'?'Serie':'Película'}${isSoon(t)?' · Próximamente':''}</span>
        ${t.logo ? `<img class="hero-logo" alt="${esc(t.title)}" data-img="${esc(t.logo)}" hidden><h2 class="logo-fallback" hidden>${esc(t.title)}</h2>` : `<h2>${esc(t.title)}</h2>`}
        <div class="meta">${metaLine(t)}</div>
        <div class="hero-actions">
          ${link ? (() => { const tg = playTarget(t); return `<a class="btn btn-primary" ${watchAttrs(t, tg?.season, tg?.episode)} href="${esc(watchHref(t, tg?.season, tg?.episode))}">▶ ${tg?.label ? esc(tg.label) : 'Ver ahora'}</a>`; })() : isSoon(t) ? `<span class="btn btn-soon">${esc(soonLabel(t))}</span>` : ''}
          ${link ? restartBtn(t) : ''}
          ${safeUrl(t.trailer) ? `<button class="btn btn-ghost" data-trailer="${esc(t.id)}">Tráiler</button>` : ''}
        </div>
      </div>
    </div>
    <div class="sheet-body">
      <div class="sheet-cols">
        <div style="display:flex;flex-direction:column;gap:12px">
          ${t.tagline ? `<div class="tagline">${esc(t.tagline)}</div>` : ''}
          ${t.description ? `<p class="desc">${esc(t.description)}</p>` : ''}
          ${(t.tags||[]).length ? `<div class="tags">${t.tags.map(x=>`<span class="tag">#${esc(x)}</span>`).join('')}</div>` : ''}
        </div>
        <dl class="facts">
          ${(t.cast||[]).length ? `<div><dt>Elenco</dt><dd>${esc(t.cast.slice(0,5).map(c=>c.name).join(', '))}</dd></div>` : ''}
          ${t.director ? `<div><dt>${t.type==='serie'?'Creación':'Dirección'}</dt><dd>${esc(t.director)}</dd></div>` : ''}
          ${(t.genres||[]).length ? `<div><dt>Géneros</dt><dd>${esc(t.genres.join(', '))}</dd></div>` : ''}
          ${t.type==='serie' ? `<div><dt>Episodios</dt><dd>${epCount(t)}</dd></div>` : ''}
        </dl>
      </div>
      ${t.type==='serie' && seasons.length ? `<section style="display:flex;flex-direction:column;gap:10px">
        <div class="seasons-bar"><h3 class="section-h">Episodios</h3>
          ${seasons.length>1 ? `<select class="select" id="seasonSel" aria-label="Temporada">${seasons.map((x,i)=>`<option value="${i}" ${i===detailSeason?'selected':''}>Temporada ${esc(x.number)}${x.title?' · '+esc(x.title):''}</option>`).join('')}</select>` : `<span class="meta">Temporada ${esc(s.number)}${s.title?' · '+esc(s.title):''}</span>`}
        </div>
        <div class="eps">${(s.episodes||[]).slice().sort((a,b)=>(a.number||0)-(b.number||0)).map(e => {
          const soon = itemSoon(t, s, e); const u = soon ? '' : safeUrl(e.url); const tag = u ? 'a' : 'div';
          return `<${tag} class="ep ${soon?'ep-soon':''}" ${u?`${watchAttrs(t, s.number, e.number)} href="${esc(watchHref(t, s.number, e.number))}"`:''}>
            <span class="ep-n">${esc(e.number)}</span>
            <div class="ep-thumb" ${e.thumb?`data-src="${esc(e.thumb)}"`:''}>${genBlock({title:e.title||'Episodio '+e.number,id:t.id}, 'T'+s.number+' · E'+e.number, t.logo)}</div>
            <div class="ep-info"><strong>${esc(e.title || 'Episodio '+e.number)}<span>${soon?'Próximamente':esc(e.duration||'')}</span></strong>${e.description?`<p>${esc(e.description)}</p>`:''}</div>
          </${tag}>`; }).join('') || '<p class="empty-note" style="padding:12px 0">Esta temporada todavía no tiene episodios.</p>'}</div>
      </section>` : ''}
      ${(t.cast||[]).length ? `<section style="display:flex;flex-direction:column;gap:12px"><h3 class="section-h">Reparto</h3>
        <div class="cast">${t.cast.map(c=>`<div class="person"><div class="avatar" ${c.photo?`data-src="${esc(c.photo)}"`:''}>${c.photo?'':esc(initials(c.name))}</div><div>${esc(c.name)}${c.role?`<small>${esc(c.role)}</small>`:''}</div></div>`).join('')}</div></section>` : ''}
      ${similar.length ? `<section style="display:flex;flex-direction:column;gap:12px"><h3 class="section-h">Más como esto</h3><div class="more">${similar.map(card).join('')}</div></section>` : ''}
    </div></article></div>`;
  document.body.style.overflow = 'hidden';
  hydrate(overlayRoot); logoFallbacks(overlayRoot);
  // avatars with photos: clear initials once loaded
  overlayRoot.querySelector('.sheet-close')?.focus();
}
function closeDetail(){
  // si entró por un enlace compartido y cierra sin crear la cuenta, vuelve al inicio (el contenido queda detrás de la cuenta)
  const gated = S.authCtx?.gate && !S.session && overlayRoot.querySelector('.au-full');
  overlayRoot.innerHTML=''; document.body.style.overflow='';
  if (gated){ S.authCtx = null; navigate('/'); }
}
overlayRoot.addEventListener('click', e => {
  if (e.target.closest('[data-close]') || e.target.hasAttribute('data-close-bg')) return closeDetail();
  const o = e.target.closest('[data-open]'); if (o){ showDetail(o.dataset.open); overlayRoot.querySelector('.overlay')?.scrollTo(0,0); }
});
overlayRoot.addEventListener('change', e => {
  if (e.target.id==='seasonSel'){ const y = overlayRoot.querySelector('.overlay')?.scrollTop||0; showDetail(S._detailId, +e.target.value); const ov=overlayRoot.querySelector('.overlay'); if(ov) ov.scrollTop=y; overlayRoot.querySelector('#seasonSel')?.focus(); }
});
document.addEventListener('keydown', e => { if (e.key==='Escape' && overlayRoot.firstChild) closeDetail(); });

/* ---------- admin ---------- */
const GENRE_SUGGEST = ['Reality','Competencia','Docureality','Citas','Supervivencia','Cocina','Talento','Convivencia','Drama','Comedia','Documental','Thriller','Romance','Aventura'];
const RATINGS = ['ATP','+7','+13','+16','+18'];
function blankTitle(type){
  return { id:uid('t'), type:type||'serie', title:'', tagline:'', description:'', year:String(new Date().getFullYear()), rating:'+13', duration:'',
    genres:[], tags:[], cast:[], director:'', poster:'', backdrop:'', logo:'', bannerImage:'', availability:'disponible', releaseDate:'', url:'', trailer:'', featured:false, status:'borrador',
    formats:{ uhd4k:false, hdr:false, atmos:false, surround51:false },
    seasons: type==='pelicula' ? [] : [{ id:uid('s'), number:1, title:'', episodes:[] }], _new:true };
}
function renderLock(){
  if (S.session) return `<div class="lock"><div class="dial" style="width:64px;height:64px" aria-hidden="true"></div><h1>Acceso restringido</h1>
    <p>La cuenta ${esc(S.session.user?.email||'')} no tiene permiso para usar el panel.</p><button class="btn btn-line" data-logout>Cerrar sesión</button></div>`;
  const posters = published().map(t => t.poster).filter(Boolean);
  const wall = posters.length ? Array.from({ length: 24 }, (_, k) => posters[k % posters.length]) : [];
  const ICON_MAIL = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true"><rect x="3" y="5" width="18" height="14" rx="2.5"/><path d="m4 7 8 6 8-6"/></svg>';
  const ICON_LOCK = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true"><rect x="4.5" y="10.5" width="15" height="10" rx="2.5"/><path d="M8 10.5V7.5a4 4 0 0 1 8 0v3"/></svg>';
  const ICON_EYE = '<svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="3"/></svg>';
  return `<section class="login-screen">
    ${wall.length ? `<div class="login-wall" aria-hidden="true">${wall.map(u => `<i style="background-image:url('${esc(u)}')"></i>`).join('')}</div>` : ''}
    <form class="login-card" id="loginForm" novalidate>
      <div class="login-brand">${S.site.logo ? `<img src="${esc(S.site.logo)}" alt="REALITY VAULT">` : '<b>REALITY <span>VAULT</span></b>'}</div>
      <div class="login-head"><span class="login-eyebrow">Acceso privado</span><h1>Panel de control</h1><p>Entrá con tu cuenta de administrador para manejar el catálogo.</p></div>
      <label class="login-field"><span class="lf-label">Email</span>
        <span class="lf-box">${ICON_MAIL}<input id="login-email" type="email" autocomplete="username" inputmode="email" placeholder="tu@email.com" required></span></label>
      <label class="login-field"><span class="lf-label">Contraseña</span>
        <span class="lf-box">${ICON_LOCK}<input id="login-pass" type="password" autocomplete="current-password" placeholder="••••••••" required><button type="button" class="lf-eye" data-toggle-pass aria-label="Mostrar contraseña" title="Mostrar contraseña">${ICON_EYE}</button></span></label>
      <p id="loginMsg" class="login-msg" role="alert"></p>
      <button class="login-btn" type="submit">Entrar al panel</button>
      <a class="login-back" href="/">← Volver al sitio</a>
    </form>
  </section>`;
}
function renderAdmin(){
  if (!S.owner) return renderLock();
  const tab = S.adminTab;
  if (!S.pr && !S._prAsk){ S._prAsk = true; prLoad(); }
  const sections = [
    ['resumen','Resumen', null],
    ['catalogo','Catálogo', null],
    ['inicio','Página de inicio', null],
    ['canales','Canales en vivo', null],
    ['pedidos','Pedidos', prCount() || ''],
    ['stats','Estadísticas', null],
    ['sitio','Sitio', null],
  ].filter(x => !S.editor || x[0] === 'catalogo');
  if (!admClassic()) return renderAdminApple(tab, sections);
  return `<div class="admin admin-light">
    <div class="adm-top">
      <div class="adm-brand">${S.site.logo ? `<img src="${esc(S.site.logo)}" alt="REALITY VAULT">` : 'REALITY <span>VAULT</span>'}</div>
      <div class="spacer"></div>
      <nav class="adm-nav">${sections.map(([id,label,count])=>`<button data-tab="${id}" aria-pressed="${admSec(tab)===id}">${esc(label)}${count!=null?`<span data-n>${count}</span>`:''}</button>`).join('')}</nav>
      <div class="adm-top-actions"><a class="adm-ghost" href="/">← Volver al sitio</a><button class="adm-ghost" data-logout>Cerrar sesión</button></div>
    </div>
    <section class="panel" id="panel">${admPanelHtml(tab)}</section></div>`;
}
const admSec = t => ['banners','filas','colecciones'].includes(t) ? 'inicio' : t === 'etiquetas' ? 'catalogo' : t;
function admPanelHtml(tab){
  if (S.editor) tab = S.adminTab = 'catalogo';
  if (tab === 'sitio') setTimeout(equipoCargar);
  if (['banners','filas','colecciones'].includes(tab)) return iniNav() + (tab === 'banners' ? renderBanners() : tab === 'filas' ? renderFrowsAdmin() : renderCollsAdmin());
  return tab==='resumen' ? renderResumen() : tab==='inicio' ? renderInicioAdmin() : tab==='pedidos' ? renderPedidos() : tab==='catalogo' ? (S.editing && !S.quick ? renderEditor() : renderCatalog()) : tab==='banners' ? renderBanners() : tab==='sitio' ? renderSite() : tab==='filas' ? renderFrowsAdmin() : tab==='canales' ? renderLiveAdmin() : tab==='stats' ? renderStats() : tab==='colecciones' ? renderCollsAdmin() : renderTaxonomy();
}
/* ---------- panel con diseño estilo Apple (el anterior queda a un clic: "Diseño anterior") ---------- */
function admClassic(){ try { return localStorage.getItem('rv.admin.style') === 'classic'; } catch(_){ return false; } }
const ADM_IC = {
  catalogo: 'M4 5h16v14H4zM4 9h16M9 5v14', banners: 'M3 6h18v12H3zM3 14l5-4 4 3 3-2 6 4', etiquetas: 'M20 12l-8 8-9-9V3h8zM7.5 7.5h.01',
  filas: 'M4 6h16M4 12h16M4 18h10', colecciones: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z', canales: 'M10 12a2 2 0 1 0 4 0a2 2 0 1 0-4 0M7 7a7 7 0 0 0 0 10M17 7a7 7 0 0 1 0 10',
  resumen: 'M4 6h16M4 12h16M4 18h9', inicio: 'M4 11l8-7 8 7v9h-5v-6H9v6H4z', pedidos: 'M4 5h16v11H9l-5 4z',
  stats: 'M5 20V10M12 20V4M19 20v-7', sitio: 'M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M3 12h18M12 3c2.5 2.7 3.8 5.7 3.8 9s-1.3 6.3-3.8 9'
};
function renderAdminApple(tab, sections){
  if (!document.getElementById('adm-inter')){ const l = document.createElement('link'); l.id = 'adm-inter'; l.rel = 'stylesheet'; l.href = 'https://fonts.googleapis.com/css2?family=Inter:opsz,wght@14..32,400;14..32,500;14..32,600;14..32,700&display=swap'; document.head.appendChild(l); }
  const item = ([id, label, count]) => `<button class="as-item" data-tab="${id}" aria-pressed="${admSec(tab)===id}"><svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${ADM_IC[id] || ''}"/></svg><span class="as-l">${esc(label)}</span>${count!=null?`<span class="as-c" data-n>${count}</span>`:''}</button>`;
  const site = ['stats','sitio'];
  const shut = !!S.site.closed;
  return `<div class="admin admin-light admin-apple"><div class="adm-win">
    <aside class="adm-side">
      <div class="as-dots" aria-hidden="true"><i></i><i></i><i></i></div>
      <div class="as-brand"><span class="as-logo">RV</span><span class="as-bt"><b>Reality Vault</b><small>Panel de control</small></span></div>
      <nav class="as-nav" aria-label="Secciones del panel">
        <div class="as-h">Contenido</div>${sections.filter(x=>!site.includes(x[0])).map(item).join('')}
        <div class="as-h">Sitio</div>${sections.filter(x=>site.includes(x[0])).map(item).join('')}
      </nav>
      <div class="as-foot">
        <button class="as-status" data-tab="sitio"><span>Sitio</span><b><i class="${shut?'off':'on'}"></i>${shut ? 'Cerrado por mantenimiento' : 'Abierto'}</b></button>
        <div class="as-acts"><a href="/">Ver el sitio</a><button data-logout>Salir</button></div>
        <button class="as-old" data-adm-style="classic">Diseño anterior</button>
      </div>
    </aside>
    <div class="adm-main"><section class="panel" id="panel">${admPanelHtml(tab)}</section></div>
  </div></div>`;
}
function catalogList(){
  const f = S.adminFilter.toLowerCase();
  return S.titles.filter(t => (!f || (t.title||'').toLowerCase().includes(f)) && (S.catalogFilter==='todo' || t.type===S.catalogFilter) && (!S.catPend || PEND[S.catPend][1](t))).sort((a,b)=>(b.code||0)-(a.code||0));
}
function catalogGridHtml(){
  if (S.catView === 'lista') return catListHtml();
  const list = catalogList();
  return list.length ? `<div class="admin-grid">${list.map((t,i)=>`<div class="admin-tile" style="--i:${Math.min(i,14)}">
        <button class="admin-poster" data-edit="${esc(t.id)}" aria-label="Editar ${esc(t.title||'Sin título')}"><div class="poster" ${t.poster?`data-src="${esc(t.poster)}"`:''}>${genBlock(t)}</div>
          <span class="admin-badges">${t.status==='borrador'?'<span class="pill draft">Borrador</span>':''}${t.featured?'<span class="pill feat">Destacado</span>':''}${isSoon(t)?'<span class="pill draft">Próximamente</span>':''}</span></button>
        <strong class="admin-name">${esc(t.title||'Sin título')}</strong>
        <span class="admin-sub">${esc([t.type==='serie'?'Serie':'Película', t.year, t.type==='serie' ? `${(t.seasons||[]).length} temp. · ${epCount(t)} ep.` : t.duration].filter(Boolean).join(' · '))}</span>
        <div class="actions admin-actions" data-row="${esc(t.id)}"><button class="btn btn-line btn-sm" data-edit="${esc(t.id)}">Editar</button><button class="btn btn-danger btn-sm" data-del="${esc(t.id)}">Eliminar</button></div>
      </div>`).join('')}</div>` : `<p class="empty-note" style="padding:20px 0">${S.titles.length ? 'Ningún título coincide con el filtro.' : 'El catálogo está vacío. Empezá con “Nuevo”.'}</p>`;
}
function catPicker(){
  if (!S.catalogPicker && !S.quick) return '';
  const withP = shuffled(S.titles.filter(t=>t.poster), 'picker');
  let wall = '';
  if (withP.length){
    const pool = []; while (pool.length < 21) pool.push(...withP);
    const col = c => { const ps = [0,1,2].map(r => `<div class="cp-poster" data-src="${esc(pool[c*3+r].poster)}"></div>`).join(''); return `<div class="cp-col${c%2?' up':''}">${ps}${ps}</div>`; };
    wall = `<div class="cp-wall" aria-hidden="true">${[0,1,2,3,4,5,6].map(col).join('')}</div>`;
  }
  const art = type => { const t = shuffled(S.titles.filter(x=>(x.type==='serie')===(type==='serie') && (x.backdrop||x.bannerImage||x.poster)), 'pick-'+type)[0]; return t ? esc(t.backdrop||t.bannerImage||t.poster) : ''; };
  const fall = { serie:'radial-gradient(circle at 78% 16%,hsla(345,90%,94%,.95),transparent 46%),linear-gradient(160deg,hsl(315,82%,86%),hsl(353,70%,78%))', pelicula:'radial-gradient(circle at 78% 16%,hsla(228,90%,94%,.95),transparent 46%),linear-gradient(160deg,hsl(198,82%,86%),hsl(236,70%,78%))' };
  const choice = (type, label, sub) => { const img = art(type); return `<button class="cat-choice" data-new="${type}"><span class="cc-bg" ${img?`data-src="${img}"`:`style="background:${fall[type]}"`}></span><span class="cc-scrim"></span><span><span class="cc-lbl">${label}</span><span class="cc-sub">${sub}</span></span></button>`; };
  const E = S.editing;
  const Q = S.qt;
  const qtPane = () => {
    const isS = E.type==='serie';
    if (Q.pick){ const p = Q.pick; return `<div class="cq-box cq-wide"><div class="cq-top"><span class="cq-chip">Importar de TMDB</span><button type="button" class="cq-x" data-picker-close aria-label="Cerrar">✕</button></div>
      <div class="cq-body cq-prev"><div class="cq-pimg">${p.poster?`<img src="${esc(p.poster)}" alt="">`:'<span>Sin póster</span>'}</div>
      <div class="cq-pinfo"><h3>${esc(p.title)}</h3><div class="cq-meta">${esc([isS?'Serie':'Película', p.year, p.rating].filter(Boolean).join(' · '))}</div><p>${esc(p.overview||'Sin descripción en TMDB.')}</p>
        ${isS && (p.seasons||[]).length ? `<div class="cq-seas"><div class="cq-sh"><strong>Temporadas a importar</strong><span><button type="button" data-qt-seasall>Todas</button> · <button type="button" data-qt-seasnone>Ninguna</button></span></div><div class="cq-sc">${p.seasons.map(x=>`<button type="button" class="cq-s" data-qt-season="${x.season_number}" aria-pressed="${Q.sel.includes(x.season_number)}">${x.season_number===0?'Especiales':'T'+x.season_number}<small>${x.episode_count||0} ep.</small></button>`).join('')}</div></div>` : ''}</div></div>
      <div class="cq-foot"><button type="button" class="cq-link" data-qt-back>← Elegir otra</button><span class="spacer"></span><button type="button" class="btn btn-line" data-picker-close>Cancelar</button><button type="button" class="btn-new" data-qt-confirm="${p.id}">Importar y seguir</button></div></div>`; }
    return `<div class="cq-box cq-wide"><div class="cq-top"><span class="cq-chip">Importar de TMDB</span><button type="button" class="cq-x" data-picker-close aria-label="Cerrar">✕</button></div>
      <form class="cq-search" data-qt-form><input class="input" id="qt-q" value="${esc(Q.q||'')}" placeholder="Nombre de la ${isS?'serie':'película'}" autocomplete="off"><button class="btn-new" type="submit">Buscar</button></form>
      <div class="cq-status">${esc(Q.status||'')}</div>
      <div class="cq-results">${(Q.results||[]).map(r=>`<button type="button" class="cq-res" data-qt-pick="${r.id}"><span class="cq-rp" ${r.poster_path?`style="background-image:url('${tmdbImg(r.poster_path,'w185')}')"`:''}></span><strong>${esc(r.name||r.title)}</strong><small>${esc((r.first_air_date||r.release_date||'').slice(0,4))}</small></button>`).join('')}</div>
      <div class="cq-foot"><button type="button" class="cq-link" data-qt-back>← Volver</button><span class="spacer"></span><button type="button" class="btn btn-line" data-picker-close>Cancelar</button></div></div>`;
  };
  const inner = S.quick && E && S.ap ? apPane() : S.quick && E && Q ? qtPane() : S.quick && E ? `<form class="cq-box" data-quick-form>
        <div class="cq-top"><span class="cq-chip">${E.type==='serie'?'Nueva serie':'Nueva película'}</span><button type="button" class="cq-x" data-picker-close aria-label="Cerrar">✕</button></div>
        <div class="cq-body">
          <div class="cq-poster"><span>Póster</span>${slot('poster','poster',E.poster,'r23','Subir póster')}</div>
          <div class="cq-fields">
            <label class="field"><span>Título</span><input class="input" id="f-title" data-k="title" value="${esc(E.title)}" placeholder="${E.type==='serie'?'Ej: La Isla de los Secretos':'Ej: Detrás del Final'}" autocomplete="off"></label>
            <div class="cq-row"><label class="field"><span>Año</span><input class="input" data-k="year" inputmode="numeric" value="${esc(E.year)}"></label>
              <label class="field"><span>Clasificación</span><select class="select" data-k="rating">${RATINGS.map(r=>`<option ${E.rating===r?'selected':''}>${r}</option>`).join('')}</select></label></div>
            <label class="field"><span>Descripción corta</span><textarea class="textarea" data-k="description" placeholder="De qué trata, en una o dos líneas"></textarea></label>
          </div>
        </div>
        <div class="cq-foot"><button type="button" class="cq-link" data-quick-tmdb>Importar de TMDB</button><button type="button" class="cq-link" data-ap-open>Importar de Apple TV</button><span class="spacer"></span><button type="button" class="btn btn-line" data-picker-close>Cancelar</button><button type="submit" class="btn-new">Crear y seguir</button></div>
      </form>` : `<div class="cat-picker-box">
      <h2>¿Qué querés crear?</h2><p>Elegí el tipo de título para empezar a cargarlo</p>
      <div class="cat-choices">${choice('serie','Serie','Temporadas y episodios')}${choice('pelicula','Película','Título único')}</div></div>`;
  return `<div class="cat-picker"><button class="cat-picker-scrim" data-picker-close aria-label="Cerrar" tabindex="-1"></button>${wall}<div class="cp-veil"></div>${S.quick?'':'<button class="cat-picker-close" data-picker-close aria-label="Cerrar">✕</button>'}${inner}</div>`;
}
function renderCatalog(){
  const ser = S.titles.filter(t=>t.type==='serie'), mov = S.titles.filter(t=>t.type!=='serie');
  const nEps = ser.reduce((n,t)=>n+epCount(t),0);
  if (!admClassic()) return renderCatalogApple(ser, mov, nEps);
  return `${admClassic() ? '' : `<div class="cat-title"><h1>Catálogo</h1><span>${S.titles.length} títulos · ${nEps} capítulos</span></div>`}<div class="cat-tools">
      <div class="pillseg"><span class="pillseg-pill"></span>
        <button data-catfilter="todo" aria-pressed="${S.catalogFilter==='todo'}">Todo</button>
        <button data-catfilter="serie" aria-pressed="${S.catalogFilter==='serie'}">Series</button>
        <button data-catfilter="pelicula" aria-pressed="${S.catalogFilter==='pelicula'}">Películas</button>
      </div>
      <label class="cat-search"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4"><circle cx="11" cy="11" r="7"/><path d="M21 21l-4.3-4.3"/></svg><input id="adminFilter" placeholder="Filtrar por título" value="${esc(S.adminFilter)}"></label>
      <div class="spacer"></div>
      <button class="btn btn-line btn-sm" data-en-all title="Completa con traducción automática los textos en inglés que falten (títulos, descripciones y capítulos)">Traducir todo al inglés</button>
      <button class="btn-new" data-nuevo-open><svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="3"><path d="M12 5v14M5 12h14"/></svg>Nuevo</button>
    </div>
    <div class="cat-stats"><div><b>${ser.length}</b>series</div><div><b>${mov.length}</b>películas</div><div><b>${ser.reduce((n,t)=>n+epCount(t),0)}</b>episodios</div><div><b>${S.titles.filter(t=>t.status==='borrador').length}</b>borradores</div>${S.titles.some(t=>!(t.description||'').trim())?`<button class="adm-ghost" data-fill-desc>Completar ${S.titles.filter(t=>!(t.description||'').trim()).length} descripciones</button>`:''}</div>
    ${catPendHtml()}
    <div id="catGrid">${catalogGridHtml()}</div>
    ${catPicker()}`;
}
function renderCatalogApple(ser, mov, nEps){
  const tools = `<div class="pillseg" role="tablist" aria-label="Tipo"><span class="pillseg-pill"></span>
        <button data-catfilter="todo" aria-pressed="${S.catalogFilter==='todo'}">Todo</button>
        <button data-catfilter="serie" aria-pressed="${S.catalogFilter==='serie'}">Series</button>
        <button data-catfilter="pelicula" aria-pressed="${S.catalogFilter==='pelicula'}">Películas</button>
      </div>
      <label class="cat-search"><svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/></svg><input id="adminFilter" placeholder="Buscar" aria-label="Buscar en el catálogo" value="${esc(S.adminFilter)}"></label>
      <button class="btn btn-line btn-sm" data-en-all title="Completa con traducción automática los textos en inglés que falten (títulos, descripciones y capítulos)">Traducir todo al inglés</button>
      <button class="btn-new" data-nuevo-open><svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2.6" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>Nuevo</button>`;
  const epsEn = ser.reduce((n,t)=>n+(t.seasons||[]).reduce((m,x)=>m+(x.episodes||[]).filter(e=>(e.title_en||e.description_en||'').trim()).length,0),0);
  const tEn = S.titles.filter(t=>(t.description_en||t.title_en||'').trim()).length;
  const drafts = S.titles.filter(t=>t.status==='borrador').length;
  const chans = (S.live?.channels||[]).length;
  const noDesc = S.titles.filter(t=>!(t.description||'').trim()).length;
  const card = (k, v, d) => `<div class="cat-card"><span class="cc-k">${k}</span><b>${v}</b><span class="cc-d">${d}</span></div>`;
  return `<div class="cat-bar"><div class="cat-title"><h1>Catálogo</h1><span>${S.titles.length} títulos · ${nEps} capítulos</span></div><div class="cat-bar-tools">${tools}</div></div>
    <div class="cat-cards">
      ${card('Títulos', S.titles.length, `${ser.length} series · ${mov.length} películas`)}
      ${card('Capítulos', nEps, `${epsEn} con inglés`)}
      ${card('En inglés', tEn, tEn >= S.titles.length ? 'Todo el catálogo' : `Faltan ${S.titles.length - tEn} títulos`)}
      ${card(chans ? 'Canales en vivo' : 'Borradores', chans || drafts, chans ? 'Al aire 24 hs' : 'Sin publicar')}
    </div>
    ${noDesc ? `<div class="cat-note"><span>${noDesc} ${noDesc === 1 ? 'título no tiene' : 'títulos no tienen'} descripción.</span><button class="btn btn-line btn-sm" data-fill-desc>Completar descripciones</button></div>` : ''}
    <div class="cat-sec"><h2>Agregados recientemente</h2><span>Más nuevos primero${drafts ? ` · ${drafts} ${drafts === 1 ? 'borrador' : 'borradores'}` : ''}</span></div>
    ${catPendHtml()}
    <div id="catGrid">${catalogGridHtml()}</div>
    ${catPicker()}`;
}
function slot(kind, path, value, cls, label){
  return `<div class="slot ${cls} ${value?'filled':''}" role="button" tabindex="0" data-slot="${kind}" data-path="${esc(path)}" ${value?`data-src="${esc(value)}"`:''} aria-label="${esc(label)}">
    <span class="slot-empty">${esc(label)}</span><button type="button" class="slot-x" data-clear="${esc(path)}" aria-label="Quitar imagen">✕</button><button type="button" class="slot-url" data-slot-url="${esc(path)}" aria-label="Usar un enlace de imagen" title="Pegar enlace de imagen">🔗</button>${CROP_SPECS[kind] ? `<button type="button" class="slot-crop" data-slot-crop="${esc(path)}" data-slot-kind="${esc(kind)}" aria-label="Encuadrar la imagen" title="Mover y recortar la imagen">✂</button>` : ''}</div>`;
}
function chipField(key, label, list, suggest){
  const sugg = (suggest||[]).filter(x=>!list.includes(x)).slice(0,14);
  return `<div class="field span2"><span>${label}</span>
    <div class="chipbox" data-chips="${key}">${list.map((x,i)=>`<span class="tag">${esc(x)}<button data-chip-x="${key}" data-i="${i}" aria-label="Quitar ${esc(x)}">✕</button></span>`).join('')}
      <input id="chip-${key}" data-chip-in="${key}" placeholder="Escribí y presioná Enter"></div>
    ${sugg.length?`<div class="suggest">${sugg.map(x=>`<button data-chip-add="${key}" data-v="${esc(x)}">+ ${esc(x)}</button>`).join('')}</div>`:''}</div>`;
}
function renderEditor(){
  const E = S.editing; const isSerie = E.type==='serie';
  const allTags = [...new Set(S.titles.flatMap(t=>t.tags||[]))];
  const allGenres = [...new Set([...S.titles.flatMap(t=>t.genres||[]), ...GENRE_SUGGEST])];
  const etabs = [['info','Información'],['imagenes','Imágenes'],['contenido','Contenido'],['extra','Extra']];
  const et = S.editorTab || 'info';
  const pub = E.status !== 'borrador';
  return `<div class="ed2-head"><button class="btn btn-line btn-sm" data-back>← Catálogo</button><h1>${E._new?'Nuevo título':esc(E.title||'Editar')}</h1>${E._new ? '' : `<span class="ed2-st ${pub ? 'pub' : ''}">● ${pub ? 'Publicado' : 'Borrador'}</span>`}<span class="ed2-sp"></span><button class="btn btn-line btn-sm" data-tmdb-open>Importar de TMDB</button><button class="btn btn-line btn-sm" data-ap-open>Importar de Apple TV</button></div>
  ${S.ap ? apOverlay() : ''}
  ${colaBar()}
  ${S.tmdb?.open ? renderTmdbBox() : ''}
  <div class="ed2">
  <aside class="ed2-side">${edSide(E)}</aside>
  <div class="ed2-main">
  <nav class="ed2-tabs">${etabs.map(([id,label])=>`<button data-etab="${id}" aria-pressed="${et===id}">${label}</button>`).join('')}</nav>
  <div class="editor">
    <div data-epanel="info" ${et==='info'?'':'hidden'}>
    <div class="fs"><h3>Información</h3>
      <div class="ed2-row1"><div class="field"><span>Tipo</span><div class="seg" role="group" aria-label="Tipo"><button data-type="serie" aria-pressed="${isSerie}">Serie</button><button data-type="pelicula" aria-pressed="${!isSerie}">Película</button></div></div>
        <label class="field"><span>Título</span><input class="input" id="f-title" data-k="title" value="${esc(E.title)}" placeholder="Ej: La Isla de los Secretos"></label></div>
      <div class="fgrid ed2-info">
        <label class="field span2"><span>Frase corta</span><input class="input" id="f-tagline" data-k="tagline" value="${esc(E.tagline)}" placeholder="Una línea que aparece bajo el título"></label>
        <label class="field span2"><span>Descripción</span><textarea class="textarea" id="f-desc" data-k="description">${esc(E.description)}</textarea></label>
        ${enBox(E)}
        <div class="ed2-small span2">
        <label class="field"><span>Año</span><input class="input" id="f-year" data-k="year" inputmode="numeric" value="${esc(E.year)}"></label>
        ${isSerie?`<label class="field"><span>Hasta (opcional)</span><input class="input" id="f-yearend" data-k="yearEnd" inputmode="numeric" value="${esc(E.yearEnd||'')}" placeholder="Si terminó, ej: 2007"></label>`:''}
        <label class="field"><span>Clasificación</span><select class="select" id="f-rating" data-k="rating">${RATINGS.map(r=>`<option ${E.rating===r?'selected':''}>${r}</option>`).join('')}</select></label>
        ${!isSerie?`<label class="field"><span>Duración</span><input class="input" id="f-dur" data-k="duration" value="${esc(E.duration)}" placeholder="1 h 48 min"></label>`:''}
        <label class="field ed2-grow"><span>${isSerie?'Creación':'Dirección'}</span><input class="input" id="f-dir" data-k="director" value="${esc(E.director)}"></label>
        </div>
      </div>
    </div>
    <div class="fs"><h3>Géneros y etiquetas</h3><div class="fgrid">
      ${chipField('genres','Géneros (arman las filas del inicio)',E.genres,allGenres)}
      ${chipField('tags','Etiquetas (para búsqueda y ficha)',E.tags,allTags)}
    </div></div>
    </div>
    <div data-epanel="imagenes" ${et==='imagenes'?'':'hidden'}>
    <div class="fs"><h3>Imágenes <small>tocá para subir un archivo o usá 🔗 para pegar un enlace</small></h3>
      <div class="imgs">
        <div class="field"><span>Póster</span>${slot('poster','poster',E.poster,'r23','Subir póster')}<span class="hint"><b>1000 × 1500 px</b> (vertical 2:3)</span></div>
        <div class="field"><span>Fondo de la ficha</span>${slot('backdrop','backdrop',E.backdrop,'r169','Subir fondo de la ficha')}<span class="hint"><b>1920 × 1080 px</b> (16:9). Se ve detrás del logo al abrir el título. Dejá libre el lado izquierdo, ahí va el texto.</span></div>
        <div class="field"><span>Fondo del reproductor (opcional)</span>${slot('backdrop','playerBg',E.playerBg,'r169','Subir fondo del reproductor')}<span class="hint"><b>1920 × 1080 px</b> (16:9). Solo se ve en el reproductor de la web: en la pantalla de carga (difuminado) y en la pausa. Si lo dejás vacío, se usa el fondo de la ficha.</span></div>
        <div class="field"><span>Logo del título</span>${slot('logo','logo',E.logo,'r31 contain','Subir logo')}<span class="hint"><b>1000 × 400 px</b> aprox., PNG con fondo transparente y recortado al borde. Reemplaza al título escrito.</span></div>
        <div class="field"><span>Miniatura fija · Mi lista y Seguir viendo</span>${slot('thumb','thumbWide',E.thumbWide,'r169','Subir miniatura')}<span class="hint"><b>1280 × 720 px</b> (16:9). Es la imagen del título en Mi lista y en Seguir viendo (cada capítulo tiene la suya en Contenido). Si no la cargás, se usa el fondo del título.</span></div>
        <div class="field span3"><span>Imagen del banner principal</span>${slot('banner','bannerImage',E.bannerImage,'r31','Subir imagen para el banner')}<span class="hint"><b>2400 × 800 px</b> (3:1). Dejá lo importante en el centro y la derecha: a la izquierda va el logo y el texto, y en pantallas angostas se recortan un poco los costados. La que se ve en la portada cuando este título está en el banner. Distinta del fondo de la ficha.</span></div>
      </div>
      <details class="ed2-more"><summary>Versión celular y TV <small>opcional · si no las cargás, se usan las de arriba</small></summary>
      <h3 style="margin-top:8px">Versión celular</h3>
      <div class="imgs imgs-m">
        <div class="field"><span>Banner principal · celular</span>${slot('mobilebanner','bannerImageMobile',E.bannerImageMobile,'r916','Subir banner para celular')}<span class="hint"><b>1080 × 1920 px</b> (vertical 9:16, como la portada de la app del celular). El logo, el texto y los botones van encima, abajo; el logo y los botones van abajo al centro.</span></div>
        <div class="field"><span>Fondo de la ficha · celular</span>${slot('mobile','backdropMobile',E.backdropMobile,'r910','Subir fondo para celular')}<span class="hint"><b>1080 × 1200 px</b> (casi cuadrada, 9:10, como la ficha de la app del celular). Se muestra arriba al abrir el título; el logo va encima, abajo.</span>${E.backdropMobile ? '' : nFocoCtl('t', E.backdrop, E.foco, .765)}</div>
      </div>
      <h3 style="margin-top:8px">Versión TV <small>solo para la app de la tele</small></h3>
      <div class="imgs imgs-m">
        <div class="field"><span>Banner principal · TV</span>${slot('tv','bannerImageTv',E.bannerImageTv,'r169','Subir banner para TV')}<span class="hint"><b>1920 × 1080 px</b> (16:9). Ocupa toda la pantalla del inicio en la tele. Dejá lo importante a la derecha: abajo a la izquierda van el logo, el texto y los botones.</span></div>
        <div class="field"><span>Fondo de la ficha · TV</span>${slot('tv','backdropTv',E.backdropTv,'r169','Subir fondo para TV')}<span class="hint"><b>1920 × 1080 px</b> (16:9). Se ve a pantalla completa al abrir el título en la tele. También de ahí sale el color del fondo de los capítulos.</span></div>
      </div>
      </details>
    </div>
    </div>
    <div data-epanel="contenido" ${et==='contenido'?'':'hidden'}>
    <details class="fs ed2-det" ${E.cast.length ? '' : 'open'}><summary><h3>Reparto <small>${E.cast.length ? E.cast.slice(0, 4).map(c => esc(c.name)).filter(Boolean).join(', ') + (E.cast.length > 4 ? '…' : '') : 'nadie todavía'}</small></h3></summary>
      <div class="cast-ed">${E.cast.map((c,i)=>`<div class="cast-row">
        ${slot('face','cast.'+i+'.photo',c.photo,'','+')}
        <input class="input" id="cast-n-${i}" data-cast="${i}" data-f="name" value="${esc(c.name)}" placeholder="Nombre" aria-label="Nombre">
        <input class="input" id="cast-r-${i}" data-cast="${i}" data-f="role" value="${esc(c.role)}" placeholder="Rol (participante, conductora…)" aria-label="Rol">
        <button class="iconbtn" data-cast-x="${i}" aria-label="Quitar">✕</button></div>`).join('')}
      </div><div><button class="btn btn-line btn-sm" data-cast-add>+ Agregar persona</button></div>
    </details>
    ${isSerie ? renderSeasonsEd(E) : `<div class="fs"><h3>Reproducción</h3><div class="fgrid">
      <label class="field span2"><span>Enlace para ver la película</span><span class="tr-row"><input class="input" id="f-url" data-k="url" value="${esc(E.url)}" placeholder="https://…"><button type="button" class="btn btn-line btn-sm" data-fup="k:url">Subir video</button></span><span class="hint">Se reproduce dentro del sitio. Funciona con YouTube, Vimeo, Google Drive, Dailymotion, OK.ru, Internet Archive, archivos .mp4, .ts o .m3u8 y servicios como StreamHG: ahí copiá el <b>Embed code</b> completo y pegalo acá (el sitio se queda solo con el enlace). <b>Si subís el archivo acá, alcanza con una sola vez:</b> la tele usa el original (4K, varios audios) y la web una copia liviana que se hace sola en unos minutos.</span></label>
      <label class="field span2"><span>Enlace para la TV (4K, opcional)</span><span class="tr-row"><input class="input" id="f-urltv" data-k="urlTv" value="${esc(E.urlTv)}" placeholder="https://…/pelicula-4k.mkv"></span><span class="hint">Solo lo usa la app de la TV (4K, Dolby, varios audios). Si lo dejás vacío, la TV usa el enlace de arriba. La web siempre usa el de arriba.</span></label>
      <label class="field span2"><span>Subtítulos en español (.vtt)</span><span class="tr-row"><input class="input" id="f-subs" data-k="subs" value="${esc(E.subs)}" placeholder="https://…/pelicula.es.vtt"><button type="button" class="btn btn-line btn-sm" data-fup="k:subs">Subir .vtt/.srt</button></span><span class="hint">Opcional. Enlace a un archivo .vtt. Solo se muestran con enlaces de archivo .mp4, .webm o .m3u8.</span></label>
      <label class="field span2"><span>Subtítulos en inglés (.vtt)</span><span class="tr-row"><input class="input" id="f-subsen" data-k="subsEn" value="${esc(E.subsEn || '')}" placeholder="https://…/pelicula.en.vtt"><button type="button" class="btn btn-line btn-sm" data-fup="k:subsEn">Subir .vtt/.srt</button></span><span class="hint">Opcional. Si cargás los dos, al mirar se elige español, inglés o ninguno.</span></label>
    </div>${skipsEd(E.skips, 'm')}</div>${renderMovieExtrasEd(E)}`}
    <details class="fs ed2-det"><summary><h3>Video del banner principal <small>${E.previewVideo ? 'cargado' : 'sin video'}</small></h3></summary>
      <p class="hint" style="margin:0 0 12px">Cuando esta serie aparece en el banner del inicio, se ve la imagen unos segundos y después arranca este video sin sonido (con un botón para activarlo). Al terminar, pasa al siguiente banner. Tiene que ser un archivo de video: los enlaces de YouTube no sirven acá.</p>
      <div class="vid-grid">
        ${vidField(E, 'previewVideo', 'Computadora', '1920 × 1080 px (horizontal 16:9)', 'Se recorta arriba y abajo para llenar el banner: dejá lo importante en la franja del medio.')}
        ${vidField(E, 'previewVideoMobile', 'Celular (opcional)', '1080 × 1920 px (vertical 9:16)', 'Si no cargás uno, en el celular se usa el de computadora recortado al centro.')}
      </div>
      <span class="hint">Formato MP4 (H.264) o WebM · entre 15 y 40 segundos · hasta 200 MB (ideal menos de 20 MB para que cargue rápido).</span>
    </details>
    <div class="fs"><h3>Disponibilidad</h3>
      <div class="seg" role="group" aria-label="Disponibilidad"><button data-avail="disponible" aria-pressed="${!marcaPronto(E)}">Disponible para ver</button><button data-avail="proximamente" aria-pressed="${marcaPronto(E)}">Próximamente</button></div>
      ${marcaPronto(E) ? `<label class="field" style="max-width:320px"><span>Fecha de estreno (opcional)</span><input class="input" id="f-release" type="date" data-rel-at value="${esc(fechaDe(E))}"><span class="hint">${E.releaseDate && !fechaDe(E) ? `Ahora dice “${esc(E.releaseDate)}”. Elegí el día para que quede exacta. ` : ''}Ese día se habilita solo, si ya tiene el video cargado.</span></label>`
        : `<span class="hint">El botón “Ver ahora” abre ${E.type==='serie'?'el enlace del primer capítulo que lo tenga':'el enlace de la película'}.</span>`}
    </div>
    <details class="fs ed2-det"><summary><h3>Formato y calidad <small>insignias de HD, 4K, HDR… en la tele y en la web</small></h3></summary>
    <h3 style="font-size:14px">En la TV</h3>
      <div class="fmt-check-grid">
        <label class="check"><input type="checkbox" data-fmt="hd" ${E.formats?.hd?'checked':''}> HD</label>
        <label class="check"><input type="checkbox" data-fmt="uhd4k" ${E.formats?.uhd4k?'checked':''}> 4K Ultra HD</label>
        <label class="check"><input type="checkbox" data-fmt="hdr" ${E.formats?.hdr?'checked':''}> HDR</label>
        <label class="check"><input type="checkbox" data-fmt="atmos" ${E.formats?.atmos?'checked':''}> Dolby Atmos</label>
        <label class="check"><input type="checkbox" data-fmt="surround51" ${E.formats?.surround51?'checked':''}> Audio 5.1</label>
      </div>
      <span class="hint">Marcá los que apliquen de verdad al archivo de 4K que usa la TV — es solo informativo, no cambia la calidad del video. Aparecen como insignias solo en la app de la TV.</span>
    <h3 style="font-size:14px;margin-top:8px">En la web</h3>
      <div class="fmt-check-grid">
        <label class="check"><input type="checkbox" data-fmtw="hd" ${E.formatsWeb?.hd?'checked':''}> HD</label>
        <label class="check"><input type="checkbox" data-fmtw="uhd4k" ${E.formatsWeb?.uhd4k?'checked':''}> 4K Ultra HD</label>
        <label class="check"><input type="checkbox" data-fmtw="hdr" ${E.formatsWeb?.hdr?'checked':''}> HDR</label>
        <label class="check"><input type="checkbox" data-fmtw="atmos" ${E.formatsWeb?.atmos?'checked':''}> Dolby Atmos</label>
        <label class="check"><input type="checkbox" data-fmtw="surround51" ${E.formatsWeb?.surround51?'checked':''}> Audio 5.1</label>
      </div>
      <span class="hint">Marcá los que apliquen al archivo que se ve en la web (por ejemplo HD). Aparecen como insignias solo en la web, en la portada y en la ficha. Son independientes de las de la TV.</span>
    </details>
    </div>
    <div data-epanel="extra" ${et==='extra'?'':'hidden'}>
    <div class="fs"><h3>Extras y publicación</h3><div class="fgrid">
      <label class="field span2"><span>Enlace al tráiler</span><span class="tr-row"><input class="input" id="f-trailer" data-k="trailer" value="${esc(E.trailer)}" placeholder="https://www.youtube.com/watch?v=… o subí el archivo"><button type="button" class="btn btn-line btn-sm" data-trupload>${/\.(mkv|mp4|webm|mov|m4v)([?#]|$)/i.test(E.trailer || '') && /r2\.dev/i.test(E.trailer || '') ? 'Cambiar archivo' : 'Subir archivo'}</button></span><span class="hint">Pegá un enlace (YouTube, Vimeo, Google Drive) o subí el archivo del tráiler: MKV, MP4, WebM o MOV. Los MKV se pasan solos a una copia para la web en unos minutos; la tele y el celular usan el MKV original.</span></label>
      <label class="field span2"><span>Subtítulos del tráiler (.vtt o .srt)</span><span class="tr-row"><input class="input" id="f-trsubs" data-k="trailerSubs" value="${esc(E.trailerSubs || '')}" placeholder="https://…/trailer.es.vtt o subí el archivo"><button type="button" class="btn btn-line btn-sm" data-trsubup>${(E.trailerSubs || '').trim() ? 'Cambiar archivo' : 'Subir archivo'}</button></span><span class="hint">Opcional. Se ven con el mismo estilo que los capítulos, en la web, la tele y el celular. Solo con tráileres subidos como archivo (no YouTube).</span></label>
      <label class="check"><input type="checkbox" id="f-feat" data-k="featured" ${E.featured?'checked':''}> Mostrar en Destacados</label>
      <label class="check"><input type="checkbox" id="f-pub" data-k="published" ${E.status!=='borrador'?'checked':''}> Publicado (visible en el sitio)</label>
    </div></div>
    </div>
    <div class="savebar"><span class="status" id="saveStatus">${S.dirty?'Cambios sin guardar':(E._new?'Nuevo, sin guardar':'Todo guardado')}</span>
      ${E._new?'':`<span data-row="${esc(E.id)}"><button class="btn btn-danger" data-del="${esc(E.id)}">Eliminar</button></span>`}
      <button class="btn btn-line" data-back>Cancelar</button><button class="btn btn-primary" data-save>Guardar</button></div>
  </div></div></div>${edDrawer(E)}`;
}
/** Columna de la izquierda: cómo se ve y qué falta. */
function edSide(E){
  const isSerie = E.type === 'serie';
  const eps = isSerie ? (E.seasons || []).flatMap(s => s.episodes || []) : [];
  const nV = isSerie ? eps.filter(e => isFileUrl(e.url) || safeUrl(e.url)).length : (E.url ? 1 : 0);
  const nS = isSerie ? eps.filter(e => (e.subs || e.subsEn || '').trim()).length : ((E.subs || E.subsEn || '').trim() ? 1 : 0);
  const tot = isSerie ? eps.length : 1;
  const li = (ok, label, extra, opt) => `<li class="${ok ? 'ok' : opt ? 'opt' : 'no'}"><i>${ok ? '✓' : opt ? '–' : '!'}</i>${label}${extra ? `<small>${extra}</small>` : ''}</li>`;
  const bg = E.backdrop || E.bannerImage || E.thumbWide || '';
  const yr = [E.year, E.yearEnd].filter(Boolean).join('–');
  return `<div class="ed2-prev"><div class="ed2-bd" ${bg ? `style="background-image:url('${esc(bg)}')"` : ''}>${E.logo ? `<img src="${esc(E.logo)}" alt="">` : `<b>${esc(E.title || 'Sin título')}</b>`}</div>
    <div class="ed2-meta"><b>${isSerie ? 'Serie' : 'Película'}${yr ? ' · ' + esc(yr) : ''}${E.rating ? ' · ' + esc(E.rating) : ''}</b>
      ${isSerie ? `<span>${(E.seasons || []).length} temporada${(E.seasons || []).length === 1 ? '' : 's'} · ${eps.length} capítulo${eps.length === 1 ? '' : 's'}</span>` : E.duration ? `<span>${esc(E.duration)}</span>` : ''}
      ${(E.genres || []).length ? `<span>${esc(E.genres.join(', '))}</span>` : ''}</div></div>
    <div class="ed2-chk"><h4>Para publicar</h4><ul>
      ${li(!!E.poster, 'Póster')}${li(!!E.backdrop, 'Fondo de la ficha')}${li(!!E.logo, 'Logo', '', true)}${li(!!E.thumbWide, 'Miniatura fija', '', true)}
      ${li(tot > 0 && nV === tot, isSerie ? 'Videos' : 'Video', isSerie ? `${nV}/${tot}` : '')}${li(tot > 0 && nS === tot, 'Subtítulos', isSerie ? `${nS}/${tot}` : '', true)}
    </ul></div>`;
}
function vidField(E, key, label, size, note){
  const v = safeUrl(E[key]);
  return `<div class="vid-field">
    <div class="vid-h"><strong>${esc(label)}</strong><span class="vid-size">${esc(size)}</span></div>
    <div class="vid-box ${key==='previewVideoMobile'?'m':''}">${v ? `<video src="${esc(v)}" muted loop playsinline autoplay preload="metadata"></video>` : `<span>Sin video</span>`}</div>
    <div class="vid-actions">
      <button class="btn btn-line btn-sm" data-vidup="${key}">${v ? 'Cambiar video' : 'Subir video'}</button>
      ${v ? `<button class="btn btn-line btn-sm" data-vidclear="${key}">Quitar</button>` : ''}
    </div>
    <label class="field"><span>o pegá un enlace directo (.mp4 / .webm)</span><input class="input" data-k="${key}" value="${esc(E[key]||'')}" placeholder="https://…/video.mp4"></label>
    <span class="hint">${esc(note)}</span>
  </div>`;
}
const VIDEO_MAX_MB = 200;
/* --- "Saltear intro / resumen": botón que lleva a un minuto elegido (opcional, por película, capítulo o extra) --- */
// "1:30" = 1 min 30 s · "1:02:03" = 1 h 2 min 3 s · "2" = minuto 2. Devuelve segundos o null.
function parseSkipTime(v){
  const t = String(v ?? '').trim().replace(',', '.'); if (!t) return null;
  if (/^\d+(\.\d+)?$/.test(t)) return Math.round(parseFloat(t) * 60);
  if (!/^\d{1,2}(:\d{1,2}){1,2}$/.test(t)) return null;
  const p = t.split(':').map(Number); if (p.slice(1).some(n => n > 59)) return null;
  return p.reduce((a, n) => a * 60 + n, 0);
}
// Saltos válidos de un video, en segundos y ordenados
function skipsOf(o){
  return (Array.isArray(o?.skips) ? o.skips : []).map(k => {
    const from = parseSkipTime(k?.from) ?? 0, to = parseSkipTime(k?.to);
    return { label: String(k?.label || '').trim() || 'Saltear intro', from, to };
  }).filter(k => k.to != null && k.to > k.from).sort((a, b) => a.from - b.from);
}
/** Extras de una temporada, o de la película entera (si = -1 en el panel, temporada 0 en los enlaces). */
function exArr(E, si){ return +si < 0 ? (E.extras ||= []) : ((E.seasons[+si] || {}).extras ||= []); }
function xList(t, n){ if (!t) return []; return (t.type !== 'serie' && +n === 0) ? (t.extras || []) : ((t.seasons || []).find(z => +z.number === +n)?.extras || []); }
function skipTarget(path){
  const [k, a, b] = path.split('.'); const E = S.editing;
  if (k === 'm') return E;
  return k === 'e' ? E.seasons[+a].episodes[+b] : exArr(E, a)[+b];
}
function skipState(k){
  const f = parseSkipTime(k.from), t = parseSkipTime(k.to);
  if (!String(k.to || '').trim() && !String(k.from || '').trim()) return '';
  if (String(k.from || '').trim() && f == null) return 'El minuto de inicio no es válido (usá 1:30).';
  if (t == null) return 'Falta el minuto al que salta (usá 1:30).';
  if (t <= (f ?? 0)) return 'El minuto al que salta tiene que ser después del inicio.';
  return '';
}
function skipsEd(list, path){
  const ks = Array.isArray(list) ? list : [];
  return `<div class="skips-ed" data-skips="${path}">
    <div class="skips-h"><b>Saltear intro / resumen</b><small>Opcional. Durante ese tramo aparece un botón que lleva al minuto que elijas. Escribí los minutos como 1:30.</small></div>
    ${ks.map((k, i) => { const err = skipState(k); return `<div class="skip-row">
      <label class="field"><span>Texto del botón</span><input class="input" list="skipLabels" id="sk-l-${path}-${i}" data-skip="${path}|${i}" data-f="label" value="${esc(k.label)}" placeholder="Saltear intro"></label>
      <label class="field"><span>Aparece en</span><input class="input" id="sk-f-${path}-${i}" data-skip="${path}|${i}" data-f="from" value="${esc(k.from)}" placeholder="0:00" inputmode="numeric"></label>
      <label class="field"><span>Salta a</span><input class="input" id="sk-t-${path}-${i}" data-skip="${path}|${i}" data-f="to" value="${esc(k.to)}" placeholder="1:30" inputmode="numeric"></label>
      <button class="iconbtn" data-skip-x="${path}|${i}" aria-label="Quitar salto">✕</button>
      <span class="skip-err" data-skip-err="${path}|${i}">${esc(err)}</span></div>`; }).join('')}
    <div><button class="btn btn-line btn-sm" data-skip-add="${path}">+ Agregar salto</button></div>
  </div>`;
}
/* --- aviso en el admin: ¿ya está lista la versión web (.web.mp4) de un MKV? --- */
const webCopy = new Map(); // url -> { ok, t }
const webAlt = u => u.replace(/\.(mkv|ts|m2ts|mts)(?=[?#]|$)/i, '.web.mp4');
// archivos subidos al panel que pueden tener copia liviana para la web (MKV siempre; MP4/MOV si eran 4K o HEVC)
const hasWebCopy = u => /\.mkv([?#]|$)/i.test(u || '') || (/r2\.dev\/banners\//i.test(u || '') && /\.(mp4|m4v|mov)([?#]|$)/i.test(u) && !/\.web\.mp4([?#]|$)/i.test(u));
const webCopyOf = u => u.replace(/(\.web)?\.(mkv|mp4|m4v|mov)(?=[?#]|$)/i, '.web.mp4');
async function webCopyReady(u){
  const c = webCopy.get(u);
  if (c && (c.ok || Date.now() - c.t < 12000)) return c.ok;
  let ok = null;
  try { const ctl = new AbortController(); const tm = setTimeout(() => ctl.abort(), 5000); const r = await fetch(webAlt(u), { method:'HEAD', signal: ctl.signal, cache:'no-store' }); clearTimeout(tm); ok = r.ok; } catch { ok = null; }
  webCopy.set(u, { ok, t: Date.now() }); return ok;
}
async function refreshWebBadges(){
  if (!S || S.route !== 'admin') return;
  const ins = app.querySelectorAll('input[data-k="url"], input[data-f="url"]');
  for (const inp of ins){
    const u = (inp.value || '').trim();
    let b = inp.nextElementSibling && inp.nextElementSibling.classList.contains('webcopy') ? inp.nextElementSibling : null;
    if (!/^https?:\/\/\S+\.(mkv|ts|m2ts|mts)([?#]|$)/i.test(u)){ if (b) b.remove(); continue; }
    if (!b){ b = document.createElement('span'); b.className = 'webcopy'; inp.insertAdjacentElement('afterend', b); }
    const ok = await webCopyReady(u);
    if (ok === true){ b.className = 'webcopy ok'; b.textContent = '✓ Versión web lista'; }
    else if (ok === false){ b.className = 'webcopy wait'; b.textContent = '⏳ Preparando versión web… (se actualiza sola)'; }
    else { b.className = 'webcopy'; b.textContent = ''; }
  }
}
let wbT = 0;
const schedWB = () => { clearTimeout(wbT); wbT = setTimeout(refreshWebBadges, 500); };
document.addEventListener('input', e => { if (e.target.matches && e.target.matches('input[data-k="url"], input[data-f="url"]')) schedWB(); });
new MutationObserver(schedWB).observe(app, { childList:true, subtree:true });
setInterval(refreshWebBadges, 15000);

async function uploadVideo(file, onProgress){
  if (!/^video\/(mp4|webm|quicktime)$/.test(file.type) && !/\.(mp4|webm|mov|m4v)$/i.test(file.name)) throw new Error('Elegí un archivo MP4 o WebM.');
  if (file.size > VIDEO_MAX_MB * 1024 * 1024) throw new Error(`El video pesa ${(file.size/1048576).toFixed(0)} MB. El máximo es ${VIDEO_MAX_MB} MB: achicalo o recortalo antes de subirlo.`);
  const ext = (file.name.match(/\.(mp4|webm|mov|m4v)$/i)?.[1] || (file.type.split('/')[1]) || 'mp4').toLowerCase().replace('quicktime','mov');
  const ctype = file.type || 'video/mp4';
  // siempre a Cloudflare R2 (sin límite de tamaño y sin gastar el cupo de Supabase)
  return r2Put(file, ext, ctype, onProgress);
}
app.addEventListener('click', async e => {
  const up = e.target.closest('[data-vidup]'), clr = e.target.closest('[data-vidclear]');
  if (!S.editing || (!up && !clr)) return;
  e.preventDefault();
  if (clr){ S.editing[clr.dataset.vidclear] = ''; markDirty(); rerenderPanel(); return; }
  const key = up.dataset.vidup;
  const file = await pickFile('video/mp4,video/webm,video/quicktime,.mp4,.webm,.mov,.m4v'); if (!file) return;
  const label = up.textContent; up.disabled = true; up.textContent = 'Subiendo…';
  try {
    const url = await uploadVideo(file, p => { up.textContent = 'Subiendo… ' + p + '%'; });
    S.editing[key] = url; markDirty(); rerenderPanel();
    toast('Video subido. Tocá Guardar para publicarlo.');
  } catch(err){ toast(err.message || 'No se pudo subir el video', true); up.disabled = false; up.textContent = label; }
});
/* --- miniatura de un video suelto: subir una imagen, pegar un enlace o pegar la imagen copiada,
       y acomodarla (arrastrar y acercar) dentro del cuadro 16:9. Se guarda recortada en R2 (así se ve igual
       en la web, la tele y el celular) y se guarda también la original para poder volver a acomodarla. --- */
function thOpen(it){
  pvClose();
  const box = document.createElement('div'); box.className = 'pv-pop th-pop'; box.setAttribute('role', 'dialog'); box.setAttribute('aria-modal', 'true');
  box.innerHTML = `<div class="pv-card th-card"><div class="pv-head"><strong>Miniatura · ${esc(it.label || 'video suelto')}</strong><button class="pv-x" data-pv-close aria-label="Cerrar">✕</button></div>
    <div class="th-body">
      <div class="th-prev"><img alt="" draggable="false" hidden><span class="th-empty">Sin miniatura</span><span class="th-grab" hidden>Arrastrá para acomodar</span></div>
      <div class="th-zoom" hidden><span>−</span><input type="range" min="1" max="3" step="0.01" value="1" aria-label="Acercar"><span>+</span><button class="btn btn-line btn-sm th-reset">Centrar</button></div>
      <label class="th-lbl">Pegá el enlace de una imagen</label>
      <div class="th-row"><input class="input th-in" placeholder="https://…/foto.jpg" autocomplete="off"><button class="btn btn-line btn-sm th-use">Usar enlace</button></div>
      <div class="th-row"><button class="btn btn-line btn-sm th-up">Subir desde la compu</button>${it.thumb ? '<button class="btn btn-line btn-sm th-del">Quitar miniatura</button>' : ''}</div>
      <p class="th-hint">También podés pegar una imagen copiada (Ctrl+V).</p>
      <div class="th-foot"><span class="th-msg"></span><button class="btn btn-primary btn-sm th-save" disabled>Guardar miniatura</button></div></div></div>`;
  document.body.appendChild(box);
  const $ = q => box.querySelector(q), prev = $('.th-prev'), img = $('.th-prev img'), msg = $('.th-msg'), inp = $('.th-in'), zoom = $('.th-zoom input'), save = $('.th-save');
  const say = (t, bad) => { msg.textContent = t; msg.classList.toggle('bad', !!bad); };
  // fuente actual: url para mostrar, archivo local (si hay), url remota original, y si se puede recortar
  let src = null, crop = { x: .5, y: .5, z: 1 }, changed = false;
  const layout = () => {
    if (!src || !img.naturalWidth) return;
    const W = prev.clientWidth, H = prev.clientHeight, s0 = Math.max(W / img.naturalWidth, H / img.naturalHeight) * crop.z;
    const dw = img.naturalWidth * s0, dh = img.naturalHeight * s0;
    img.style.width = dw + 'px'; img.style.height = dh + 'px';
    img.style.left = -(dw - W) * crop.x + 'px'; img.style.top = -(dh - H) * crop.y + 'px';
  };
  const show = async (s, keepCrop) => {
    src = s; crop = keepCrop ? { ...crop } : { x: .5, y: .5, z: 1 }; zoom.value = crop.z;
    img.hidden = true; $('.th-empty').hidden = false; $('.th-empty').textContent = 'Cargando…';
    const ok = await new Promise(r => { img.onload = () => r(true); img.onerror = () => r(false); if (s.cors) img.crossOrigin = 'anonymous'; else img.removeAttribute('crossorigin'); img.src = s.view; });
    if (!ok && s.cors){ s.cors = false; return show(s, true); }   // la página no deja recortar: se muestra igual
    if (!ok){ $('.th-empty').textContent = 'No se pudo cargar esa imagen'; say('Ese enlace no es una imagen (abrí la imagen sola y copiá ese enlace)', true); src = null; save.disabled = true; return; }
    img.hidden = false; $('.th-empty').hidden = true; $('.th-grab').hidden = false; $('.th-zoom').hidden = false; save.disabled = false; say(''); layout();
  };
  // abrir con la que ya tiene (desde la original, con el encuadre que se había elegido)
  if (it.thumb){ if (it.thumbCrop) crop = { ...it.thumbCrop }; show({ view: it.thumbSrc || it.thumb, remote: it.thumbSrc || it.thumb, cors: true }, true).then(() => { changed = false; save.disabled = true; }); }
  const fromFile = f => { if (!f || !/^image\//.test(f.type)){ say('Tiene que ser una imagen (JPG, PNG o WebP)', true); return; } changed = true; show({ view: URL.createObjectURL(f), file: f, cors: false }); };
  const fromLink = () => { const u = inp.value.trim(); if (!/^https?:\/\//i.test(u)){ say('Pegá un enlace que empiece con https://', true); return; } changed = true; show({ view: u, remote: u, cors: true }); };
  $('.th-use').onclick = fromLink; inp.addEventListener('keydown', e => { if (e.key === 'Enter') fromLink(); });
  $('.th-up').onclick = async () => fromFile(await pickFile('image/jpeg,image/png,image/webp'));
  $('.th-del')?.addEventListener('click', () => { delete it.thumb; delete it.thumbSrc; delete it.thumbCrop; lvDirty(); rerenderPanel(); pvClose(); });
  box.addEventListener('paste', e => { const f = [...(e.clipboardData?.files || [])].find(x => /^image\//.test(x.type)); if (f){ e.preventDefault(); fromFile(f); } });
  // arrastrar y acercar
  let drag = null;
  prev.addEventListener('pointerdown', e => { if (!src) return; drag = { x: e.clientX, y: e.clientY, c: { ...crop } }; prev.setPointerCapture(e.pointerId); prev.classList.add('drag'); });
  prev.addEventListener('pointermove', e => { if (!drag) return;
    const W = prev.clientWidth, H = prev.clientHeight, s0 = Math.max(W / img.naturalWidth, H / img.naturalHeight) * crop.z;
    const ox = img.naturalWidth * s0 - W, oy = img.naturalHeight * s0 - H;
    crop.x = ox > 0 ? Math.min(1, Math.max(0, drag.c.x - (e.clientX - drag.x) / ox)) : .5;
    crop.y = oy > 0 ? Math.min(1, Math.max(0, drag.c.y - (e.clientY - drag.y) / oy)) : .5;
    changed = true; save.disabled = false; layout(); });
  const endDrag = () => { drag = null; prev.classList.remove('drag'); };
  prev.addEventListener('pointerup', endDrag); prev.addEventListener('pointercancel', endDrag);
  zoom.addEventListener('input', () => { crop.z = +zoom.value; changed = true; save.disabled = false; layout(); });
  prev.addEventListener('wheel', e => { if (!src) return; e.preventDefault(); crop.z = Math.min(3, Math.max(1, crop.z - e.deltaY * .0015)); zoom.value = crop.z; changed = true; save.disabled = false; layout(); }, { passive: false });
  $('.th-reset').onclick = () => { crop = { x: .5, y: .5, z: 1 }; zoom.value = 1; changed = true; save.disabled = false; layout(); };
  // guardar: se recorta a 1280×720 y se sube; la original queda guardada para volver a acomodarla
  save.onclick = async () => {
    if (!src) return; if (!changed){ pvClose(); return; }
    save.disabled = true; say('Guardando…');
    try {
      let original = src.remote || '';
      if (src.file){ const ext = ({ 'image/png': 'png', 'image/webp': 'webp' })[src.file.type] || 'jpg'; original = await r2Put(src.file, ext, src.file.type); }
      let thumb = original;
      const def = crop.z === 1 && crop.x === .5 && crop.y === .5;
      if (src.file || src.cors){
        const W = 1280, H = 720, c = document.createElement('canvas'); c.width = W; c.height = H;
        const s0 = Math.max(W / img.naturalWidth, H / img.naturalHeight) * crop.z, dw = img.naturalWidth * s0, dh = img.naturalHeight * s0;
        c.getContext('2d').drawImage(img, -(dw - W) * crop.x, -(dh - H) * crop.y, dw, dh);
        const bl = await new Promise(r => c.toBlob(r, 'image/jpeg', .9));
        thumb = await r2Put(bl, 'jpg', 'image/jpeg');
      } else if (!def){ say('Esta página no deja acomodar su imagen. Descargala y subila desde la compu.', true); save.disabled = false; return; }
      it.thumb = thumb; it.thumbSrc = original; it.thumbCrop = { ...crop };
      lvDirty(); rerenderPanel(); toast('Miniatura lista. Tocá Guardar canal.'); pvClose();
    } catch(err){ say(err.message || 'No se pudo guardar', true); save.disabled = false; }
  };
  box.addEventListener('click', e => { if (e.target === box || e.target.closest('[data-pv-close]')) pvClose(); });
  new ResizeObserver(layout).observe(prev);
  setTimeout(() => inp.focus(), 30);
}
/* --- ver un video en una ventanita, sin salir del panel (publicidades, videos sueltos, programas del canal) --- */
function pvClose(){ const b = document.querySelector('.pv-pop'); if (!b) return; const v = b.querySelector('video'); if (v){ v.pause(); v.removeAttribute('src'); try { v.load(); } catch(_){} } b.remove(); }
function pvOpen(url, title, subs){
  pvClose();
  const box = document.createElement('div'); box.className = 'pv-pop'; box.setAttribute('role', 'dialog'); box.setAttribute('aria-modal', 'true'); box.setAttribute('aria-label', title);
  box.innerHTML = `<div class="pv-card"><div class="pv-head"><strong>${esc(title)}</strong><button class="pv-x" data-pv-close aria-label="Cerrar">✕</button></div>
    <div class="pv-frame"><video controls autoplay playsinline ${subs ? 'crossorigin="anonymous"' : ''}></video><p class="pv-err" hidden></p></div></div>`;
  document.body.appendChild(box);
  const v = box.querySelector('video'), err = box.querySelector('.pv-err');
  const isMkv = /\.(mkv|ts|m2ts|mts)([?#]|$)/i.test(url);
  v.addEventListener('error', () => { err.hidden = false; err.textContent = isMkv ? 'La copia para la web todavía se está preparando (tarda unos minutos después de subirlo). En la tele ya se ve.' : 'No se pudo cargar este video.'; });
  const addSubs = () => { if (subs) lvLoadSubs(subs).then(cues => { if (!v.isConnected || !cues.length) return; const tr = v.addTextTrack('subtitles', 'Español', 'es'); tr.mode = 'showing'; cues.forEach(c => { try { tr.addCue(new VTTCue(c.s, c.e, c.text)); } catch(_){} }); }); };
  if (/\.(ts|m2ts|mts)([?#]|$)/i.test(url)) setTsSource(v, url);           // TS: usa su copia web si ya está
  else if (/\.mkv([?#]|$)/i.test(url)) fetch(webAlt(url), { method: 'HEAD' }).then(r => r.ok, () => false).then(ok => { if (v.isConnected) v.src = ok ? webAlt(url) : url; });
  else v.src = url;
  addSubs();
  box.addEventListener('click', e => { if (e.target === box || e.target.closest('[data-pv-close]')) pvClose(); });
  box.querySelector('[data-pv-close]').focus();
}
document.addEventListener('keydown', e => { if (e.key === 'Escape' && document.querySelector('.pv-pop')) pvClose(); });
/* --- subir el tráiler (MKV, MP4, WebM o MOV) a Cloudflare R2 --- */
app.addEventListener('click', async e => {
  const up = e.target.closest('[data-trupload]'); if (!up || !S.editing) return;
  e.preventDefault();
  const file = await pickFile('video/x-matroska,video/mp4,video/webm,video/quicktime,.mkv,.mp4,.webm,.mov,.m4v'); if (!file) return;
  const ext = (file.name.match(/\.(mkv|mp4|webm|mov|m4v)$/i)?.[1] || '').toLowerCase();
  if (!ext){ toast('Elegí un archivo MKV, MP4, WebM o MOV.', true); return; }
  const type = { mkv: 'video/x-matroska', webm: 'video/webm', mov: 'video/quicktime' }[ext] || 'video/mp4';
  const label = up.textContent; up.disabled = true; up.textContent = 'Subiendo… 0%';
  try {
    const url = await r2Put(file, ext, type, p => { up.textContent = 'Subiendo… ' + p + '%'; });
    S.editing.trailer = url; markDirty(); rerenderPanel();
    toast(ext === 'mkv' ? 'Tráiler subido. Tocá Guardar. La copia para la web se prepara sola en unos minutos.' : 'Tráiler subido. Tocá Guardar para publicarlo.');
  } catch(err){ toast(err.message || 'No se pudo subir el tráiler', true); up.disabled = false; up.textContent = label; }
});
app.addEventListener('click', async e => {
  const up = e.target.closest('[data-trsubup]'); if (!up || !S.editing) return;
  e.preventDefault();
  const file = await pickFile('.vtt,.srt,text/vtt'); if (!file) return;
  const ext = (file.name.match(/\.(vtt|srt)$/i)?.[1] || '').toLowerCase();
  if (!ext){ toast('Elegí un archivo .vtt o .srt.', true); return; }
  up.disabled = true; up.textContent = 'Subiendo…';
  try { S.editing.trailerSubs = await r2Put(file, ext, ext === 'vtt' ? 'text/vtt' : 'application/x-subrip'); markDirty(); rerenderPanel(); toast('Subtítulos subidos. Tocá Guardar.'); }
  catch(err){ toast(err.message || 'No se pudieron subir los subtítulos', true); up.disabled = false; up.textContent = 'Subir archivo'; }
});
/* --- Miniaturas desde Apple TV --- */
document.addEventListener('input', e => { if (e.target.id === 'atv-url' && S.atv) S.atv.url = e.target.value; });
document.addEventListener('change', e => {
  const w = e.target.closest && e.target.closest('[data-atv-what]');
  if (w && S.atv){ S.atv.what = { thumb:1, title:1, desc:1, dur:1, ...(S.atv.what||{}), [w.dataset.atvWhat]: w.checked ? 1 : 0 }; return; }
  if (e.target.matches && e.target.matches('[data-atv-en]') && S.atv){ S.atv.en = e.target.checked; S.atv.data = null; S.atv.status = e.target.checked ? 'Tocá Buscar para traer los textos en inglés.' : ''; rerenderPanel(); return; }
  const c = e.target.closest && e.target.closest('[data-atv-pick]'); if (!c || !S.atv) return;
  const n = +c.dataset.atvPick, sel = new Set(S.atv.sel || []); c.checked ? sel.add(n) : sel.delete(n); S.atv.sel = [...sel];
  const go = document.querySelector('[data-atv-go]'); if (go) go.disabled = !sel.size;
});
// Pegás el enlace de la serie en tv.apple.com, elegís las temporadas y trae la miniatura de cada capítulo.
function renderAtvBox(E){
  const A = S.atv || {}, d = A.data;
  return `<div class="fs tmdb"><h3>Importar de Apple TV <small>pegá el enlace de la serie y elegí qué traer</small></h3>
    <form class="toolbar" id="atvForm"><input class="input" id="atv-url" style="max-width:560px" placeholder="https://tv.apple.com/…/show/…" value="${esc(A.url||'')}" autocomplete="off" ${A.busy?'disabled':''}>
      <label class="check"><input type="checkbox" data-atv-en ${A.en?'checked':''} ${A.busy?'disabled':''}> En inglés</label>
      <button class="btn btn-primary" type="submit" ${A.busy?'disabled':''}>${d ? 'Buscar otra vez' : 'Buscar'}</button></form>
    ${A.status ? `<p class="hint" style="margin:0">${esc(A.status)}</p>` : ''}
    ${d ? `<div><strong>${esc(d.title || 'Serie encontrada')}</strong></div>
      <div class="toolbar" style="flex-wrap:wrap">${d.seasons.map(s => {
        const mine = (E.seasons||[]).find(x => +x.number === s.number);
        return `<label class="check" style="border:1px solid var(--line-2);border-radius:8px;padding:8px 12px"><input type="checkbox" data-atv-pick="${s.number}" ${A.sel?.includes(s.number)?'checked':''} ${A.busy?'disabled':''}> Temporada ${s.number} <small style="color:var(--muted)">${s.episodes.length} ep.${mine ? '' : ' · se crea'}</small></label>`; }).join('')}</div>
      <div class="toolbar" style="flex-wrap:wrap">${[['thumb','Miniaturas'],['title','Nombres'],['desc','Descripciones'],['dur','Duración']].map(([k,l]) => `<label class="check"><input type="checkbox" data-atv-what="${k}" ${(A.what||{thumb:1,title:1,desc:1,dur:1})[k]?'checked':''} ${A.busy?'disabled':''}> ${l}</label>`).join('')}</div>
      ${A.en ? '<span class="hint">En inglés: los nombres y las descripciones van a la versión en inglés (no tocan los de español).</span>' : ''}
      <div class="toolbar"><button class="btn btn-primary" data-atv-go ${A.busy || !(A.sel||[]).length ? 'disabled' : ''}>${A.busy ? 'Importando…' : 'Importar'}</button><button class="btn btn-line" data-atv-close ${A.busy?'disabled':''}>Cerrar</button></div>
      <span class="hint">Solo se cambia lo que marques en los capítulos que ya tenés; si falta un capítulo o una temporada, se crea completo. Las miniaturas se copian a tu Storage (1280 × 720). Los textos vienen en el idioma del país del enlace (con /ar/ salen en español). Después tocá Guardar.</span>` : ''}
  </div>`;
}
async function atvSearch(){
  const A = S.atv; const url = (document.getElementById('atv-url')?.value || A.url || '').trim(); A.url = url;
  if (!url){ A.status = 'Pegá el enlace de la serie.'; rerenderPanel(); return; }
  A.busy = true; A.status = 'Leyendo Apple TV…'; A.data = null; rerenderPanel();
  try {
    const r = await fetch('/api/appletv?url=' + encodeURIComponent(url) + (A.en ? '&lang=en' : ''));
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(j.error || 'No se pudo leer Apple TV.');
    A.data = j; A.status = '';
    const have = (S.editing.seasons||[]).map(x => +x.number);
    A.sel = [ (j.seasons.find(s => have.includes(s.number)) || j.seasons[0]).number ];
  } catch(err){ A.status = err.message || 'No se pudo leer Apple TV.'; }
  A.busy = false; rerenderPanel();
}
async function atvImport(){
  const A = S.atv, E = S.editing; if (!A?.data || !(A.sel||[]).length) return;
  A.busy = true; rerenderPanel();
  try {
    let done = 0, total = 0, failed = 0, created = 0;
    const W = { thumb:1, title:1, desc:1, dur:1, ...(A.what||{}) };
    if (!W.thumb && !W.title && !W.desc && !W.dur){ A.status = 'Marcá al menos una cosa para importar.'; A.busy = false; rerenderPanel(); return; }
    const jobs = [];
    for (const n of [...A.sel].sort((a,b) => a-b)){
      const as = A.data.seasons.find(x => x.number === n); if (!as) continue;
      let season = (E.seasons ||= []).find(x => +x.number === n);
      if (!season){ season = { id: uid('s'), number: n, title: '', extras: [], episodes: [] }; E.seasons.push(season); E.seasons.sort((a,b) => a.number - b.number); }
      for (const ae of as.episodes){
        let ep = (season.episodes ||= []).find(x => +x.number === ae.number);
        if (!ep){ ep = { id: uid('e'), number: ae.number, title: A.en ? '' : ae.title, description: A.en ? '' : ae.description, duration: ae.duration, thumb: '', url: '' }; if (A.en){ ep.title_en = ae.title; ep.description_en = ae.description; } season.episodes.push(ep); created++; }
        else {
          const tk = A.en ? 'title_en' : 'title', dk = A.en ? 'description_en' : 'description';
          if (W.title && ae.title) ep[tk] = ae.title;
          if (W.desc && ae.description) ep[dk] = ae.description;
          if (W.dur && ae.duration) ep.duration = ae.duration;
        }
        if (ae.thumb && (W.thumb || ep.thumb === '')){ jobs.push({ ep, src: ae.thumb }); total++; }
      }
      season.episodes.sort((a,b) => a.number - b.number);
    }
    const run = async () => {
      while (jobs.length){
        const j = jobs.shift();
        try {
          const r = await fetch(j.src, { mode:'cors' }); if (!r.ok) throw 0;
          const b = await r.blob(); if (!/^image\//.test(b.type)) throw 0;
          j.ep.thumb = await uploadImage(new File([b], 'thumb', { type: b.type }), 'thumb');
        } catch(_){ j.ep.thumb = j.src; failed++; }   // si no se puede copiar, queda el enlace de Apple
        A.status = `Importando miniaturas… ${++done} de ${total}`;
        const el = document.querySelector('#atvForm + .hint'); if (el) el.textContent = A.status;
      }
    };
    await Promise.all([run(), run(), run()]);
    markDirty();
    A.status = `Listo: importado de Apple TV (${total} miniaturas${created ? `, ${created} capítulos nuevos` : ''})${failed ? `. ${failed} ${failed===1?"quedó":"quedaron"} con el enlace de Apple` : ''}. Revisá y tocá Guardar.`;
    toast('Importado de Apple TV. Tocá Guardar para publicarlo.');
  } catch(err){ A.status = err.message || 'No se pudo importar.'; }
  A.busy = false; rerenderPanel();
}
/* ---------- importar de Apple TV: busca por nombre (o con el enlace) y trae la ficha completa ----------
   Se elige cada imagen antes de traerla y se copian a tu almacenamiento. Lo que ya tenés cargado no se pisa salvo que lo marques. */
const AP_IMG = [['poster','Póster','poster','poster'],['logo','Logo','logo','logo'],['backdrop','Fondo','backdrop','backdrop'],['wide','Miniatura','thumbWide','thumb']];   // [en Apple, nombre, campo, medida]
const AP_GEN = { 'Telerrealidad':'Reality', 'Reality TV':'Reality', 'Documentales':'Documental', 'Comedias':'Comedia', 'Infantiles y familiares':'Familia', 'Niños y familia':'Familia' };
const apId = u => (/tv\.apple\.com\/[^\s]*\/(show|movie)\/(?:[^\s]*\/)?(umc\.cmc\.[a-z0-9]+)/i.exec(u) || []).slice(1);
const apShowId = u => /tv\.apple\.com/i.test(u) ? (/[?&]showId=(umc\.cmc\.[a-z0-9]+)/i.exec(u) || [])[1] : '';
const apMine = (E, c) => (E.cast || []).find(x => String(x.name || '').trim().toLowerCase() === c.name.toLowerCase());
async function apFetch(qs){
  const r = await fetch('/api/appletv?' + new URLSearchParams(qs)), j = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(j.error || 'No se pudo leer Apple TV. Probá de nuevo en un rato.');
  return j;
}
function apOpen(){
  const E = S.editing; S.ap = { q: E.title || '', results: [], status: '', pick: null }; rerenderPanel();
  setTimeout(() => { const i = document.getElementById('ap-q'); i?.focus(); if (i && i.value.trim()) apSearch(i.value.trim()); }, 80);
}
async function apSearch(q){
  const A = S.ap, E = S.editing; if (!A || !E) return; const type = E.type === 'serie' ? 'show' : 'movie';
  const [lt, lid] = apId(q), sid = apShowId(q); A.q = q; A.results = []; A.pick = null;
  if (/tv\.apple\.com/i.test(q)){
    const id = sid || lid, t = sid ? 'show' : lt;
    if (!id){ A.status = 'No reconozco ese enlace: tiene que ser el de una serie o una película de tv.apple.com.'; rerenderPanel(); return; }
    if (t !== type){ A.status = t === 'movie' ? 'Ese enlace es de una película y estás cargando una serie.' : 'Ese enlace es de una serie y estás cargando una película.'; rerenderPanel(); return; }
    return apPick(id);
  }
  A.status = 'Buscando en Apple TV…'; const run = A.run = Symbol(); rerenderPanel();
  try { const j = await apFetch({ q, type }); if (S.ap !== A || A.run !== run) return; A.results = j.results || []; A.status = A.results.length ? 'Tocá el resultado correcto' : 'No encontré nada con ese nombre. Probá con el título en inglés o pegá el enlace.'; }
  catch(err){ if (S.ap !== A || A.run !== run) return; A.status = err.message; }
  rerenderPanel();
}
async function apPick(id){
  const A = S.ap, E = S.editing; if (!A || !E) return; A.status = 'Trayendo la ficha…'; const run = A.run = Symbol(); rerenderPanel();
  try {
    const p = await apFetch({ id, type: E.type === 'serie' ? 'show' : 'movie' }); if (S.ap !== A || A.run !== run) return;
    A.pick = p; A.status = '';
    // arranca eligiendo solo lo que falta: lo que ya cargaste queda como está
    A.img = {}; for (const [k,, f] of AP_IMG) A.img[k] = E[f] || !p.images[k].length ? -1 : 0;
    A.what = { text: !E.description };
    A.cast = p.cast.map((c, i) => i).filter(i => { const m = apMine(E, p.cast[i]); return !m || (!m.photo && p.cast[i].photo); });
    const have = (E.seasons || []).filter(s => (s.episodes || []).length).map(s => +s.number);
    A.sel = p.seasons.map(s => s.number).filter(n => n > 0 && (!have.length || !have.includes(n)));
  } catch(err){ if (S.ap !== A || A.run !== run) return; A.status = err.message; }
  rerenderPanel();
}
function apPane(){
  const A = S.ap, E = S.editing, isS = E.type === 'serie', p = A.pick;
  const top = `<div class="cq-top"><span class="cq-chip">Importar de Apple TV</span>${A.busy ? '' : '<button type="button" class="cq-x" data-ap-close aria-label="Cerrar">✕</button>'}</div>`;
  if (!p) return `<div class="cq-box cq-wide">${top}
    <form class="cq-search" data-ap-form><input class="input" id="ap-q" value="${esc(A.q || '')}" placeholder="Nombre de la ${isS ? 'serie' : 'película'} o enlace de tv.apple.com" autocomplete="off"><button class="btn-new" type="submit">Buscar</button></form>
    <div class="cq-status" role="status">${esc(A.status || '')}</div>
    <div class="cq-results">${A.results.map(r => `<button type="button" class="cq-res" data-ap-pick="${esc(r.id)}"><span class="cq-rp" ${r.poster ? `style="background-image:url('${esc(r.poster)}')"` : ''}></span><strong>${esc(r.title)}</strong><small>${esc(r.year)}</small></button>`).join('')}</div>
    <div class="cq-foot"><span class="spacer"></span><button type="button" class="btn btn-line" data-ap-close>${S.quick ? 'Volver' : 'Cerrar'}</button></div></div>`;
  const dis = A.busy ? 'disabled' : '', chk = (k, l) => `<label class="check"><input type="checkbox" data-ap-what="${k}" ${A.what[k] ? 'checked' : ''} ${dis}> ${l}</label>`;
  const strip = ([k, label,, ]) => { const L = p.images[k], f = AP_IMG.find(x => x[0] === k)[2]; if (!L.length) return `<div class="ap-row"><b>${label}</b><span class="hint">Apple no tiene para este título.</span></div>`;
    const keep = `<button type="button" class="ap-im ap-${k} ap-no" data-ap-img="${k}:-1" aria-pressed="${A.img[k] === -1}" ${dis}>${E[f] ? `<img src="${esc(E[f])}" alt=""><i>La que tenés</i>` : '<i>Ninguna</i>'}</button>`;
    return `<div class="ap-row"><b>${label}</b><div class="ap-ims">${keep}${L.map((x, i) => `<button type="button" class="ap-im ap-${k}" data-ap-img="${k}:${i}" aria-pressed="${A.img[k] === i}" aria-label="${label} ${i + 1}" ${dis}><img src="${esc(x.mini)}" alt=""></button>`).join('')}</div></div>`; };
  const n = AP_IMG.filter(([k]) => A.img[k] >= 0).length + (A.what.text ? 1 : 0) + A.cast.length + (isS ? A.sel.length : 0);
  const old = num => (E.seasons || []).some(s => +s.number === num && (s.episodes || []).length);
  return `<div class="cq-box cq-wide ap-box">${top}
    <div class="ap-scroll"><div class="cq-pinfo"><h3>${esc(p.title)}</h3><div class="cq-meta">${esc([isS ? 'Serie' : 'Película', p.year, mapRating(p.rating) || p.rating, p.genres.join(', ')].filter(Boolean).join(' · '))}</div><p>${esc(p.description || 'Sin descripción en Apple TV.')}</p></div>
      ${AP_IMG.map(strip).join('')}
      <div class="ap-row"><b>Datos</b><div class="ap-chk">${chk('text', 'Título, descripción, año y géneros (español e inglés)')}</div></div>
      <div class="ap-row"><b>Reparto</b>${p.cast.length ? `<div class="ap-ims">${p.cast.map((c, i) => `<button type="button" class="ap-p" data-ap-cast="${i}" aria-pressed="${A.cast.includes(i)}" ${dis}><span ${c.photo ? `style="background-image:url('${esc(c.photo)}')"` : ''}>${c.photo ? '' : esc(c.name[0] || '?')}</span><strong>${esc(c.name)}</strong><small>${apMine(E, c) ? 'ya está' : esc(c.role)}</small></button>`).join('')}</div>` : '<span class="hint">Apple no tiene el reparto de este título.</span>'}</div>
      ${isS && p.seasons.length ? `<div class="cq-seas"><div class="cq-sh"><strong>Temporadas a importar</strong><span><button type="button" data-ap-all ${dis}>Todas</button> · <button type="button" data-ap-none ${dis}>Ninguna</button></span></div><div class="cq-sc">${p.seasons.map(s => `<button type="button" class="cq-s" data-ap-season="${s.number}" aria-pressed="${A.sel.includes(s.number)}" ${dis}>${s.number === 0 ? 'Especiales' : 'T' + s.number}<small>${s.episodes.length} ep.${old(s.number) ? ' · ya la tenés' : ''}</small></button>`).join('')}</div>
        <span class="hint">En las temporadas que ya tenés se actualizan nombres, descripciones, duración y miniaturas. Los enlaces para ver no se tocan.</span></div>` : ''}</div>
    <div class="cq-status" id="ap-st" role="status">${esc(A.status || '')}</div>
    <div class="cq-foot">${A.busy ? '' : '<button type="button" class="cq-link" data-ap-back>← Elegir otra</button>'}<span class="spacer"></span><button type="button" class="btn-new" data-ap-go ${A.busy || !n ? 'disabled' : ''}>${A.busy ? 'Importando…' : 'Importar'}</button></div></div>`;
}
const apOverlay = () => `<div class="cat-picker"><button class="cat-picker-scrim ap-scrim" data-ap-close aria-label="Cerrar" tabindex="-1"></button>${apPane()}</div>`;
async function apImport(){
  const A = S.ap, E = S.editing, p = A?.pick; if (!p || A.busy) return;
  A.busy = true; A.status = 'Importando…'; rerenderPanel();
  const isS = E.type === 'serie', jobs = []; let done = 0, failed = 0;
  // primero se copian las imágenes; la ficha se toca recién cuando están todas
  const add = (src, kind, set) => { if (src) jobs.push({ src, kind, set }); };
  for (const [k,, f, kind] of AP_IMG){ const x = p.images[k][A.img[k]]; if (x) add(x.url, kind, v => { E[f] = v; }); }
  const cast = A.cast.slice().sort((a, b) => a - b).map(i => ({ ...p.cast[i], src: p.cast[i].photo, photo: '' }));
  cast.forEach(c => add(c.src, 'face', v => { c.photo = v; }));
  const eps = []; if (isS) for (const s of p.seasons.filter(s => A.sel.includes(s.number))) for (const e of s.episodes){ const o = { s: s.number, e, thumb: '' }; eps.push(o); add(e.thumb, 'thumb', v => { o.thumb = v; }); }
  const total = jobs.length, res = [];
  const run = async () => { while (jobs.length){ const j = jobs.shift(); let v = j.src;
    try { const r = await fetch(j.src, { mode: 'cors' }); if (!r.ok) throw 0; const b = await r.blob(); if (!/^image\//.test(b.type)) throw 0; v = await uploadImage(new File([b], 'img', { type: b.type }), j.kind); }
    catch(_){ failed++; }   // si no se puede copiar, queda el enlace de Apple
    res.push([j, v]); A.status = `Copiando imágenes… ${++done} de ${total}`; const el = document.getElementById('ap-st'); if (el) el.textContent = A.status; } };
  await Promise.all([run(), run(), run(), run()]);
  if (S.editing !== E) return;
  res.forEach(([j, v]) => j.set(v));
  if (A.what.text){
    if (p.title) E.title = p.title; if (p.description) E.description = p.description; if (p.tagline) E.tagline = p.tagline; if (p.year) E.year = p.year;
    if (p.title_en) E.title_en = p.title_en; if (p.description_en) E.description_en = p.description_en; if (p.tagline_en) E.tagline_en = p.tagline_en;
    const g = [...new Set(p.genres.map(x => AP_GEN[x] || x))]; if (g.length) E.genres = g;
    const r = mapRating(p.rating); if (r) E.rating = r; if (!isS && p.duration) E.duration = fmtRuntime(p.duration);
    if (p.director) E.director = p.director;
  }
  for (const c of cast){ const m = apMine(E, c); if (!m) (E.cast ||= []).push({ name: c.name, role: c.role, photo: c.photo }); else { if (c.photo) m.photo = c.photo; if (!m.role && c.role) m.role = c.role; } }
  if (eps.length){
    E.seasons = (E.seasons || []).filter(s => (s.episodes || []).length || (s.extras || []).length || s.title || A.sel.includes(+s.number));
    for (const o of eps){
      let s = E.seasons.find(x => +x.number === o.s); if (!s) E.seasons.push(s = { id: uid('s'), number: o.s, title: '', extras: [], episodes: [] });
      let ep = (s.episodes ||= []).find(x => +x.number === o.e.number); if (!ep) s.episodes.push(ep = { id: uid('e'), number: o.e.number, title: '', description: '', duration: '', thumb: '', url: '' });
      for (const k of ['title', 'description', 'title_en', 'description_en', 'duration']) if (o.e[k]) ep[k] = o.e[k];
      if (o.thumb) ep.thumb = o.thumb;
    }
    E.seasons.sort((a, b) => a.number - b.number); E.seasons.forEach(s => s.episodes?.sort((a, b) => a.number - b.number));
  }
  markDirty(); S.ap = null; S.quick = false; S.catalogPicker = false; S.editorTab = 'info';
  rerenderPanel(true); window.scrollTo(0, 0);
  const same = A.what.text && p.description && p.description === p.description_en;
  toast(`Importado de Apple TV${failed ? ` (${failed} ${failed === 1 ? 'imagen quedó' : 'imágenes quedaron'} con el enlace de Apple)` : ''}. ${same ? 'La descripción vino en inglés: revisala. ' : ''}Tocá Guardar.`);
}
document.addEventListener('change', e => { const w = e.target.closest?.('[data-ap-what]'); if (w && S.ap){ S.ap.what[w.dataset.apWhat] = w.checked; rerenderPanel(); } });
function apClick(d){
  const A = S.ap;
  if (d.apOpen !== undefined){ apOpen(); return true; }
  if (!A) return false;
  if (d.apClose !== undefined){ if (!A.busy){ S.ap = null; rerenderPanel(); } return true; }
  if (d.apPick){ apPick(d.apPick); return true; }
  if (d.apBack !== undefined){ A.pick = null; A.status = A.results.length ? 'Tocá el resultado correcto' : ''; rerenderPanel(); return true; }
  if (d.apImg){ const [k, i] = d.apImg.split(':'); A.img[k] = +i; rerenderPanel(); return true; }
  if (d.apCast !== undefined){ const n = +d.apCast; A.cast = A.cast.includes(n) ? A.cast.filter(x => x !== n) : [...A.cast, n]; rerenderPanel(); return true; }
  if (d.apSeason !== undefined){ const n = +d.apSeason; A.sel = A.sel.includes(n) ? A.sel.filter(x => x !== n) : [...A.sel, n]; rerenderPanel(); return true; }
  if (d.apAll !== undefined){ A.sel = A.pick.seasons.map(s => s.number); rerenderPanel(); return true; }
  if (d.apNone !== undefined){ A.sel = []; rerenderPanel(); return true; }
  if (d.apGo !== undefined){ apImport(); return true; }
  return false;
}
/* ---------- versión en inglés de la ficha (la ve quien elige English en su cuenta) ---------- */
function enBox(E){
  const B = S.enBox || {};
  return `<div class="span2 ed2-en">
    <div class="ed2-en-h"><b>En inglés</b><small>Lo ven quienes eligen English en su cuenta. Si un campo queda vacío, se muestra en español.</small><span class="ed2-sp"></span>
      <button type="button" class="btn btn-line btn-sm" data-en-fill ${B.busy?'disabled':''}>${B.busy === 'tr' ? 'Traduciendo…' : 'Traducir lo que falta'}</button></div>
    <div class="fgrid">
      <label class="field"><span>Título en inglés</span><input class="input" id="f-title-en" data-k="title_en" value="${esc(E.title_en||'')}" placeholder="${esc(E.title||'')}"></label>
      <label class="field"><span>Frase corta en inglés</span><input class="input" id="f-tagline-en" data-k="tagline_en" value="${esc(E.tagline_en||'')}"></label>
      <label class="field span2"><span>Descripción en inglés</span><textarea class="textarea" id="f-desc-en" data-k="description_en">${esc(E.description_en||'')}</textarea></label>
    </div>
    <form class="toolbar" id="enAtvForm"><input class="input" id="en-atv-url" style="max-width:460px" placeholder="Enlace de Apple TV (tv.apple.com/…) para traer el título y la descripción en inglés" value="${esc(B.url||'')}" autocomplete="off" ${B.busy?'disabled':''}>
      <button class="btn btn-line btn-sm" type="submit" ${B.busy?'disabled':''}>${B.busy === 'atv' ? 'Buscando…' : 'Traer de Apple TV'}</button></form>
    ${B.status ? `<span class="hint">${esc(B.status)}</span>` : ''}
  </div>`;
}
/** Lista de textos en español que todavía no tienen su versión en inglés: [objeto, campo]. */
function enMissing(t){
  const out = [];
  const add = (o, k) => { const v = (o[k] || '').trim(); if (v && !(o[k + '_en'] || '').trim()) out.push([o, k]); };
  add(t, 'tagline'); add(t, 'description');
  if (/[áéíóúñ¿¡]|\b(el|la|los|las|de|del|en|y|con|para|una?)\b/i.test(t.title || '')) add(t, 'title');
  for (const x of t.extras || []){ add(x, 'title'); add(x, 'description'); }
  for (const s of t.seasons || []){
    add(s, 'title');
    for (const e of s.episodes || []){ add(e, 'title'); add(e, 'description'); }
    for (const x of s.extras || []){ add(x, 'title'); add(x, 'description'); }
  }
  return out;
}
async function enTranslate(texts){
  const { data: { session } } = await S.sb.auth.getSession();
  const r = await fetch('/api/translate', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + (session?.access_token || '') }, body: JSON.stringify({ texts }) });
  const j = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(j.error || 'No se pudo traducir.');
  return j.texts || [];
}
/** Completa en el objeto los campos _en que faltan (traducción automática). Devuelve cuántos completó. */
async function enFill(t){
  const miss = enMissing(t); if (!miss.length) return 0;
  let n = 0;
  for (let i = 0; i < miss.length; i += 300){
    const part = miss.slice(i, i + 300);
    const got = await enTranslate(part.map(([o, k]) => o[k]));
    part.forEach(([o, k], j) => { const v = (got[j] || '').trim(); if (v && v !== o[k].trim()){ o[k + '_en'] = v; n++; } else if (v && k !== 'title'){ o[k + '_en'] = v; n++; } });
  }
  return n;
}
async function enFillEditing(){
  const E = S.editing; if (!E) return;
  S.enBox = { ...(S.enBox||{}), busy: 'tr', status: '' }; rerenderPanel();
  try { const n = await enFill(E); if (n) markDirty(); S.enBox.status = n ? `Listo: ${n} ${n === 1 ? 'texto traducido' : 'textos traducidos'}. Revisá y tocá Guardar.` : 'Ya está todo en inglés.'; }
  catch(err){ S.enBox.status = err.message || 'No se pudo traducir.'; }
  S.enBox.busy = false; rerenderPanel();
}
async function enAtvEditing(){
  const E = S.editing; if (!E) return;
  const url = (document.getElementById('en-atv-url')?.value || '').trim();
  S.enBox = { ...(S.enBox||{}), url, busy: 'atv', status: '' }; rerenderPanel();
  try {
    const r = await fetch('/api/appletv?lang=en&url=' + encodeURIComponent(url));
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(j.error || 'No se pudo leer Apple TV.');
    if (j.title) E.title_en = j.title;
    if (j.description) E.description_en = j.description;
    let eps = 0;
    for (const as of j.seasons || []){
      const season = (E.seasons || []).find(x => +x.number === as.number); if (!season) continue;
      for (const ae of as.episodes){ const ep = (season.episodes || []).find(x => +x.number === ae.number); if (!ep) continue; if (ae.title) ep.title_en = ae.title; if (ae.description) ep.description_en = ae.description; eps++; }
    }
    markDirty();
    S.enBox.status = `Listo: título y descripción de Apple TV${eps ? ` y ${eps} capítulos` : ''} en inglés. Revisá y tocá Guardar.`;
  } catch(err){ S.enBox.status = err.message || 'No se pudo leer Apple TV.'; }
  S.enBox.busy = false; rerenderPanel();
}
/** Catálogo entero: traduce lo que falta en cada título y lo guarda. */
async function enFillAll(btn){
  if (!confirm('¿Traducir al inglés todo lo que falta en el catálogo? Se guarda solo en cada título (no toca los textos en español).')) return;
  const list = S.titles.filter(t => enMissing(t).length);
  if (!list.length){ toast('Ya está todo en inglés.'); return; }
  let done = 0, fail = 0;
  for (const t0 of list){
    if (btn) btn.textContent = `Traduciendo… ${done + fail + 1} de ${list.length}`;
    try { const t = clone(t0); if (await enFill(t)){ t.updatedAt = Date.now(); await S.db.doc('titles/' + t.id).set(t); } done++; }
    catch(_){ fail++; }
  }
  if (btn) btn.textContent = 'Traducir todo al inglés';
  toast(`Listo: ${done} títulos en inglés${fail ? ` (${fail} no se pudieron)` : ''}.`, !!fail);
}
function edEpForm(si, ei, e){
  const eSoon = episodeSoon(e);
  return `<div class="ep-ed ${eSoon?'ep-ed-soon':''}">
    <div class="field">${slot('thumb',`seasons.${si}.episodes.${ei}.thumb`,e.thumb,'r169','Miniatura del capítulo')}<span class="hint">Miniatura del capítulo · 1280 × 720 px</span></div>
    <div class="fgrid ed2-epg">
      <label class="field"><span>Nº</span><input class="input" id="e-n-${si}-${ei}" data-ep="${si}.${ei}" data-f="number" value="${esc(e.number)}" inputmode="numeric"></label>
      <label class="field"><span>Duración</span><input class="input" id="e-d-${si}-${ei}" data-ep="${si}.${ei}" data-f="duration" value="${esc(e.duration)}" placeholder="45 min"></label>
      <label class="field span2"><span>Título del capítulo</span><input class="input" id="e-t-${si}-${ei}" data-ep="${si}.${ei}" data-f="title" value="${esc(e.title)}"></label>
    </div>
    <label class="field"><span>Sinopsis</span><textarea class="textarea" style="min-height:80px" id="e-s-${si}-${ei}" data-ep="${si}.${ei}" data-f="description">${esc(e.description)}</textarea></label>
    <div class="fgrid ed2-en-ep"><label class="field span2"><span>Título en inglés</span><input class="input" id="e-te-${si}-${ei}" data-ep="${si}.${ei}" data-f="title_en" value="${esc(e.title_en||'')}" placeholder="Vacío = se muestra en español"></label></div>
    <label class="field"><span>Sinopsis en inglés</span><textarea class="textarea" style="min-height:60px" id="e-se-${si}-${ei}" data-ep="${si}.${ei}" data-f="description_en" placeholder="Vacío = se muestra en español">${esc(e.description_en||'')}</textarea></label>
    <label class="field"><span>Video</span><span class="tr-row"><input class="input" id="e-u-${si}-${ei}" data-ep="${si}.${ei}" data-f="url" value="${esc(e.url)}" placeholder="Enlace o código de inserción (embed) del video" aria-label="Enlace del capítulo"><button type="button" class="btn btn-line btn-sm" data-fup="ep:${si}.${ei}:url">Subir video</button></span></label>
    <label class="field"><span>Subtítulos en español (.vtt)</span><span class="tr-row"><input class="input" id="e-v-${si}-${ei}" data-ep="${si}.${ei}" data-f="subs" value="${esc(e.subs)}" placeholder="Enlace al archivo .vtt (opcional)"><button type="button" class="btn btn-line btn-sm" data-fup="ep:${si}.${ei}:subs">Subir .vtt/.srt</button></span></label>
    <label class="field"><span>Subtítulos en inglés (.vtt)</span><span class="tr-row"><input class="input" id="e-ve-${si}-${ei}" data-ep="${si}.${ei}" data-f="subsEn" value="${esc(e.subsEn||'')}" placeholder="Enlace al archivo .vtt (opcional)"><button type="button" class="btn btn-line btn-sm" data-fup="ep:${si}.${ei}:subsEn">Subir .vtt/.srt</button></span></label>
    <label class="field"><span>Enlace para la TV (4K, opcional)</span><span class="tr-row"><input class="input" id="e-t4-${si}-${ei}" data-ep="${si}.${ei}" data-f="urlTv" value="${esc(e.urlTv)}" placeholder="Vacío = usa el video de arriba"></span></label>
    ${skipsEd(e.skips, `e.${si}.${ei}`)}
    <div class="ed2-dfoot"><button class="pill-toggle btn-sm ${eSoon?'on':''}" data-ep-soon="${si}.${ei}" aria-pressed="${eSoon}">Próximamente</button><span class="ed2-sp"></span>
      <button class="btn btn-danger btn-sm" data-ep-x="${si}.${ei}">Quitar capítulo</button><button class="btn btn-primary btn-sm" data-ep-close>Listo</button></div>
  </div>`;
}
function edExForm(si, xi, x){
  return `<div class="ep-ed ep-ed-x">
    <div class="field">${slot('thumb', si < 0 ? `extras.${xi}.thumb` : `seasons.${si}.extras.${xi}.thumb`,x.thumb,'r169','Miniatura')}<span class="hint">1280 × 720 px</span></div>
    <div class="fgrid ed2-epg">
      <label class="field span2"><span>Título del extra</span><input class="input" id="x-t-${si}-${xi}" data-ex="${si}.${xi}" data-f="title" value="${esc(x.title)}" placeholder="Detrás de cámaras"></label>
      <label class="field"><span>Duración</span><input class="input" id="x-d-${si}-${xi}" data-ex="${si}.${xi}" data-f="duration" value="${esc(x.duration)}" placeholder="12 min"></label>
    </div>
    <label class="field"><span>Descripción</span><textarea class="textarea" style="min-height:70px" id="x-s-${si}-${xi}" data-ex="${si}.${xi}" data-f="description">${esc(x.description)}</textarea></label>
    <label class="field"><span>Título en inglés</span><input class="input" id="x-te-${si}-${xi}" data-ex="${si}.${xi}" data-f="title_en" value="${esc(x.title_en||'')}" placeholder="Vacío = se muestra en español"></label>
    <label class="field"><span>Descripción en inglés</span><textarea class="textarea" style="min-height:60px" id="x-se-${si}-${xi}" data-ex="${si}.${xi}" data-f="description_en" placeholder="Vacío = se muestra en español">${esc(x.description_en||'')}</textarea></label>
    <label class="field"><span>Video</span><span class="tr-row"><input class="input" id="x-u-${si}-${xi}" data-ex="${si}.${xi}" data-f="url" value="${esc(x.url)}" placeholder="Enlace del video del extra" aria-label="Enlace del extra"><button type="button" class="btn btn-line btn-sm" data-fup="ex:${si}.${xi}:url">Subir video</button></span></label>
    <label class="field"><span>Subtítulos en español (.vtt)</span><span class="tr-row"><input class="input" id="x-v-${si}-${xi}" data-ex="${si}.${xi}" data-f="subs" value="${esc(x.subs)}" placeholder="Enlace al archivo .vtt (opcional)"><button type="button" class="btn btn-line btn-sm" data-fup="ex:${si}.${xi}:subs">Subir .vtt/.srt</button></span></label>
    <label class="field"><span>Subtítulos en inglés (.vtt)</span><span class="tr-row"><input class="input" id="x-ve-${si}-${xi}" data-ex="${si}.${xi}" data-f="subsEn" value="${esc(x.subsEn||'')}" placeholder="Enlace al archivo .vtt (opcional)"><button type="button" class="btn btn-line btn-sm" data-fup="ex:${si}.${xi}:subsEn">Subir .vtt/.srt</button></span></label>
    <label class="field"><span>Enlace para la TV (4K, opcional)</span><span class="tr-row"><input class="input" id="x-t4-${si}-${xi}" data-ex="${si}.${xi}" data-f="urlTv" value="${esc(x.urlTv)}" placeholder="Vacío = usa el video de arriba"></span></label>
    ${skipsEd(x.skips, `x.${si}.${xi}`)}
    <div class="ed2-dfoot">${xi > 0 ? `<button class="btn btn-line btn-sm" data-ex-up="${si}.${xi}">↑ Subir</button>` : '<span class="ex-feat">Destacado</span>'}<span class="ed2-sp"></span>
      <button class="btn btn-danger btn-sm" data-ex-x="${si}.${xi}">Quitar extra</button><button class="btn btn-primary btn-sm" data-ep-close>Listo</button></div>
  </div>`;
}
/** Panel al costado para editar un capítulo o un extra. */
function edDrawer(E){
  const k = S.edEp; if (!k) return '';
  const [kind, a, b] = k.split(':'); const si = +a, i = +b;
  if (E.type !== 'serie' && !(kind === 'x' && si < 0)) return '';
  const sea = si < 0 ? { number: 0, extras: E.extras || [] } : (E.seasons || [])[si];
  const it = sea && (kind === 'e' ? (sea.episodes || [])[i] : (sea.extras || [])[i]);
  if (!it){ S.edEp = null; return ''; }
  return `<button class="ed2-scrim" data-ep-close aria-label="Cerrar"></button><aside class="ed2-drawer" role="dialog" aria-label="Editar">
    <div class="ed2-dh"><b>${kind === 'e' ? `T${esc(sea.number)} · Capítulo ${esc(it.number || i + 1)}` : si < 0 ? 'Extra de la película' : `T${esc(sea.number)} · Extra`}</b><button class="iconbtn" data-ep-close aria-label="Cerrar">✕</button></div>
    ${kind === 'e' ? edEpForm(si, i, it) : edExForm(si, i, it)}</aside>`;
}
function renderMovieExtrasEd(E){
  const xs = E.extras || [];
  const badge = (ok, yes, no) => `<i class="${ok ? 'ok' : 'warn'}">${ok ? yes : no}</i>`;
  return `<div class="fs"><h3>Extras <small>${xs.length ? `${xs.length} ${xs.length === 1 ? 'extra' : 'extras'}` : 'Detrás de cámaras, escenas eliminadas, entrevistas… Aparecen en la ficha, aparte de la película.'}</small></h3>
    ${xs.length ? `<div class="ed2-eps">${xs.map((x, i) => `<button class="ed2-ep ${S.edEp === `x:-1:${i}` ? 'sel' : ''}" data-ep-open="x:-1:${i}">
      <span class="n">★</span><span class="th" ${x.thumb ? `style="background-image:url('${esc(x.thumb)}')"` : ''}>${x.thumb ? '' : 'Sin miniatura'}</span>
      <span class="x"><b>${esc(x.title || 'Extra sin título')}</b><small>${esc(x.duration || '')}</small></span>
      <span class="bd">${badge(!!(x.url || '').trim(), 'Video', 'Sin video')}${badge(!!(x.subs || x.subsEn || '').trim(), 'Subtítulos', 'Sin subtítulos')}</span>
      <span class="more">›</span></button>`).join('')}</div>` : ''}
    <div class="toolbar"><button class="btn btn-line btn-sm" data-ex-add="-1">+ Extra</button></div>
  </div>`;
}
function renderSeasonsEd(E){
  const n = E.seasons.length;
  if (S.edSeason == null || S.edSeason >= n) S.edSeason = Math.max(0, n - 1 < 0 ? 0 : Math.min(S.edSeason ?? 0, n - 1));
  const si = S.edSeason, s = E.seasons[si];
  const badge = (ok, yes, no) => `<i class="${ok ? 'ok' : 'warn'}">${ok ? yes : no}</i>`;
  const row = (it, i, kind) => `<button class="ed2-ep ${S.edEp === `${kind}:${si}:${i}` ? 'sel' : ''}" data-ep-open="${kind}:${si}:${i}">
      <span class="n">${kind === 'e' ? esc(it.number || i + 1) : '★'}</span><span class="th" ${it.thumb ? `style="background-image:url('${esc(it.thumb)}')"` : ''}>${it.thumb ? '' : 'Sin miniatura'}</span>
      <span class="x"><b>${esc(it.title || (kind === 'e' ? `Capítulo ${it.number || i + 1}` : 'Extra sin título'))}</b><small>${esc(it.duration || '')}${(it.skips || []).length ? `${it.duration ? ' · ' : ''}saltear intro` : ''}</small></span>
      <span class="bd">${kind === 'e' && episodeSoon(it) ? '<i class="grey">Próximamente</i>' : badge(!!(it.url || '').trim(), 'Video', 'Sin video')}${badge(!!(it.subs || it.subsEn || '').trim(), 'Subtítulos', 'Sin subtítulos')}</span>
      <span class="more">›</span></button>`;
  return `<div class="fs"><h3>Temporadas y capítulos <small>${n} temp. · ${epCount(E)} ep.</small><span class="ed2-sp"></span><button class="btn btn-line btn-sm" data-atv-open>${S.atv?.open ? 'Cerrar Apple TV' : 'Importar de Apple TV'}</button></h3>
    ${S.atv?.open ? renderAtvBox(E) : ''}
    <div class="ed2-stabs">${E.seasons.map((x, i) => `<button data-sea-tab="${i}" aria-pressed="${i === si}">T${esc(x.number)} · ${(x.episodes || []).length}</button>`).join('')}<button class="plus" data-season-add>+ Temporada</button></div>
    ${s ? `<div class="ed2-shead">
        <input class="input" id="s-t-${si}" data-season="${si}" data-f="title" value="${esc(s.title)}" placeholder="Nombre de la temporada (opcional)" aria-label="Nombre de la temporada">
        <label class="ed2-num"><span>Nº</span><input class="input" id="s-n-${si}" data-season="${si}" data-f="number" value="${esc(s.number)}" inputmode="numeric" aria-label="Número"></label>
        <button class="pill-toggle ${seasonSoon(s)?'on':''}" data-season-soon="${si}" aria-pressed="${seasonSoon(s)}">Próximamente</button>
        <span data-row="s${si}"><button class="btn btn-danger btn-sm" data-season-x="${si}">Quitar temporada</button></span></div>
      <div class="ed2-eps">${(s.episodes || []).map((e, i) => row(e, i, 'e')).join('') || '<p class="hint">Esta temporada todavía no tiene capítulos.</p>'}</div>
      <div class="toolbar"><button class="btn btn-line btn-sm" data-ep-add="${si}">+ Capítulo</button><button class="btn btn-primary btn-sm" data-season-up="${si}">Subir capítulos (varios a la vez)</button><span class="hint" style="margin:0;font-size:12.5px;flex-basis:100%">Elegí los videos y sus subtítulos juntos: se ubican solos por el número de capítulo (S01E03, E03, 1x03…).</span></div>
      <div class="ed2-exh"><span class="ex-star">${XSTAR}</span><b>Extras de esta temporada</b><small>${(s.extras||[]).length ? '' : 'Detrás de cámaras, escenas eliminadas, entrevistas… Aparecen aparte, sin contar como capítulos.'}</small></div>
      <div class="ed2-eps">${(s.extras || []).map((x, i) => row(x, i, 'x')).join('')}</div>
      <div class="toolbar"><button class="btn btn-line btn-sm" data-ex-add="${si}">+ Extra</button></div>` : '<p class="hint">Agregá la primera temporada.</p>'}
  </div>`;
}
function renderBanners(){
  const bs = S.banners.slice().sort((a,b)=>(a.order||0)-(b.order||0));
  const chs = (S.live?.channels || []).slice().sort((a, c) => (a.number||0) - (c.number||0));
  const opts = (sel, ch) => `<option value="">— Sin título vinculado —</option>` + (chs.length ? `<optgroup label="Canales en vivo">${chs.map(c => `<option value="ch:${esc(c.id)}" ${ch===c.id?'selected':''}>● ${esc(c.name||'Canal')}${c.active===false?' (apagado)':''}</option>`).join('')}</optgroup>` : '') + `<optgroup label="Series y películas">${S.titles.map(t=>`<option value="${esc(t.id)}" ${!ch && sel===t.id?'selected':''}>${esc(t.title||'Sin título')}</option>`).join('')}</optgroup>`;
  return `<div class="panel-head"><h1>Banners</h1><button class="btn btn-primary" data-banner-add>+ Nuevo banner</button></div>
    <p style="margin:0;color:var(--muted);max-width:65ch">Los banners activos aparecen en orden aleatorio en cada visita. Los que marques como <b>Fijar primero</b> salen siempre al principio (en este orden) y después rotan los demás. Si un campo queda vacío se usa la información del título vinculado. Sin banners activos, la portada muestra los títulos destacados.</p>
    <div class="banner-list">${bs.map((b,i)=>{ const ch = heroChan(b), t = b.channelId ? null : byId(b.titleId); const img = b.image || (ch && heroChanNow(ch).img) || t?.bannerImage || t?.backdrop;
      const prev = `<div class="bprev-wrap">
          <div class="bprev" role="button" tabindex="0" data-be="${esc(b.id)}" aria-label="Encuadrar foto y logo del banner ${i+1}">
            ${img ? `<span class="bprev-stage nv-v">${banFija(b, t)}</span><span class="bprev-hint"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/><circle cx="12" cy="12" r="2.5"/></svg>Encuadrar foto y logo</span>` : '<span class="bprev-empty">Subí una imagen o vinculá un título para ver cómo queda</span>'}
          </div>
          <div class="bprev-side">
            <span class="bprev-n">Banner #${i+1}</span>
            <b class="bprev-t">${esc(b.headline || ch?.name || t?.title || 'Sin título')}</b>
            <div class="bprev-tags">${b.channelId ? `<span class="on">Canal en vivo${ch && ch.active === false ? ' · apagado: no se muestra' : !ch ? ' · ya no existe' : ''}</span>` : ''}<span class="${b.active!==false?'on':''}">${b.active!==false?'Activo':'Apagado'}</span>${b.pinned?'<span class="on">Fijado primero</span>':''}${b.frame?'<span class="on">Encuadre propio</span>':''}${b.video||t?.previewVideo?'<span>Con video</span>':''}</div>
            <p>Así se ve en tu pantalla. Tocá la vista previa para cambiar la imagen o el logo, mover la foto, hacer zoom y agrandar el logo.</p>
            ${img ? `<button class="btn btn-primary bprev-btn" data-be="${esc(b.id)}">Editar imagen, logo y encuadre</button>` : ''}
            ${b.frame ? `<button class="btn btn-sm btn-line" data-be-clear="${esc(b.id)}">Quitar encuadre</button>` : ''}
          </div></div>`;
      return `<div class="bcard" data-banner="${esc(b.id)}">${prev}
        <div class="field">${slot('banner','banner:'+b.id, img, 'r31', 'Subir imagen del banner')}
          <span class="hint"><b>1920 × 1080 px</b> o más (16:9). Lo importante a la derecha: a la izquierda va el texto.</span>
          <span style="font-size:12.5px;font-weight:700;color:var(--muted);margin-top:6px">Versión celular (opcional)</span>
          ${slot('mobilebanner','bannerm:'+b.id, b.imageMobile || t?.bannerImageMobile, 'r916', 'Subir imagen para celular')}
          <span class="hint"><b>1080 × 1920 px</b> (vertical 9:16, como la app del celular). El logo y los botones van encima, abajo al centro: dejá libre esa parte. Si no la cargás, se usa la del título o un recorte de la de escritorio.</span>${b.imageMobile || t?.bannerImageMobile || t?.backdropMobile ? '' : nFocoCtl(b.id, img, b.focoM, .625)}
          <span class="hint">${b.image ? 'Imagen propia de este banner.' : ch ? 'Usando la foto de lo que está al aire en el canal. Tocá para poner una fija.' : t?.bannerImage ? 'Usando la imagen de banner del título. Tocá para cambiarla.' : t?.backdrop ? 'Usando el fondo de la ficha. Cargá una imagen de banner en el título o tocá acá.' : 'Sin imagen todavía.'}</span>
          <div class="order"><span class="code">#${i+1}</span>
            <button class="iconbtn" data-bmove="${esc(b.id)}" data-d="-1" aria-label="Subir" ${i===0?'disabled':''}>↑</button>
            <button class="iconbtn" data-bmove="${esc(b.id)}" data-d="1" aria-label="Bajar" ${i===bs.length-1?'disabled':''}>↓</button>
            <label class="check" style="margin-left:auto"><input type="checkbox" id="b-pin-${esc(b.id)}" data-bf="pinned" ${b.pinned?'checked':''}> Fijar primero</label>
            <label class="check"><input type="checkbox" id="b-act-${esc(b.id)}" data-bf="active" ${b.active!==false?'checked':''}> Activo</label></div></div>
        <div class="fgrid">
          <label class="field span2"><span>Título o canal en vivo</span><select class="select" id="b-t-${esc(b.id)}" data-bf="titleId">${opts(b.titleId, b.channelId)}</select>${ch ? '<span class="hint">El banner lleva la etiqueta EN VIVO, el logo del canal y lo que están pasando ahora. Al tocarlo se abre el canal.</span>' : ''}</label>
          <label class="field"><span>Antetítulo</span><input class="input" id="b-e-${esc(b.id)}" data-bf="eyebrow" value="${esc(b.eyebrow)}" placeholder="Estreno · Nueva temporada"></label>
          <label class="field"><span>Texto del botón</span><input class="input" id="b-c-${esc(b.id)}" data-bf="cta" value="${esc(b.cta)}" placeholder="${ch ? 'Ver en vivo' : 'Ver ahora'}"></label>
          <label class="field span2"><span>Título del banner</span><input class="input" id="b-h-${esc(b.id)}" data-bf="headline" value="${esc(b.headline)}" placeholder="${esc(ch?.name || t?.title || 'Título grande')}"></label>
          <label class="field span2"><span>Texto</span><textarea class="textarea" style="min-height:70px" id="b-x-${esc(b.id)}" data-bf="text" placeholder="${esc(ch ? 'Si lo dejás vacío: lo que está al aire ahora' : t?.tagline || '')}">${esc(b.text)}</textarea></label>
          ${!b.titleId && !b.channelId?`<label class="field span2"><span>Enlace del botón</span><input class="input" id="b-l-${esc(b.id)}" data-bf="link" value="${esc(b.link)}" placeholder="https://…"></label>`:''}
          <div class="span2" data-row="b-${esc(b.id)}"><button class="btn btn-danger btn-sm" data-bdel="${esc(b.id)}">Eliminar banner</button></div>
        </div></div>`; }).join('') || '<p class="empty-note" style="padding:12px 0">Todavía no hay banners.</p>'}</div>`;
}
/* ---------- encuadre del banner (como en Canva): mover/agrandar la foto y el logo ---------- */
/* El editor muestra el banner con el mismo tamaño que tiene en TU pantalla (ancho de la ventana y alto del
   destacado), así lo que acomodás es exactamente lo que vas a ver. */
const setVw = () => document.documentElement.style.setProperty('--vw', (document.documentElement.clientWidth || innerWidth) + 'px');
addEventListener('resize', setVw); setVw();
function beDims(){
  const W = Math.max(1100, document.documentElement.clientWidth || innerWidth);
  const H = Math.max(560, innerHeight);
  return { W, H };
}
let beSt = null;
function bpFit(){
  const { W, H } = beDims();
  document.querySelectorAll('.bprev').forEach(el => {
    el.style.aspectRatio = `${W}/${H}`;
    const st = el.querySelector('.bprev-stage'); if (!st) return;
    st.style.width = W + 'px'; st.style.height = H + 'px'; const hero = st.querySelector('.ba'); if (hero) hero.style.height = H + 'px';
    st.style.transform = `scale(${el.clientWidth / W})`;
  });
}
addEventListener('resize', () => { if (S.route === 'admin') bpFit(); });
document.addEventListener('click', async e => {
  const c = e.target.closest('[data-be-clear]'); if (!c || !S.owner) return;
  try { await S.db.doc('banners/' + c.dataset.beClear).update({ frame: null }); toast('Encuadre quitado'); } catch { toast('No se pudo quitar', true); }
});
const beImg = st => st.p.image !== undefined ? st.p.image : (st.b.image || (heroChan(st.b) && heroChanNow(heroChan(st.b)).img) || st.t?.bannerImage || st.t?.backdrop || st.t?.poster || '');
function beOpen(id){
  const b = S.banners.find(x => x.id === id); if (!b) return;
  const t = b.channelId ? null : byId(b.titleId);
  const f0 = b.frame || {};
  const { W, H } = beDims();
  beSt = { id, b, t, W, H, p: {}, f: { x: frN(f0.x, 50), y: frN(f0.y, 50), z: +f0.z || 1, ar: +f0.ar || 0, ls: f0.v === 2 ? +f0.ls || 1 : 1, auto: !(+f0.ar > 0) }, sel: 'img' };
  document.querySelector('.be-ov')?.remove();
  const ov = document.createElement('div'); ov.className = 'be-ov';
  ov.innerHTML = `<div class="be-box" role="dialog" aria-label="Encuadrar el banner">
    <div class="be-top"><div><b>Encuadrar el banner</b><span>Así se ve en tu pantalla (${W} × ${H}). Arrastrá la foto para moverla; la ruedita del mouse hace zoom donde está el cursor. Tocá el logo para agrandarlo desde las esquinas. Al cerrar se guarda solo.</span></div>
      <button class="be-x" data-be-close aria-label="Cerrar">✕</button></div>
    <div class="be-main">
      <div class="be-wrap"><div class="be-stage"></div></div>
      <aside class="be-side">
        <div class="be-media"><div class="be-mh"><b>Imagen</b><span data-be-src="img"></span></div>
          <div class="be-th" data-be-th="img"></div>
          <div class="be-mb"><button class="btn btn-sm btn-primary" data-be-up="img">Subir imagen</button><button class="btn btn-sm btn-line" data-be-link="img">Pegar enlace</button></div>
          <button class="be-mini" data-be-def="img">Usar la del título</button></div>
        <div class="be-media"><div class="be-mh"><b>Logo</b><span data-be-src="logo"></span></div>
          <div class="be-th logo" data-be-th="logo"></div>
          <div class="be-mb"><button class="btn btn-sm btn-primary" data-be-up="logo">Subir logo</button><button class="btn btn-sm btn-line" data-be-link="logo">Pegar enlace</button></div>
          <div class="be-mb"><button class="be-mini" data-be-def="logo">Usar el del título</button><button class="be-mini" data-be-off>Sin logo (texto)</button></div></div>
        <div class="be-hint">PNG con fondo transparente para el logo. La imagen conviene horizontal y grande (1920 px o más).</div>
      </aside>
    </div>
    <div class="be-ctl">
      <div class="be-tabs"><button data-be-sel="img" class="on">Foto</button><button data-be-sel="logo">Logo</button></div>
      <label class="be-rng"><span>Zoom de la foto</span><input type="range" min="1" max="3" step=".01" data-be-r="z"><b data-be-v="z"></b></label>
      <label class="be-rng"><span>Tamaño del logo</span><input type="range" min=".4" max="2.6" step=".01" data-be-r="ls"><b data-be-v="ls"></b></label>
      <div class="be-btns"><button class="btn btn-sm btn-line" data-be-act="center">Centrar foto</button><button class="btn btn-sm btn-line" data-be-act="logo">Logo al tamaño original</button><button class="btn btn-sm btn-line" data-be-act="reset">Volver al original</button>
        <span class="be-sp"></span><span class="be-busy" hidden>Subiendo…</span><button class="btn btn-sm btn-ghost" data-be-discard>Descartar cambios</button><button class="btn btn-sm btn-primary" data-be-act="save">Guardar</button></div></div></div>`;
  document.body.appendChild(ov);
  beBuild();
  const fit = () => { const w = ov.querySelector('.be-wrap'), st = ov.querySelector('.be-stage'); if (!w || !st) return; const k = Math.min(w.clientWidth / W, w.clientHeight / H); st.style.transform = `scale(${k})`; st.style.marginBottom = `${H * k - H}px`; st.style.marginRight = `${W * k - W}px`; beSt.k = k; beApply(); };
  beSt.fit = fit; addEventListener('resize', fit); requestAnimationFrame(fit);
  document.body.style.overflow = 'hidden';
}
// arma (o rearma) el banner dentro del editor con la imagen y el logo elegidos
function beClose(){ document.querySelector('.be-ov')?.remove(); if (beSt?.fit) removeEventListener('resize', beSt.fit); beSt = null; document.body.style.overflow = ''; }
const beClamp = (v, a, b) => Math.min(b, Math.max(a, v));
// zoom que deja quieto el punto que está debajo del cursor (o el centro, con la barra)
function beZoom(nz, cx, cy){
  const f = beSt.f, W = beSt.W, H = beSt.H; nz = beClamp(nz, 1, 3); f.auto = false;
  if (!f.ar){ f.z = nz; return; }
  const geo = z => { const w = Math.max(W, H * f.ar) * z, h = w / f.ar; return { w, h }; };
  const g0 = geo(f.z), g1 = geo(nz);
  const L0 = (W - g0.w) * f.x / 100, T0 = (H - g0.h) * f.y / 100;
  const u = (cx - L0) / g0.w, v = (cy - T0) / g0.h;
  const L1 = cx - u * g1.w, T1 = cy - v * g1.h;
  f.z = nz;
  f.x = W - g1.w < -0.5 ? +beClamp(L1 / (W - g1.w) * 100, 0, 100).toFixed(2) : 50;
  f.y = H - g1.h < -0.5 ? +beClamp(T1 / (H - g1.h) * 100, 0, 100).toFixed(2) : 50;
}
const beLocal = (stage, e) => { const r = stage.getBoundingClientRect(), k = beSt.k || 1; return [(e.clientX - r.left) / k, (e.clientY - r.top) / k]; };
document.addEventListener('pointerdown', e => {
  if (!beSt) return;
  const stage = e.target.closest('.be-stage'); if (!stage || e.button > 0) return;
  e.preventDefault();
  const f = beSt.f, k = beSt.k || 1, W = beSt.W, H = beSt.H, h = e.target.closest('.be-h'), onLogo = !!h || !!e.target.closest('.n-logo,.ba-c h1,.be-sel');
  beSt.sel = onLogo ? 'logo' : 'img';
  const st = { x: e.clientX, y: e.clientY, f: { ...f }, h: h?.dataset.h };
  if (h){ const r = beLogo()?.getBoundingClientRect(); if (!r) return; st.cx = h.dataset.h.includes('l') ? r.right : r.left; st.cy = h.dataset.h.includes('t') ? r.bottom : r.top; st.d0 = Math.hypot(e.clientX - st.cx, e.clientY - st.cy) || 1; }
  try { stage.setPointerCapture(e.pointerId); } catch {}
  const move = ev => {
    const dx = (ev.clientX - st.x) / k, dy = (ev.clientY - st.y) / k;
    if (st.h) f.ls = +beClamp(st.f.ls * Math.hypot(ev.clientX - st.cx, ev.clientY - st.cy) / st.d0, .4, 2.6).toFixed(3);
    else if (beSt.sel !== 'logo' && f.ar && Math.hypot(dx, dy) > 3){
      f.auto = false;
      const w = Math.max(W, H * f.ar) * f.z, hh = w / f.ar, ox = w - W, oy = hh - H;
      if (ox > .5) f.x = +beClamp(st.f.x - dx / ox * 100, 0, 100).toFixed(2);
      if (oy > .5) f.y = +beClamp(st.f.y - dy / oy * 100, 0, 100).toFixed(2);
    }
    beApply(true);
  };
  const up = () => { stage.removeEventListener('pointermove', move); stage.removeEventListener('pointerup', up); stage.removeEventListener('pointercancel', up); stage.classList.remove('dragging'); };
  stage.classList.add('dragging'); stage.addEventListener('pointermove', move); stage.addEventListener('pointerup', up); stage.addEventListener('pointercancel', up);
  beApply();
});
document.addEventListener('wheel', e => {
  if (!beSt) return; const stage = e.target.closest('.be-stage'); if (!stage) return;
  e.preventDefault();
  const f = beSt.f, m = Math.exp(-e.deltaY * .0015);
  if (e.target.closest('.n-logo,.ba-c h1,.be-sel')){ beSt.sel = 'logo'; f.ls = +beClamp(f.ls * m, .4, 2.6).toFixed(3); }
  else { beSt.sel = 'img'; const [cx, cy] = beLocal(stage, e); beZoom(f.z * m, cx, cy); }
  beApply(true);
}, { passive: false });
document.addEventListener('input', e => {
  const r = e.target.closest('[data-be-r]'); if (!r || !beSt) return;
  if (r.dataset.beR === 'z'){ beSt.sel = 'img'; beZoom(+r.value, beSt.W / 2, beSt.H / 2); }
  else { beSt.sel = 'logo'; beSt.f.ls = +r.value; }
  beApply(true);
});
document.addEventListener('keydown', e => {
  if (!beSt) return;
  if (e.key === 'Escape'){ if (beSt.dirty) document.querySelector('[data-be-act="save"]')?.click(); else beClose(); return; }
  const a = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key]; if (!a || e.target.matches('input')) return;
  e.preventDefault(); const f = beSt.f, st = e.shiftKey ? 10 : 2;
  if (beSt.sel === 'logo') f.ls = +beClamp(f.ls * (1 + (a[0] || -a[1]) * st / 200), .4, 2.6).toFixed(3);
  else { f.auto = false; f.x = beClamp(f.x - a[0] * st / 4, 0, 100); f.y = beClamp(f.y - a[1] * st / 4, 0, 100); }
  beApply(true);
});
async function beSetMedia(kind, getUrl){
  const busy = document.querySelector('.be-busy');
  try {
    if (busy) busy.hidden = false;
    const url = await getUrl(); if (!url || !beSt) return;
    if (kind === 'img'){ beSt.p.image = url; beSt.p.imageFromTitle = false; Object.assign(beSt.f, { x: 50, y: 50, z: 1, ar: 0, auto: true }); }
    else { beSt.p.logo = url; beSt.p.logoOff = false; }
    beSt.dirty = true; beBuild();
  } catch (err){ toast(err?.message || 'No se pudo subir', true); }
  finally { if (busy) busy.hidden = true; }
}
document.addEventListener('click', async e => {
  const o = e.target.closest('[data-be]'); if (o && !beSt){ e.preventDefault(); beOpen(o.dataset.be); return; }
  if (!beSt) return;
  if (e.target.closest('[data-be-discard]')){ beClose(); return; }
  if (e.target.closest('[data-be-close]') || e.target.classList.contains('be-ov')){ if (beSt.dirty) document.querySelector('[data-be-act="save"]')?.click(); else beClose(); return; }
  const s2 = e.target.closest('[data-be-sel]'); if (s2){ beSt.sel = s2.dataset.beSel; beApply(); return; }
  const up = e.target.closest('[data-be-up]');
  if (up){ const k = up.dataset.beUp; const file = await pickFile('image/*'); if (file) beSetMedia(k, () => uploadImage(file, k === 'logo' ? 'logo' : 'backdrop')); return; }
  const ln = e.target.closest('[data-be-link]');
  if (ln){ const k = ln.dataset.beLink; const u = prompt(k === 'logo' ? 'Pegá el enlace del logo (PNG)' : 'Pegá el enlace de la imagen'); if (u && safeUrl(u.trim())) beSetMedia(k, async () => u.trim()); else if (u) toast('Ese enlace no es válido', true); return; }
  const df = e.target.closest('[data-be-def]');
  if (df){ if (df.dataset.beDef === 'img'){ beSt.p.image = ''; beSt.p.imageDefault = true; Object.assign(beSt.f, { x: 50, y: 50, z: 1, ar: 0, auto: true }); } else { beSt.p.logo = ''; beSt.p.logoOff = false; } beSt.dirty = true; beBuildDefault(); return; }
  if (e.target.closest('[data-be-off]')){ beSt.p.logoOff = true; beSt.dirty = true; beBuild(); return; }
  const a = e.target.closest('[data-be-act]'); if (!a) return;
  const f = beSt.f, act = a.dataset.beAct;
  if (act !== 'save') beSt.dirty = true;
  if (act === 'center'){ f.x = 50; f.y = 50; f.z = 1; f.auto = false; beSt.sel = 'img'; }
  else if (act === 'logo'){ f.ls = 1; beSt.sel = 'logo'; }
  else if (act === 'reset'){ Object.assign(f, { x: 50, y: 50, z: 1, ls: 1, auto: true }); }
  else if (act === 'save'){
    a.disabled = true;
    const ls = +(+f.ls).toFixed(3), patch = { frame: f.auto ? (ls === 1 ? null : { ls, v: 2 }) : { x: f.x, y: f.y, z: +(+f.z).toFixed(3), ar: +(+(f.ar || 1.7778)).toFixed(4), ls, v: 2 } };
    if (beSt.p.image !== undefined) patch.image = beSt.p.imageFromTitle ? '' : beSt.p.image;
    if (beSt.p.logo !== undefined) patch.logo = beSt.p.logo;
    if (beSt.p.logoOff !== undefined) patch.logoOff = beSt.p.logoOff;
    try { await S.db.doc('banners/' + beSt.id).update(patch); Object.assign(beSt.b, patch); toast('Banner guardado'); beClose(); if (S.route === 'admin' && S.adminTab === 'banners') rerenderPanel(); }
    catch (err){ a.disabled = false; toast('No se pudo guardar el banner', true); }
    return;
  }
  beApply();
});
// "usar la del título": arma de nuevo sin la propia del banner
function beBuildDefault(){
  if (beSt.p.imageDefault){ const t = beSt.t; beSt.p.image = t?.bannerImage || t?.backdrop || t?.poster || ''; beSt.p.imageDefault = false; beSt.p.imageFromTitle = true; }
  beBuild();
}
/* ---------- Filas destacadas (Disney+ style feature cards) ---------- */
S.frows = [];
S.colls = [];
const tintCache = new Map();
function computeTint(url){
  if (tintCache.has(url)) return tintCache.get(url);
  let saved = null; try { saved = JSON.parse(localStorage.getItem('rv-tints') || '{}')[url]; } catch {}
  if (saved){ const p = Promise.resolve(saved); tintCache.set(url, p); return p; }
  const p = new Promise(res => {
    const im = new Image(); im.crossOrigin = 'anonymous';
    im.onload = () => {
      try {
        const c = document.createElement('canvas'); c.width = c.height = 48; const g = c.getContext('2d'); g.drawImage(im, 0, 0, 48, 48);
        const d = g.getImageData(0, 0, 48, 48).data; const bins = {};
        for (let i = 0; i < d.length; i += 4){
          const r = d[i]/255, gg = d[i+1]/255, b = d[i+2]/255, mx = Math.max(r,gg,b), mn = Math.min(r,gg,b), l = (mx+mn)/2, dl = mx-mn;
          if (dl < .12 || l < .12 || l > .92) continue;
          const sat = dl / (1 - Math.abs(2*l - 1));
          let h = mx === r ? ((gg-b)/dl) % 6 : mx === gg ? (b-r)/dl + 2 : (r-gg)/dl + 4; h = (h*60 + 360) % 360;
          const k = Math.round(h/15), w = sat*sat; const bin = bins[k] || (bins[k] = { w:0, h:0, s:0 }); bin.w += w; bin.h += h*w; bin.s += sat*w;
        }
        let best = null; for (const k in bins) if (!best || bins[k].w > best.w) best = bins[k];
        const out = best ? `hsl(${Math.round(best.h/best.w)},${Math.min(70, Math.round(best.s/best.w*100))}%,20%)` : 'hsl(0,0%,8%)';
        try { const all = JSON.parse(localStorage.getItem('rv-tints') || '{}'); all[url] = out; const keys = Object.keys(all); if (keys.length > 300) delete all[keys[0]]; localStorage.setItem('rv-tints', JSON.stringify(all)); } catch {}
        res(out);
      } catch { res(null); }
    };
    im.onerror = () => res(null);
    im.src = url;
  });
  tintCache.set(url, p); return p;
}
function applyTints(root){
  root.querySelectorAll('[data-tint-src]').forEach(el => {
    const u = el.getAttribute('data-tint-src'); el.removeAttribute('data-tint-src');
    computeTint(u).then(c => { if (c) el.style.setProperty('--tint', c); });
  });
}
/* ---------- colecciones (estilo HBO Max) ---------- */
const collSlug = c => slugify(c.name || '') || c.id;
const collItems = c => (c.items || []).map(byId).filter(t => t && t.status !== 'borrador');
/* Colección "de borde a borde" (opcional, se elige en el panel): portada grande a todo el ancho,
   logo propio, color de fondo/difuminado y una fila con los títulos marcados (en el orden de la colección). */
const hexOk = v => /^#[0-9a-f]{6}$/i.test(String(v || ''));
// franja de colección: según el desplazamiento se muestran las flechas y el difuminado de cada lado
document.addEventListener('scroll', e => {
  const r = e.target; if (!(r instanceof Element) || !r.matches('.cfull .rail')) return;
  const w = r.parentElement; w.classList.toggle('scrolled', r.scrollLeft > 8); w.classList.toggle('at-end', r.scrollLeft + r.clientWidth >= r.scrollWidth - 8);
}, true);
let collSaveT = null;
function saveColls(now){
  clearTimeout(collSaveT);
  const run = async () => { try { await S.db.doc('site/collections').set({ list: S.colls, updatedAt: Date.now() }); } catch(err){ toast('No se pudieron guardar las colecciones', true); } };
  if (now) return run();
  collSaveT = setTimeout(run, 600);
}
function renderCollsAdmin(){
  const list = S.colls || [];
  const grip = '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="9" cy="6" r="1.6"/><circle cx="15" cy="6" r="1.6"/><circle cx="9" cy="12" r="1.6"/><circle cx="15" cy="12" r="1.6"/><circle cx="9" cy="18" r="1.6"/><circle cx="15" cy="18" r="1.6"/></svg>';
  const chev = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6"/></svg>';
  return `<div class="panel-head"><h1>Colecciones</h1><button class="btn btn-primary" data-coll-add>+ Nueva colección</button></div>
    <p style="margin:0;color:var(--muted);max-width:68ch">Grupos de títulos que elegís vos. Aparecen en el inicio en este orden, como un banner, y cada una tiene su propia página. <b>Arrastrá</b> las colecciones y los pósters para cambiarlos de lugar. Los cambios se guardan solos.</p>
    ${list.length ? `<div class="coll-list" data-sort="colls">${list.map(c => {
      const items = (c.items || []).map(byId).filter(Boolean), open = S.collOpen === c.id;
      const thumb = c.image ? `<span class="cth-img" data-src="${esc(c.image)}"></span>` : items.filter(t => t.poster).slice(0, 4).map(t => `<span class="cth-p" data-src="${esc(t.poster)}"></span>`).join('');
      const inSet = new Set(c.items || []);
      return `<div class="coll-card${open ? ' open' : ''}" data-sort-item data-id="${esc(c.id)}">
        <div class="coll-bar">
          <button class="drag-h" data-drag-h aria-label="Arrastrar para cambiar de lugar" title="Arrastrá para cambiar el lugar">${grip}</button>
          <span class="cth">${thumb || '<span class="cth-empty">Sin títulos</span>'}</span>
          <button class="coll-bar-main" data-coll-open="${esc(c.id)}" aria-expanded="${open}"><b>${esc(c.name || 'Sin nombre')}</b><span>${items.length} título${items.length === 1 ? '' : 's'} · ${c.image ? 'con imagen propia' : 'con pósters'}</span></button>
          <span data-row="coll-${esc(c.id)}"><button class="btn btn-danger btn-sm" data-coll-del="${esc(c.id)}">Eliminar</button></span>
          <button class="iconbtn coll-chev" data-coll-open="${esc(c.id)}" aria-label="${open ? 'Cerrar' : 'Editar'}">${chev}</button>
        </div>
        ${open ? `<div class="coll-body coll-ed">
          <div class="coll-ed-grid">
            <div class="coll-ed-l">
              <label class="field"><span>Nombre</span><input class="input" id="co-n-${esc(c.id)}" data-coll-f="name" data-coll-id="${esc(c.id)}" value="${esc(c.name||'')}" placeholder="Ej: Las chicas de los 2000"></label>
              <label class="field"><span>Frase corta (opcional)</span><textarea class="textarea" rows="3" id="co-t-${esc(c.id)}" data-coll-f="tagline" data-coll-id="${esc(c.id)}" placeholder="Ej: Las herederas, las fiestas y los realities que marcaron una época.">${esc(c.tagline||'')}</textarea></label>
            </div>
            <div class="field"><span>Cómo se ve en el inicio</span>
              <div class="cstyle"><button type="button" class="pill-toggle ${c.style !== 'full' ? 'on' : ''}" data-coll-style="${esc(c.id)}" data-v="">Banner</button><button type="button" class="pill-toggle ${c.style === 'full' ? 'on' : ''}" data-coll-style="${esc(c.id)}" data-v="full">De borde a borde + fila</button></div>
              <span class="hint">“De borde a borde” ocupa todo el ancho, con una fila de títulos abajo. Igual en la web, la TV y el celular.</span></div>
            ${c.style === 'full' ? `<div class="field"><span>Logo (opcional · PNG transparente)</span>${slot('logo', 'colllogo:' + c.id, c.logo, 'r31 contain', 'Subir logo')}<span class="hint">Si no cargás uno, se muestra el nombre escrito.</span></div>
            <div class="field"><span>Color de fondo y difuminado</span><div class="ccolor"><label class="check"><input type="checkbox" data-coll-auto="${esc(c.id)}" ${hexOk(c.color) ? '' : 'checked'}> Automático</label>${hexOk(c.color) ? `<input type="color" data-coll-color="${esc(c.id)}" value="${esc(c.color)}">` : ''}</div><span class="hint">Automático usa el rosa oscuro de Reality Vault. Elegí un color para que combine con los pósters.</span></div>` : ''}
            <div class="field"><span>Imagen de fondo (opcional)</span>${slot('coll', 'coll:' + c.id, c.image, 'r31', 'Subir imagen de fondo')}<span class="hint">${c.image ? 'Tocá la imagen para cambiarla.' : 'Sin imagen, el banner muestra los pósters de sus títulos.'} <b>1800 × 600 px</b></span></div>
          </div>
          <div class="field"><span>Títulos · arrastralos para ordenarlos${c.style === 'full' ? ' · ★ = aparece en la fila (si no marcás ninguno, aparecen todos)' : ''}</span>
            ${items.length ? `<div class="ctiles" data-sort="citems:${esc(c.id)}">${items.map(t => `<div class="ctile" data-sort-item data-id="${esc(t.id)}" title="${esc(t.title||'')}">
              <span class="ctile-p" ${t.poster ? `data-src="${esc(t.poster)}"` : ''}></span><span class="ctile-t">${esc(t.title || 'Sin título')}</span>
              ${c.style === 'full' ? `<button class="ctile-star${(c.row || []).includes(t.id) ? ' on' : ''}" data-coll-star="${esc(c.id)}" data-tid="${esc(t.id)}" aria-pressed="${(c.row || []).includes(t.id)}" aria-label="Mostrar ${esc(t.title||'')} en la fila" title="Mostrar en la fila">★</button>` : ''}
              <button class="ctile-x" data-coll-rm="${esc(c.id)}" data-tid="${esc(t.id)}" aria-label="Quitar ${esc(t.title||'')} de la colección">✕</button></div>`).join('')}</div>` : '<p class="empty-note" style="padding:4px 0 8px">Todavía no tiene títulos. Buscalos acá abajo.</p>'}
            <div class="csearch"><input class="input" id="co-q-${esc(c.id)}" data-coll-search="${esc(c.id)}" autocomplete="off" placeholder="Buscar un título para agregar…" aria-label="Buscar un título para agregar"><div class="csearch-res" hidden></div></div>
          </div>
          <div class="field"><span>Así se ve en el celular</span><div class="coll-prev nv-v">${(collItems(c).length && nBanda({ col: c, l: nOrden(collItems(c)), href: '#' })) || '<p class="empty-note" style="padding:8px 0">Agregá al menos un título publicado para verla.</p>'}</div></div>
        </div>` : ''}
      </div>`; }).join('')}</div>` : '<p class="empty-note" style="padding:12px 0">Todavía no hay colecciones. Tocá “+ Nueva colección”.</p>'}`;
}
const normQ = x => String(x || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase();
function collSearch(inp){
  const c = S.colls.find(x => x.id === inp.dataset.collSearch); const res = inp.nextElementSibling; if (!c || !res) return;
  const q = normQ(inp.value.trim()); if (!q){ res.hidden = true; res.innerHTML = ''; return; }
  const inSet = new Set(c.items || []);
  const hits = S.titles.filter(t => !inSet.has(t.id) && normQ(t.title).includes(q)).sort((a, b) => normQ(a.title).indexOf(q) - normQ(b.title).indexOf(q)).slice(0, 8);
  res.innerHTML = hits.length ? hits.map(t => `<button type="button" class="csr" data-coll-pick="${esc(c.id)}" data-tid="${esc(t.id)}"><span class="csr-p" ${t.poster ? `style="background-image:url('${esc(t.poster)}')"` : ''}></span><span class="csr-t"><b>${esc(t.title || 'Sin título')}</b><small>${[t.year, t.type === 'serie' ? 'Serie' : 'Película', t.status === 'borrador' ? 'Borrador' : ''].filter(Boolean).join(' · ')}</small></span><span class="csr-add">Agregar</span></button>`).join('') : '<div class="csr-none">No encontré títulos con ese nombre.</div>';
  res.hidden = false;
}
function collAdd(cid, tid){
  const c = S.colls.find(x => x.id === cid); if (!c || (c.items ||= []).includes(tid)) return;
  c.items.push(tid); saveColls(true); rerenderPanel();
  const inp = document.getElementById('co-q-' + cid); if (inp) inp.focus();
}
document.addEventListener('input', e => {
  const el = e.target; if (!S.owner) return;
  if (el.dataset.collSearch){ collSearch(el); return; }
  if (!el.dataset.collF) return;
  const c = S.colls.find(x => x.id === el.dataset.collId); if (!c) return;
  c[el.dataset.collF] = el.value; saveColls();
  if (el.dataset.collF === 'name'){ const b = el.closest('.coll-card')?.querySelector('.coll-bar-main b'); if (b) b.textContent = el.value || 'Sin nombre'; }
});
document.addEventListener('change', e => {
  const el = e.target; if (!S.owner || !el.dataset) return;
  if (el.dataset.collAuto){ const c = S.colls.find(x => x.id === el.dataset.collAuto); if (!c) return; if (el.checked) delete c.color; else c.color = '#3a1230'; saveColls(true); rerenderPanel(); return; }
  if (el.dataset.collColor){ const c = S.colls.find(x => x.id === el.dataset.collColor); if (!c) return; c.color = el.value; saveColls(true); rerenderPanel(); }
});
document.addEventListener('keydown', e => {
  const el = e.target; if (!S.owner || !el.dataset || !el.dataset.collSearch) return;
  if (e.key === 'Enter'){ e.preventDefault(); const f = el.nextElementSibling?.querySelector('[data-coll-pick]'); if (f) collAdd(f.dataset.collPick, f.dataset.tid); }
  if (e.key === 'Escape'){ el.value = ''; collSearch(el); }
});
let sortDrop = 0;
document.addEventListener('click', e => {
  if (!S.owner) return;
  if (Date.now() - sortDrop < 250 && e.target.closest('[data-sort-item]')){ e.preventDefault(); e.stopPropagation(); return; }
  const b = e.target.closest('[data-coll-add],[data-coll-open],[data-coll-del],[data-coll-rm],[data-coll-pick],[data-coll-style],[data-coll-star]'); if (!b) return;
  const d = b.dataset, find = id => S.colls.find(x => x.id === id);
  if (d.collStyle !== undefined){ const c = find(d.collStyle); if (c){ if (d.v) c.style = d.v; else delete c.style; saveColls(true); rerenderPanel(); } return; }
  if (d.collStar){ e.preventDefault(); e.stopPropagation(); const c = find(d.collStar); if (!c) return; const r = new Set(c.row || []); r.has(d.tid) ? r.delete(d.tid) : r.add(d.tid); c.row = (c.items || []).filter(x => r.has(x)); saveColls(true); rerenderPanel(); return; }
  if (d.collAdd !== undefined){ const id = uid('c'); S.colls.push({ id, name: 'Nueva colección', tagline: '', image: '', items: [] }); S.collOpen = id; saveColls(true); rerenderPanel(); setTimeout(() => { const i = document.getElementById('co-n-' + id); if (i){ i.focus(); i.select(); i.scrollIntoView({ block: 'center', behavior: 'smooth' }); } }, 50); return; }
  if (d.collOpen){ S.collOpen = S.collOpen === d.collOpen ? null : d.collOpen; rerenderPanel(); return; }
  if (d.collDel){ inlineConfirm(b.closest('[data-row]'), '¿Eliminar la colección?', () => { S.colls = S.colls.filter(x => x.id !== d.collDel); saveColls(true); rerenderPanel(); toast('Colección eliminada'); }); return; }
  if (d.collRm){ const c = find(d.collRm); if (!c) return; const tile = b.closest('.ctile');
    const done = () => { c.items = (c.items || []).filter(x => x !== d.tid); saveColls(true); rerenderPanel(); };
    if (tile && tile.animate){ tile.animate([{ opacity: 1, transform: 'scale(1)' }, { opacity: 0, transform: 'scale(.8)' }], { duration: 180, easing: 'ease-in' }).onfinish = done; } else done(); return; }
  if (d.collPick){ collAdd(d.collPick, d.tid); return; }
});
document.addEventListener('click', e => { if (!e.target.closest('.csearch')) document.querySelectorAll('.csearch-res').forEach(r => { r.hidden = true; }); });

/* --- arrastrar para ordenar (colecciones y sus títulos) --- */
let drag = null;
document.addEventListener('pointerdown', e => {
  if (!S.owner || e.button > 0) return;
  const it = e.target.closest('[data-sort-item]'); const box = it && it.parentElement;
  if (!box || !box.dataset.sort) return;
  const isColl = box.dataset.sort === 'colls';
  if (isColl && !e.target.closest('[data-drag-h]')) return;
  if (!isColl && e.target.closest('button,input,textarea,select,a')) return;
  e.preventDefault();
  drag = { it, box, isColl, x0: e.clientX, y0: e.clientY, started: false };
});
function sortStart(e){
  const { it } = drag, r = it.getBoundingClientRect();
  const src = drag.isColl ? it.querySelector('.coll-bar') : it;
  const g = src.cloneNode(true); g.classList.add('sort-ghost', drag.isColl ? 'is-coll' : 'is-tile');
  g.style.width = r.width + 'px'; g.style.left = r.left + 'px'; g.style.top = r.top + 'px';
  g.querySelectorAll('[data-src]').forEach(el => { const o = it.querySelector(`[data-src="${CSS.escape(el.dataset.src)}"]`); if (o && o.style.backgroundImage) el.style.backgroundImage = o.style.backgroundImage; });
  (document.querySelector('.admin') || document.body).appendChild(g);
  drag.g = g; drag.dx = e.clientX - r.left; drag.dy = e.clientY - r.top; drag.started = true;
  it.classList.add('sort-ph'); document.body.classList.add('sorting');
  requestAnimationFrame(() => g.classList.add('lift'));
}
function flipMove(box, fn){
  const kids = [...box.children], first = new Map(kids.map(k => [k, k.getBoundingClientRect()]));
  fn();
  kids.forEach(k => { if (k === drag.it || !k.animate) return; const a = first.get(k), b = k.getBoundingClientRect(); const dx = a.left - b.left, dy = a.top - b.top;
    if (dx || dy) k.animate([{ transform: `translate(${dx}px,${dy}px)` }, { transform: 'translate(0,0)' }], { duration: 260, easing: 'cubic-bezier(.2,.7,.2,1)' }); });
}
document.addEventListener('pointermove', e => {
  if (!drag) return;
  if (!drag.started){ if (Math.hypot(e.clientX - drag.x0, e.clientY - drag.y0) < 6) return; sortStart(e); }
  e.preventDefault();
  drag.g.style.left = (e.clientX - drag.dx) + 'px'; drag.g.style.top = (e.clientY - drag.dy) + 'px';
  if (e.clientY < 80) window.scrollBy(0, -14); else if (e.clientY > innerHeight - 80) window.scrollBy(0, 14);
  const over = document.elementFromPoint(e.clientX, e.clientY)?.closest('[data-sort-item]');
  if (!over || over === drag.it || over.parentElement !== drag.box) return;
  const r = over.getBoundingClientRect();
  const after = drag.isColl ? e.clientY > r.top + r.height / 2 : (Math.abs(e.clientY - (r.top + r.height / 2)) < r.height / 2 ? e.clientX > r.left + r.width / 2 : e.clientY > r.top + r.height / 2);
  const ref = after ? over.nextElementSibling : over;
  if (ref === drag.it || drag.it.nextElementSibling === ref) return;
  flipMove(drag.box, () => drag.box.insertBefore(drag.it, ref));
}, { passive: false });
function sortEnd(){
  if (!drag) return; const d = drag; drag = null;
  if (!d.started) return;
  sortDrop = Date.now(); document.body.classList.remove('sorting');
  const r = d.it.getBoundingClientRect();
  d.g.classList.remove('lift'); d.g.style.left = r.left + 'px'; d.g.style.top = r.top + 'px'; d.g.classList.add('drop');
  const ids = [...d.box.children].map(x => x.dataset.id).filter(Boolean);
  setTimeout(() => {
    d.g.remove(); d.it.classList.remove('sort-ph');
    if (d.isColl){ const next = ids.map(id => S.colls.find(x => x.id === id)).filter(Boolean); if (next.map(x => x.id).join() !== S.colls.map(x => x.id).join()){ S.colls = next; saveColls(true); rerenderPanel(); } }
    else { const c = S.colls.find(x => 'citems:' + x.id === d.box.dataset.sort); if (c && ids.join() !== (c.items || []).filter(id => byId(id)).join()){ c.items = ids.concat((c.items || []).filter(id => !byId(id))); saveColls(true); rerenderPanel(); } }
  }, 240);
}
document.addEventListener('pointerup', sortEnd);
document.addEventListener('pointercancel', sortEnd);
let frowSaveT = null;
function saveFrows(now){
  clearTimeout(frowSaveT);
  const run = async () => { try { await S.db.doc('site/rows').set({ rows: S.frows, updatedAt: Date.now() }); } catch(err){ toast('No se pudieron guardar las filas', true); } };
  if (now) return run();
  frowSaveT = setTimeout(run, 600);
}
/* ===================== TV en vivo: canales (documento site/live) =====================
   El mismo cálculo de la emisión está en la app de la tele (Live.kt): si se cambia acá, cambiarlo allá.
   Los canales se editan en un borrador (S.lvEd) y se guardan con el botón "Guardar". */
function liveData(){ if (!S.live) S.live = { ads: [], channels: [] }; S.live.ads = S.live.ads || []; S.live.channels = S.live.channels || []; return S.live; }
async function saveLive(){ try { await S.db.doc('site/live').set({ ...liveData(), updatedAt: Date.now() }); return true; } catch(err){ toast('No se pudieron guardar los canales', true); return false; } }
const lvClone = o => JSON.parse(JSON.stringify(o || { ads: [], channels: [] }));
// en el editor todo se lee del borrador; fuera del editor, de lo guardado
const lvSrc = () => S.lvEd ? S.lvEd.d : liveData();
const lvCh = id => lvSrc().channels.find(c => c.id === id);
const mmss = s => { s = Math.max(0, Math.round(+s || 0)); const h = Math.floor(s/3600), m = Math.floor(s%3600/60), x = s%60; return (h ? h + ':' + String(m).padStart(2,'0') : m) + ':' + String(x).padStart(2,'0'); };
const hm = s => { s = Math.round(+s||0); const h = Math.floor(s/3600), m = Math.round(s%3600/60); return h ? `${h} h ${m} min` : `${m} min`; };
const parseMmss = v => { const p = String(v||'').trim().split(':').map(Number); if (!p.length || p.some(isNaN)) return NaN; return p.reduce((a,b) => a*60 + b, 0); };
const clock = ms => new Date(ms).toLocaleTimeString('es-AR', { hour: '2-digit', minute: '2-digit', hour12: false });
/* Duración de un .ts (MPEG-TS): los navegadores no lo reproducen, así que se lee la marca de tiempo (PTS)
   del principio y del final del archivo, bajando solo 1 MB de cada punta. */
function tsPts(buf, want){
  const out = { pid: want ?? -1, min: Infinity, max: -Infinity };
  let o = 0; while (o + 376 < buf.length && !(buf[o] === 0x47 && buf[o + 188] === 0x47 && buf[o + 376] === 0x47)) o++;
  for (; o + 188 <= buf.length; o += 188){
    if (buf[o] !== 0x47) continue;
    const pusi = buf[o + 1] & 0x40, pid = ((buf[o + 1] & 0x1f) << 8) | buf[o + 2], afc = (buf[o + 3] >> 4) & 3;
    if (!pusi || !(afc & 1)) continue;
    const p = o + 4 + ((afc & 2) ? 1 + buf[o + 4] : 0);
    if (p + 14 > o + 188 || buf[p] !== 0 || buf[p + 1] !== 0 || buf[p + 2] !== 1) continue;
    const sid = buf[p + 3]; if (sid < 0xC0 || sid > 0xEF || !(buf[p + 7] & 0x80)) continue;
    if (out.pid < 0) out.pid = pid; if (pid !== out.pid) continue;
    const pts = ((buf[p + 9] >> 1) & 7) * 2 ** 30 + buf[p + 10] * 2 ** 22 + (buf[p + 11] >> 1) * 2 ** 15 + buf[p + 12] * 2 ** 7 + (buf[p + 13] >> 1);
    if (pts < out.min) out.min = pts; if (pts > out.max) out.max = pts;
  }
  return out;
}
async function tsDuration(url){
  try {
    // solo rangos "bytes=N-M" (no piden permiso extra al servidor); el tamaño sale de Content-Range o de un HEAD
    let size = 0;
    const get = async range => { const r = await fetch(url, { headers: { Range: range } }); if (r.status !== 206){ try { r.body?.cancel(); } catch(_){} return null; }
      const m = (r.headers.get('content-range') || '').match(/\/(\d+)/); if (m) size = +m[1]; return new Uint8Array(await r.arrayBuffer()); };
    const a = await get('bytes=0-1048575'); if (!a) return 0;
    if (!size){ try { const h = await fetch(url, { method: 'HEAD' }); size = +(h.headers.get('content-length') || 0); } catch(_){} }
    if (!size) return 0;
    const b = size <= a.length ? a : await get(`bytes=${Math.max(0, size - 1048576)}-${size - 1}`); if (!b) return 0;
    const f = tsPts(a); if (f.pid < 0) return 0;
    const l = tsPts(b, f.pid); if (!isFinite(l.max)) return 0;
    let d = l.max - f.min; if (d < 0) d += 2 ** 33;
    return Math.round(d / 90000 * 10) / 10;
  } catch(_){ return 0; }
}
/* Duración de un .mkv leyendo su encabezado (Segment Info: TimecodeScale + Duration): los MKV de DVD
   (MPEG-2 + AC-3) el navegador no los puede abrir, pero la tele sí. */
function mkvDur(b){
  const vint = i => { const f = b[i]; let n = 1, m = 0x80; while (n <= 8 && !(f & m)){ n++; m >>= 1; } let v = f & (m - 1); for (let k = 1; k < n; k++) v = v * 256 + b[i + k]; return { n, v }; };
  let scale = 1e6, dur = 0;
  for (let i = 0; i + 12 < b.length; i++){
    if (b[i] === 0x2A && b[i + 1] === 0xD7 && b[i + 2] === 0xB1){ const s = vint(i + 3); if (s.v >= 1 && s.v <= 8){ let v = 0; for (let k = 0; k < s.v; k++) v = v * 256 + b[i + 3 + s.n + k]; if (v > 0) scale = v; } }
    if (b[i] === 0x44 && b[i + 1] === 0x89){ const s = vint(i + 2); if (s.v === 4 || s.v === 8){ const dv = new DataView(b.buffer, b.byteOffset + i + 2 + s.n, s.v); const d = s.v === 4 ? dv.getFloat32(0) : dv.getFloat64(0); if (d > 0 && isFinite(d)){ dur = d; break; } } }
  }
  return dur ? Math.round(dur * scale / 1e9 * 10) / 10 : 0;
}
async function mkvDuration(url){
  try { const r = await fetch(url, { headers: { Range: 'bytes=0-262143' } }); if (r.status !== 206 && r.status !== 200) return 0;
    if (r.status === 200){ const rd = r.body.getReader(); const parts = []; let got = 0; while (got < 262144){ const x = await rd.read(); if (x.done) break; parts.push(x.value); got += x.value.length; } try { rd.cancel(); } catch(_){} const b = new Uint8Array(got); let o = 0; parts.forEach(p => { b.set(p, o); o += p.length; }); return mkvDur(b); }
    return mkvDur(new Uint8Array(await r.arrayBuffer())); } catch(_){ return 0; }
}
async function measureDur(url){
  if (/\.(ts|m2ts|mts)([?#]|$)/i.test(url || '')){ const d = await tsDuration(url); if (d > 0) return d; }
  if (/\.(mkv|mk3d|webm)([?#]|$)/i.test(url || '')){ const d = await mkvDuration(url); if (d > 0) return d; }
  return measureDurVideo(url);
}
function measureDurVideo(url){
  return new Promise(res => {
    const v = document.createElement('video'); v.preload = 'metadata'; v.muted = true;
    const done = d => { clearTimeout(tm); v.removeAttribute('src'); try { v.load(); } catch(_){} res(d); };
    const tm = setTimeout(() => done(0), 25000);
    v.onloadedmetadata = () => done(isFinite(v.duration) ? Math.round(v.duration * 10) / 10 : 0);
    v.onerror = () => done(0);
    v.src = url;
  });
}
const isFileUrl = u => /^https?:\/\//i.test(String(u||'').trim()) && !/youtube|youtu\.be|vimeo|drive\.google|<iframe/i.test(u);
const lvEp = it => { const t = byId(it.titleId); return +it.season > 0 ? (t?.seasons||[]).find(s => +s.number === +it.season)?.episodes?.find((e, i) => +(e.number || i+1) === +it.episode) : null; };
function lvResolve(it){
  const t = byId(it.titleId); if (!t) return it;
  if (+it.season > 0){ const ep = lvEp(it); return ep ? { ...it, url: isFileUrl(ep.url) ? ep.url.trim() : it.url, subs: (ep.subs||'').trim() || it.subs } : it; }
  return { ...it, url: isFileUrl(t.url) ? t.url.trim() : it.url, subs: (t.subs||'').trim() || it.subs };
}
function liveSchedule(ch, data){
  const all = (data || lvSrc()).ads.filter(a => +a.dur > 1 && /^https?:/.test(a.url||''));
  // un bumper "solo en este canal" entra a la rotación de ESE canal (como los demás, sin salir siempre);
  // "dónde" limita en qué tandas puede aparecer: al final de los programas, en los cortes, o en ambos
  const ads = all.filter(a => !a.only), mine = all.filter(a => a.only && a.only === ch.id);
  const want = Math.max(0, +(ch.adsPerBreak ?? 2));
  const segs = [], blocks = []; let t = 0, kE = 0, kC = 0;
  const add = s => { segs.push({ ...s, start: t }); t += s.to - s.from; };
  (ch.items||[]).forEach((raw, i) => {
    const it = lvResolve(raw); const dur = +it.dur || 0;
    if (dur < 5 || !/^https?:/.test(it.url||'')) return;
    const start = t;
    const pod = kind => {
      const pool = all.filter(a => !a.only || (a.only === ch.id && ((a.where || 'end') === 'both' || (a.where || 'end') === kind)));   // en el orden de la lista, como las demás
      const per = Math.min(want, pool.length); if (per <= 0) return;
      const k = kind === 'cut' ? kC++ : kE++;
      for (let j = 0; j < per; j++){ const a = pool[(k*per + j) % pool.length]; add({ ad:true, url:a.url, from:0, to:+a.dur, i, name:a.name }); }
    };
    const cuts = [...new Set((it.breaks||[]).map(Number).filter(b => b > 20 && b < dur - 20))].sort((a,b) => a-b);
    let prev = 0;
    for (const c of cuts){ add({ ad:false, url:it.url, subs:it.subs || '', from:prev, to:c, i }); pod('cut'); prev = c; }
    add({ ad:false, url:it.url, subs:it.subs || '', from:prev, to:dur, i }); const pe = t; pod('end');   // entre un programa y el siguiente siempre va una tanda
    blocks.push({ it: raw, i, start, end: pe });   // la tanda del final queda aparte: no cuenta como parte del programa en la guía
  });
  return { segs, blocks, cycle: t };
}
function lvPlan(ch, data){
  const sc = liveSchedule({ ...ch, plan: null }, data);
  return { cycle: Math.round(sc.cycle * 1000) / 1000, segs: sc.segs.map(x => x.ad ? { a: 1, u: x.url, f: 0, t: +x.to, i: x.i } : { f: +x.from, t: +x.to, i: x.i }) };
}
function liveNow(ch, data){
  const sc = liveSchedule(ch, data); if (!sc.cycle) return null;
  const now = Date.now();
  const t = ((((now - (+ch.epoch||0)) / 1000) % sc.cycle) + sc.cycle) % sc.cycle;
  const seg = sc.segs.filter(s => s.start <= t).pop();
  let bi = sc.blocks.findIndex(x => t >= x.start && t < x.end), pod = false;
  // en la tanda entre programas no hay programa "al aire": se muestra el que viene
  if (bi < 0 && sc.blocks.length){ pod = true; bi = sc.blocks.findIndex(x => x.start > t); if (bi < 0) bi = 0; }
  const b = sc.blocks[bi];
  // los que siguen, con su hora real
  const next = []; let base = now - t * 1000;
  for (let n = 0, j = bi; n < 8 && sc.blocks.length; n++){ const x = sc.blocks[j]; next.push({ ...x, s: base + x.start*1000, e: base + x.end*1000 }); j++; if (j >= sc.blocks.length){ j = 0; base += sc.cycle*1000; } }
  return { sc, t, seg, b, pod, left: b ? (pod ? b.end - b.start : b.end - t) : 0, wait: pod && b ? ((b.start - t) % sc.cycle + sc.cycle) % sc.cycle : 0, next };
}
const lvName = it => byId(it.titleId)?.title || it.label || 'Programa';
const lvSub = it => { if (!it.titleId) return it.sub || 'Performance'; if (+it.season > 0){ const ep = lvEp(it); return `T${it.season} · E${it.episode}${ep?.title ? ' · ' + ep.title : ''}`; } return 'Película'; };
const lvLabel = it => `${lvName(it)} · ${lvSub(it)}`;
const lvThumb = it => { if (it.thumb) return it.thumb; const t = byId(it.titleId); return lvEp(it)?.thumb || t?.thumbWide || t?.backdrop || t?.bannerImage || ''; };
const autoBreaks = dur => dur > 600 ? [Math.round(dur/3), Math.round(dur*2/3)] : [];

/* estilos de subtítulos de la época: mismas medidas que ccSpec() en Live.kt (proporción del alto del cuadro 4:3) */
const CC_STYLES = [
  { id:'cc608', name:'Closed caption de TV', era:'EE.UU. · 1990–2006', desc:'El clásico de FOX y las cadenas: mayúsculas, letra de ancho fijo, blanco sobre cajas negras. Aparece de a bloques.', mono:1, upper:1, box:1, size:.0493, bottom:.093, bottomLogo:.173 },
  { id:'cc608mixed', name:'Closed caption con minúsculas', era:'EE.UU. · fines de los 90 en adelante', desc:'El mismo closed caption, pero con mayúsculas y minúsculas, como lo empezaron a hacer algunos subtituladores.', mono:1, upper:0, box:1, size:.0493, bottom:.093, bottomLogo:.173 },
  { id:'rollup', name:'Closed caption en vivo (roll-up)', era:'Noticieros y deportes', desc:'Las líneas suben de a una desde abajo, como en los noticieros y transmisiones en vivo. Quedan las últimas 3.', mono:1, upper:1, box:1, size:.0493, bottom:.093, bottomLogo:.173, left:1 },
  { id:'teletext', name:'Teletexto (página 888)', era:'Europa · TV analógica', desc:'Subtítulos del teletexto: cajas negras y colores para distinguir quién habla (blanco, amarillo, celeste).', mono:1, upper:0, box:1, size:.046, bottom:.08, bottomLogo:.16, multi:1 },
  { id:'dvd', name:'DVD de la época', era:'DVD · 2000–2005', desc:'Letra blanca en negrita con borde negro, sin caja, como los subtítulos de los DVD.', mono:0, upper:0, box:0, size:.056, bottom:.06, bottomLogo:.15, outline:1, color:'#fff' },
  { id:'mtv', name:'MTV', era:'Especiales y documentales de MTV', desc:'Kabel blanca con borde negro fino, mayúsculas y minúsculas, como los subtítulos de los especiales de MTV.', mono:0, upper:0, box:0, size:.05648, bottom:.084, bottomLogo:.084, outline:1, color:'#fff', kabel:1, lh:1.655, sy:1.045, stroke:.116 },
  { id:'dvdyellow', name:'DVD / VHS amarillo', era:'DVD y VHS subtitulados', desc:'La versión amarilla con borde negro que usaban muchas ediciones subtituladas.', mono:0, upper:0, box:0, size:.056, bottom:.06, bottomLogo:.15, outline:1, color:'#f7e43a' }
];
const ccStyleOf = id => CC_STYLES.find(x => x.id === id) || CC_STYLES[0];
/** Subtítulos de series y películas (web, celular y tele): estilo MTV por defecto; se cambia en Panel → Sitio. */
const subCfg = () => { const s = S.site || {}; const n = (v, d, a, b) => Math.min(b, Math.max(a, isFinite(+v) && v !== '' && v != null ? +v : d));
  return { style: s.subStyle || 'mtv', scale: n(s.subScale, 1, .6, 1.8), scaleTv: n(s.subScaleTv, 1, .6, 1.8), lift: n(s.subLift, 0, 0, .15) }; };
const CC_SAMPLE = ['Paris: ¿Qué es Wal-Mart?', '¿Venden cosas para la pared?'];
/* ---------- screen bugs (PNG de pantalla completa, se usan tal cual, sin recortar) ----------
   Cada PNG es un cuadro entero (16:9 o 4:3) con el logo ya ubicado. Se pone encima del programa a su tamaño real:
   los 16:9 cubren la imagen, los 4:3 cubren el cuadro 4:3 del medio. `b` = dónde está el logo (proporciones del PNG);
   `lift` = cuánto hay que subir los subtítulos (proporción del cuadro 4:3) para que queden arriba del logo. */
const BUG_BASE = 'https://reality-vault.vercel.app/bugs/';
const BUG_PRESETS = [{"id": "mtv-redondo", "name": "MTV redondo", "ar": 1.3333, "b": [0.8027, 0.5651, 0.9014, 0.6966]}, {"id": "fox-1999", "name": "FOX 1999–2013", "ar": 1.3333, "b": [0.8105, 0.849, 0.9092, 0.9076]}, {"id": "fox-2019", "name": "FOX 2019–hoy", "ar": 1.7778, "b": [0.8693, 0.8611, 0.9573, 0.9426]}, {"id": "mtv-latam-2021", "name": "MTV Europa / Latinoamérica / Brasil 2021", "ar": 1.7778, "b": [0.0648, 0.075, 0.1539, 0.1625]}, {"id": "mtv-2021", "name": "MTV 2021–hoy", "ar": 1.7778, "b": [0.8594, 0.8463, 0.9255, 0.925]}, {"id": "mtv-ucrania", "name": "MTV Ucrania 2011–2013", "ar": 1.3333, "b": [0.068, 0.0773, 0.1613, 0.1538]}, {"id": "mtv-usa-2014", "name": "MTV EE.UU. 2014–hoy", "ar": 1.7778, "b": [0.8695, 0.8597, 0.9367, 0.9347]}].map(p => ({ ...p, u: BUG_BASE + p.id + '.png' }));
const lvBugLib = () => [...BUG_PRESETS, ...((lvSrc().bugs) || [])];
function lvBugLift(ar, b){
  let x0 = b[0], x1 = b[2]; if (ar > 1.5){ x0 = (x0 - .125) / .75; x1 = (x1 - .125) / .75; }   // el 4:3 ocupa del 12,5% al 87,5% de un 16:9
  return (b[3] > .72 && x1 > .04 && x0 < .96) ? Math.min(.45, Math.round(((1 - b[1]) + .02) * 1000) / 1000) : 0;
}
// los animados llevan además la segunda imagen (`alt`): cada `every` segundos se muestra durante `hold` y vuelve a la normal
const lvBugRes = p => ({ id: p.id, u: p.u, ar: p.ar, lift: lvBugLift(p.ar, p.b), ...(p.anim && p.alt ? { alt: p.alt, every: p.every, hold: p.hold } : {}) });
/** ¿Va la segunda imagen? Sale de la hora sincronizada, así cambia al mismo tiempo en todas las pantallas (misma cuenta en LiveCore.kt). */
const lvBugAltOn = (b, ms) => !!(b && b.alt && b.every > b.hold && (ms / 1000) % b.every >= b.every - b.hold);
/** El screen bug que corresponde a un programa: el suyo, el del canal, o ninguno (se ve el logo común). */
const lvBugOf = (ch, it) => { const b = it && it.bug; if (b && b.off) return null; return b && b.u ? b : (ch.bug && ch.bug.u ? ch.bug : null); };
const lvBugVal = b => !b ? '' : b.off ? 'off' : (lvBugLib().find(x => x.u === b.u)?.id || '');
function ccHtml(st, logoBottom, lines, scale = 1, lift = 0){
  lines = lines || CC_SAMPLE;
  const lc = st.upper ? lines.map(l => l.toUpperCase()) : lines;
  const color = st.multi ? ['#fff','#ff0','#0ff'] : [st.color || '#fff'];
  if (st.kabel) return `<div class="cc-wrap" style="bottom:${Math.max(logoBottom ? st.bottomLogo : st.bottom, lift)*100}%;left:3.47%;transform:scaleY(${st.sy});transform-origin:50% 100%"><span class="cc-l kabel outline" style="font-size:${st.size*100*scale}cqh;line-height:${st.lh};-webkit-text-stroke:${st.stroke}em #000;color:${color[0]};text-align:center">${lc.map(esc).join('<br>')}</span></div>`;
  return `<div class="cc-wrap ${st.left ? 'left' : ''}" style="bottom:${Math.max(logoBottom ? st.bottomLogo : st.bottom, lift)*100}%">${lc.map((l, i) =>
    `<span class="cc-l ${st.mono ? 'mono' : 'sans'} ${st.box ? 'box' : ''} ${st.outline ? 'outline' : ''}" style="font-size:${st.size*100*scale}cqh;color:${color[i % color.length]}">${esc(l)}</span>`).join('')}</div>`;
}
/** La tele, en chiquito: cuadro 4:3 con el programa al aire, el logo y los subtítulos, igual que en LiveWatch. */
function lvTvHtml(ch, opts = {}){
  const nw = liveNow(ch); const it = nw?.b?.it || (ch.items||[])[0];
  const img = it ? lvThumb(it) : '';
  const pos = { tl:'top:7%;left:7%', tr:'top:7%;right:7%', bl:'bottom:7%;left:7%', br:'bottom:7%;right:7%' }[ch.logoPos || 'br'];
  const op = ch.logoOpacity ?? .35;
  const st = ccStyleOf(ch.ccStyle); const bg = lvBugOf(ch, it);
  return `<div class="lv-tv ${opts.small ? 'sm' : ''}"><div class="lv-43" ${img ? `style="background-image:url('${esc(img)}')"` : ''}>
    ${bg ? bugImgs(bg.u, bg.alt, 'lv-bugf ' + (bg.ar > 1.5 ? 'w' : '')) : ch.showLogo === false ? '' : ch.logo ? `<img class="lv-bug" src="${esc(ch.logo)}" alt="" style="${pos};opacity:${op};height:${(ch.logoSize||56)/10.8}%">` : `<b class="lv-bug lv-bugt" style="${pos};opacity:${op}">${esc((ch.name||'').toUpperCase())}</b>`}
    ${ch.captions !== false ? ccHtml(st, !bg && /^b/.test(ch.logoPos || 'br'), undefined, ch.ccScaleTv || 1, bg?.lift || 0) : ''}
  </div></div>`;
}
/** Fila de la guía de la tele, en chiquito. */
function lvGuideRowHtml(ch){
  const nw = liveNow(ch); const it = nw?.b?.it;
  const th = ch.guideImage || (it ? lvThumb(it) : '');
  const nx = nw?.next?.[1];
  return `<div class="lv-grow">
    <div class="lv-gch">${ch.logo ? `<img src="${esc(ch.logo)}" alt="">` : `<b>${esc((ch.name||'Canal').toUpperCase())}</b>`}<i>${esc(ch.number||1)}</i></div>
    <div class="lv-gth" ${th ? `style="background-image:url('${esc(th)}')"` : ''}></div>
    <div class="lv-gbk now"><small>${nw?.b ? (nw.pod ? 'TANDA · A CONTINUACIÓN' : `QUEDAN ${Math.max(1, Math.ceil(nw.left/60))} MIN`) : 'SIN PROGRAMAS'}</small><b>${esc(it ? lvName(it) : '—')}</b><span>${esc(it ? lvSub(it) : 'Agregá programas')}</span></div>
    ${nx ? `<div class="lv-gbk"><small>${clock(nx.s)} – ${clock(nx.e)}</small><b>${esc(lvName(nx.it))}</b><span>${esc(lvSub(nx.it))}</span></div>` : ''}
    <i class="lv-gnow"></i>
  </div>`;
}

const LV_STEPS = [['canal','Canal'],['programa','Programación'],['tandas','Tandas'],['pantalla','En pantalla']];
function renderLiveAdmin(){ setTimeout(lvFixLogos, 300); return S.lvEd ? renderLiveEditor() : renderLiveList(); }
function renderLiveList(){
  const L = liveData();
  return `<div class="panel-head"><h1>Canales en vivo</h1><button class="btn btn-primary" data-lv-new>+ Nuevo canal</button></div>
    <p class="lv-intro">Canales que se emiten todo el tiempo en la app de la tele, como la tele de antes: no se pausan ni se adelantan y todas las teles ven lo mismo al mismo tiempo.</p>
    ${L.channels.length ? `<div class="lv-cards">${L.channels.slice().sort((a,b) => (a.number||0)-(b.number||0)).map(ch => { const nw = liveNow(ch, L);
      return `<button class="lv-card" data-lv-open="${esc(ch.id)}">
        ${ch.guideImage ? `<span class="lv-tv lv-card-th" style="background-image:url('${esc(ch.guideImage)}')"></span>` : lvTvHtml(ch, { small: 1 })}
        <span class="lv-card-b">
          <span class="lv-card-t"><b>${esc(ch.name || 'Sin nombre')}</b><i class="lv-pill ${ch.active !== false && nw ? 'on' : ''}">${ch.active === false ? 'Apagado' : nw ? '● Al aire' : 'Sin programas'}</i></span>
          <span class="lv-card-m">Canal ${esc(ch.number||1)} · ${(ch.items||[]).length} programas${nw ? ' · ciclo de ' + hm(nw.sc.cycle) : ''}</span>
          ${nw?.b ? `<span class="lv-card-n">Ahora: ${esc(lvLabel(nw.b.it))}</span>` : ''}
        </span></button>`; }).join('')}</div>`
    : `<div class="lv-empty"><div class="lv-empty-tv">📺</div><h2>Armá tu primer canal</h2><p>Elegí series y películas, poné el logo del canal y las tandas, y se emite solo en la tele, en loop.</p><button class="btn btn-primary" data-lv-new>+ Crear un canal</button></div>`}`;
}
function renderLiveEditor(){
  const E = S.lvEd, ch = lvCh(E.id); if (!ch){ S.lvEd = null; return renderLiveList(); }
  const nw = liveNow(ch);
  const done = { canal: !!(ch.name && ch.name !== 'Nuevo canal'), programa: (ch.items||[]).some(x => +x.dur > 5), tandas: (ch.items||[]).some(x => (x.breaks||[]).length) && E.d.ads.length > 0, pantalla: !!ch.logo };
  const body = E.step === 'programa' ? lvStepPrograma(ch) : E.step === 'tandas' ? lvStepTandas(ch) : E.step === 'pantalla' ? lvStepPantalla(ch) : lvStepCanal(ch);
  return `<div class="lv-ed live-ed" data-lv-ch="${esc(ch.id)}">
    <div class="lv-ed-top">
      <button class="adm-ghost" data-lv-back>← Canales</button>
      <div class="lv-ed-title"><b>${esc(ch.name || 'Nuevo canal')}</b><span>Canal ${esc(ch.number||1)} · ${ch.active === false ? 'apagado' : 'al aire'}${E.isNew ? ' · nuevo' : ''}</span></div>
      <span class="spacer"></span>
      ${E.isNew ? '' : `<span data-row="lvdel"><button class="btn btn-danger btn-sm" data-lv-del>Eliminar</button></span>`}
      <button class="btn btn-primary" data-lv-save ${E.dirty ? '' : 'disabled'}>${E.dirty ? 'Guardar canal' : 'Guardado ✓'}</button>
    </div>
    <nav class="lv-steps">${LV_STEPS.map(([id, label], i) => `<button data-lv-step="${id}" aria-current="${E.step === id}" class="${done[id] ? 'ok' : ''}"><i>${done[id] ? '✓' : i+1}</i>${label}</button>`).join('')}</nav>
    <div class="lv-ed-grid">
      <div class="lv-ed-main">${body}</div>
      <aside class="lv-ed-side">
        <span class="lv-cap">Así se ve en la tele</span>
        ${lvTvHtml(ch)}
        <span class="lv-cap" style="margin-top:16px">En la guía</span>
        ${lvGuideRowHtml(ch)}
        ${nw ? `<span class="lv-cap" style="margin-top:16px">Ahora y después</span>
        <ol class="lv-next">${nw.next.slice(0, 6).map((x, i) => `<li class="${i === 0 ? 'now' : ''}"><time>${i === 0 && !nw.pod ? 'AHORA' : clock(x.s)}</time><span><b>${esc(lvName(x.it))}</b><small>${esc(lvSub(x.it))}</small></span></li>`).join('')}</ol>` : ''}
      </aside>
    </div>
    <div class="lv-savebar ${E.dirty ? 'on' : ''}"><span>Tenés cambios sin guardar</span><button class="btn btn-line" data-lv-discard>Descartar</button><button class="btn btn-primary" data-lv-save>Guardar canal</button></div>
  </div>`;
}
function lvStepCanal(ch){
  return `<section class="lv-sec"><h2>El canal</h2><p class="lv-help">El nombre y el número con los que aparece en la guía de la tele.</p>
    <div class="lv-row2">
      <label class="field"><span>Nombre</span><input class="input" data-lv-f="name" value="${esc(ch.name === 'Nuevo canal' ? '' : ch.name || '')}" placeholder="Ej: Simple Life TV"></label>
      <label class="field lv-num"><span>Número</span><input class="input" type="number" min="1" data-lv-f="number" value="${esc(ch.number||1)}"></label>
    </div>
    <label class="field"><span>Programa continuo 24 hs en la guía (opcional)</span><input class="input" data-lv-f="guideTitle" value="${esc(ch.guideTitle || '')}" placeholder="Ej: Las mejores performances 24hs"></label>
    <p class="lv-help">Si lo completás, la guía muestra el canal como un solo programa que dura todo el día, con ese nombre, y adentro suenan tus videos. Si lo dejás vacío y el canal tiene casi solo videos sueltos, se usa “Las mejores performances 24hs”.</p>
    <label class="lv-switch"><input type="checkbox" data-lv-f="active" ${ch.active !== false ? 'checked' : ''}><i></i><span><b>Al aire</b><small>Si lo apagás, desaparece de la guía de la tele.</small></span></label>
  </section>
  <section class="lv-sec"><h2>Logo del canal</h2><p class="lv-help">PNG con fondo transparente. Se ve siempre encima del programa, a baja opacidad, y desaparece en las tandas. La posición y la opacidad se eligen en “En pantalla”.</p>
    <div class="lv-slot-logo">${slot('sitelogo','chlogo:'+ch.id, ch.logo, 'r31 contain', 'Subir logo del canal')}</div>
  </section>
  <section class="lv-sec"><h2>Imagen en la guía</h2><p class="lv-help">La foto que aparece al lado del nombre del canal en la guía. Si no elegís una, se usa la del programa que se está emitiendo.</p>
    <div class="lv-slot-guide">${slot('thumb','chguide:'+ch.id, ch.guideImage, 'r169', 'Elegir imagen para la guía')}</div>
    ${ch.gk && lvBugLib().some(x => x.id === ch.gk && x.custom) ? '<div><button type="button" class="btn btn-ghost btn-sm" data-bk="chart">Crear otra miniatura</button></div>' : ''}
  </section>
  <div class="lv-nextstep"><button class="btn btn-primary" data-lv-step="programa">Siguiente: programación →</button></div>`;
}
function lvStepPrograma(ch){
  const E = S.lvEd; const q = (E.q || '').toLowerCase();
  const list = S.titles.filter(t => t.status !== 'borrador' && (!q || (t.title||'').toLowerCase().includes(q))).sort((a,b) => (a.title||'').localeCompare(b.title||''));
  const pick = E.pick && byId(E.pick);
  const nw = liveNow(ch);
  return `<section class="lv-sec"><h2>Agregar a la programación</h2><p class="lv-help">Elegí una serie o película. Se agrega al final y todo se repite en loop.</p>
    <input class="input lv-search" data-lv-q value="${esc(E.q || '')}" placeholder="Buscar en el catálogo…">
    <div class="lv-posters">${list.slice(0, 60).map(t => `<button class="lv-poster ${E.pick === t.id ? 'on' : ''}" data-lv-pick="${esc(t.id)}" title="${esc(t.title)}"><span ${t.poster ? `style="background-image:url('${esc(t.poster)}')"` : ''}>${t.poster ? '' : esc(t.title)}</span><b>${esc(t.title)}</b></button>`).join('') || '<p class="lv-help">No hay resultados.</p>'}</div>
    ${pick ? `<div class="lv-pickbar"><b>${esc(pick.title)}</b>${pick.type === 'serie'
      ? `<button class="btn btn-primary btn-sm" data-lv-addt="${esc(pick.id)}" data-season="">+ Todas las temporadas</button>${(pick.seasons||[]).map(s => `<button class="btn btn-line btn-sm" data-lv-addt="${esc(pick.id)}" data-season="${esc(s.number)}">Temporada ${esc(s.number)}</button>`).join('')}`
      : `<button class="btn btn-primary btn-sm" data-lv-addt="${esc(pick.id)}" data-season="">+ Agregar película</button>`}</div>` : ''}
  </section>
  <section class="lv-sec"><h2>Videos sueltos</h2><p class="lv-help">Performances, presentaciones de premios, videoclips… Se suben directo al canal, sin crear una película en el catálogo. Podés elegir varios a la vez: MKV, MP4, TS, MOV o WebM, de cualquier tamaño. Si elegís también el subtítulo (.vtt o .srt) con el mismo nombre que el video, se le pone solo. Mientras suben, podés seguir usando el panel. Después les ponés el nombre y el evento en la lista de abajo.</p>
    <div class="lv-tools"><button class="btn btn-primary btn-sm" data-lv-clipup title="MKV, MP4, TS, MOV o WebM. Si elegís también el .vtt o .srt con el mismo nombre, se le ponen los subtítulos solos.">Subir videos</button><button class="btn btn-line btn-sm" data-lv-clipurl>Pegar enlace</button></div>
  </section>
  <section class="lv-sec"><div class="lv-sec-h"><h2>Programación</h2><span class="lv-chips"><i>${(ch.items||[]).length} programas</i>${nw ? `<i>ciclo de ${hm(nw.sc.cycle)}</i>` : ''}</span></div>
    ${(ch.items||[]).length ? `<div class="lv-tools">
      <button class="btn btn-line btn-sm" data-lv-shuffle>Mezclar el orden</button>
      <button class="btn btn-line btn-sm" data-lv-measure>Medir duraciones</button>
      <button class="btn btn-line btn-sm" data-lv-restart>Arrancar desde el primero</button>
      <span data-row="lvclear"><button class="btn btn-line btn-sm" data-lv-clear>Vaciar</button></span></div>` : ''}
    ${lvSeasonChips(ch)}
    <div class="lv-prog">${lvGroups(ch).map(g => g.items.length === 1 ? lvItemRow(ch, g.from, nw) : lvGroupHtml(ch, g, nw)).join('') || '<p class="lv-help">Todavía no hay programas. Elegí algo del catálogo de arriba.</p>'}</div>
  </section>
  ${(ch.items||[]).length ? `<div class="lv-nextstep"><button class="btn btn-primary" data-lv-step="tandas">Siguiente: tandas →</button></div>` : ''}`;
}
/* ---------- programación ordenada: bloques por serie y temporada ---------- */
// clave de cada programa: los capítulos de la misma temporada que van seguidos forman un bloque
const lvKey = it => it.titleId ? it.titleId + ':' + (+it.season || 0) : 'clip:' + it.id;
const lvKeyName = it => it.titleId ? `${lvName(it)}${+it.season > 0 ? ' · Temporada ' + it.season : ''}` : (it.label || 'Video suelto');
function lvGroups(ch){
  const out = []; (ch.items || []).forEach((it, i) => { const k = lvKey(it); const g = out[out.length - 1];
    if (g && g.key === k && it.titleId && +it.season > 0) { g.items.push(it); g.to = i; } else out.push({ key: k, from: i, to: i, items: [it] }); });
  return out;
}
function lvItemRow(ch, ii, nw){ const it = ch.items[ii];
  return `<div class="lv-pi ${(+it.dur||0) < 5 ? 'bad' : ''} ${nw?.b?.i === ii ? 'now' : ''}">
      <span class="lv-pi-n">${ii+1}</span>
      ${it.titleId ? `<span class="lv-pi-th" ${lvThumb(it) ? `style="background-image:url('${esc(lvThumb(it))}')"` : ''}></span>`
        : `<button class="lv-pi-th lv-thbtn" data-lv-clipthumb="${ii}" title="${it.thumb ? 'Cambiar miniatura' : 'Agregar miniatura (opcional)'}" ${it.thumb ? `style="background-image:url('${esc(it.thumb)}')"` : ''}>${it.thumb ? `<u data-lv-clipthumbdel="${ii}" title="Quitar miniatura">✕</u>` : '<i>+ Miniatura</i>'}</button>`}
      ${it.titleId ? `<span class="lv-pi-t"><b>${esc(lvName(it))}</b><small>${esc(lvSub(it))}${nw?.b?.i === ii ? ' · <em>al aire</em>' : ''}</small></span>`
        : `<span class="lv-pi-t lv-clip"><input class="input" data-lv-item="${ii}" data-lv-k="label" value="${esc(it.label || '')}" placeholder="Nombre (ej: Britney Spears – I'm a Slave 4 U)" aria-label="Nombre"><input class="input" data-lv-item="${ii}" data-lv-k="sub" value="${esc(it.sub || '')}" placeholder="Evento (ej: VMAs 2001)" aria-label="Evento">${nw?.b?.i === ii ? '<small><em>al aire</em></small>' : ''}</span>`}
      <label class="lv-pi-d">${(+it.dur||0) < 5 ? '<small>Sin duración</small>' : ''}<input class="input" data-lv-item="${ii}" data-lv-k="dur" value="${it.dur ? mmss(it.dur) : ''}" placeholder="mm:ss" aria-label="Duración"></label>
      <span class="lv-act"><button class="iconbtn" data-lv-pv="it:${ii}" aria-label="Ver" title="Ver"><svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path d="M7 4.8v14.4a.7.7 0 0 0 1 .6l12-7.2a.7.7 0 0 0 0-1.2L8 4.2a.7.7 0 0 0-1 .6z"/></svg></button><button class="iconbtn" data-lv-imove="${ii}" data-d="-1" ${ii===0?'disabled':''} aria-label="Subir">↑</button><button class="iconbtn" data-lv-imove="${ii}" data-d="1" ${ii===(ch.items.length-1)?'disabled':''} aria-label="Bajar">↓</button><button class="iconbtn" data-lv-idel="${ii}" aria-label="Quitar">✕</button></span>
    </div>`;
}
function lvGroupHtml(ch, g, nw){
  const E = S.lvEd; E.open = E.open || {};
  const it = g.items[0], open = !!E.open[it.id];
  const dur = g.items.reduce((a, x) => a + (+x.dur || 0), 0), bad = g.items.filter(x => (+x.dur || 0) < 5).length;
  const air = nw?.b && nw.b.i >= g.from && nw.b.i <= g.to;
  const groups = lvGroups(ch); const gi = groups.findIndex(x => x.from === g.from);
  return `<div class="lv-grp ${air ? 'now' : ''} ${bad ? 'bad' : ''}">
    <div class="lv-grp-h">
      <button class="lv-grp-tg" data-lv-gopen="${esc(it.id)}" aria-expanded="${open}"><span class="lv-grp-ar">${open ? '▾' : '▸'}</span>
        <span class="lv-pi-th" ${lvThumb(it) ? `style="background-image:url('${esc(lvThumb(it))}')"` : ''}></span>
        <span class="lv-pi-t"><b>${esc(lvKeyName(it))}</b><small>Capítulos ${esc(it.episode)}–${esc(g.items[g.items.length - 1].episode)} · ${g.items.length} capítulos · ${hm(dur)}${bad ? ` · <em class="lv-bad">${bad} sin duración</em>` : ''}${air ? ' · <em>al aire</em>' : ''}</small></span></button>
      <span class="lv-act"><button class="iconbtn" data-lv-gmove="${g.from}" data-d="-1" ${gi === 0 ? 'disabled' : ''} aria-label="Subir bloque">↑</button><button class="iconbtn" data-lv-gmove="${g.from}" data-d="1" ${gi === groups.length - 1 ? 'disabled' : ''} aria-label="Bajar bloque">↓</button><button class="btn btn-line btn-sm" data-lv-gdel="${g.from}">Quitar temporada</button></span>
    </div>
    ${open ? `<div class="lv-grp-b">${g.items.map((_, k) => lvItemRow(ch, g.from + k, nw)).join('')}</div>` : ''}
  </div>`;
}
/** Resumen de lo que hay en el canal (serie · temporada) con botón para sacar todo lo de esa temporada, esté donde esté. */
function lvSeasonChips(ch){
  const m = new Map(); (ch.items || []).forEach(it => { if (!it.titleId) return; const k = lvKey(it); const c = m.get(k) || { it, n: 0 }; c.n++; m.set(k, c); });
  const clips = (ch.items || []).filter(it => !it.titleId).length;
  if (m.size + (clips ? 1 : 0) < 2) return '';
  return `<div class="lv-sum"><small>En el canal:</small>${[...m.entries()].map(([k, c]) => `<span class="lv-sumc">${esc(lvKeyName(c.it))} <i>${c.n}</i><button data-lv-kdel="${esc(k)}" title="Quitar todo">✕</button></span>`).join('')}${clips ? `<span class="lv-sumc">Videos sueltos <i>${clips}</i><button data-lv-kdel="clip:" title="Quitar todos los videos sueltos">✕</button></span>` : ''}</div>`;
}
function lvStepTandas(ch){
  const A = S.lvEd.d.ads; const per = +(ch.adsPerBreak ?? 2);
  return `<section class="lv-sec"><h2>Publicidades</h2><p class="lv-help">Por defecto se comparten entre todos los canales y rotan en este orden. Si elegís “Solo en…” en una publicidad, es un bumper de ese canal: entra en la rotación de ese canal, en el lugar que marques (final de los programas, cortes o ambos), y no sale en los otros. No suena siempre: aparece de vez en cuando, como las demás. MP4 con audio AAC.</p>
    <div class="lv-tools"><button class="btn btn-primary btn-sm" data-lv-adup>Subir publicidad</button><button class="btn btn-line btn-sm" data-lv-adurl>Pegar enlace</button></div>
    <div class="lv-ads">${A.map((a, ai) => `<div class="lv-ad ${(+a.dur||0) < 1 ? 'bad' : ''}">
      <button class="lv-adpv" data-lv-pv="ad:${ai}" title="Ver publicidad" aria-label="Ver publicidad"><video src="${esc(lvWebUrl(a.url))}#t=1" preload="metadata" muted playsinline></video><i><svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path d="M7 4.8v14.4a.7.7 0 0 0 1 .6l12-7.2a.7.7 0 0 0 0-1.2L8 4.2a.7.7 0 0 0-1 .6z"/></svg></i></button>
      <input class="input" data-lv-ad="${ai}" data-lv-k="name" value="${esc(a.name||'')}" placeholder="Nombre (ej: Coca-Cola 2003)">
      <input class="input lv-ad-d" data-lv-ad="${ai}" data-lv-k="dur" value="${a.dur ? mmss(a.dur) : ''}" placeholder="mm:ss" aria-label="Duración">
      <span class="lv-act"><button class="iconbtn" data-lv-admove="${ai}" data-d="-1" ${ai===0?'disabled':''} aria-label="Subir">↑</button><button class="iconbtn" data-lv-pv="ad:${ai}" aria-label="Ver" title="Ver"><svg viewBox="0 0 24 24" width="14" height="14" fill="currentColor"><path d="M7 4.8v14.4a.7.7 0 0 0 1 .6l12-7.2a.7.7 0 0 0 0-1.2L8 4.2a.7.7 0 0 0-1 .6z"/></svg></button><button class="iconbtn" data-lv-addel="${ai}" aria-label="Quitar">✕</button></span>
      <div class="lv-ad-opt"><label><span>Se emite en</span><select class="input" data-lv-ad="${ai}" data-lv-k="only"><option value="">Todos los canales (rota)</option>${(S.lvEd.d.channels || []).map(c => `<option value="${esc(c.id)}" ${a.only === c.id ? 'selected' : ''}>Solo en ${esc(c.name || 'canal')}</option>`).join('')}</select></label>
      ${a.only ? `<label><span>Dónde</span><select class="input" data-lv-ad="${ai}" data-lv-k="where"><option value="end" ${(a.where || 'end') === 'end' ? 'selected' : ''}>Al final de cada programa</option><option value="cut" ${a.where === 'cut' ? 'selected' : ''}>En los cortes del medio</option><option value="both" ${a.where === 'both' ? 'selected' : ''}>Final y cortes</option></select></label>` : ''}</div>
    </div>`).join('') || '<p class="lv-help">Sin publicidades todavía: el canal se emite sin tandas.</p>'}</div>
  </section>
  <section class="lv-sec"><h2>Publicidades por tanda</h2>
    <div class="lv-seg">${[0,1,2,3,4,5].map(n => `<button data-lv-per="${n}" aria-pressed="${per === n}">${n === 0 ? 'Sin tandas' : n}</button>`).join('')}</div>
    <p class="lv-help"><b>Entre un programa y el siguiente siempre va una tanda</b> con esta cantidad de publicidades. Dentro de cada programa, solo en los cortes que marques vos.</p>
  </section>
  <section class="lv-sec"><div class="lv-sec-h"><h2>Dónde corta cada programa</h2><span class="lv-tools"><span data-row="lvnocuts"><button class="btn btn-line btn-sm" data-lv-nocuts>Quitar todos los cortes</button></span><button class="btn btn-line btn-sm" data-lv-auto>Poner cortes a 1/3 y 2/3 en todos</button></span></div>
    <p class="lv-help">Sin cortes, el programa va entero. Tocá la barra para poner un corte en ese minuto; tocá un corte para sacarlo. También podés escribirlos (ej: 7:00, 14:30).</p>
    <div class="lv-cuts">${(ch.items||[]).map((it, ii) => { const d = +it.dur || 0;
      return `<div class="lv-cut ${d < 5 ? 'bad' : ''}">
        <span class="lv-cut-t"><b>${esc(lvName(it))}</b><small>${esc(lvSub(it))} · ${d ? mmss(d) : 'sin duración'}</small></span>
        <div class="lv-bar" data-lv-bar="${ii}" ${d < 5 ? 'aria-disabled="true"' : ''}>${(it.breaks||[]).filter(b => b < d).map(b => `<button class="lv-mk" data-lv-mk="${ii}" data-at="${b}" style="left:${b/d*100}%" title="Corte en ${mmss(b)} (tocá para sacarlo)"><span>${mmss(b)}</span></button>`).join('')}</div>
        <input class="input lv-cut-in" data-lv-item="${ii}" data-lv-k="breaks" value="${esc((it.breaks||[]).map(mmss).join(', '))}" placeholder="7:00, 14:00" aria-label="Cortes">
      </div>`; }).join('') || '<p class="lv-help">Primero agregá programas.</p>'}</div>
  </section>
  <div class="lv-nextstep"><button class="btn btn-primary" data-lv-step="pantalla">Siguiente: en pantalla →</button></div>`;
}
function lvBugSel(cur, attr, extra, mixed){
  const v = mixed ? '__mix' : lvBugVal(cur);
  return `<select class="input lv-bsel" ${attr} ${extra || ''}>${mixed ? '<option value="__mix" selected disabled>Distintos</option>' : ''}<option value="" ${v === '' ? 'selected' : ''}>El del canal</option><option value="off" ${v === 'off' ? 'selected' : ''}>Sin screen bug (logo común)</option>${lvBugLib().map(x => `<option value="${esc(x.id)}" ${v === x.id ? 'selected' : ''}>${esc(x.name)}</option>`).join('')}</select>`;
}
/* ---------- crear un screen bug con el logo de Reality Vault ----------
   Se escribe la palabra (MUSIC, TV…) y se arma el PNG de cuadro entero acá mismo: el logo original, la palabra abajo de
   "VAULT" con la misma fuente del sitio, y si se quiere, una segunda versión en el otro color para la animación. */
const BK_EVERY = [[60,'1 minuto'],[120,'2 minutos'],[180,'3 minutos'],[300,'5 minutos'],[600,'10 minutos'],[900,'15 minutos']];
const BK_HOLD = [[3,'3 segundos'],[5,'5 segundos'],[8,'8 segundos'],[12,'12 segundos']];
const BK_COL = { b: { css: '#fff', op: .62, src: '/bugs/rv-logo-blanco.png' }, a: { css: 'rgb(237,239,15)', op: .88, src: '/site-logo.png' } };
let bkReady = null;
function bkAssets(){
  return bkReady = bkReady || Promise.all([document.fonts.load('700 200px "Gravity Grotesk"', 'ABC'), ...Object.values(BK_COL).map(c => new Promise((ok, ko) => { const i = new Image(); i.onload = () => { c.img = i; ok(); }; i.onerror = () => ko(new Error('No se pudo cargar el logo')); i.src = c.src; }))]).catch(e => { bkReady = null; throw e; });
}
const bkText = t => String(t || '').replace(/\s+/g, ' ').trim().toUpperCase();
/** Carga el logo de una serie (o uno subido) y lo recorta al borde. Queda listo para pintarlo de cualquier color. */
const bkLogos = new Map();
function bkLogo(src){
  if (bkLogos.has(src)) return bkLogos.get(src);
  const get = u => new Promise((ok, ko) => { const i = new Image(); if (/^https?:/.test(u)) i.crossOrigin = 'anonymous'; i.onload = () => ok(i); i.onerror = ko; i.src = u; });
  const p = get(src).catch(e => { if (!/^https?:/.test(src)) throw e; return get(src + (src.includes('?') ? '&' : '?') + 'cors=1'); }).then(im => {   // si el navegador ya la tenía guardada sin permiso, se vuelve a pedir
    const k = Math.min(1, 1400 / Math.max(im.naturalWidth, im.naturalHeight)) || 1, w = Math.round((im.naturalWidth || 900) * k), h = Math.round((im.naturalHeight || 300) * k);
    const c = document.createElement('canvas'); c.width = w; c.height = h; const x = c.getContext('2d'); x.drawImage(im, 0, 0, w, h); const D = x.getImageData(0, 0, w, h), d = D.data;
    // si vino con fondo liso en vez de transparente, se le saca el color de las esquinas
    const cs = [0, w - 1, (h - 1) * w, h * w - 1].map(q => q * 4);
    if (cs.every(q => d[q + 3] > 250)){ const bg = [0, 1, 2].map(n => cs.reduce((a, q) => a + d[q + n], 0) / 4); for (let q = 0; q < d.length; q += 4) d[q + 3] = Math.min(255, Math.max(0, Math.hypot(d[q] - bg[0], d[q + 1] - bg[1], d[q + 2] - bg[2]) - 18) * 3); }
    let x0 = w, y0 = h, x1 = -1, y1 = -1; const hist = new Uint32Array(256); let n = 0;
    for (let q = 0, t = 0; q < d.length; q += 4, t++){ const lum = (d[q] * 54 + d[q + 1] * 183 + d[q + 2] * 19) >> 8; d[q] = lum; if (d[q + 3] < 16) continue;
      const X = t % w, Y = (t / w) | 0; if (X < x0) x0 = X; if (X > x1) x1 = X; if (Y < y0) y0 = Y; if (Y > y1) y1 = Y; if (d[q + 3] > 200){ hist[lum]++; n++; } }
    if (x1 < x0) throw new Error('Ese logo está vacío');
    const pct = f => { let a = 0, v = 0; while (v < 255 && (a += hist[v]) < n * f) v++; return v; }; const lo = pct(.05), hi = pct(.95), mid = pct(.5);
    // un logo de un solo tono se pinta liso; si mezcla claros y oscuros (contornos, sombras), se respeta el dibujo
    return { D, w, h, x0, y0, cw: x1 - x0 + 1, ch: y1 - y0 + 1, lo, hi, auto: hi - lo < 70 ? 'liso' : (mid - lo) / (hi - lo) < .3 ? 'inv' : 'det' };
  }).catch(e => { bkLogos.delete(src); throw /vacío/.test(e?.message) ? e : new Error('No se pudo leer ese logo. Descargalo y subilo como PNG.'); });
  bkLogos.set(src, p); p.then(v => { p.v = v; }, () => {}); return p;
}
function bkTint(L, css, mode){
  const c = document.createElement('canvas'); c.width = L.cw; c.height = L.ch; const x = c.getContext('2d'), O = x.createImageData(L.cw, L.ch), o = O.data, d = L.D.data, [R, G, B] = css === '#fff' ? [255, 255, 255] : css.match(/\d+/g).map(Number);
  for (let y = 0, q = 0; y < L.ch; y++) for (let X = 0; X < L.cw; X++, q += 4){ const z = ((y + L.y0) * L.w + X + L.x0) * 4; let a = d[z + 3];
    if (mode !== 'liso'){ let t = (d[z] - L.lo) / Math.max(1, L.hi - L.lo); if (mode === 'inv') t = 1 - t; t = Math.min(1, Math.max(0, (t - .15) / .4)); a *= t * t * (3 - 2 * t); }
    o[q] = R; o[q + 1] = G; o[q + 2] = B; o[q + 3] = a; }
  x.putImageData(O, 0, 0); return c;
}
/** La palabra, en la fuente del sitio y un poco más gruesa. Devuelve su ancho (a 109 px de alto) y cómo dibujarla. */
function bkWord(x, text, css){
  const F = px => `700 ${px}px "Gravity Grotesk"`; x.font = F(1000); const size = 102 / x.measureText('I').actualBoundingBoxAscent * 1000; x.font = F(size);
  const ch = [...text], adv = ch.map((q, i) => i < ch.length - 1 ? x.measureText(q + ch[i + 1]).width - x.measureText(ch[i + 1]).width + 1.5 : 0);
  const l = x.measureText(ch[0]).actualBoundingBoxLeft, w = l + adv.reduce((a, b) => a + b, 0) + x.measureText(ch[ch.length - 1]).actualBoundingBoxRight + 7;
  return { w, draw(X, Y, k){ x.save(); x.translate(X, Y); x.scale(k, k); x.font = F(size); x.fillStyle = x.strokeStyle = css; x.lineWidth = 7; x.lineJoin = 'round';
    let px = 3.5 + l; ch.forEach((q, i) => { x.strokeText(q, px, 105.5); x.fillText(q, px, 105.5); px += adv[i]; }); x.restore(); } };
}
/** El logo con la palabra abajo, en la escala del logo original (900 px de ancho, "VAULT" de x=437 a x=900). */
function bkLockup(m, col){
  const text = bkText(m.text), c = document.createElement('canvas'), x = c.getContext('2d'); c.width = 900; c.height = 560;
  const L = m.logo && bkLogos.get(m.logo.src)?.v;
  if (L){   // logo de una serie: parecido en tamaño al de Reality Vault, y la palabra centrada abajo
    const r = L.cw / L.ch; let w = Math.min(900, Math.sqrt(180000 * r)), h = w / r; if (h > 330){ h = 330; w = h * r; }
    const W = text ? bkWord(x, text, col.css) : null, k = W ? Math.min(.85, Math.max(w, 400) / W.w) : 0, tw = W ? W.w * k : 0, cw = Math.max(w, tw);
    let t = bkTint(L, col.css, m.logo.mode || L.auto); while (t.width > w * 2){ const z = document.createElement('canvas'); z.width = Math.ceil(t.width / 2); z.height = Math.ceil(t.height / 2); z.getContext('2d').drawImage(t, 0, 0, z.width, z.height); t = z; }
    x.imageSmoothingQuality = 'high'; x.drawImage(t, (cw - w) / 2, 0, w, h); if (W) W.draw((cw - tw) / 2, h + 24, k);
    return { c, w: Math.ceil(cw), h: Math.ceil(W ? h + 24 + 109 * k + 3 : h) };
  }
  x.drawImage(col.img, 0, 0); if (!text) return { c, w: 900, h: 137 };
  // entra abajo de VAULT (achicándola un poco si hace falta); si es muy larga, baja un renglón y usa todo el ancho del logo
  const W = bkWord(x, text, col.css); let k = Math.min(1, 463 / W.w), top = 129; if (k < .7){ k = Math.min(1, 900 / W.w); top = 148; }
  W.draw(900 - W.w * k, top, k); return { c, w: 900, h: Math.ceil(top + 109 * k + 3) };
}
/** El PNG de cuadro entero, con el logo en su esquina. */
function bkFrame(m, colKey){
  const col = BK_COL[colKey], w43 = m.ar === '43', W = w43 ? 1440 : 1920, H = 1080, z = (w43 ? 290 : 310) / 900;
  const { c, w: lw, h } = bkLockup(m, col), w = Math.round(lw * z), hh = Math.round(h * z);
  const half = document.createElement('canvas'); half.width = w * 2; half.height = hh * 2; const hx = half.getContext('2d'); hx.imageSmoothingQuality = 'high'; hx.drawImage(c, 0, 0, lw, h, 0, 0, w * 2, hh * 2);
  const out = document.createElement('canvas'); out.width = W; out.height = H; const x = out.getContext('2d'); x.imageSmoothingQuality = 'high'; x.globalAlpha = col.op;
  const X = m.pos[1] === 'l' ? Math.round(W * .043) : W - Math.round(W * .043) - w, Y = m.pos[0] === 't' ? Math.round(H * .065) : H - Math.round(H * .065) - hh;
  x.drawImage(half, X, Y, w, hh);
  return { c: out, ar: Math.round(W / H * 10000) / 10000, b: [X / W, Y / H, (X + w) / W, (Y + hh) / H].map(v => Math.round(v * 10000) / 10000) };
}
/** Un screen bug subido como PNG de cuadro entero: se le saca el logo (recortado y sin la transparencia de pantalla). */
const bkRaws = new Map();
function bkRaw(u){
  if (bkRaws.has(u)) return bkRaws.get(u);
  const get = v => new Promise((ok, ko) => { const i = new Image(); i.crossOrigin = 'anonymous'; i.onload = () => ok(i); i.onerror = () => ko(new Error('No se pudo leer el screen bug')); i.src = v; });
  const p = get(u).catch(() => get(u + (u.includes('?') ? '&' : '?') + 'cors=1')).then(im => {
    const w = im.naturalWidth, h = im.naturalHeight, c = document.createElement('canvas'); c.width = w; c.height = h; const x = c.getContext('2d'); x.drawImage(im, 0, 0); const d = x.getImageData(0, 0, w, h).data;
    let x0 = w, y0 = h, x1 = -1, y1 = -1, mx = 0, n = 0, sum = 0; for (let q = 3, t = 0; q < d.length; q += 4, t++){ const a = d[q]; if (a < 12) continue; const X = t % w, Y = (t / w) | 0; if (X < x0) x0 = X; if (X > x1) x1 = X; if (Y < y0) y0 = Y; if (Y > y1) y1 = Y; if (a > mx) mx = a; if (a > 90){ n++; sum += (d[q - 3] * 54 + d[q - 2] * 183 + d[q - 1] * 19) >> 8; } }
    if (x1 < x0) throw new Error('Ese screen bug está vacío');
    const cw = x1 - x0 + 1, ch = y1 - y0 + 1, k = Math.min(3, 900 / cw), light = n && sum / n > 110, mk = hole => { const o = document.createElement('canvas'); o.width = cw; o.height = ch; const g = o.getContext('2d'), I = x.getImageData(x0, y0, cw, ch), z = I.data; for (let q = 0; q < z.length; q += 4){ let a = Math.min(255, z[q + 3] * 255 / mx); if (hole && light) a *= Math.min(1, Math.max(0, (((z[q] * 54 + z[q + 1] * 183 + z[q + 2] * 19) >> 8) - 40) / 80)); z[q + 3] = a; } g.putImageData(I, 0, 0); const b = document.createElement('canvas'); b.width = Math.round(cw * k); b.height = Math.round(ch * k); const f = b.getContext('2d'); f.imageSmoothingQuality = 'high'; f.drawImage(o, 0, 0, b.width, b.height); return b; };
    return { logo: mk(false), mask: mk(true) };   // el logo con sus colores, y su silueta para pintarlo en la miniatura
  }).catch(e => { bkRaws.delete(u); throw e; });
  bkRaws.set(u, p); p.then(v => { p.v = v; }, () => {}); return p;
}
/** De dónde sale el logo de un screen bug propio: lo que se escribió en el creador, o el PNG subido. */
const bkSrc = p => p.mk || { raw: p.u, base: 'b', text: '' };
/** El mismo logo solo, recortado y sin transparencia: es el logo del canal en la guía. */
function bkLogoPng(m, real){
  if (m.raw){ const v = bkRaws.get(m.raw).v, a = real ? v.logo : v.mask, o = document.createElement('canvas'); o.width = a.width; o.height = a.height; o.getContext('2d').drawImage(a, 0, 0); return o; } const { c, w, h } = bkLockup(m, BK_COL[m.base]); const o = document.createElement('canvas'); o.width = w; o.height = h; o.getContext('2d').drawImage(c, 0, 0); return o; }
/* ---------- miniatura del canal ----------
   Un fondo al azar con el logo encima. La mitad de las veces usa los colores del sitio (negro, amarillo, rosa fuerte, blanco) y
   la otra mitad, una de las paletas propias. El número `art` define estilo, paleta y dibujo: el mismo número da siempre lo mismo.
   Cada paleta: `d` = el fondo oscuro, `p` = pares [fondo, letra] que se leen bien juntos. */
const BK_PAL = [
  { d: '#000000', p: [['#edef0f','#000000'],['#ff2e93','#ffffff'],['#000000','#edef0f'],['#ff2e93','#edef0f'],['#ffffff','#ff2e93'],['#000000','#ff2e93'],['#ffffff','#000000']] },
  { d: '#050505', p: [['#cef932','#050505'],['#0381ed','#050505'],['#ff9ff3','#ff0c31'],['#fc7b00','#050505'],['#009640','#cef932'],['#ff0c31','#f3f3f0'],['#ae78d2','#050505'],['#fbd12c','#ff0c31']] },
  { d: '#3d0101', p: [['#3d0101','#ff4848'],['#ff90ca','#3d0101'],['#9b72f1','#e2f671'],['#ff4848','#3d0101'],['#e2f671','#ff4848'],['#8ce58e','#5b2fd0'],['#d9d9d9','#ff4848']] },
  { d: '#050305', p: [['#116b09','#ff7fab'],['#1f6bed','#f4ff1e'],['#6e1221','#ff7fab'],['#ff7fab','#116b09'],['#f4ff1e','#1f6bed'],['#ff1ec7','#f4ff1e'],['#c60707','#ff9fc0'],['#0759a2','#ff9fc0']] },
  { d: '#181717', p: [['#f5d000','#e50000'],['#a50000','#f5d000'],['#1d4fdc','#e0d8ca'],['#215f47','#efa0ff'],['#e0d8ca','#1d4fdc'],['#ff0000','#e0d8ca'],['#efa0ff','#c40000'],['#47e0ff','#14503a']] },
  { d: '#191414', p: [['#4100f5','#cdf564'],['#cdf564','#4100f5'],['#98f0e1','#d0127f'],['#f037a5','#191414'],['#ff4632','#191414'],['#191414','#ff4632']] },
  { d: '#020b0c', p: [['#00d4f9','#020b0c'],['#ff3c08','#f4ece2'],['#fba6f0','#6500c8'],['#e8ff00','#6500c8'],['#020b0c','#e8ff00'],['#4f35f0','#e8ff00']] },
  { d: '#5901d0', p: [['#5901d0','#fe5504'],['#fe5504','#5901d0'],['#7e149a','#ffb08a'],['#fe5504','#ffffff']] },
  { d: '#06351c', p: [['#06351c','#ffa0f0'],['#ffa0a5','#d4101c'],['#8200ff','#b4e600'],['#6ed2a0','#003087'],['#005a00','#00ff64'],['#ff6414','#4a2300'],['#4a2300','#d291ff'],['#960064','#f5ff00']] },
  { d: '#000000', p: [['#ff0046','#000000'],['#ff69b4','#000000'],['#000000','#ff69b4'],['#ff0046','#ffc2de']] },
];
const bkRnd = a => () => { a = (a + 0x6D2B79F5) | 0; let t = Math.imul(a ^ a >>> 15, 1 | a); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; };
const bkMix = (a, b, t) => 'rgb(' + [1, 3, 5].map(i => Math.round(parseInt(a.slice(i, i + 2), 16) * (1 - t) + parseInt(b.slice(i, i + 2), 16) * t)).join() + ')';
const bkPosters = new Map();
const bkPoster = u => { if (!bkPosters.has(u)) bkPosters.set(u, new Promise(ok => { setTimeout(() => ok(null), 7000); const go = (v, again) => { const i = new Image(); i.crossOrigin = 'anonymous'; i.onload = () => ok(i); i.onerror = () => again ? go(u + (u.includes('?') ? '&' : '?') + 'cors=1', false) : ok(null); i.src = v; }; go(u, true); })); return bkPosters.get(u); };
const BK_KINDS = 12;
async function bkThumb(m, art, ch){
  const W = 1280, H = 720, R = bkRnd(art), rr = (a, b) => a + R() * (b - a), pick = L => L[Math.floor(R() * L.length)], shuf = L => { L = L.slice(); for (let i = L.length - 1; i > 0; i--){ const j = Math.floor(R() * (i + 1)); [L[i], L[j]] = [L[j], L[i]]; } return L; };
  const c = document.createElement('canvas'); c.width = W; c.height = H; const x = c.getContext('2d'); x.imageSmoothingQuality = 'high';
  const mask = bkLogoPng(m), ratio = mask.width / mask.height, tinted = new Map();
  const tint = css => { if (!tinted.has(css)){ const o = document.createElement('canvas'); o.width = mask.width; o.height = mask.height; const g = o.getContext('2d'); g.drawImage(mask, 0, 0); g.globalCompositeOperation = 'source-in'; g.fillStyle = css; g.fillRect(0, 0, o.width, o.height); tinted.set(css, o); } return tinted.get(css); };
  const small = new Map(); const tintS = css => { if (!small.has(css)){ const s = tint(css), o = document.createElement('canvas'); o.width = Math.round(s.width / 2); o.height = Math.round(s.height / 2); const g = o.getContext('2d'); g.imageSmoothingQuality = 'high'; g.drawImage(s, 0, 0, o.width, o.height); small.set(css, o); } return small.get(css); };
  const fit = (bw, bh) => { const w = Math.min(bw, bh * ratio); return [w, w / ratio]; };
  const logo = (css, cx, cy, bw, bh) => { const [w, h] = fit(bw, bh); x.drawImage((w < 480 ? tintS : tint)(css), cx - w / 2, cy - h / 2, w, h); return [w, h]; };
  const at = (cx, cy, a, f) => { x.save(); x.translate(cx, cy); x.rotate(a); f(); x.restore(); };
  const rect = (css, X, Y, w, h) => { x.fillStyle = css; x.fillRect(X, Y, w, h); };
  const star = (rad, a = 0) => { x.beginPath(); for (let i = 0; i < 10; i++){ const q = i & 1 ? rad * .42 : rad, b = a + i * Math.PI / 5 - Math.PI / 2; x.lineTo(Math.cos(b) * q, Math.sin(b) * q); } x.closePath(); };
  const P = R() < .5 ? BK_PAL[0] : pick(BK_PAL.slice(1)), prs = shuf(P.p), [bg, fg] = prs[0], [b2, f2] = prs[1], cols = [...new Set(P.p.map(q => q[0]))];
  const word = bkText(m.text) || (m.raw && ch ? bkText(ch.name).slice(0, 16) : '') || bkText(m.logo ? m.logo.name : 'Reality').slice(0, 14);
  let kind = art % BK_KINDS, wall = [];
  if (kind === 0){ const ps = L => shuf([...new Set(L.filter(t => t && safeUrl(t.poster || '')).map(t => t.poster))]);   // primero los pósters de lo que pasa el canal; si son pocos, se completa con el catálogo
    const own = ps((ch?.items || []).map(it => byId(it.titleId))), all = ps(S.titles.filter(t => t.status !== 'borrador')).filter(u => !own.includes(u)); wall = (await Promise.all((own.length >= 6 ? own : [...own, ...all]).slice(0, own.length >= 6 ? 18 : 8 + own.length).map(bkPoster))).filter(Boolean); if (wall.length < 4) kind = 1 + art % (BK_KINDS - 1); }
  rect(bg, 0, 0, W, H);
  if (kind === 0){   // la pared de pósters de la portada
    const w = 176, h = 264, g = 16; let n = 0; rect('#000', 0, 0, W, H);
    at(W / 2, H / 2, -.2, () => { for (let cx = -5; cx <= 4; cx++) for (let cy = -3; cy <= 2; cy++){ const im = wall[n++ % wall.length], X = cx * (w + g), Y = cy * (h + g) + (cx & 1 ? h / 2 : 0), z = Math.max(w / im.naturalWidth, h / im.naturalHeight); x.save(); x.beginPath(); x.roundRect(X, Y, w, h, 10); x.clip(); x.drawImage(im, X + (w - im.naturalWidth * z) / 2, Y + (h - im.naturalHeight * z) / 2, im.naturalWidth * z, im.naturalHeight * z); x.restore(); } });
    rect('rgba(5,4,5,.66)', 0, 0, W, H); logo(m.base === 'b' ? '#ffffff' : '#edef0f', W / 2, H / 2, 760, 320);
  } else if (kind === 1){   // franjas en diagonal con una banda para el logo
    const L = [...new Set(cols.length > 3 ? cols : [...cols, ...P.p.map(q => q[1])])].filter(q => q !== P.d); at(W / 2, H / 2, (R() < .5 ? -1 : 1) * rr(.2, .4), () => { let y = -780, last = ''; while (y < 780){ const h = rr(30, 120); let q = pick(L); while (q === last) q = pick(L); last = q; rect(q, -900, y, 1800, h + 1); y += h; } });
    const dk = P.p.filter(q => q[0] === P.d), ink = dk.length ? pick(dk)[1] : '#ffffff', [, lh] = fit(720, 300), q = lh / 2 + 62, s = 36; x.fillStyle = P.d; x.beginPath(); x.moveTo(0, H / 2 - q + s); x.lineTo(W, H / 2 - q - s); x.lineTo(W, H / 2 + q - s); x.lineTo(0, H / 2 + q + s); x.fill(); logo(ink, W / 2, H / 2, 720, 300);
  } else if (kind === 2){   // el logo repetido, a dos tonos
    const t = tintS(bkMix(bg, fg, .2)), w = 300, h = w / ratio; at(W / 2, H / 2, -.2, () => { let row = 0; for (let y = -780; y < 780; y += h + 40, row++) for (let X = -1120 + (row & 1 ? 172 : 0); X < 1100; X += 344) x.drawImage(t, X, y, w, h); }); logo(fg, W / 2, H / 2, 760, 330);
  } else if (kind === 3){   // la estrella del logo, en anillos
    const a = rr(-.25, .25), out = shuf(cols.filter(q => q !== bg)); x.save(); x.translate(W / 2, H * .54); let i = 0; for (let q = 2300; q > 90; q *= .8, i++){ star(q, a); x.fillStyle = q > 1050 ? out[i % out.length] : i & 1 ? bg : bkMix(bg, fg === '#000000' || bg === P.d ? '#ffffff' : '#000000', .16); x.fill(); } x.restore(); logo(fg, W / 2, H / 2, 640, 280);
  } else if (kind === 4){   // puntos de revista
    let dot = pick(cols.filter(q => q !== bg && q !== fg)) || fg; x.fillStyle = dot; at(W / 2, H / 2, .4, () => { const g = 34; for (let i = -26; i <= 26; i++) for (let j = -26; j <= 26; j++){ const X = i * g + (j & 1 ? g / 2 : 0), Y = j * g * .87, px = X * Math.cos(.4) - Y * Math.sin(.4), py = X * Math.sin(.4) + Y * Math.cos(.4), q = Math.min(1, Math.max(0, (Math.hypot(px / 640, py / 360) - .7) / .65)) * g * .64; if (q > .8){ x.beginPath(); x.arc(X, Y, q, 0, 7); x.fill(); } } }); logo(fg, W / 2, H / 2, 700, 300);
  } else if (kind === 5){   // tarjetas redondeadas, cada una con su par de colores
    rect(P.d, 0, 0, W, H); const w = 300, h = 170, g = 14; let n = 0, L = []; const card = (pr, X, Y, w, h, k) => { x.save(); x.beginPath(); x.roundRect(X, Y, w, h, 16); x.fillStyle = pr[0]; x.fill(); x.clip(); logo(pr[1], X + w / 2, Y + h / 2, w * k, h * k); x.restore(); };
    const vis = P.p.filter(q => q[0] !== P.d); for (let i = 0; i < 6; i++) for (let j = 0; j < 5; j++){ if (!(n % vis.length)) L = shuf(vis); card(L[n++ % vis.length], -90 + i * (w + g) - (j & 1 ? 150 : 0), -92 + j * (h + g), w, h, .78); }
    const M = pick(vis), mw = 2 * w + 60, mh = 2 * h + g; x.fillStyle = P.d; x.fillRect(W / 2 - mw / 2 - g, H / 2 - mh / 2 - g, mw + 2 * g, mh + 2 * g); card(M, W / 2 - mw / 2, H / 2 - mh / 2, mw, mh, .8);
  } else if (kind === 6){   // etiquetas pegadas unas sobre otras
    const q = prs.find(z => z[0] !== P.d) || prs[0]; rect(q[0] === '#ffffff' ? prs.find(z => z[0] !== q[0] && z[0] !== P.d)[0] : P.d === q[1] ? '#f4f3f0' : P.d, 0, 0, W, H); const lab = (cx, cy, a, w, brd) => at(cx, cy, a, () => { const h = w / ratio, px = w * .1, py = Math.min(px, h * .28); if (brd) rect(q[1], -w / 2 - px - brd, -h / 2 - py - brd, w + 2 * (px + brd), h + 2 * (py + brd)); rect(q[0], -w / 2 - px, -h / 2 - py, w + 2 * px, h + 2 * py); logo(q[1], 0, 0, w, h); });
    const s = Math.min(290, 150 * ratio); for (let i = 0; i < 64; i++) lab(rr(20, W - 20), rr(10, H - 10), pick([-1, 1]) * R() * (R() < .25 ? 3 : .6), s); lab(W / 2, H / 2, rr(-.09, .09), fit(620, 290)[0], 9);
  } else if (kind === 7){   // columnas de color con el logo parado
    const n = pick([6, 7, 8]), w = W / n; for (let i = 0; i < n; i++){ const q = prs[i % prs.length]; rect(q[0], i * w, 0, w + 1, H); const lh = w * .52, lw = Math.min(lh * ratio, 560), step = lw + 56; x.save(); x.beginPath(); x.rect(i * w, 0, w, H); x.clip(); at(i * w + w / 2, H / 2, -Math.PI / 2, () => { for (let k = -3 + (i & 1 ? .5 : 0); k <= 3; k++) logo(q[1], k * step, 0, lw, lh); }); x.restore(); }
    const [lw, lh] = fit(620, 270); rect(P.d, W / 2 - lw / 2 - 60, H / 2 - lh / 2 - 52, lw + 120, lh + 104); const dk = P.p.filter(q => q[0] === P.d); logo(dk.length ? pick(dk)[1] : '#ffffff', W / 2, H / 2, lw, lh);
  } else if (kind === 8){   // carteles con las puntas cortadas
    rect(P.d, 0, 0, W, H); const g = 14, vis = shuf(P.p.filter(q => q[0] !== P.d)), pan = (X, Y, w, h, k) => { const s = Math.min(58, h * .32); x.beginPath(); if (k){ x.moveTo(X, Y); x.lineTo(X + w - s, Y); x.lineTo(X + w, Y + s); x.lineTo(X + w, Y + h); x.lineTo(X + s, Y + h); x.lineTo(X, Y + h - s); } else { x.moveTo(X + s, Y); x.lineTo(X + w, Y); x.lineTo(X + w, Y + h - s); x.lineTo(X + w - s, Y + h); x.lineTo(X, Y + h); x.lineTo(X, Y + s); } x.closePath(); };
    const fx = R() < .5, fy = R() < .5; [[300, 176, 730, 368, 'm'],[24, 24, 262, 138, 's'],[300, 24, 470, 138, 'w'],[784, 24, 472, 138, 'l'],[24, 176, 262, 250, 'l'],[24, 440, 262, 256, 's'],[1044, 176, 212, 176, 's'],[1044, 366, 212, 178, 'l'],[300, 558, 420, 138, 'l'],[734, 558, 522, 138, 'w']].forEach(([X, Y, w, h, t], i) => { if (fx) X = W - X - w; if (fy) Y = H - Y - h; const q = vis[i % vis.length]; pan(X, Y, w, h, i & 1); x.fillStyle = q[0]; x.fill(); const cx = X + w / 2, cy = Y + h / 2;
      if (t === 's'){ x.save(); x.translate(cx, cy + h * .02); star(Math.min(w, h) * .38, 0); x.fillStyle = q[1]; x.fill(); x.restore(); } else if (t === 'w'){ x.save(); x.font = '700 100px "Gravity Grotesk"'; const k = Math.min(w * .84 / x.measureText(word).width, h * .92 / 100); x.translate(cx, cy + 36 * k); x.scale(k, k); x.textAlign = 'center'; x.fillStyle = q[1]; x.fillText(word, 0, 0); x.restore(); } else logo(q[1], cx, cy, w * (t === 'm' ? .82 : .74), h * (t === 'm' ? .7 : .6)); });
  } else if (kind === 9){   // calco con doble contorno
    const [lw, lh] = fit(780, 340), X = (W - lw) / 2, Y = (H - lh) / 2, ring = (css, r) => { const t = tint(css); for (let i = 0; i < 120; i++) x.drawImage(t, X + Math.cos(i * Math.PI / 60) * r, Y + Math.sin(i * Math.PI / 60) * r, lw, lh); for (let q = r * .5; q > 6; q *= .5) for (let i = 0; i < 24; i++) x.drawImage(t, X + Math.cos(i * Math.PI / 12) * q, Y + Math.sin(i * Math.PI / 12) * q, lw, lh); };
    const q = pick(cols.filter(z => z !== bg && z !== '#000000' && z !== '#ffffff')) || fg, dark = P.d; const rays = 28, a0 = R(); x.fillStyle = bkMix(bg, bg === '#ffffff' ? '#000000' : '#ffffff', .14); for (let i = 0; i < rays; i += 2){ x.beginPath(); x.moveTo(W / 2, H / 2); x.lineTo(W / 2 + Math.cos(a0 + i * 2 * Math.PI / rays) * 1000, H / 2 + Math.sin(a0 + i * 2 * Math.PI / rays) * 1000); x.lineTo(W / 2 + Math.cos(a0 + (i + 1) * 2 * Math.PI / rays) * 1000, H / 2 + Math.sin(a0 + (i + 1) * 2 * Math.PI / rays) * 1000); x.fill(); }
    ring(q, 46); ring(dark, 22); x.drawImage(tint('#ffffff'), X, Y, lw, lh);
  } else if (kind === 10){   // bloque en relieve sobre una grilla finita
    const [lw, lh] = fit(560, 250), w = lw + 110, h = lh + 100, d = 96, X = (W - w - d) / 2, Y = (H - h - d) / 2; x.strokeStyle = bkMix(bg, fg, .5); x.lineWidth = 1.5; [.05, .09, .33, .36, .64, .67, .91, .95].forEach(q => { x.beginPath(); x.moveTo(W * q, 0); x.lineTo(W * q, H); x.stroke(); }); [.09, .13, .5, .54, .87, .91].forEach(q => { x.beginPath(); x.moveTo(0, H * q); x.lineTo(W, H * q); x.stroke(); });
    x.fillStyle = bkMix(fg, '#000000', fg === '#000000' ? 0 : .3); x.beginPath(); x.moveTo(X, Y); x.lineTo(X + w, Y); x.lineTo(X + w + d, Y + d); x.lineTo(X + w + d, Y + h + d); x.lineTo(X + d, Y + h + d); x.lineTo(X, Y + h); x.fill(); rect(fg, X, Y, w, h); logo(bg, X + w / 2, Y + h / 2, lw, lh);
  } else {   // la palabra gigante, con cintas pegadas encima
    const q = P.p.find(z => z[0] === P.d) || prs[0], tape = prs.find(z => z[0] !== q[0] && z[0] !== q[1]) || prs[1]; rect(q[0], 0, 0, W, H); x.font = '700 200px "Gravity Grotesk"'; const mt = x.measureText(word), asc = mt.actualBoundingBoxAscent, iw = mt.actualBoundingBoxRight + mt.actualBoundingBoxLeft; x.fillStyle = q[1]; const rows = 3, rh = (H - 60) / rows - 16; for (let i = 0; i < rows; i++){ x.save(); x.translate(30, 38 + i * (rh + 16) + rh); x.scale((W - 60) / iw, rh / asc); x.fillText(word, mt.actualBoundingBoxLeft, 0); x.restore(); }
    const lab = (cx, cy, a, w) => at(cx, cy, a, () => { const h = w / ratio, p = Math.max(14, w * .07); rect(P.d, -w / 2 - p - 7, -h / 2 - p - 7, w + 2 * p + 14, h + 2 * p + 14); rect(tape[0], -w / 2 - p, -h / 2 - p, w + 2 * p, h + 2 * p); logo(tape[1], 0, 0, w, h); });
    const s = Math.min(210, 110 * ratio); lab(rr(150, 260), rr(90, 170), rr(-.5, .5), s); lab(W - rr(150, 260), rr(90, 170), rr(-.6, .6), s); lab(rr(150, 280), H - rr(90, 160), rr(-.6, .6), s); lab(W - rr(150, 280), H - rr(90, 160), rr(-.5, .5), s); lab(W / 2, H / 2, rr(-.1, .1), fit(600, 260)[0]);
  }
  return c;
}
/** Un dibujo nuevo para un canal: que no repita el estilo que ya tenía ni el de los otros canales (mientras queden estilos libres). */
function bkArt(old, chId){
  const no = new Set(old >= 0 ? [old % BK_KINDS] : []); lvBugLib().forEach(p => Object.entries(p.thumbs || {}).forEach(([id, t]) => { if (id !== chId && no.size < BK_KINDS - 1) no.add(t.art % BK_KINDS); }));
  let a; do a = Math.floor(Math.random() * 1e6); while (no.has(a % BK_KINDS)); return a;
}
const bkOther = k => k === 'b' ? 'a' : 'b';
const bkName = m => ((m.logo ? m.logo.name : 'Reality Vault').slice(0, 30) + ' ' + bkText(m.text)).trim() + (m.ar === '43' ? ' 4:3' : '');
/** Las dos imágenes de un screen bug animado, en las vistas previas del panel (ahí la animación va más seguido, para poder verla). */
const bugImgs = (u, alt, cls) => `<img class="${cls} ${alt ? 'an0' : ''}" src="${esc(u)}" alt="">${alt ? `<img class="${cls} an1" src="${esc(alt)}" alt="">` : ''}`;
function bkHtml(){
  const m = S.lvEd && S.lvEd.mk; if (!m) return '';
  const sel = (k, L) => `<select class="input" data-bkf="${k}">${L.map(([v, t]) => `<option value="${v}" ${+m[k] === v ? 'selected' : ''}>${t}</option>`).join('')}</select>`;
  const seg = (k, L) => `<div class="lv-seg">${L.map(([v, t]) => `<button type="button" data-bk="${k}:${v}" aria-pressed="${m[k] === v}">${t}</button>`).join('')}</div>`;
  const off = m.busy ? 'disabled' : ''; const tl = S.titles.filter(t => safeUrl(t.logo || '')).sort((a, b) => (a.title || '').localeCompare(b.title || '', 'es'));
  return `<div class="lv-bk"><h3>${m.id ? 'Editar screen bug' : 'Crear screen bug'}</h3>
    <div class="lv-bk-in"><div class="lv-bk-pv"><div class="lv-tv"><div class="lv-43">${m.pv ? bugImgs(m.pv[0], m.anim ? m.pv[1] : '', 'lv-bugf ' + (m.ar === '43' ? '' : 'w')) : ''}</div></div>
      <small>${m.anim ? 'Acá la animación pasa seguido para que la veas. Al aire respeta el tiempo que elijas.' : 'Así se ve en pantalla.'}</small>
      <div class="lv-bk-th" ${m.th ? `style="background-image:url('${m.th}')"` : ''}></div>
      <div class="lv-bk-thb"><small>Miniatura del canal en la guía</small><button type="button" class="btn btn-ghost btn-sm" data-bk="art" ${off}>Otro fondo</button></div></div>
    <div class="lv-bk-f">
      <div class="field"><span>Logo</span><div class="lv-bk-l"><select class="input" data-bkf="logo"><option value="">Reality Vault</option>${m.logo && (m.logo.k === 'up' || !tl.some(t => 't:' + t.id === m.logo.k)) ? `<option value="${esc(m.logo.k)}" selected>${esc(m.logo.name)} (subido)</option>` : ''}${tl.length ? `<optgroup label="De tu catálogo">${tl.map(t => `<option value="t:${esc(t.id)}" ${m.logo?.k === 't:' + t.id ? 'selected' : ''}>${esc(t.title)}</option>`).join('')}</optgroup>` : ''}</select><button type="button" class="btn btn-ghost btn-sm" data-bk="uplogo" ${off}>Subir otro</button></div>
        ${m.logo ? '<small class="hint">Se pinta entero del color del screen bug. Si se pierde el dibujo, probá otro relleno.</small>' : ''}</div>
      ${m.logo ? `<div class="field"><span>Relleno del logo</span>${`<div class="lv-seg">${[['liso','Liso'],['det','Con detalles'],['inv','Invertido']].map(([v, t]) => `<button type="button" data-bk="mode:${v}" aria-pressed="${(m.logo.mode || 'liso') === v}">${t}</button>`).join('')}</div>`}</div>` : ''}
      <label class="field"><span>Texto debajo del logo</span><input class="input" data-bkf="text" maxlength="24" placeholder="MUSIC, TV, lo que quieras" value="${esc(m.text)}"></label>
      <div class="field"><span>Formato</span>${seg('ar', [['169','16:9'],['43','4:3 (series viejas)']])}</div>
      <div class="field"><span>Esquina</span>${seg('pos', [['tl','↖ Arriba'],['tr','↗ Arriba'],['bl','↙ Abajo'],['br','↘ Abajo']])}</div>
      <div class="field"><span>Color normal</span>${seg('base', [['b','Blanco'],['a','Amarillo']])}</div>
      <label class="lv-switch"><input type="checkbox" data-bkf="anim" ${m.anim ? 'checked' : ''}><i></i><span><b>Animación</b><small>Pasa al ${m.base === 'b' ? 'amarillo' : 'blanco'} por unos segundos y vuelve al normal</small></span></label>
      ${m.anim ? `<div class="lv-bk-t"><label class="field"><span>Cada</span>${sel('every', BK_EVERY)}</label><label class="field"><span>Durante</span>${sel('hold', BK_HOLD)}</label></div>` : ''}
      <small class="hint">Al usarlo, este logo queda también como logo del canal, con esta miniatura en la guía (cada canal tiene la suya), y lo usan todas las series del canal.</small>
      <div class="lv-bk-b">${m.id ? `<button type="button" class="btn btn-primary" data-bk="save" ${off}>${m.busy ? 'Guardando…' : 'Guardar cambios'}</button>` : `<button type="button" class="btn btn-primary" data-bk="use" ${off}>${m.busy ? 'Creando…' : 'Crear y usar en este canal'}</button><button type="button" class="btn btn-ghost" data-bk="save" ${off}>Solo crear</button>`}<button type="button" class="btn btn-ghost" data-bk="close" ${off}>Cancelar</button></div>
    </div></div></div>`;
}
let bkT = 0;
/** Redibuja la vista previa sin volver a armar el panel (así no se pierde el cursor al escribir). */
async function bkPaint(){
  const m = S.lvEd && S.lvEd.mk; if (!m) return;
  try { await bkAssets(); if (m.logo) await bkLogo(m.logo.src); } catch(err){ toast(err.message, true); return; }
  if (!S.lvEd || S.lvEd.mk !== m) return;
  m.pv = [bkFrame(m, m.base).c.toDataURL(), bkFrame(m, bkOther(m.base)).c.toDataURL()];
  const box = app.querySelector('.lv-bk-pv .lv-43'); if (box) box.innerHTML = bugImgs(m.pv[0], m.anim ? m.pv[1] : '', 'lv-bugf ' + (m.ar === '43' ? '' : 'w'));
  const n = m.n = (m.n || 0) + 1, th = (await bkThumb(m, m.art, lvCh(S.lvEd.id))).toDataURL('image/jpeg', .88); if (m.n !== n || S.lvEd?.mk !== m) return;
  m.th = th; const el = app.querySelector('.lv-bk-th'); if (el) el.style.backgroundImage = `url('${th}')`;
}
const bkBlob = (c, type, q) => new Promise((ok, ko) => c.toBlob(b => b ? ok(b) : ko(new Error('No se pudo armar la imagen')), type, q));
const bkReadyFor = async m => { await bkAssets(); if (m.raw) await bkRaw(m.raw); if (m.logo) await bkLogo(m.logo.src); };
/** Sube el logo que queda como logo del canal. */
const bkUpLogo = async m => { await bkReadyFor(m); return r2Put(await bkBlob(bkLogoPng(m, true), 'image/png'), 'png', 'image/png'); };
/** Sube la miniatura de UN canal: cada canal tiene la suya, aunque compartan el screen bug. */
const bkUpThumb = async (m, art, ch) => { await bkReadyFor(m); return { u: await r2Put(await bkBlob(await bkThumb(m, art, ch), 'image/jpeg', .9), 'jpg', 'image/jpeg'), art }; };
/** Arma lo que le falte a un screen bug propio para un canal: el logo y la miniatura de ese canal. */
async function bkArtFor(p, ch){
  const m = bkSrc(p), T = p.thumbs = p.thumbs || {}; if (!p.logo) p.logo = await bkUpLogo(m);
  if (!T[ch.id]) T[ch.id] = await bkUpThumb(m, p.art != null && !Object.keys(T).length ? p.art : bkArt(p.art ?? -1, ch.id), ch);
}
const bkPut = (ch, p) => { ch.logo = p.logo; ch.guideImage = p.thumbs[ch.id].u; ch.lk = ch.gk = p.id; };
/** Usar un screen bug en el canal: lo toman todos los programas (sin ir uno por uno) y, si es propio (creado acá o subido), también el logo y la miniatura. */
function lvUseBug(ch, p){
  const E = S.lvEd, own = (ch.items || []).filter(it => it.bug).length; (ch.items || []).forEach(it => { delete it.bug; });
  if (p) ch.bug = lvBugRes(p); else delete ch.bug;
  lvDirty(); rerenderPanel();
  const done = () => toast((p ? 'Listo: lo usan todos los programas del canal.' : own ? 'Listo: ningún programa usa screen bug.' : 'Canal sin screen bug.') + ' Tocá Guardar canal.');
  if (!p || !p.custom){ done(); return; }
  if (!p.logo || !p.thumbs?.[ch.id]) toast('Armando el logo y la miniatura del canal…');
  // "Guardar canal" espera a esto: si no, se guardaba el canal sin el logo
  const job = E.job = (async () => { try { await bkArtFor(p, ch); if (ch.bug?.id !== p.id) return; bkPut(ch, p); if (S.lvEd === E){ lvDirty(); rerenderPanel(); done(); } } catch(err){ toast(err.message || 'No se pudo armar el logo del canal', true); } finally { if (E.job === job) E.job = null; } })();
}
/** El screen bug que usa un canal: el suyo o, si se fue poniendo programa por programa, el que más se repite. */
function lvMainBug(ch, lib){
  const n = new Map(); (ch.items || []).forEach(it => { const b = it.bug?.off ? null : it.bug?.u ? it.bug : ch.bug; if (b && b.u) n.set(b.id || b.u, (n.get(b.id || b.u) || 0) + 1); });
  if (!n.size && ch.bug?.u) n.set(ch.bug.id || ch.bug.u, 1);
  const top = [...n].sort((a, b) => b[1] - a[1])[0]; return top ? (lib || []).find(x => x.id === top[0] || x.u === top[0]) || null : null;
}
/** Canales que ya existían: los que usan un screen bug propio y todavía no tienen su logo ni su miniatura los reciben solos al entrar a Canales. */
let lvFixing = false;
async function lvFixLogos(){
  if (lvFixing || !S.owner || S.editor || !S.live || !S.loaded.t || S.live.updatedAt == null) return;
  const todo = (S.live.channels || []).map(c => [c, c.lk === undefined && lvMainBug(c, S.live.bugs)]).filter(x => x[1]); if (!todo.length) return;
  lvFixing = true; toast(`Poniéndole el logo y la miniatura a ${todo.length} ${todo.length > 1 ? 'canales' : 'canal'}…`);
  const got = []; let bad = 0;
  for (const [c, p] of todo){ try { await bkArtFor(p, c); got.push([c.id, p.id, p.logo, p.thumbs[c.id]]); } catch(err){ bad++; console.warn('logo de canal', c.name, err); } }
  const put = d => got.forEach(([cid, pid, logo, th]) => { const c = (d.channels || []).find(q => q.id === cid), p = (d.bugs || []).find(q => q.id === pid); if (!c || !p) return;
    p.logo = p.logo || logo; (p.thumbs = p.thumbs || {})[cid] = p.thumbs?.[cid] || th; if (c.lk !== undefined) return;
    c.bug = lvBugRes(p); (c.items || []).forEach(it => { if (it.bug && (it.bug.id === pid || it.bug.u === p.u)) delete it.bug; }); bkPut(c, p); });
  if (got.length){ put(S.live); if (S.lvEd) put(S.lvEd.d); const ok = await saveLive(); if (S.route === 'admin' && S.adminTab === 'canales') rerenderPanel(); if (ok) toast(`Listo: ${got.length} ${got.length > 1 ? 'canales ya tienen' : 'canal ya tiene'} su logo y su miniatura.`); }
  if (bad) toast('No se pudo armar el logo de algún canal: elegí de nuevo su screen bug', true);
  else lvFixing = false;   // si algo falló no se insiste hasta recargar
}
/** Cambia el logo: '' = Reality Vault, 't:ID' = el de un título, o un archivo subido. */
async function bkSetLogo(L){
  const E = S.lvEd, m = E && E.mk; if (!m) return;
  if (L){ try { const v = await bkLogo(L.src); L.mode = v.auto; } catch(err){ toast(err.message, true); if (S.lvEd === E) rerenderPanel(); const s = app.querySelector('[data-bkf="logo"]'); if (s) s.value = m.logo ? m.logo.k : ''; return; } }
  if (!S.lvEd || S.lvEd.mk !== m) return;
  m.logo = L; rerenderPanel(); bkPaint();
}
/** Los canales guardan una copia de su screen bug: si se edita en la lista, se actualiza en todos los que lo usan. */
function lvBugSync(channels, lib){
  const by = new Map((lib || []).filter(x => x.custom).map(x => [x.id, x])); const up = o => { const p = o.bug && by.get(o.bug.id); if (p) o.bug = lvBugRes(p); };
  (channels || []).forEach(c => { up(c); (c.items || []).forEach(up); const l = by.get(c.lk), g = by.get(c.gk); if (l && l.logo) c.logo = l.logo; if (g && g.thumbs?.[c.id]) c.guideImage = g.thumbs[c.id].u; }); return channels;
}
async function bkSave(use){
  const E = S.lvEd, m = E.mk; if (m.busy) return; m.busy = 1; rerenderPanel();
  try {
    await bkAssets(); if (m.logo){ await bkLogo(m.logo.src); if (m.logo.file){ const f = m.logo.file, src = await r2Put(f, (f.name.match(/\.(png|webp|svg|jpe?g)$/i)?.[1] || 'png').toLowerCase(), f.type || 'image/png', p => toast(`Subiendo logo… ${p}%`)); bkLogos.set(src, bkLogos.get(m.logo.src)); m.logo = { k: 'up', src, name: m.logo.name, mode: m.logo.mode }; } }
    const L = E.d.bugs = E.d.bugs || []; const old = m.id && L.find(x => x.id === m.id);
    const mk = { text: bkText(m.text), ar: m.ar, pos: m.pos, base: m.base, ...(m.logo ? { logo: { ...m.logo } } : {}) }; const same = old && JSON.stringify(old.mk) === JSON.stringify(mk);
    const put = async (k, n) => { const f = bkFrame(m, k); const blob = await new Promise((ok, ko) => f.c.toBlob(b => b ? ok(b) : ko(new Error('No se pudo armar la imagen')), 'image/png')); return r2Put(blob, 'png', 'image/png', p => toast(`Subiendo screen bug${n}… ${p}%`)); };
    const { ar, b } = bkFrame(m, m.base);
    const u = same ? old.u : await put(m.base, ''); const alt = !m.anim ? (same ? old.alt || '' : '') : same && old.alt ? old.alt : await put(bkOther(m.base), ' (animación)');
    // el logo cambia si cambió el dibujo; las miniaturas se rehacen con el mismo fondo que tenía cada canal (y "Otro fondo" cambia solo la de este)
    const logo = same && old.logo ? old.logo : await bkUpLogo(m), thumbs = { ...(old && old.thumbs) };
    for (const id of Object.keys(thumbs)){ const art = id === E.id ? m.art : thumbs[id].art; if (!same || art !== thumbs[id].art) thumbs[id] = await bkUpThumb(m, art, lvCh(id)); }
    const p = { logo, thumbs, art: old && !old.thumbs?.[E.id] && Object.keys(thumbs).length ? old.art : m.art, id: old ? old.id : uid('bug'), name: bkName(m), u, ar, b, custom: 1, mk, alt, anim: m.anim ? 1 : 0, every: +m.every, hold: +m.hold };
    if (old) L[L.indexOf(old)] = p; else L.push(p);
    if (old) lvBugSync(E.d.channels, L); const ch = lvCh(E.id);
    if (E.mk === m) E.mk = null;
    if (S.lvEd !== E) return;
    if (ch && (use || ch.bug?.id === p.id && ch.lk !== p.id && ch.lk !== 'own')){ lvUseBug(ch, p); return; }
    lvDirty(); rerenderPanel(); toast(old ? 'Screen bug actualizado. Tocá Guardar canal.' : 'Screen bug creado. Elegilo y tocá Guardar canal.');
  } catch(err){ m.busy = 0; if (S.lvEd === E) rerenderPanel(); toast(err.message || 'No se pudo crear', true); }
}
document.addEventListener('click', e => {
  const b = e.target.closest?.('[data-bk]'); const E = S.lvEd; if (!b || !S.owner || !E) return;
  e.stopPropagation(); e.preventDefault(); const [k, v] = b.dataset.bk.split(':'); const m = E.mk;
  if (k === 'new' || k === 'edit'){
    const o = k === 'edit' && (E.d.bugs || []).find(x => x.id === v);
    E.mk = o ? { id: o.id, ...o.mk, anim: !!o.anim, every: o.every || 180, hold: o.hold || 5, art: o.thumbs?.[E.id]?.art ?? o.art ?? bkArt(-1, E.id) } : { text: '', ar: '169', pos: 'br', base: 'b', anim: true, every: 180, hold: 5, art: bkArt(-1, E.id) };
    rerenderPanel(); bkPaint(); const n = app.querySelector('[data-bkf="text"]'); if (n){ n.value = E.mk.text; n.focus({ preventScroll: true }); n.closest('.lv-bk').scrollIntoView({ block: 'nearest', behavior: 'smooth' }); } return; }
  if (k === 'chart'){   // otra miniatura para este canal, sin tocar el screen bug
    const ch = lvCh(E.id), p = ch && (E.d.bugs || []).find(x => x.id === ch.gk && x.custom); if (!p) return; b.disabled = true; toast('Armando otra miniatura…');
    bkUpThumb(bkSrc(p), bkArt(p.thumbs?.[ch.id]?.art ?? -1, ch.id), ch).then(t => { (p.thumbs = p.thumbs || {})[ch.id] = t; ch.guideImage = t.u; if (S.lvEd === E){ lvDirty(); rerenderPanel(); toast('Miniatura nueva. Si te gusta, tocá Guardar canal.'); } }).catch(err => { b.disabled = false; toast(err.message || 'No se pudo armar la miniatura', true); }); return; }
  if (!m || m.busy) return;
  if (k === 'close'){ E.mk = null; rerenderPanel(); return; }
  if (k === 'uplogo'){ pickFile('image/png,image/webp,image/svg+xml,.png,.webp,.svg').then(f => { if (f && S.lvEd?.mk === m) bkSetLogo({ k: 'up', src: URL.createObjectURL(f), name: f.name.replace(/\.[^.]+$/, ''), file: f }); }); return; }
  if (k === 'art'){ m.art = bkArt(m.art, E.id); bkPaint(); return; }
  if (k === 'mode'){ if (m.logo) m.logo = { ...m.logo, mode: v }; rerenderPanel(); bkPaint(); return; }
  if (k === 'save' || k === 'use'){ bkSave(k === 'use'); return; }
  m[k] = v; rerenderPanel(); bkPaint();
}, true);
document.addEventListener('input', e => { const el = e.target, m = S.lvEd && S.lvEd.mk; if (!m || el.dataset?.bkf !== 'text') return; m.text = el.value; clearTimeout(bkT); bkT = setTimeout(bkPaint, 120); });
document.addEventListener('change', e => { const el = e.target, m = S.lvEd && S.lvEd.mk, k = el.dataset?.bkf; if (!m || !k || k === 'text') return; if (k === 'logo'){ const t = el.value.startsWith('t:') && byId(el.value.slice(2)); if (t) bkSetLogo({ k: el.value, src: t.logo, name: t.title }); else if (!el.value) bkSetLogo(null); } else if (k === 'anim'){ m.anim = el.checked; rerenderPanel(); bkPaint(); } else m[k] = +el.value; });
function lvBugsSection(ch){
  const lib = lvBugLib(); const cur = ch.bug && ch.bug.u ? ch.bug.u : '';
  const items = ch.items || []; const groups = []; items.forEach((it, i) => { let g = groups.find(x => x.t === it.titleId); if (!g){ g = { t: it.titleId, name: (byId(it.titleId)?.title) || lvName(it), idx: [] }; groups.push(g); } g.idx.push(i); });
  return `<section class="lv-sec"><h2>Screen bug</h2><p class="lv-help">Imágenes de pantalla completa con el logo ya ubicado, como en la tele de verdad. Se usan <b>tal cual son</b>, sin recortar ni cambiar el tamaño (un 16:9 cubre toda la imagen y un 4:3, el cuadro 4:3). Si elegís uno, reemplaza al logo común y los <b>subtítulos se suben solos</b> para quedar arriba cuando el logo está abajo. Se va en las tandas y entre programas, igual que el logo.</p>
    <div class="lv-bugs">
      <button class="lv-bgtile ${cur ? '' : 'on'}" data-lv-bug="" aria-pressed="${!cur}"><span class="lv-bugp"><i>Logo común</i></span><b>Sin screen bug</b><small>Usa el logo del canal</small></button>
      ${lib.map(x => `<button class="lv-bgtile ${cur === x.u ? 'on' : ''}" data-lv-bug="${esc(x.id)}" aria-pressed="${cur === x.u}"><span class="lv-bugp ${x.ar > 1.5 ? '' : 'r43'}">${bugImgs(x.u, x.anim ? x.alt : '', '')}</span><b>${esc(x.name)}</b><small>${x.ar > 1.5 ? '16:9' : '4:3'}${x.anim ? ` · animado cada ${x.every / 60} min` : ''}${x.lift ? ' · sube los subtítulos' : ''}</small>${x.custom ? `<u class="lv-bugdel" data-lv-bugdel="${esc(x.id)}" title="Quitar de mi lista">✕</u>` : ''}${x.mk ? `<u class="lv-bugdel ed" data-bk="edit:${esc(x.id)}" title="Editar">✎</u>` : ''}</button>`).join('')}
      <button class="lv-bgtile lv-bugadd" data-bk="new"><span class="lv-bugp"><i>✎</i></span><b>Crear con el logo</b><small>Reality Vault + tu texto, con animación</small></button>
      <button class="lv-bgtile lv-bugadd" data-lv-bugup><span class="lv-bugp"><i>＋</i></span><b>Subir otro PNG</b><small>Con fondo transparente</small></button>
    </div>${bkHtml()}</section>
  ${groups.length ? `<section class="lv-sec"><h2>Screen bug por serie o capítulo</h2><p class="lv-help">Es opcional: el que elegís arriba ya lo usan todas. Acá podés poner uno distinto en una serie, una película o un capítulo. Si después elegís otro arriba, vuelven a usar todas ese.</p>
    <div class="lv-bgrp">${groups.map(g => { const vals = [...new Set(g.idx.map(i => lvBugVal(items[i].bug)))]; return `<div class="lv-bg"><div class="lv-bg-h"><b>${esc(g.name)}</b><small>${g.idx.length} ${g.idx.length > 1 ? 'capítulos' : 'programa'}</small>${lvBugSel(items[g.idx[0]].bug, 'data-lv-tbug="' + esc(g.t) + '"', '', vals.length > 1)}</div>
      ${g.idx.length > 1 ? `<details><summary>Elegir por capítulo</summary>${g.idx.map(i => `<div class="lv-bg-ep"><span>${esc(lvSub(items[i]) || lvName(items[i]))}</span>${lvBugSel(items[i].bug, 'data-lv-ibug="' + i + '"', 'data-lv-tt="' + esc(g.t) + '"')}</div>`).join('')}</details>` : `<div hidden>${lvBugSel(items[g.idx[0]].bug, 'data-lv-ibug="' + g.idx[0] + '"', 'data-lv-tt="' + esc(g.t) + '"')}</div>`}</div>`; }).join('')}</div></section>` : ''}`;
}
function lvStepPantalla(ch){
  const op = Math.round((ch.logoOpacity ?? .35) * 100), sz = ch.logoSize || 56, pos = ch.logoPos || 'br';
  return lvBugsSection(ch) + `<section class="lv-sec"><div class="lv-sec-h"><h2>Logo en pantalla</h2>
    <label class="lv-switch sm"><input type="checkbox" data-lv-f="showLogo" ${ch.showLogo !== false ? 'checked' : ''}><i></i><span><b>Mostrar logo</b></span></label></div>
    ${ch.showLogo === false ? '<p class="lv-help"><b>Sin logo:</b> el canal se emite limpio, sin logo ni nombre en pantalla (si elegiste un screen bug, ese sí se ve).</p>' : ''}<p class="lv-help">Como los canales de antes: a baja opacidad, en una esquina. Se va solo durante las tandas. Solo se usa donde no hay screen bug.</p>
    <div class="lv-posgrid">
      <div class="lv-pos43">${['tl','tr','bl','br'].map(p => `<button class="${p} ${pos === p ? 'on' : ''}" data-lv-pos="${p}" aria-label="${{tl:'Arriba a la izquierda',tr:'Arriba a la derecha',bl:'Abajo a la izquierda',br:'Abajo a la derecha'}[p]}"></button>`).join('')}</div>
      <div class="lv-sliders">
        <label class="field"><span>Opacidad · <b data-lv-out="op">${op}%</b></span><input type="range" min="5" max="100" data-lv-f="logoOpacity" value="${op}"></label>
        <label class="field"><span>Tamaño · <b data-lv-out="sz">${sz}</b></span><input type="range" min="24" max="160" data-lv-f="logoSize" value="${sz}"></label>
        ${ch.logo ? '' : '<p class="lv-help">Todavía no subiste el logo: se muestra el nombre del canal. <button class="linkbtn" data-lv-step="canal">Subir logo</button></p>'}
      </div>
    </div>
  </section>
  <section class="lv-sec"><div class="lv-sec-h"><h2>Subtítulos</h2>
    <label class="lv-switch sm"><input type="checkbox" data-lv-f="captions" ${ch.captions !== false ? 'checked' : ''}><i></i><span><b>Siempre activados</b></span></label></div>
    <label class="field lv-ccsize"><span>Tamaño en la tele · <b data-lv-out="cs">${Math.round((ch.ccScaleTv || 1) * 100)}%</b></span><input type="range" min="60" max="180" step="5" data-lv-f="ccScaleTv" value="${Math.round((ch.ccScaleTv || 1) * 100)}"><small class="lv-help">Solo cambia en la app de la tele (y en la vista previa de la derecha).</small></label>
    <p class="lv-help">Usan los subtítulos en español (.vtt) de cada episodio. Elegí cómo se ven:</p>
    <div class="lv-ccs">${CC_STYLES.map(st => `<button class="lv-cc ${(ch.ccStyle || 'cc608') === st.id ? 'on' : ''}" data-lv-cc="${st.id}">
      <span class="lv-cc-demo">${ccHtml(st, false, st.left ? ['Y AHORA, EL CLIMA', 'PARA ESTE FIN DE SEMANA'] : undefined)}</span>
      <b>${esc(st.name)}</b><small class="lv-cc-era">${esc(st.era)}</small><small>${esc(st.desc)}</small></button>`).join('')}</div>
  </section>`;
}

/* ---------- acciones del editor ---------- */
function lvDirty(){ if (!S.lvEd) return; S.lvEd.dirty = true; const bar = app.querySelector('.lv-savebar'); if (bar) bar.classList.add('on'); app.querySelectorAll('.lv-ed-top [data-lv-save]').forEach(b => { b.disabled = false; b.textContent = 'Guardar canal'; }); }
function lvRefreshSide(){ const ch = S.lvEd && lvCh(S.lvEd.id); const side = app.querySelector('.lv-ed-side'); if (!ch || !side) return;
  const nw = liveNow(ch); const tv = side.querySelector('.lv-tv'); if (tv) tv.outerHTML = lvTvHtml(ch); const gr = side.querySelector('.lv-grow'); if (gr) gr.outerHTML = lvGuideRowHtml(ch); }
function lvOpen(id, fresh){ S.lvEd = { id, d: lvClone(liveData()), step: 'canal', dirty: !!fresh, isNew: !!fresh, q: '', pick: '' }; if (fresh) S.lvEd.d.channels.push(fresh); rerenderPanel(); window.scrollTo(0, 0); lvFixDurs(); }
// programas sin duración no se emiten: se miden solos al abrir el canal
async function lvFixDurs(){
  const E = S.lvEd, ch = E && lvCh(E.id); if (!ch) return;
  const miss = (ch.items || []).filter(it => !(+it.dur > 5) && isFileUrl(lvResolve(it).url)); if (!miss.length) return;
  toast(`${miss.length} programa${miss.length > 1 ? 's' : ''} sin duración no se estaba${miss.length > 1 ? 'n' : ''} emitiendo. Midiendo…`);
  await lvMeasureItems(miss);
  if (S.lvEd !== E) return;
  const ok = miss.filter(it => +it.dur > 5).length;
  if (ok){ lvDirty(); rerenderPanel(); toast(`Listo: ${ok} programa${ok > 1 ? 's' : ''} medido${ok > 1 ? 's' : ''}. Tocá Guardar canal para que salgan al aire.`); }
  if (ok < miss.length) toast(`${miss.length - ok} no se pudieron medir: escribí la duración a mano`, true);
}
async function lvSaveNow(){
  const E = S.lvEd; if (!E) return;
  if (E.job){ toast('Terminando el logo y la miniatura…'); await E.job; if (S.lvEd !== E) return; }
  const ch = lvCh(E.id); if (ch && (!ch.name || ch.name === 'Nuevo canal')){ toast('Ponele un nombre al canal', true); E.step = 'canal'; rerenderPanel(); return; }
  // se guardan este canal y las publicidades; los demás canales quedan como estaban guardados
  const L = liveData(); const others = L.channels.filter(c => c.id !== E.id);
  const next = { ...L, ads: lvClone(E.d.ads), bugs: lvClone(E.d.bugs || []), channels: [...others, lvClone(ch)] };
  // grilla publicada: el panel arma la emisión de cada canal una sola vez y todas las teles y celulares
  // siguen exactamente esa (antes cada aparato la calculaba por su cuenta y podían no coincidir)
  lvBugSync(next.channels = lvClone(next.channels), next.bugs);
  next.channels = next.channels.map(c => ({ ...c, plan: lvPlan(c, next) }));
  const prev = S.live; S.live = next;
  if (await saveLive()){ E.dirty = false; E.isNew = false; E.d = lvClone(next); toast('Canal guardado ✓ — la tele lo toma en menos de un minuto'); rerenderPanel(); }
  else S.live = prev;
}
function lvItemsFor(t, season){
  if (t.type !== 'serie') return [{ id: uid('li'), titleId: t.id, season: 0, episode: 0, label: t.title || '', url: isFileUrl(t.url) ? t.url.trim() : '', subs: (t.subs||'').trim(), dur: 0 }];
  const out = [];
  (t.seasons||[]).filter(s => !season || +s.number === +season).forEach(s => (s.episodes||[]).forEach((e, i) => {
    if (e.availability === 'proximamente' || !isFileUrl(e.url)) return;
    out.push({ id: uid('li'), titleId: t.id, season: +s.number, episode: +(e.number || i+1), label: e.title || '', url: e.url.trim(), subs: (e.subs||'').trim(), dur: 0 });
  }));
  return out;
}
// mide varias duraciones a la vez (de a 6): con 50 episodios tarda segundos, no minutos
async function lvMeasureItems(items, onStep){
  let next = 0, done = 0;
  const work = async () => { while (next < items.length){ const it = items[next++]; const r = lvResolve(it);
    if (isFileUrl(r.url)){ const d = await measureDur(r.url); if (d > 0) it.dur = d; }
    done++; if (onStep) onStep(done, items.length); } };
  await Promise.all(Array.from({ length: Math.min(6, items.length) }, work));
}
function lvTwoTap(b, label, fn){ if (!b.dataset.sure){ b.dataset.sure = '1'; const t = b.textContent; b.textContent = label; setTimeout(() => { if (b.isConnected){ delete b.dataset.sure; b.textContent = t; } }, 3000); return; } fn(); }
window.addEventListener('beforeunload', e => { if (S.lvEd?.dirty){ e.preventDefault(); e.returnValue = ''; } });
document.addEventListener('click', async e => {
  const b = e.target.closest('[data-lv-new],[data-lv-open],[data-lv-back],[data-lv-save],[data-lv-discard],[data-lv-del],[data-lv-step],[data-lv-pick],[data-lv-addt],[data-lv-imove],[data-lv-idel],[data-lv-shuffle],[data-lv-measure],[data-lv-restart],[data-lv-clear],[data-lv-adup],[data-lv-adurl],[data-lv-addel],[data-lv-admove],[data-lv-per],[data-lv-auto],[data-lv-nocuts],[data-lv-mk],[data-lv-bar],[data-lv-pos],[data-lv-cc],[data-lv-bug],[data-lv-bugup],[data-lv-bugdel],[data-lv-clipup],[data-lv-clipurl],[data-lv-clipthumb],[data-lv-clipthumbdel],[data-lv-gopen],[data-lv-gmove],[data-lv-gdel],[data-lv-kdel],[data-lv-pv]');
  if (!b || !S.owner) return; const d = b.dataset; const E = S.lvEd; const ch = E && lvCh(E.id);
  if ('lvNew' in d){ const L = liveData(); const n = Math.max(0, ...L.channels.map(c => +c.number || 0)) + 1;
    const c = { id: uid('ch'), name: 'Nuevo canal', number: n, logo: '', guideImage: '', logoPos: 'br', logoOpacity: .35, logoSize: 56, active: true, epoch: Date.now(), captions: true, ccStyle: 'cc608', adsPerBreak: 2, podBetween: false, items: [] };
    lvOpen(c.id, c); return; }
  if (d.lvOpen){ lvOpen(d.lvOpen); return; }
  if ('lvBack' in d){ if (E?.dirty) return lvTwoTap(b, '¿Salir sin guardar? Tocá de nuevo', () => { S.lvEd = null; rerenderPanel(); }); S.lvEd = null; rerenderPanel(); return; }
  if (!E || !ch) return;
  if ('lvSave' in d){ b.disabled = true; await lvSaveNow(); return; }
  if ('lvDiscard' in d){ return lvTwoTap(b, '¿Seguro? Tocá de nuevo', () => { if (E.isNew){ S.lvEd = null; } else { E.d = lvClone(liveData()); E.dirty = false; } rerenderPanel(); }); }
  if ('lvDel' in d){ return lvTwoTap(b, '¿Eliminar el canal? Tocá de nuevo', async () => { const L = liveData(); S.live = { ...L, channels: L.channels.filter(c => c.id !== E.id) }; S.lvEd = null; await saveLive(); toast('Canal eliminado'); rerenderPanel(); }); }
  if (d.lvStep){ E.step = d.lvStep; rerenderPanel(); window.scrollTo({ top: 0, behavior: 'smooth' }); return; }
  if (d.lvPick){ E.pick = E.pick === d.lvPick ? '' : d.lvPick; rerenderPanel(); return; }
  if (d.lvAddt){ const t = byId(d.lvAddt); if (!t) return; const items = lvItemsFor(t, d.season);
    if (!items.length){ toast('Ese título no tiene videos de archivo (MP4) para emitir', true); return; }
    ch.items = [...(ch.items||[]), ...items]; if (!ch.name || ch.name === 'Nuevo canal') ch.name = t.title || ch.name;
    E.pick = ''; lvDirty(); rerenderPanel();
    await lvMeasureItems(items, (n, tot) => toast(`Midiendo duraciones… ${n}/${tot}`));
    const bad = items.filter(x => !(x.dur > 0)).length;
    if (S.lvEd === E) rerenderPanel();
    toast(bad ? `${bad} video${bad>1?'s':''} sin duración: escribila a mano o no se emite${bad>1?'n':''}. Después tocá Guardar.` : `Listo: ${items.length} programa${items.length>1?'s':''}. Tocá Guardar canal.`, !!bad); return; }
  if (d.lvImove != null){ const i = +d.lvImove, j = i + (+d.d); if (ch.items[j]){ [ch.items[i], ch.items[j]] = [ch.items[j], ch.items[i]]; lvDirty(); rerenderPanel(); } return; }
  if (d.lvIdel != null){ ch.items.splice(+d.lvIdel, 1); lvDirty(); rerenderPanel(); return; }
  if ('lvShuffle' in d){ for (let i = ch.items.length - 1; i > 0; i--){ const j = Math.floor(Math.random() * (i + 1)); [ch.items[i], ch.items[j]] = [ch.items[j], ch.items[i]]; } lvDirty(); rerenderPanel(); return; }
  if ('lvMeasure' in d){ b.disabled = true; await lvMeasureItems(ch.items, (n, tot) => toast(`Midiendo duraciones… ${n}/${tot}`)); lvDirty(); rerenderPanel(); toast('Duraciones actualizadas. Tocá Guardar canal.'); return; }
  if ('lvRestart' in d){ ch.epoch = Date.now(); lvDirty(); rerenderPanel(); toast('Al guardar, el canal arranca desde el primer programa'); return; }
  if ('lvClear' in d){ return lvTwoTap(b, '¿Vaciar todo? Tocá de nuevo', () => { ch.items = []; lvDirty(); rerenderPanel(); }); }
  if ('lvAdup' in d){ const f = await pickFile('video/mp4,video/webm,.mp4,.webm,.m4v'); if (!f) return;
    try { toast('Subiendo publicidad…'); const url = await uploadVideo(f, p => toast(`Subiendo publicidad… ${p}%`)); const dur = await measureDur(url);
      E.d.ads.push({ id: uid('ad'), name: f.name.replace(/\.[^.]+$/, ''), url, dur }); lvDirty(); rerenderPanel(); toast(dur ? 'Publicidad agregada. Tocá Guardar canal.' : 'Subida, pero no pude medir la duración: escribila a mano', !dur); }
    catch(err){ toast(err.message || 'No se pudo subir', true); } return; }
  if ('lvAdurl' in d){ const url = (prompt('Enlace directo al video de la publicidad (.mp4):') || '').trim(); if (!url) return; if (!isFileUrl(url)){ toast('Tiene que ser un enlace directo a un archivo de video', true); return; }
    const dur = await measureDur(url); E.d.ads.push({ id: uid('ad'), name: '', url, dur }); lvDirty(); rerenderPanel(); toast(dur ? 'Publicidad agregada' : 'No pude medir la duración: escribila a mano', !dur); return; }
  if (d.lvAddel != null){ E.d.ads.splice(+d.lvAddel, 1); lvDirty(); rerenderPanel(); return; }
  if (d.lvAdmove != null){ const i = +d.lvAdmove, j = i + (+d.d); const a = E.d.ads; if (a[j]){ [a[i], a[j]] = [a[j], a[i]]; lvDirty(); rerenderPanel(); } return; }
  if (d.lvPer != null){ ch.adsPerBreak = +d.lvPer; lvDirty(); rerenderPanel(); return; }
  if ('lvNocuts' in d){ return lvTwoTap(b, '¿Quitar todos? Tocá de nuevo', () => { ch.items.forEach(it => it.breaks = []); lvDirty(); rerenderPanel(); toast('Sin cortes: los programas van enteros. Tocá Guardar canal.'); }); }
  if ('lvAuto' in d){ ch.items.forEach(it => it.breaks = autoBreaks(+it.dur||0)); lvDirty(); rerenderPanel(); toast('Cortes puestos a 1/3 y 2/3 de cada programa'); return; }
  if (d.lvMk != null){ e.stopPropagation(); const it = ch.items[+d.lvMk]; if (it){ it.breaks = (it.breaks||[]).filter(x => x !== +d.at); lvDirty(); rerenderPanel(); } return; }
  if (d.lvBar != null){ const it = ch.items[+d.lvBar]; const dur = +it?.dur || 0; if (!it || dur < 5) return;
    const r = b.getBoundingClientRect(); const at = Math.round((e.clientX - r.left) / r.width * dur);
    if (at <= 20 || at >= dur - 20){ toast('Muy pegado al principio o al final', true); return; }
    it.breaks = [...new Set([...(it.breaks||[]), at])].sort((a,b) => a-b); lvDirty(); rerenderPanel(); return; }
  if (d.lvGopen){ E.open = E.open || {}; E.open[d.lvGopen] = !E.open[d.lvGopen]; rerenderPanel(); return; }
  if (d.lvGmove != null){ const gs = lvGroups(ch); const gi = gs.findIndex(x => x.from === +d.lvGmove); const gj = gi + (+d.d); if (gi < 0 || !gs[gj]) return;
    const order = gs.map(x => x.items); [order[gi], order[gj]] = [order[gj], order[gi]]; ch.items = order.flat(); lvDirty(); rerenderPanel(); return; }
  if (d.lvGdel != null){ const g = lvGroups(ch).find(x => x.from === +d.lvGdel); if (!g) return;
    return lvTwoTap(b, '¿Seguro? Tocá de nuevo', () => { const ids = new Set(g.items.map(x => x.id)); ch.items = ch.items.filter(x => !ids.has(x.id)); lvDirty(); rerenderPanel(); toast(`Quitados ${ids.size} capítulos. Tocá Guardar canal.`); }); }
  if (d.lvKdel != null){ const k = d.lvKdel; const match = x => k === 'clip:' ? !x.titleId : lvKey(x) === k; const n = ch.items.filter(match).length;
    return lvTwoTap(b, '¿Quitar?', () => { ch.items = ch.items.filter(x => !match(x)); lvDirty(); rerenderPanel(); toast(`Quitados ${n} programas. Tocá Guardar canal.`); }); }
  if (d.lvClipthumbdel != null){ e.stopPropagation(); const it = ch.items[+d.lvClipthumbdel]; if (it){ delete it.thumb; lvDirty(); rerenderPanel(); } return; }
  if (d.lvClipthumb != null){ const it = ch.items[+d.lvClipthumb]; if (!it) return; thOpen(it); return; }
  if (d.lvPv){ const [k, i] = d.lvPv.split(':');
    if (k === 'ad'){ const a = E.d.ads[+i]; if (a?.url) pvOpen(a.url, a.name || 'Publicidad'); }
    else { const it = ch.items[+i]; const r = it && lvResolve(it); if (r?.url) pvOpen(r.url, it.titleId ? `${lvName(it)} · ${lvSub(it)}` : [it.label, it.sub].filter(Boolean).join(' · ') || 'Video', r.subs || it.subs); else toast('Este programa no tiene un video cargado', true); }
    return; }
  if ('lvClipup' in d){
    // videos sueltos (performances, premios…): MKV, MP4, TS, MOV o WebM; si elegís también el .vtt/.srt con el mismo nombre, se le pone solo
    const files = await new Promise(res => { const inp = document.createElement('input'); inp.type = 'file'; inp.multiple = true; inp.accept = 'video/*,.mkv,.ts,.m2ts,.mp4,.m4v,.mov,.webm,.vtt,.srt'; inp.onchange = () => res([...inp.files]); inp.click(); });
    if (!files.length) return;
    const VID = /\.(mkv|ts|m2ts|mts|mp4|m4v|mov|webm)$/i, SUB = /\.(vtt|srt)$/i;
    const baseOf = n => n.replace(/\.[^.]+$/, '').replace(/[._-](es|spa|esp|español|es-419|es-la|lat|latino|forced)$/i, '').toLowerCase().trim();
    const vids = files.filter(f => VID.test(f.name)), subs = files.filter(f => SUB.test(f.name));
    files.filter(f => !VID.test(f.name) && !SUB.test(f.name)).forEach(f => toast(`${f.name}: no es un video ni un subtítulo`, true));
    if (!vids.length){ toast('Elegí al menos un video (MKV, MP4, TS, MOV o WebM)', true); return; }
    const jobs = vids.map(f => ({ f, sub: subs.find(s => baseOf(s.name) === baseOf(f.name)) || (vids.length === 1 && subs.length === 1 ? subs[0] : null) }));
    jobs.forEach(j => { j.task = upTask(j.f.name, j.f.size + (j.sub ? j.sub.size : 0)); });
    toast(`Subiendo ${jobs.length} video${jobs.length > 1 ? 's' : ''}: mirá el progreso abajo a la derecha. Podés seguir usando el panel.`);
    let ok = 0;
    for (const j of jobs){
      const { f, sub, task } = j;
      if (task.signal.aborted){ task.fail(); continue; }
      task.start();
      try {
        const ext = (f.name.match(VID)?.[1] || 'mp4').toLowerCase();
        const type = { mkv: 'video/x-matroska', ts: 'video/mp2t', m2ts: 'video/mp2t', mts: 'video/mp2t', webm: 'video/webm', mov: 'video/quicktime' }[ext] || 'video/mp4';
        const total = f.size + (sub ? sub.size : 0);
        const url = await r2Put(f, ext, type, (p, l) => task.prog(Math.round(l / total * 100), l, total), { signal: task.signal });
        let subsUrl = '';
        if (sub){ const se = sub.name.match(SUB)[1].toLowerCase();
          subsUrl = await r2Put(sub, se, se === 'vtt' ? 'text/vtt' : 'application/x-subrip', (p, l) => task.prog(Math.round((f.size + l) / total * 100), f.size + l, total), { signal: task.signal }); }
        task.prog(100, total, total);
        const dur = await measureDur(url);
        const label = f.name.replace(/\.[^.]+$/, '').replace(/[_.]+/g, ' ').replace(/\s+/g, ' ').trim();
        const chNow = lvCh(ch.id) || ch;
        chNow.items = [...(chNow.items || []), { id: uid('li'), titleId: '', season: 0, episode: 0, label, sub: '', url, subs: subsUrl, dur, breaks: [] }];
        ok++; lvDirty(); if (S.lvEd === E) rerenderPanel();
        task.ok(url, `Agregado al canal${sub ? ' con subtítulos' : ''}${dur ? ' · ' + Math.round(dur / 60) + ' min' : ' · duración a mano'}${/^(mkv|ts|m2ts|mts)$/.test(ext) ? ' · copia web en unos minutos' : ''}`);
      } catch(err){ task.fail(err.message); }
    }
    if (ok) toast(`${ok} video${ok > 1 ? 's' : ''} agregado${ok > 1 ? 's' : ''}. Ponéles nombre y tocá Guardar canal.`);
    return; }
  if ('lvClipurl' in d){ const url = (prompt('Enlace directo al video (.mkv, .mp4, .ts…):') || '').trim(); if (!url) return; if (!isFileUrl(url)){ toast('Tiene que ser un enlace directo a un archivo de video', true); return; }
    const dur = await measureDur(url); ch.items = [...(ch.items || []), { id: uid('li'), titleId: '', season: 0, episode: 0, label: '', sub: '', url, subs: '', dur, breaks: [] }];
    lvDirty(); rerenderPanel(); toast(dur ? 'Video agregado: ponele nombre y tocá Guardar canal' : 'No pude medir la duración: escribila a mano', !dur); return; }
  if (d.lvBugdel != null){ e.stopPropagation(); const L = E.d.bugs || []; const x = L.find(q => q.id === d.lvBugdel); E.d.bugs = L.filter(q => q.id !== d.lvBugdel);
    if (x && ch.bug?.u === x.u) delete ch.bug; ch.items.forEach(it => { if (it.bug?.u === x?.u) delete it.bug; }); lvDirty(); rerenderPanel(); return; }
  if (d.lvBug != null){ lvUseBug(ch, d.lvBug ? lvBugLib().find(x => x.id === d.lvBug) : null); return; }
  if ('lvBugup' in d){ const f = await pickFile('image/png,image/webp,.png,.webp'); if (!f) return;
    try { toast('Subiendo screen bug…');
      const url0 = URL.createObjectURL(f); const im = await new Promise((ok, ko) => { const i = new Image(); i.onload = () => ok(i); i.onerror = () => ko(new Error('No se pudo leer la imagen')); i.src = url0; });
      const k = Math.min(1, 640 / im.naturalWidth), cw = Math.max(1, Math.round(im.naturalWidth * k)), chh = Math.max(1, Math.round(im.naturalHeight * k));
      const cv = document.createElement('canvas'); cv.width = cw; cv.height = chh; const cx = cv.getContext('2d'); cx.drawImage(im, 0, 0, cw, chh); const px = cx.getImageData(0, 0, cw, chh).data;
      let x0 = cw, y0 = chh, x1 = 0, y1 = 0; for (let y = 0; y < chh; y++) for (let x = 0; x < cw; x++) if (px[(y * cw + x) * 4 + 3] > 10){ if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; }
      URL.revokeObjectURL(url0); if (x1 <= x0){ toast('Esa imagen está vacía (todo transparente)', true); return; }
      const ar = im.naturalWidth / im.naturalHeight; if (Math.abs(ar - 16/9) > .08 && Math.abs(ar - 4/3) > .08){ toast('Tiene que ser un cuadro entero 16:9 o 4:3 (con el logo ya ubicado)', true); return; }
      const url = await r2Put(f, 'png', f.type || 'image/png', p => toast(`Subiendo screen bug… ${p}%`));
      (E.d.bugs = E.d.bugs || []).push({ id: uid('bug'), name: f.name.replace(/\.[^.]+$/, '').slice(0, 40), u: url, ar: Math.round(ar * 10000) / 10000, b: [x0 / cw, y0 / chh, (x1 + 1) / cw, (y1 + 1) / chh].map(v => Math.round(v * 10000) / 10000), custom: 1 });
      lvDirty(); rerenderPanel(); toast('Screen bug agregado. Elegilo y tocá Guardar canal.'); }
    catch(err){ toast(err.message || 'No se pudo subir', true); } return; }
  if (d.lvPos){ ch.logoPos = d.lvPos; lvDirty(); rerenderPanel(); return; }
  if (d.lvCc){ ch.ccStyle = d.lvCc; lvDirty(); rerenderPanel(); return; }
});
document.addEventListener('input', e => {
  const el = e.target; const E = S.lvEd; if (!S.owner || !E || !el.closest?.('.live-ed')) return;
  if (el.dataset.lvQ != null){ E.q = el.value; const pos = el.selectionStart; rerenderPanel(); const n = app.querySelector('[data-lv-q]'); if (n){ n.focus(); n.setSelectionRange(pos, pos); } return; }
  const ch = lvCh(E.id); if (!ch || !el.dataset.lvF) return;
  const f = el.dataset.lvF;
  if (f === 'name'){ ch.name = el.value; const t = app.querySelector('.lv-ed-title b'); if (t) t.textContent = el.value || 'Nuevo canal'; }
  else if (f === 'number') ch.number = Math.max(1, parseInt(el.value) || 1);
  else if (f === 'logoOpacity'){ ch.logoOpacity = (+el.value) / 100; app.querySelector('[data-lv-out="op"]').textContent = el.value + '%'; }
  else if (f === 'logoSize'){ ch.logoSize = +el.value; app.querySelector('[data-lv-out="sz"]').textContent = el.value; }
  else if (f === 'ccScaleTv'){ ch.ccScaleTv = (+el.value) / 100; app.querySelector('[data-lv-out="cs"]').textContent = el.value + '%'; }
  else return;
  lvDirty(); lvRefreshSide();
});
document.addEventListener('change', e => {
  const el = e.target; const E = S.lvEd; if (!S.owner || !E || !el.closest?.('.live-ed')) return;
  const ch = lvCh(E.id); if (!ch) return;
  if (el.dataset.lvF === 'active' || el.dataset.lvF === 'captions' || el.dataset.lvF === 'podBetween' || el.dataset.lvF === 'showLogo'){ ch[el.dataset.lvF] = el.checked; lvDirty(); rerenderPanel(); return; }
  if (el.dataset.lvIbug != null || el.dataset.lvTbug != null){
    const v = el.value; const p = v && v !== 'off' ? lvBugLib().find(x => x.id === v) : null;
    const set = it => { if (v === 'off') it.bug = { off: 1 }; else if (p) it.bug = lvBugRes(p); else delete it.bug; };
    if (el.dataset.lvIbug != null){ const it = ch.items[+el.dataset.lvIbug]; if (it) set(it); }
    else { const t = el.dataset.lvTbug; ch.items.forEach(it => { if (it.titleId === t) set(it); }); app.querySelectorAll(`select[data-lv-tt="${CSS.escape(t)}"]`).forEach(s => { s.value = v; }); }
    lvDirty(); lvRefreshSide(); return; }
  if (el.dataset.lvItem != null){ const it = ch.items[+el.dataset.lvItem]; if (!it) return;
    if (el.dataset.lvK === 'label' || el.dataset.lvK === 'sub'){ it[el.dataset.lvK] = el.value.trim(); lvDirty(); lvRefreshSide(); return; }
    if (el.dataset.lvK === 'dur'){ const v = parseMmss(el.value); if (!(v > 0)){ toast('Escribí la duración como minutos:segundos (ej: 21:34)', true); return; } it.dur = v; }
    else { const vals = el.value.split(/[,;\s]+/).filter(Boolean).map(parseMmss); if (vals.some(x => isNaN(x))){ toast('Escribí los cortes como 7:00, 14:30', true); return; } it.breaks = [...new Set(vals)].sort((a,b) => a-b); }
    lvDirty(); rerenderPanel(); return; }
  if (el.dataset.lvAd != null){ const a = E.d.ads[+el.dataset.lvAd]; if (!a) return;
    if (el.dataset.lvK === 'name') a.name = el.value.trim();
    else if (['only','where','pos'].includes(el.dataset.lvK)){ if (el.value) a[el.dataset.lvK] = el.value; else delete a[el.dataset.lvK]; if (el.dataset.lvK === 'only' && !el.value){ delete a.where; delete a.pos; } lvDirty(); rerenderPanel(); return; }
    else { const v = parseMmss(el.value); if (!(v > 0)){ toast('Escribí la duración como minutos:segundos', true); return; } a.dur = v; }
    lvDirty(); return; }
});
/* ===================== TV en vivo en la web =====================
   Misma emisión que la tele y el celular: sigue la grilla publicada por el panel (plan) y la hora del servidor. */
let lvClockOff = 0;
async function lvSyncClock(){
  try { const t0 = Date.now(); const r = await fetch('/favicon.svg?c=' + t0, { method: 'HEAD', cache: 'no-store' }); const t1 = Date.now();
    const d = Date.parse(r.headers.get('date') || ''); if (d) lvClockOff = d + 500 - (t0 + t1) / 2; } catch(_){}
}
const lvNowMs = () => Date.now() + lvClockOff;
function lvWebSched(ch){
  const plan = ch.plan && ch.plan.segs;
  if (!plan || !plan.length) return liveSchedule(ch, liveData());
  const segs = [], blocks = []; let t = 0, bStart = 0, bIt = null, bI = 0, pe = 0;
  for (const p of plan){
    const raw = (ch.items || [])[p.i]; if (!raw) continue;
    if (!p.a && p.f < 0.01){ if (bIt) blocks.push({ it: bIt, i: bI, start: bStart, end: pe }); bStart = t; bIt = raw; bI = p.i; }
    if (p.a) segs.push({ ad: true, url: p.u, from: 0, to: +p.t, i: p.i, start: t });
    else { const r = lvResolve(raw); segs.push({ ad: false, url: r.url || raw.url, subs: r.subs || raw.subs || '', from: +p.f, to: +p.t, i: p.i, start: t }); }
    t += (+p.t) - (+p.f); if (!p.a) pe = t;
  }
  if (bIt) blocks.push({ it: bIt, i: bI, start: bStart, end: pe });
  return { segs, blocks, cycle: t };
}
function lvAt(sc, ch, now = lvNowMs()){
  const t = ((((now - (+ch.epoch || 0)) / 1000) % sc.cycle) + sc.cycle) % sc.cycle;
  let lo = 0, hi = sc.segs.length - 1;
  while (lo < hi){ const m = (lo + hi + 1) >> 1; if (sc.segs[m].start <= t) lo = m; else hi = m - 1; }
  return { i: lo, off: t - sc.segs[lo].start, t };
}
/** El programa al aire; en la tanda entre programas, el que viene (con pod: true). */
function lvCurBlock(bl, now){ const z = bl.find(q => now >= q.s && now < q.e); if (z) return { z, pod: false }; const n = bl.filter(q => q.s > now).sort((a, b) => a.s - b.s)[0]; return n ? { z: n, pod: true } : { z: null, pod: false }; }
/** Programas entre dos horas reales, repitiendo el ciclo. */
function lvBlocksBetween(sc, ch, from, to){
  if (!sc.cycle || !sc.blocks.length) return [];
  const now = lvNowMs(); const { t } = lvAt(sc, ch, now); const cyc = sc.cycle * 1000;
  let base = now - t * 1000; while (base > from) base -= cyc;
  const out = []; let guard = 0;
  while (base < to && guard++ < 400){ for (const b of sc.blocks){ const s = base + b.start*1000, e = base + b.end*1000; if (e > from && s < to) out.push({ b, s, e }); } base += cyc; }
  return out;
}
const lvWebChannels = () => (liveData().channels || []).filter(c => c.active !== false && (c.items || []).length).sort((a,b) => (a.number||0) - (b.number||0));
const lvWebUrl = u => /\.(mkv|ts|m2ts|mts)([?#]|$)/i.test(u || '') ? webAlt(u) : u;

/* ---------- la guía ---------- */
const LVW_PX = 7;           // píxeles por minuto
const LVW_HOURS = 8;
/** Canales de videos sueltos: la guía los muestra como un solo programa de 24 hs. */
const LVX_DEF = 'Las mejores performances 24hs';
function lvxContTitle(ch, bl){
  if ((ch.guideTitle || '').trim()) return ch.guideTitle.trim();
  const n = bl.length; return n >= 6 && bl.filter(z => z.e - z.s < 15 * 60000).length / n >= .7 ? LVX_DEF : '';
}
function lvxCells(bl, ch, t0, t1){
  const title = lvxContTitle(ch, bl);
  if (title && bl.length) return [{ s: t0, e: t1, items: bl, cont: true, title }];
  return bl;
}
const lvxSub = (c, now) => c.items ? (c.items.find(q => now >= q.s && now < q.e) || c.items.find(q => q.s > now) || c.items[0]) : c;
function lvxPick(chans, t0, t1, now){
  const want = S.lvSel; let first = null;
  for (const ch of chans){
    const sc = lvWebSched(ch); const bl = lvBlocksBetween(sc, ch, t0 - 3600000, t1); const cc = lvCurBlock(bl, now);
    const cells = lvxCells(bl, ch, t0, t1);
    if (!first && cc.z) first = { ch, z: cc.z, cell: cells.find(c => c === cc.z || (c.items && c.items.includes(cc.z))) };
    if (want && want.id === ch.id){ const c = cells.find(q => q.s === want.s); if (c) return { ch, z: lvxSub(c, now), cell: c }; }
  }
  return first;
}
// la guía se actualiza sola (la línea de "ahora" avanza y cambian los programas)
setInterval(() => { if (S.route !== 'en-vivo' || liveRoot) return; lvxRefresh(); }, 30000);
document.addEventListener('click', e => {
  const s = e.target.closest('[data-lvx-sel]');
  if (s){ const [id, st] = s.dataset.lvxSel.split('|'); const cur = S.lvSel;
    if (cur && cur.id === id && cur.s === +st && s.classList.contains('now')){ openLiveWeb(id); return; }
    S.lvSel = { id, s: +st }; lvxRefresh(); return; }
  if (e.target.closest('[data-lvx-now]')){ const sc = app.querySelector('[data-lvw-scroll]'); if (sc) sc.scrollTo({ left: 0, behavior: 'smooth' }); S.lvSel = null; lvxRefresh(); return; }
  const g = e.target.closest('[data-lvx-go]'); if (g){ app.querySelector('[data-lvw-scroll]')?.scrollBy({ left: +g.dataset.lvxGo * 840, behavior: 'smooth' }); }
});

/* ---------- mirando un canal ---------- */
let liveRoot = null, liveEng = null;
function ccLinesWeb(text, max, upper){
  const out = [];
  (upper ? text.toUpperCase() : text).split('\n').forEach(p => {
    let line = '';
    p.trim().split(/\s+/).filter(Boolean).forEach(w => {
      if (!line) line = w; else if (line.length + 1 + w.length <= max) line += ' ' + w; else { out.push(line); line = w; }
      while (line.length > max){ out.push(line.slice(0, max)); line = line.slice(max); }
    });
    if (line) out.push(line);
  });
  return out.slice(-4);
}
const lvSubsCache = new Map();
function lvLoadSubs(url){
  if (!url) return Promise.resolve([]);
  if (lvSubsCache.has(url)) return lvSubsCache.get(url);
  const pr = fetch(url).then(r => r.text()).then(txt => {
    txt = txt.replace(/^﻿/, '').replace(/\r\n?/g, '\n');
    const ts = s => { const m = s.trim().replace(',', '.').split(':').map(Number); return m.length === 3 ? m[0]*3600 + m[1]*60 + m[2] : m[0]*60 + m[1]; };
    const cues = [];
    txt.split(/\n\n+/).forEach(b => { const ls = b.split('\n'); const k = ls.findIndex(l => l.includes('-->')); if (k < 0) return;
      const [a, z] = ls[k].split('-->'); const text = ls.slice(k + 1).join('\n').replace(/<[^>]+>/g, '').replace(/\{\\[^}]*\}/g, '').trim();
      if (text) cues.push({ s: ts(a), e: ts(z.trim().split(/\s+/)[0]), text }); });
    return cues;
  }).catch(() => []);
  lvSubsCache.set(url, pr); return pr;
}
function openLiveWeb(id){
  if (!S.session && S.sb){ openAuth({ reason: 'watch', href: '/en-vivo' }); return; }
  closeLiveWeb(true);
  liveRoot = document.createElement('div'); liveRoot.className = 'lvp'; document.body.appendChild(liveRoot);
  document.body.style.overflow = 'hidden';
  history.pushState({ live: true }, '', '/en-vivo');
  lvSyncClock();
  liveEng = lvEngine(id);
}
function closeLiveWeb(silent){
  if (!liveRoot) return;
  liveEng?.stop(); liveEng = null;
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  liveRoot.remove(); liveRoot = null; document.body.style.overflow = '';
  if (!silent && history.state?.live) history.back();
}
function lvEngine(chId){
  let chans = lvWebChannels(); let ch = chans.find(c => c.id === chId) || chans[0];
  if (!ch){ liveRoot.innerHTML = '<div class="lvp-nosig on">SIN SEÑAL</div>'; return { stop(){} }; }
  liveRoot.innerHTML = `<video class="lvp-v" playsinline preload="auto"></video><video class="lvp-v" playsinline preload="auto"></video>
    <div class="lvp-169"><img class="lvp-bugf" alt=""><img class="lvp-bugf alt" alt=""></div><div class="lvp-43"><img class="lvp-bug" alt="" hidden><b class="lvp-bugt" hidden></b><img class="lvp-bugf" alt=""><img class="lvp-bugf alt" alt=""><div class="lvp-cc"></div></div>
    <div class="lvp-black"></div><div class="lvp-nosig">SIN SEÑAL</div>
    <div class="lvp-ui"><div class="lvp-top"><button class="pl-btn" data-lvp-close aria-label="Volver">←</button><span class="lvp-hint">↑ ↓ cambian de canal</span><button class="pl-btn" data-lvp-full aria-label="Pantalla completa">⛶</button></div>
    <div class="lvp-info"></div></div>`;
  const [va, vb] = liveRoot.querySelectorAll('video');
  const bug = liveRoot.querySelector('.lvp-bug'), bugW = liveRoot.querySelector('.lvp-169 .lvp-bugf'), bug43 = liveRoot.querySelector('.lvp-43 .lvp-bugf'), bugWA = liveRoot.querySelector('.lvp-169 .alt'), bug43A = liveRoot.querySelector('.lvp-43 .alt'), bugT = liveRoot.querySelector('.lvp-bugt'), ccEl = liveRoot.querySelector('.lvp-cc');
  const black = liveRoot.querySelector('.lvp-black'), nosig = liveRoot.querySelector('.lvp-nosig'), ui = liveRoot.querySelector('.lvp-ui'), info = liveRoot.querySelector('.lvp-info');
  let curBug = undefined, sc, key = '', cur = va, nxt = vb, k = -1, nk = -1, cues = [], cuesFor = '', lastCc = '', roll = [], rollT = 0, lastCue = '', stuck = 0, lastPos = -1, alive = true, uiT = 0;
  const segUrl = s => lvWebUrl(s.url);
  function setCh(c){
    ch = c; sc = lvWebSched(ch); key = ch.id + ch.epoch + sc.segs.map(s => s.url + s.from + s.to).join('|');
    const pos = { tl:'top:7%;left:7%', tr:'top:7%;right:7%', bl:'bottom:7%;left:7%', br:'bottom:7%;right:7%' }[ch.logoPos || 'br'];
    if (ch.logo){ bug.src = ch.logo; bug.hidden = false; bugT.hidden = true; bug.style.cssText = `${pos};height:${(ch.logoSize||56)/10.8}%`; }
    else { bugT.textContent = (ch.name || '').toUpperCase(); bugT.hidden = false; bug.hidden = true; bugT.style.cssText = pos; }
  }
  function load(v, s, at){
    const u = segUrl(s);
    const go = () => { try { v.currentTime = at; } catch(_){} };
    if (v.dataset.u !== u){ v.dataset.u = u; v.src = u; v.addEventListener('loadedmetadata', go, { once: true }); v.load(); }
    else go();
  }
  function prep(){ nk = (k + 1) % sc.segs.length; const s = sc.segs[nk]; nxt.muted = true; nxt.pause(); load(nxt, s, s.from); }
  function tune(){
    if (!sc.segs.length){ nosig.classList.add('on'); return; }
    const { i, off } = lvAt(sc, ch); k = i; const s = sc.segs[k];
    nosig.classList.remove('on'); cur.classList.add('on'); nxt.classList.remove('on');
    load(cur, s, s.from + off); cur.muted = false; cur.play().catch(() => { cur.muted = true; cur.play().catch(() => {}); });
    prep(); showInfo();
  }
  function advance(){
    const old = cur; cur = nxt; nxt = old; k = nk;
    cur.muted = false; cur.classList.add('on'); old.classList.remove('on'); old.pause();
    cur.play().catch(() => {});
    lastCc = ''; ccEl.innerHTML = '';
    prep();
  }
  function showInfo(){
    const now = lvNowMs(); const { z, pod } = lvCurBlock(lvBlocksBetween(sc, ch, now - 1, now + 4 * 3600000), now);
    info.innerHTML = `<div class="lvp-num"><b>${esc(ch.number || '')}</b><small>${esc((ch.name || '').toUpperCase())}</small></div>
      <div class="lvp-prog"><span><i>${pod ? 'TANDA' : 'EN VIVO'}</i>${z ? (pod ? ` · A continuación, ${clock(z.s)}` : ` ${clock(z.s)} – ${clock(z.e)}`) : ''}</span>${z ? `<b>${esc(lvName(z.b.it))}</b><small>${esc(lvSub(z.b.it))}</small>
      ${pod ? '' : `<em><u style="width:${Math.min(100, (now - z.s) / (z.e - z.s) * 100)}%"></u></em>`}` : ''}</div>`;
    liveRoot.classList.add('ui'); clearTimeout(uiT); uiT = setTimeout(() => liveRoot && liveRoot.classList.remove('ui'), 4500);
  }
  function zap(d){ chans = lvWebChannels(); if (chans.length < 2){ showInfo(); return; } const j = chans.findIndex(c => c.id === ch.id); setCh(chans[(j + d + chans.length) % chans.length]); cur.dataset.u = ''; nxt.dataset.u = ''; tune(); }
  // cuadro a cuadro: cortes, fundidos, logo y subtítulos
  function frame(){
    if (!alive) return;
    const s = sc.segs[k];
    if (s){
      const pos = cur.currentTime, inSeg = pos - s.from, left = s.to - pos;
      if (left <= 0.04 || cur.ended) advance();
      const n = sc.segs.length, nx = sc.segs[(k + 1) % n], pv = sc.segs[(k - 1 + n) % n];
      const fo = !s.ad || !nx.ad, fi = !s.ad || !pv.ad;
      const b = fo && left < 0.45 ? 1 - left / 0.45 : fi && inSeg < 0.35 ? 1 - Math.max(0, inSeg) / 0.35 : 0;
      black.style.opacity = Math.max(0, Math.min(1, b)); cur.volume = Math.max(0, Math.min(1, 1 - b));
      const logoOn = !s.ad && inSeg > 2.5 && left > 3 && !nosig.classList.contains('on');
      // screen bug (PNG de cuadro entero) del programa que va al aire; si no hay, el logo común
      const bg = lvBugOf(ch, (ch.items || [])[s.i]); const bgU = bg ? bg.u + (bg.alt || '') : '';
      if (bgU !== curBug){ curBug = bgU; for (const e of [bugW, bug43, bugWA, bug43A]) e.removeAttribute('src'); if (bg) (bg.ar > 1.5 ? bugW : bug43).src = bg.u; if (bg && bg.alt) (bg.ar > 1.5 ? bugWA : bug43A).src = bg.alt; }
      const altOn = lvBugAltOn(bg, lvNowMs()), on = (wide, alt) => bg && bg.ar > 1.5 === wide && logoOn && altOn === alt ? 1 : 0;
      bugW.style.opacity = on(true, false); bug43.style.opacity = on(false, false); bugWA.style.opacity = on(true, true); bug43A.style.opacity = on(false, true);
      (ch.logo ? bug : bugT).style.opacity = !bg && logoOn && ch.showLogo !== false ? (ch.logoOpacity ?? .35) : 0;
      // subtítulos
      const st = ccStyleOf(ch.ccStyle);
      if (ch.captions !== false && !s.ad && s.subs){
        if (cuesFor !== s.subs){ cuesFor = s.subs; cues = []; lvLoadSubs(s.subs).then(c => { if (cuesFor === s.subs) cues = c; }); }
        const c = cues.find(q => pos >= q.s && pos < q.e); const txt = c ? c.text : '';
        let lines = [];
        if (st.left){ if (txt && txt !== lastCue){ roll = [...roll, ...ccLinesWeb(txt, 32, true).filter(l => !roll.slice(-3).includes(l))].slice(-3); rollT = Date.now(); } if (!txt && Date.now() - rollT > 6000) roll = []; lines = roll; }
        else if (txt) lines = ccLinesWeb(txt, st.max || (st.mono ? 32 : 42), !!st.upper);
        lastCue = txt;
        const html = lines.length ? ccHtml(st, !bg && /^b/.test(ch.logoPos || 'br'), lines, 1, bg ? bg.lift || 0 : 0) : '';
        if (html !== lastCc){ lastCc = html; ccEl.innerHTML = html; }
      } else if (lastCc){ lastCc = ''; ccEl.innerHTML = ''; }
    }
    requestAnimationFrame(frame);
  }
  // sincronía con el horario (misma regla que la tele: nunca vuelve para atrás en medio de un programa)
  const syncT = setInterval(() => {
    const L = lvWebChannels(); const fresh = L.find(c => c.id === ch.id);
    if (fresh){ const nk2 = fresh.id + fresh.epoch + lvWebSched(fresh).segs.map(s => s.url + s.from + s.to).join('|'); if (nk2 !== key){ setCh(fresh); tune(); return; } }
    const s = sc.segs[k]; if (!s) return;
    const pos = cur.currentTime;
    stuck = (cur.readyState < 3 || pos === lastPos) && !cur.paused ? stuck + 1 : 0; lastPos = pos;
    if (cur.paused && !cur.ended) cur.play().catch(() => {});     // en vivo no se pausa
    if (stuck >= 4){ stuck = 0; tune(); return; }
    const exp = lvAt(sc, ch).t; let diff = exp - (s.start + pos - s.from);
    if (diff > sc.cycle / 2) diff -= sc.cycle; if (diff < -sc.cycle / 2) diff += sc.cycle;
    const inSeg = pos - s.from;
    if (s.ad ? Math.abs(diff) > 3 : inSeg < 5 ? diff > 3 : (diff > 30 || diff < -150)) tune();
  }, 4000);
  const onErr = e => { if (e.target !== cur) return; const u = cur.dataset.u || '';
    // la copia web de un MKV todavía no existe: se prueba el original
    const s = sc.segs[k]; if (s && u !== s.url && /\.web\.mp4/.test(u)){ cur.dataset.u = s.url; cur.src = s.url; cur.addEventListener('loadedmetadata', () => { cur.currentTime = s.from + Math.max(0, lvAt(sc, ch).off); cur.play().catch(() => {}); }, { once: true }); return; }
    nosig.classList.add('on'); setTimeout(() => alive && tune(), 3000); };
  va.addEventListener('error', onErr); vb.addEventListener('error', onErr);
  const onVis = () => { if (document.visibilityState === 'visible') tune(); else { cur.pause(); } };
  document.addEventListener('visibilitychange', onVis);
  const onKey = e => {
    if (e.key === 'Escape'){ closeLiveWeb(); return; }
    if (e.key === 'ArrowUp' || e.key === 'PageUp'){ e.preventDefault(); zap(1); return; }
    if (e.key === 'ArrowDown' || e.key === 'PageDown'){ e.preventDefault(); zap(-1); return; }
    if ([' ', 'ArrowLeft', 'ArrowRight', 'k', 'j', 'l', 'MediaPlayPause'].includes(e.key)){ e.preventDefault(); showInfo(); }
  };
  document.addEventListener('keydown', onKey);
  const onMove = () => showInfo();
  liveRoot.addEventListener('mousemove', onMove); liveRoot.addEventListener('click', e => { if (!e.target.closest('button')) showInfo(); });
  liveRoot.addEventListener('click', e => {
    if (e.target.closest('[data-lvp-close]')) closeLiveWeb();
    else if (e.target.closest('[data-lvp-full]')){ if (document.fullscreenElement) document.exitFullscreen(); else liveRoot.requestFullscreen?.().catch(() => {}); }
  });
  // la tele en vivo no tiene controles: se bloquea el menú y los atajos del video
  [va, vb].forEach(v => { v.disablePictureInPicture = true; v.addEventListener('contextmenu', e => e.preventDefault()); });
  setCh(ch); lvSyncClock().then(() => alive && tune()); requestAnimationFrame(frame);
  return { stop(){ alive = false; clearInterval(syncT); clearTimeout(uiT); document.removeEventListener('keydown', onKey); document.removeEventListener('visibilitychange', onVis); [va, vb].forEach(v => { v.pause(); v.removeAttribute('src'); v.load(); }); } };
}
document.addEventListener('click', e => {
  const w = e.target.closest('[data-lvw-watch]'); if (w){ e.preventDefault(); openLiveWeb(w.dataset.lvwWatch); return; }
  const f = e.target.closest('[data-lvw-fut]'); if (f){ toast(`Se emite a las ${clock(+f.dataset.lvwFut)} · en vivo no se puede adelantar`); }
});
window.addEventListener('popstate', () => { if (liveRoot) closeLiveWeb(true); });

function renderFrowsAdmin(){
  const opts = sel => `<option value="">Elegí un título…</option>` + S.titles.slice().sort((a,b)=>(a.title||'').localeCompare(b.title||'')).map(t => `<option value="${esc(t.id)}" ${sel===t.id?'selected':''}>${esc(t.title||'Sin título')}</option>`).join('');
  const rows = S.frows || [];
  return `<div class="panel-head"><h1>Filas destacadas</h1><button class="btn btn-primary" data-frow-add>+ Nueva fila</button></div>
    <p style="margin:0;color:var(--muted);max-width:68ch">Filas con tarjetas grandes estilo Disney+: foto de fondo, logo y un degradado del color de la imagen. Aparecen en el inicio en este orden. Los cambios se guardan solos.</p>
    ${rows.length ? rows.map((r, ri) => `<div class="fs frow-ed" data-frow="${esc(r.id)}">
      <div class="frow-head">
        <input class="input" id="fr-t-${esc(r.id)}" data-frow-title="${esc(r.id)}" value="${esc(r.title||'')}" placeholder="Nombre de la fila (ej: También te podría gustar)">
        <select class="select frow-order" data-frow-order="${esc(r.id)}" aria-label="Orden de los títulos en la página" title="Orden de los títulos en la página"><option value="fixed" ${r.order==='random'?'':'selected'}>Respetar mi orden</option><option value="random" ${r.order==='random'?'selected':''}>Orden aleatorio</option></select>
        <button class="iconbtn" data-frow-move="${esc(r.id)}" data-d="-1" aria-label="Subir fila" ${ri===0?'disabled':''}>↑</button>
        <button class="iconbtn" data-frow-move="${esc(r.id)}" data-d="1" aria-label="Bajar fila" ${ri===rows.length-1?'disabled':''}>↓</button>
        <span data-row="frow-${esc(r.id)}"><button class="btn btn-danger btn-sm" data-frow-del="${esc(r.id)}">Eliminar fila</button></span>
      </div>
      <div class="frow-items">${(r.items||[]).map((it, ii) => { const t = byId(it.titleId); return `<div class="frow-item">
        ${slot('frow', `frow:${r.id}:${ii}`, it.image || (t ? (t.backdrop || t.bannerImage || t.poster) : ''), 'r34', 'Imagen de la tarjeta')}
        <select class="select" id="fr-s-${esc(r.id)}-${ii}" data-frow-item="${esc(r.id)}" data-i="${ii}" data-f="titleId" aria-label="Título">${opts(it.titleId)}</select>
        <input class="input" id="fr-l-${esc(r.id)}-${ii}" data-frow-item="${esc(r.id)}" data-i="${ii}" data-f="label" value="${esc(it.label||'')}" placeholder="Etiqueta (opcional): Nueva serie">
        <span class="hint">${it.image ? 'Imagen propia para esta fila.' : 'Usa el fondo de la ficha. Tocá para poner otra.'} <b>900 × 1335 px</b></span>
        <div class="frow-item-act">
          <button class="iconbtn" data-frow-imove="${esc(r.id)}" data-i="${ii}" data-d="-1" aria-label="Mover antes" ${ii===0?'disabled':''}>←</button>
          <button class="iconbtn" data-frow-imove="${esc(r.id)}" data-i="${ii}" data-d="1" aria-label="Mover después" ${ii===(r.items.length-1)?'disabled':''}>→</button>
          <button class="iconbtn" data-frow-idel="${esc(r.id)}" data-i="${ii}" aria-label="Quitar de la fila">✕</button>
        </div></div>`; }).join('')}
        <button class="frow-add-item" data-frow-iadd="${esc(r.id)}">+ Agregar título</button>
      </div></div>`).join('') : '<p class="empty-note" style="padding:12px 0">Todavía no hay filas destacadas. Tocá “+ Nueva fila”.</p>'}`;
}
document.addEventListener('input', e => {
  const el = e.target; if (!S.owner) return;
  if (el.dataset.frowTitle){ const r = S.frows.find(x => x.id === el.dataset.frowTitle); if (r){ r.title = el.value; saveFrows(); } }
  if (el.dataset.frowItem && el.dataset.f === 'label'){ const r = S.frows.find(x => x.id === el.dataset.frowItem); if (r){ r.items[+el.dataset.i].label = el.value; saveFrows(); } }
});
document.addEventListener('change', e => {
  const el = e.target; if (!S.owner) return;
  if (el.dataset.frowOrder){ const r = S.frows.find(x => x.id === el.dataset.frowOrder); if (r){ r.order = el.value === 'random' ? 'random' : 'fixed'; saveFrows(true); toast(r.order === 'random' ? 'La fila se muestra en orden aleatorio' : 'La fila respeta tu orden'); } return; }
  if (el.dataset.frowItem && el.dataset.f === 'titleId'){ const r = S.frows.find(x => x.id === el.dataset.frowItem); if (r){ r.items[+el.dataset.i].titleId = el.value; saveFrows(true); rerenderPanel(); } }
});
document.addEventListener('click', e => {
  if (!S.owner) return;
  const b = e.target.closest('[data-frow-add],[data-frow-move],[data-frow-del],[data-frow-iadd],[data-frow-imove],[data-frow-idel]'); if (!b) return;
  const d = b.dataset; const find = id => S.frows.find(x => x.id === id);
  if (d.frowAdd !== undefined){ S.frows.push({ id: uid('r'), title: 'También te podría gustar', items: [] }); saveFrows(true); rerenderPanel(); return; }
  if (d.frowMove){ const i = S.frows.findIndex(x => x.id === d.frowMove), j = i + +d.d; if (j < 0 || j >= S.frows.length) return; [S.frows[i], S.frows[j]] = [S.frows[j], S.frows[i]]; saveFrows(true); rerenderPanel(); return; }
  if (d.frowDel){ inlineConfirm(b.closest('[data-row]'), '¿Eliminar la fila?', () => { S.frows = S.frows.filter(x => x.id !== d.frowDel); saveFrows(true); rerenderPanel(); toast('Fila eliminada'); }); return; }
  if (d.frowIadd){ const r = find(d.frowIadd); r.items.push({ titleId: '', label: '', image: '' }); saveFrows(); rerenderPanel(); return; }
  if (d.frowImove){ const r = find(d.frowImove), i = +d.i, j = i + +d.d; if (j < 0 || j >= r.items.length) return; [r.items[i], r.items[j]] = [r.items[j], r.items[i]]; saveFrows(true); rerenderPanel(); return; }
  if (d.frowIdel){ const r = find(d.frowIdel); r.items.splice(+d.i, 1); saveFrows(true); rerenderPanel(); return; }
});



/* ---------- completar imágenes vacías desde TMDB (pósters, fondos, logos, reparto y miniaturas de episodios) ---------- */
async function refillFromTmdb(btn, ids){
  if (!tmdbKey()){ toast('Falta la clave de TMDB', true); return; }
  const lab = btn.textContent; btn.disabled = true; let n = 0, k = 0;
  const list = S.titles.filter(t => t.tmdbId && (!ids || ids.includes(t.id)));
  for (const t0 of list){
    k++; btn.textContent = `Buscando en TMDB… ${k}/${list.length}`;
    const t = JSON.parse(JSON.stringify(t0)); const serie = t.type === 'serie'; const base = (serie ? '/tv/' : '/movie/') + t.tmdbId;
    try {
      const det = await tmdb(base, { append_to_response: serie ? 'aggregate_credits' : 'credits' });
      const ims = await tmdb(base + '/images', { language: '', include_image_language: 'es,en,null' }).catch(() => ({}));
      let ch = false; const set = (key, v) => { if (!t[key] && v){ t[key] = v; ch = true; } };
      set('poster', tmdbImg((ims.posters || []).find(x => x.iso_639_1 === 'es')?.file_path || det.poster_path, 'w780'));
      set('backdrop', tmdbImg(det.backdrop_path || (ims.backdrops || [])[0]?.file_path, 'original'));
      const tl = (ims.backdrops || []).filter(x => x.iso_639_1 === 'es' || x.iso_639_1 === 'en').sort((a, b) => (a.iso_639_1 === 'es' ? -1 : 0) - (b.iso_639_1 === 'es' ? -1 : 0) || (b.vote_average || 0) - (a.vote_average || 0))[0];
      set('thumbWide', tl ? tmdbImg(tl.file_path, 'w1280') : '');
      set('logo', tmdbImg(pickLogo(ims.logos), 'w500'));
      const cast = (det.aggregate_credits || det.credits || {}).cast || [];
      (t.cast || []).forEach(c => { if (!c.photo){ const m = cast.find(x => x.profile_path && x.name.toLowerCase() === String(c.name || '').toLowerCase()); if (m){ c.photo = tmdbImg(m.profile_path, 'w185'); ch = true; } } });
      if (serie) for (const s of t.seasons || []){
        if (!(s.episodes || []).some(e => !e.thumb)) continue;
        const sd = await tmdb(`/tv/${t.tmdbId}/season/${s.number}`).catch(() => ({}));
        (s.episodes || []).forEach((e, i) => { const st = (sd.episodes || []).find(x => x.episode_number === +(e.number || i + 1))?.still_path; if (!e.thumb && st){ e.thumb = tmdbImg(st, 'w780'); ch = true; } });
      }
      if (ch){ await S.db.doc('titles/' + t.id).set({ ...t, updatedAt: Date.now() }); n++; }
    } catch(_){}
  }
  btn.disabled = false; btn.textContent = lab; if (S.route === 'admin' && !S.editing) rerenderPanel();
  toast(n ? `Listo: ${n} títulos completados con imágenes de TMDB.` : 'No había imágenes para completar.');
}
document.addEventListener('click', e => { const b = e.target.closest('[data-tmdb-refill]'); if (b && S.owner) refillFromTmdb(b); });

/* ---------- pasar a Cloudflare R2 todo lo que todavía está en Supabase Storage ---------- */
const isSbFile = u => typeof u === 'string' && /\/storage\/v1\/object\/public\//.test(u);
function sbFilesInUse(){
  const found = new Set();
  const walk = o => { if (!o) return; if (typeof o === 'string'){ if (isSbFile(o)) found.add(o); return; } if (typeof o === 'object') Object.values(o).forEach(walk); };
  walk(S.titles); walk(S.banners); walk(S.site); walk(S.frows); walk(S.colls); walk(S.live);
  return [...found];
}
async function migrateToR2(btn){
  const urls = sbFilesInUse(); if (!urls.length){ toast('Ya está todo en Cloudflare'); return; }
  btn.disabled = true; const map = {}; let done = 0, fail = 0, next = 0;
  const work = async () => { while (next < urls.length){ const u = urls[next++];
    try { const r = await fetch(u); if (!r.ok) throw 0; const blob = await r.blob();
      const ext = (u.split('?')[0].match(/\.([a-z0-9]{2,5})$/i)?.[1] || 'bin').toLowerCase();
      map[u] = await r2Put(blob, ext, blob.type || 'application/octet-stream'); } catch(_){ fail++; }
    done++; btn.textContent = `Pasando a Cloudflare… ${done}/${urls.length}`; } };
  await Promise.all([1,2,3,4].map(work));
  const swap = o => { let j = JSON.stringify(o); for (const [a, b] of Object.entries(map)) j = j.split(JSON.stringify(a).slice(1, -1)).join(JSON.stringify(b).slice(1, -1)); return JSON.parse(j); };
  const writes = [];
  for (const t of S.titles){ const n = swap(t); if (JSON.stringify(n) !== JSON.stringify(t)) writes.push(S.db.doc('titles/' + t.id).set(n)); }
  for (const bn of S.banners){ const n = swap(bn); if (JSON.stringify(n) !== JSON.stringify(bn)){ const { id, ...rest } = n; writes.push(S.db.doc('banners/' + bn.id).set(rest)); } }
  const site = swap(S.site); if (JSON.stringify(site) !== JSON.stringify(S.site)) writes.push(S.db.doc('site/config').set(site));
  const rows = swap(S.frows || []); if (JSON.stringify(rows) !== JSON.stringify(S.frows || [])) writes.push(S.db.doc('site/rows').set({ rows, updatedAt: Date.now() }));
  const colls = swap(S.colls || []); if (JSON.stringify(colls) !== JSON.stringify(S.colls || [])) writes.push(S.db.doc('site/collections').set({ list: colls, updatedAt: Date.now() }));
  if (S.live){ const lv = swap(S.live); if (JSON.stringify(lv) !== JSON.stringify(S.live)) writes.push(S.db.doc('site/live').set({ ...lv, updatedAt: Date.now() })); }
  await Promise.allSettled(writes);
  btn.disabled = false; btn.textContent = 'Pasar todo a Cloudflare R2';
  toast(fail ? `Listo: ${urls.length - fail} archivos pasados. ${fail} no se pudieron bajar (probá de nuevo).` : `Listo: ${urls.length} archivos pasados a Cloudflare.`, !!fail);
  rerenderPanel();
}
document.addEventListener('click', e => { const b = e.target.closest('[data-r2-migrate]'); if (b && S.owner) migrateToR2(b); });
function avatarsAdminHtml(){
  const mine = (S.site.avatars || []);
  return `<div class="fs"><h3>Fotos de perfil <small>las que se pueden elegir al crear un perfil · web, celular y tele</small></h3>
    <p class="hint" style="margin:0 0 10px">Subí imágenes cuadradas (por ejemplo 400 × 400). Las tuyas aparecen primero; las caritas de colores vienen siempre.</p>
    <div class="av-grid">${mine.map((u, i) => `<span class="av-it" style="background-image:url('${esc(u)}')"><button data-av-del="${i}" aria-label="Quitar">✕</button></span>`).join('')}
      <button class="av-it av-add" data-av-up>＋<small>Subir fotos</small></button>
      ${PF_DEFAULTS.map(u => `<span class="av-it fixed" style="background-image:url('${esc(u)}')"></span>`).join('')}</div></div>`;
}
document.addEventListener('click', async e => {
  if (!S.owner) return;
  const del = e.target.closest('[data-av-del]');
  if (del){ const L = [...(S.site.avatars || [])]; L.splice(+del.dataset.avDel, 1); try { S.site = { ...S.site, avatars: L }; await S.db.doc('site/config').set({ ...S.site, updatedAt: Date.now() }); toast('Foto quitada'); rerenderPanel(); } catch(_){ toast('No se pudo guardar', true); } return; }
  if (!e.target.closest('[data-av-up]')) return;
  const files = await new Promise(res => { const inp = document.createElement('input'); inp.type = 'file'; inp.multiple = true; inp.accept = 'image/jpeg,image/png,image/webp'; inp.onchange = () => res([...inp.files]); inp.click(); });
  if (!files.length) return;
  const urls = [];
  for (let n = 0; n < files.length; n++){ const f = files[n];
    try {
      // se recorta al centro en cuadrado y se achica a 400 × 400 antes de subir (cargan rápido en la tele)
      const bmp = await createImageBitmap(f); const side = Math.min(bmp.width, bmp.height);
      const cv = document.createElement('canvas'); cv.width = cv.height = 400;
      cv.getContext('2d').drawImage(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side, 0, 0, 400, 400);
      const blob = await new Promise(r => cv.toBlob(r, 'image/jpeg', .9));
      urls.push(await r2Put(blob, 'jpg', 'image/jpeg', p => toast(`Subiendo ${n + 1}/${files.length}… ${p}%`)));
    } catch(err){ toast(`${f.name}: ${err.message || 'no se pudo subir'}`, true); } }
  if (!urls.length) return;
  try { S.site = { ...S.site, avatars: [...urls, ...(S.site.avatars || [])] }; await S.db.doc('site/config').set({ ...S.site, updatedAt: Date.now() }); toast(`${urls.length} foto${urls.length > 1 ? 's' : ''} agregada${urls.length > 1 ? 's' : ''}`); rerenderPanel(); }
  catch(_){ toast('No se pudo guardar', true); }
});
function subsAdminHtml(){
  const c = subCfg(); const pc = v => Math.round(v * 100);
  const tiles = [{ id:'classic', name:'Clásico del sitio', era:'El de siempre', desc:'Letra blanca sobre un cuadro negro semitransparente.' }, ...CC_STYLES];
  return `<div class="fs"><h3>Subtítulos <small>series y películas · web, celular y tele</small></h3>
    <p class="hint" style="margin:0 0 8px">Estilo con el que se ven los subtítulos al mirar un título (en el canal en vivo cada canal elige el suyo). El de MTV es el predeterminado.</p>
    <div class="lv-ccs" id="subStyles">${tiles.map(st => `<button type="button" class="lv-cc ${c.style === st.id ? 'on' : ''}" data-sub-style="${esc(st.id)}">
      <span class="lv-cc-demo">${st.id === 'classic' ? '<span class="sub-classic">Paris: ¿Qué es Wal-Mart?<br>¿Venden cosas para la pared?</span>' : ccHtml({ ...st, bottom: st.bottom + c.lift }, false, st.left ? ['Y AHORA, EL CLIMA', 'PARA ESTE FIN DE SEMANA'] : undefined, c.scale)}</span>
      <b>${esc(st.name)}</b><small class="lv-cc-era">${esc(st.era)}</small><small>${esc(st.desc)}</small></button>`).join('')}</div>
    <div class="sub-sliders">
      <label class="field"><span>Tamaño en web y celular · <b data-sub-out="subScale">${pc(c.scale)}%</b></span><input type="range" min="60" max="180" step="5" data-subcfg="subScale" value="${pc(c.scale)}"></label>
      <label class="field"><span>Tamaño en la tele · <b data-sub-out="subScaleTv">${pc(c.scaleTv)}%</b></span><input type="range" min="60" max="180" step="5" data-subcfg="subScaleTv" value="${pc(c.scaleTv)}"></label>
      <label class="field"><span>Altura desde abajo · <b data-sub-out="subLift">+${pc(c.lift)}%</b></span><input type="range" min="0" max="15" step="1" data-subcfg="subLift" value="${pc(c.lift)}"></label>
    </div>
    <span class="hint">100% es el tamaño normal del estilo. La altura sube los subtítulos desde el borde de abajo. Las apps toman los cambios al abrir un video.</span></div>`;
}
async function saveSubCfg(patch){ try { S.site = { ...S.site, ...patch }; await S.db.doc('site/config').set({ ...S.site, updatedAt: Date.now() }); toast('Subtítulos guardados'); } catch(err){ toast('No se pudo guardar', true); } }
document.addEventListener('click', e => { const b = e.target.closest('[data-sub-style]'); if (!b || !S.owner) return; saveSubCfg({ subStyle: b.dataset.subStyle }).then(rerenderPanel); });
document.addEventListener('input', e => { const el = e.target; if (!S.owner || !el.dataset?.subcfg) return; const o = app.querySelector(`[data-sub-out="${el.dataset.subcfg}"]`); if (o) o.textContent = (el.dataset.subcfg === 'subLift' ? '+' : '') + el.value + '%'; });
document.addEventListener('change', e => { const el = e.target; if (!S.owner || !el.dataset?.subcfg) return; const k = el.dataset.subcfg; saveSubCfg({ [k]: k === 'subLift' ? +el.value / 100 : +el.value / 100 }).then(rerenderPanel); });
/* ---------- Estadísticas simples (función admin_stats en Supabase) ---------- */
async function loadStats(){
  S.statsBusy = true;
  try { const { data, error } = await S.sb.rpc('admin_stats'); if (error) throw error; S.stats = { data, at: Date.now() }; }
  catch(err){ S.stats = { error: /admin_stats|function|schema cache|PGRST202/i.test(err.message || err.code || '') ? 'missing' : (err.message || 'error'), at: Date.now() }; }
  S.statsBusy = false; if (S.adminTab === 'stats') rerenderPanel();
}
function renderStats(){
  if (!S.stats && !S.statsBusy) loadStats();
  const st = S.stats;
  const head = `<div class="panel-head"><h1>Estadísticas</h1><button class="btn btn-line btn-sm" data-stats-reload ${S.statsBusy ? 'disabled' : ''}>${S.statsBusy ? 'Cargando…' : 'Actualizar'}</button></div>`;
  if (!st) return head + '<p class="hint">Cargando…</p>';
  if (st.error === 'missing') return head + `<div class="fs" style="border-color:#e5a400"><h3>Falta un paso <small>una sola vez</small></h3>
    <p class="hint" style="margin:0 0 10px">Para ver las estadísticas, Supabase necesita una función nueva. Tocá <b>Copiar</b>, abrí el editor SQL, pegá y tocá <b>Run</b>. Después volvé y tocá Actualizar.</p>
    <div class="toolbar"><button class="btn btn-primary" data-stats-copy>Copiar</button><a class="btn btn-line" href="https://supabase.com/dashboard/project/iyfcbxehgahfoncqlxbt/sql/new" target="_blank" rel="noopener">Abrir el editor SQL</a></div></div>`;
  if (st.error) return head + `<p class="hint">No se pudieron cargar: ${esc(st.error)}</p>`;
  const d = st.data || {}; const name = id => byId(id)?.title || id;
  const tile = (n, l, s) => `<div class="st-tile"><b>${(+n || 0).toLocaleString('es-AR')}</b><span>${esc(l)}</span>${s ? `<small>${esc(s)}</small>` : ''}</div>`;
  const days = []; for (let i = 13; i >= 0; i--){ const t = new Date(Date.now() - i * 864e5); days.push(t.toLocaleDateString('en-CA', { timeZone: 'America/Argentina/Buenos_Aires' })); }
  const map = Object.fromEntries((d.daily || []).map(x => [x.d, +x.n])); const mx = Math.max(1, ...days.map(k => map[k] || 0));
  const list = (arr, unit) => (arr || []).length ? `<ol class="st-list">${arr.map(x => { const t = byId(x.t); const top = (arr[0].n || 1);
    return `<li><span class="st-th" ${t?.poster ? `style="background-image:url('${esc(t.poster)}')"` : ''}></span><span class="st-n">${esc(name(x.t))}</span><span class="st-bar"><i style="width:${Math.round(x.n / top * 100)}%"></i></span><b>${x.n}</b><small>${unit}</small></li>`; }).join('')}</ol>` : '<p class="hint">Todavía no hay datos.</p>';
  return head + `<div class="st-tiles">
      ${tile(d.watchingNow, 'mirando ahora', 'últimos 10 min')}
      ${tile(d.active1, 'miraron hoy', 'últimas 24 h')}
      ${tile(d.active7, 'miraron esta semana', '7 días')}
      ${tile(d.visits1, 'visitas hoy', 'personas distintas')}
      ${tile(d.users, 'cuentas', `${d.users7 || 0} nuevas esta semana`)}
    </div>
    <div class="fs"><h3>Visitas por día <small>últimas 2 semanas</small></h3>
      <div class="st-chart">${days.map(k => { const n = map[k] || 0; return `<div class="st-col" title="${k}: ${n}"><i style="height:${Math.max(2, n / mx * 100)}%"></i><small>${+k.slice(8)}</small></div>`; }).join('')}</div></div>
    <div class="st-two">
      <div class="fs"><h3>Lo más visto <small>personas que entraron a la ficha · 30 días</small></h3>${list(d.topViews, 'pers.')}</div>
      <div class="fs"><h3>Lo que más se mira <small>cuentas que lo reprodujeron · 30 días</small></h3>${list(d.topWatched, 'cuentas')}</div>
    </div>
    <div class="fs"><h3>Último que se reprodujo</h3>${(d.recent || []).length ? `<ul class="st-rec">${d.recent.map(x => `<li><b>${esc(name(x.t))}</b>${x.s ? ` <span>T${x.s} · E${x.e}</span>` : ''}<small>${new Date(x.at).toLocaleString('es-AR', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })}</small></li>`).join('')}</ul>` : '<p class="hint">Todavía no hay datos.</p>'}</div>
    <span class="hint">Son datos anónimos: no muestran quién miró qué. Actualizado ${new Date(st.at).toLocaleTimeString('es-AR', { hour: '2-digit', minute: '2-digit', hour12: false })} h</span>`;
}
document.addEventListener('click', async e => {
  if (!S.owner) return;
  if (e.target.closest('[data-stats-reload]')){ S.stats = null; rerenderPanel(); return; }
  if (e.target.closest('[data-stats-copy]')){ try { const sql = await (await fetch('/supabase/10-estadisticas.sql', { cache: 'no-store' })).text(); await navigator.clipboard.writeText(sql); toast('Copiado: pegalo en el editor SQL y tocá Run'); } catch(_){ toast('No se pudo copiar', true); } }
});
function renderSite(){
  const shut = !!S.site.closed;
  const sbLeft = sbFilesInUse().length;
  return `<div class="panel-head"><h1>Sitio</h1>${admClassic() ? '<button class="btn btn-line btn-sm" data-adm-style="apple">Probar el otro diseño del panel</button>' : ''}</div>
    <div class="fs" style="border-color:${sbLeft ? '#e5a400' : 'var(--line-2)'}"><h3>Archivos <small>${sbLeft ? `${sbLeft} todavía en Supabase` : 'todo en Cloudflare R2'}</small></h3>
      <p class="hint" style="margin:0">Las imágenes y videos nuevos se suben siempre a Cloudflare R2. ${sbLeft ? 'Los que quedaron guardados en Supabase gastan su cupo de transferencia (si se pasa, Supabase bloquea la página): pasalos a Cloudflare con este botón.' : ''}</p>
      <div class="toolbar">${sbLeft ? '<button class="btn btn-primary" data-r2-migrate>Pasar todo a Cloudflare R2</button>' : ''}<button class="btn btn-line" data-tmdb-refill>Completar imágenes desde TMDB</button></div>
      <span class="hint">“Completar imágenes desde TMDB” rellena los pósters, fondos, logos, fotos del reparto y miniaturas de episodios que estén vacíos (solo en títulos importados de TMDB).</span></div>
    <div class="fs" style="border-color:${shut ? '#e5484d' : 'var(--line-2)'}"><h3>Acceso <small>${shut ? 'CERRADO · solo entra tu cuenta admin' : 'ABIERTO · lo puede usar cualquiera'}</small></h3>
      <div class="toolbar"><button class="btn ${shut ? 'btn-primary' : 'btn-danger'}" data-site-closed="${shut ? '0' : '1'}">${shut ? 'Abrir la página y las apps' : 'Cerrar la página y las apps'}</button></div>
      <label class="field"><span>Mensaje que ven los demás mientras está cerrado (opcional)</span><input class="input" id="s-closedmsg" data-site="closedMsg" value="${esc(S.site.closedMsg || '')}" placeholder="Estamos haciendo cambios. Volvé a intentar más tarde."></label>
      <span class="hint">Cerrado: la web, la app del celular y la de la tele muestran "No disponible por ahora" a todos menos a vos (con tu sesión de admin iniciada). En la web el cambio es inmediato; en las apps, en menos de un minuto.</span>
    </div>
    <div class="fs"><h3>Logo del sitio <small>aparece arriba a la izquierda · PNG transparente de 600 × 160 px aprox.</small></h3>
      <div style="max-width:420px" class="field">${slot('sitelogo','site:logo',S.site.logo,'r31 contain','Subir logo (PNG transparente)')}
      <span class="hint">${S.site.logo ? 'Tocá la imagen para reemplazarla.' : 'Mientras no haya logo se muestra el nombre escrito.'}</span></div>
    </div>
    <div class="fs"><h3>Pie de página <small>se guarda al salir de cada campo</small></h3><div class="fgrid">
      <div class="field span2" style="max-width:300px"><span>Logo del pie (opcional · PNG transparente, 300 × 100 px aprox.)</span>${slot('sitelogo','site:footerLogo',S.site.footerLogo,'r31 contain','Subir logo (PNG transparente)')}<span class="hint">Se muestra chico junto al texto principal.</span></div>
      <label class="field span2"><span>Texto principal</span><input class="input" id="s-foot" data-site="footerText" value="${esc(S.site.footerText ?? 'REALITY VAULT')}"></label>
      <label class="field span2"><span>Texto secundario</span><input class="input" id="s-foot2" data-site="footerSub" value="${esc(S.site.footerSub ?? '')}" placeholder="© 2026 · Todos los derechos reservados"></label>
      <label class="field span2"><span>Texto del DMCA (ventana que se abre desde el pie)</span><textarea class="textarea" id="s-dmca" data-site="dmcaText" rows="10">${esc(S.site.dmcaText || DMCA_DEFAULT)}</textarea><span class="hint">La primera línea es el título. Cada línea nueva es un párrafo.</span></label>
      <label class="field span2"><span>Email de contacto para reclamos (opcional)</span><input class="input" id="s-dmca-mail" data-site="dmcaEmail" type="email" value="${esc(S.site.dmcaEmail || DMCA_EMAIL_DEFAULT)}" placeholder="contacto@…"><span class="hint">Si lo completás, aparece al final del DMCA.</span></label>
      <label class="field"><span>Instagram</span><input class="input" id="s-ig" data-site="instagram" value="${esc(S.site.instagram ?? '')}" placeholder="https://instagram.com/tuusuario"></label>
      <label class="field"><span>TikTok</span><input class="input" id="s-tt" data-site="tiktok" value="${esc(S.site.tiktok ?? '')}" placeholder="https://tiktok.com/@tuusuario"></label>
      <span class="hint span2">Los íconos aparecen solo si cargás el enlace. Dejá un campo vacío para ocultarlo.</span>
    </div></div>
    ${subsAdminHtml()}
    ${avatarsAdminHtml()}
    <div class="fs"><h3>Respaldo <small>todo el catálogo en un archivo</small></h3>
      <div class="toolbar"><button class="btn btn-line" data-backup-dl>Descargar respaldo</button><button class="btn btn-line" data-backup-up>Importar respaldo</button></div>
      <span class="hint">Importar agrega o reemplaza títulos, banners y la configuración del sitio con los del archivo. Las imágenes incluidas dentro del archivo se suben solas.</span>
      <span class="hint" id="importStatus"></span>
    </div>
    <div class="fs" id="equipo"><h3>Usuarios del equipo</h3>
      <p class="hint">Pueden crear y editar series/películas y subir contenido. No pueden borrar ni cambiar los enlaces de video que ya están en Cloudflare.</p>
      <label class="field">Mail <input class="input" type="email" id="eq-mail" autocomplete="off"></label>
      <label class="field">Contraseña <input class="input" type="password" id="eq-pass" autocomplete="new-password"></label>
      <button class="btn btn-primary" id="eq-add" data-eq-crear>Crear usuario</button>
      <div id="eq-list" style="margin-top:20px"></div>
    </div>`;
}
function renderTaxonomy(){
  const g = {}, tg = {};
  S.titles.forEach(t => { (t.genres||[]).forEach(x=> g[x]=(g[x]||0)+1); (t.tags||[]).forEach(x=> tg[x]=(tg[x]||0)+1); });
  const block = (name, obj, key) => `<div class="fs"><h3>${name} <small>${Object.keys(obj).length}</small></h3>
    ${Object.keys(obj).length ? `<div class="table-wrap"><table style="min-width:0"><tbody>${Object.entries(obj).sort((a,b)=>b[1]-a[1]).map(([k,n])=>`<tr><td><span class="tag">${esc(k)}</span></td><td class="code">${n} título${n>1?'s':''}</td>
      <td><div class="actions" data-row="tx-${key}-${esc(k)}"><button class="btn btn-line btn-sm" data-tx-ren="${key}" data-v="${esc(k)}">Renombrar</button><button class="btn btn-danger btn-sm" data-tx-del="${key}" data-v="${esc(k)}">Quitar de todos</button></div></td></tr>`).join('')}</tbody></table></div>` : '<p class="empty-note" style="padding:0">Sin datos todavía.</p>'}</div>`;
  return `<div class="panel-head"><h1>Géneros y etiquetas</h1></div>
    <p style="margin:0;color:var(--muted)">Cada género con al menos un título publicado se convierte en una fila de la portada.</p>
    ${block('Géneros', g, 'genres')}${block('Etiquetas', tg, 'tags')}`;
}

/* --- TMDB import --- */
const TMDB_IMG = 'https://image.tmdb.org/t/p/';
function tmdbKey(){ let k = ''; try { k = localStorage.getItem('rv-tmdb-key') || ''; } catch {} return k || (window.RV_CONFIG && window.RV_CONFIG.tmdbKey) || ''; }
function setTmdbKey(k){ try { k ? localStorage.setItem('rv-tmdb-key', k) : localStorage.removeItem('rv-tmdb-key'); } catch {} }
async function tmdb(path, params = {}){
  const key = tmdbKey(); if (!key) throw new Error('Falta la clave de TMDB.');
  const url = new URL('https://api.themoviedb.org/3' + path);
  url.searchParams.set('language', 'es-MX');
  for (const [k,v] of Object.entries(params)) url.searchParams.set(k, v);
  const headers = { accept:'application/json' };
  if (key.startsWith('eyJ')) headers.Authorization = 'Bearer ' + key; else url.searchParams.set('api_key', key);
  const r = await fetch(url, { headers });
  if (r.status === 401) throw new Error('La clave de TMDB no es válida.');
  if (!r.ok) throw new Error('TMDB respondió con un error (' + r.status + ').');
  return r.json();
}
async function tmdbOverview(base, det){
  if (det && det.overview) return det.overview;
  for (const language of ['es-ES','es-AR','en-US']){ const d = await tmdb(base, { language }).catch(()=>null); if (d && d.overview) return d.overview; }
  return '';
}
const tmdbImg = (path, size) => path ? TMDB_IMG + size + path : '';
const TMDB_GENRE_FIX = { 'Reality':'Reality', 'Sci-Fi & Fantasy':'Ciencia ficción', 'Action & Adventure':'Acción y aventura', 'War & Politics':'Bélica', 'Kids':'Infantil' };
function mapRating(cert){
  if (!cert) return '';
  const c = String(cert).toUpperCase().replace(/\s/g,'');
  if (/^(ATP|G|TV-G|TV-Y|TV-Y7|0|U|AA|A|TP|L)$/.test(c)) return /Y7/.test(c) ? '+7' : 'ATP';
  if (/^(\+?7|TV-Y7|PG|TV-PG|B)$/.test(c)) return '+7';
  if (/^(\+?13|\+?12|PG-13|TV-14|B-15|12|13|14)$/.test(c)) return '+13';
  if (/^(\+?16|R|15|16|C)$/.test(c)) return '+16';
  if (/^(\+?18|NC-17|TV-MA|18|D)$/.test(c)) return '+18';
  return '';
}
const fmtRuntime = m => !m ? '' : m >= 60 ? `${Math.floor(m/60)} h${m%60 ? ' ' + (m%60) + ' min' : ''}` : `${m} min`;
function pickLogo(logos){
  const order = ['es','en',null,undefined];
  for (const lang of order){ const l = (logos||[]).filter(x => x.iso_639_1 === lang).sort((a,b)=>(b.vote_average||0)-(a.vote_average||0))[0]; if (l) return l.file_path; }
  return (logos||[])[0]?.file_path || '';
}
function renderTmdbBox(){
  const T = S.tmdb || {};
  const key = tmdbKey();
  if (!key || T.editKey) return `<div class="fs tmdb"><h3>Importar de TMDB <small>completa todo el formulario a partir de The Movie Database</small></h3>
    <p class="hint" style="margin:0">Necesitás una clave gratuita de TMDB. Creá una cuenta en themoviedb.org, entrá a Configuración → API, pedí una clave para uso personal y copiá la <b>Clave de la API</b> o el <b>Token de acceso de lectura</b>. Se guarda solo en este navegador.</p>
    <div class="toolbar"><input class="input" id="tmdb-key" style="max-width:460px" placeholder="Pegá tu clave de TMDB" value="${esc(key)}"><button class="btn btn-primary" data-tmdb-savekey>Guardar clave</button><button class="btn btn-line" data-tmdb-close>Cerrar</button></div></div>`;
  return `<div class="fs tmdb"><h3>Importar de TMDB <small>${S.editing.type==='serie'?'buscando series':'buscando películas'}</small></h3>
    <form class="toolbar" id="tmdbForm"><input class="input" id="tmdb-q" style="max-width:420px" placeholder="Nombre de la ${S.editing.type==='serie'?'serie':'película'}" value="${esc(T.q||'')}"><button class="btn btn-primary" type="submit">Buscar</button><button class="btn btn-line" type="button" data-tmdb-close>Cerrar</button><button class="btn btn-line btn-sm" type="button" data-tmdb-editkey>Cambiar clave</button></form>
    ${T.status ? `<p class="hint" style="margin:0">${esc(T.status)}</p>` : ''}
    ${(T.results||[]).length ? `<div class="tmdb-res">${T.results.map(r => `<button class="tmdb-item" data-tmdb-pick="${r.id}">
        <span class="mini" ${r.poster_path?`style="background-image:url('${tmdbImg(r.poster_path,'w185')}')"`:''}></span>
        <span><strong>${esc(r.name || r.title)}</strong><small>${esc(((r.first_air_date||r.release_date||'').slice(0,4)) || 's/f')}${r.original_name && r.original_name!==r.name ? ' · ' + esc(r.original_name) : ''}${r.original_title && r.original_title!==r.title ? ' · ' + esc(r.original_title) : ''}</small></span></button>`).join('')}</div>` : ''}
    <label class="check"><input type="checkbox" id="tmdb-specials" ${T.specials?'checked':''}> Incluir “Especiales” (temporada 0)</label>
    <span class="hint">Al elegir un resultado se reemplazan los datos del formulario: textos, géneros, reparto, imágenes y ${S.editing.type==='serie'?'todas las temporadas con sus capítulos':'duración'}. Los enlaces para ver no se tocan. Revisá todo y tocá Guardar.</span></div>`;
}
async function tmdbSearch(q){
  const E = S.editing; S.tmdb = { ...(S.tmdb||{}), q, results:[], status:'Buscando…' }; rerenderPanel();
  try {
    const r = await tmdb(E.type==='serie' ? '/search/tv' : '/search/movie', { query:q, include_adult:'false' });
    S.tmdb.results = (r.results||[]).slice(0,12);
    S.tmdb.status = S.tmdb.results.length ? 'Elegí el resultado correcto:' : 'No se encontraron resultados.';
  } catch(err){ S.tmdb.status = err.message; }
  rerenderPanel();
}
// Descripciones en español para títulos que TMDB solo tiene en inglés (clave: id de TMDB)
const DESC_ES = {
  7587: 'Spin-off de “I Love New York” de VH1, en ocho episodios de media hora. Tiffany “New York” Pollard se va a Hollywood para conseguir un papel de actriz y, para lograrlo, deja atrás su vida, a su madre y a su pareja.',
  893: 'Serie de VH1 en la que Tiffany “New York” Pollard, finalista de dos temporadas de “Flavor of Love”, busca a su verdadero amor entre un grupo de pretendientes, con el apoyo de su familia y de otros personajes del programa.',
  18088: 'Continuación de “New York Goes to Hollywood”. Tiffany “New York” Pollard intenta conseguir un trabajo común: los fans eligen su empleo en cada episodio y ella gana un bono de 10.000 dólares por semana si impresiona a su jefe.',
  275651: 'Más de 20 años después de conquistar el mundo, las amigas de toda la vida Paris Hilton y Nicole Richie se reúnen en un nuevo especial: producir una presentación operística única en la vida, basada en su frase “Sanasa”.',
  299091: 'Una niña de 12 años y sus cinco adorables perritos viven grandes aventuras desde su lujoso penthouse, llevando alegría y amabilidad a toda su comunidad.',
  8004: 'Reality competitivo en el que Paris Hilton busca a su nueva mejor amiga. Tras el éxito de la versión original estadounidense llegaron otra temporada y dos versiones internacionales.',
  19108: 'Reality de E! sobre la vida de la modelo Kendra Wilkinson después de dejar la Mansión Playboy: su compromiso y casamiento con el jugador Hank Baskett y su adaptación a ser mamá primeriza.',
  2396: '¿Qué pasa cuando las estrellas más grandes se marean con la fama? El bromista Ashton Kutcher está ahí para bajarlas a tierra con sus bromas.',
  4940: 'Un grupo de jóvenes cuyo comportamiento desbordado arruinó sus relaciones y sus carreras comparte una mansión. Dicen que quieren cambiar, pero ¿vivir juntas las ayudará a salir adelante o reinará el caos?',
  1776: 'Veinte mujeres solteras se mudan a una mansión en Los Ángeles para competir por el corazón de Flavor Flav, quien elige a su verdadero amor.',
  499: 'Reality estadounidense que muestra la vida cotidiana del cantante de heavy metal Ozzy Osbourne y su familia. Se estrenó en MTV en 2002 y en su primera temporada fue la serie más vista de la cadena.'
};
// Nombres y sinopsis de episodios en español para series que TMDB solo tiene en inglés o sin datos (clave: id de TMDB → temporada → [nombre, sinopsis] por número de episodio)
const EP_ES = {
  4406: {
    "3": [
      [
        "Mecánicas",
        "Paris y Nicole dejan Nueva York en un autobús rumbo a Nueva Jersey, donde trabajan como mecánicas en un taller de chapa y pintura."
      ],
      [
        "Secretarias",
        "Cuando Paris y Nicole hacen una pasantía en el correo interno de una empresa de marketing en Manhattan, descubren que subir en la escala corporativa es difícil, sobre todo con zapatos de diseñador."
      ],
      [
        "Aerolínea",
        "Paris y Nicole levantan vuelo al conseguir trabajo en una aerolínea. Pero todo sale mal cuando Nicole entra en pánico porque el gato de su anfitriona ataca a Foxy Cleopatra."
      ],
      [
        "Funeraria",
        "Paris y Nicole deciden trabajar en una funeraria de Nueva Jersey. Reina el caos de siempre cuando Nicole, sin querer, deja los restos de alguien en el peor lugar posible. Además, las dos intentan meterse con el hábito de fumar de su familia anfitriona, para disgusto de todos."
      ],
      [
        "Cirugía plástica",
        "Paris y Nicole van a trabajar con un cirujano plástico. Como era de esperar, el caos aparece de más de una manera. Mientras tanto, las chicas congenian con su nueva familia anfitriona y dejan una huella duradera en la mamá."
      ],
      [
        "Noticiero",
        "Paris y Nicole trabajan como presentadoras del clima en las noticias de Fox 45 Baltimore."
      ],
      [
        "Guardería",
        "Paris y Nicole hacen una pasantía en una guardería."
      ],
      [
        "Zoológico",
        "Cuando Paris y Nicole hacen una pasantía en un zoológico de Baltimore, descubren que las dos tienen verdaderos instintos animales. Mientras tanto, organizan una cita romántica para sus anfitriones, para reavivar la llama después de 20 años de matrimonio."
      ],
      [
        "Cocina gourmet",
        "Cuando las chicas hacen una pasantía en una pastelería gourmet, arman un enorme lío preparando postres. Además, Paris cocina la cena para la familia que la hospeda."
      ],
      [
        "Vidente",
        "Paris y Nicole hacen una pasantía con una vidente en Washington D. C. y juegan a ser casamenteras de la abuela de su familia anfitriona."
      ],
      [
        "Hogar de ancianos",
        "Paris y Nicole hacen una pasantía en una residencia de adultos mayores y, aunque fracasan en cocinar y limpiar, lo compensan sumando su propio toque al calendario de actividades."
      ],
      [
        "Agencia de publicidad (Burger King)",
        "Las chicas llegan a Miami, donde Paris y Nicole hacen una pasantía en una agencia de publicidad y su nueva familia anfitriona, los Jacobs, tiene dos bebés orangutanes, Pumpkin y Peanut. Además, Paris y Nicole tienen que crear un nuevo aviso para Burger King."
      ],
      [
        "Bomberos",
        "Las chicas llegan a Atlantic City, donde suben la temperatura al hacer una pasantía como bomberas. También intentan hacerse amigas de los hijos de su nueva familia anfitriona, pero el plan les sale mal."
      ],
      [
        "Fábrica",
        "Las chicas hacen una pasantía en una empresa de manufactura donde el trabajo resulta aburrido, pero igual logran divertirse con su familia anfitriona."
      ],
      [
        "Organizadoras de bodas",
        "Paris y Nicole prueban suerte como organizadoras de bodas en la capilla Dearly Beloved de Nashville. Los problemas empiezan cuando las chicas se quedan dormidas y dejan a una novia nerviosa mordiéndose las uñas en el altar."
      ],
      [
        "Dentista",
        "La última parada de las chicas es Tennessee, donde caen en manos de una oradora motivacional hiperanimada y entrenadora de reinas de belleza. Esta diva convence a Paris de anotarse en el certamen local. Mientras tanto, su última pasantía es en un consultorio dental, donde Paris y Nicole tienen que usar el torno."
      ]
    ],
    "4": [
      [
        "La familia Nolan",
        "¡Paris y Nicole están embarazadas! Bueno, más o menos. Se ponen trajes de embarazo de 16 kilos y reemplazan a un ama de casa en su noveno mes. Las compras y las fiestas quedan descartadas mientras las chicas luchan por limpiar la casa, criar a una nena de tres años, sobrevivir a la clase de preparto... ¿y terminar en un club nocturno? ¡Sí, las chicas viven el embarazo a su manera! Cuando Nicole lleva al señor Nolan a un local de strippers, las hormonas de la señora Nolan se disparan."
      ],
      [
        "La familia Ghauri",
        "Paris y Nicole cambian sus vestidos de diseñador por saris tradicionales y asumen las responsabilidades de una madre pakistaní tradicional. Con la paciencia de su “esposo” y de su “hijo” de quince años, americanizado, las chicas logran vestirse, hablar y bailar como amas de casa conservadoras... o al menos su versión de eso. Pero las cosas no salen tan bien cuando deciden compartir sus experiencias, sobre todo lo mucho que les gusta salir de fiesta."
      ],
      [
        "La familia Weekes",
        "Paris y Nicole reemplazan a un ama de casa desesperada por mantener viva la chispa en sus 12 años de matrimonio. El “esposo por un día” hace lo imposible por enseñarles cómo funciona una relación, pero el compromiso no les resulta fácil. Para mostrarle a la pareja cómo mantendrían ellas la chispa, Paris se pone salvaje y mojada en un campo de golf, y Nicole suma vendas en los ojos, tequila y una sesión de fotos erótica. Es seguro decir que esta pareja anfitriona nunca volverá a ser la misma."
      ],
      [
        "La familia Padilla",
        "Paris y Nicole visitan a una nueva familia y les piden que hagan de madres de cuatro niños."
      ],
      [
        "La familia Bowden",
        "Paris y Nicole organizan ceremonias de compromiso sorpresa para madres lesbianas que no están casadas."
      ],
      [
        "La familia Murrie",
        "Paris y Nicole enfrentan el desafío de cuidar a un niño de cinco años y a un bebé."
      ],
      [
        "La familia Contreras",
        "Paris y Nicole viven un campamento inolvidable con la familia."
      ],
      [
        "La familia Beggs",
        "Paris y Nicole ayudan a una familia con una casa desordenada."
      ],
      [
        "La familia Burton",
        "Paris y Nicole visitan a una familia artística. Los valores new age se ponen a prueba."
      ],
      [
        "La confrontación",
        "Una pareja que lleva 64 años casada les da a Paris y Nicole una merecida lección sobre el amor, la vida y el estar juntos."
      ]
    ],
    "5": [
      [
        "Bienvenidos a Camp Shawnee",
        "Paris y Nicole por fin vuelven a estar juntas después de su larga pelea y el Camp Shawnee de Malibú tiene el gusto de conocerlas. Les presentan a los campistas que quieren bajar de peso. Las chicas intentan ayudar a los campistas hambrientos recuperando su comida chatarra."
      ],
      [
        "A todo glamour",
        "Paris y Nicole tratan de ayudar a los campistas de Camp Shawnee a ponerse en forma. Les enseñan a las chicas a bajar de peso “a su manera”, y las chicas y los chicos compiten para ver quiénes bajan más. Nicole le da consejos a Hunter para impresionar a Paris. Más tarde, Hunter descubre que a Paris no se la impresiona fácil."
      ],
      [
        "Las chicas del certamen solo quieren divertirse",
        "Paris y Nicole arman lío cuando intentan asesorar a un grupo de chicas y a sus mamás para un certamen de belleza. Paris ayuda a Joey, el hijo del director del campamento, con su primera cita. Nicole tiene que darle a Hunter la noticia de que Paris solo lo quiere como amigo."
      ],
      [
        "Las estrellas del show",
        "Paris y Nicole preparan a los campistas y a sus mamás para el certamen. Con un giro inesperado, las mamás tienen que participar y son sus hijas quienes las preparan."
      ],
      [
        "Coqueteando con el desastre",
        "Comienza un campamento de terapia de pareja y las chicas reciben la visita de la mamá de Paris, Kathy Hilton. Las habilidades románticas de Paris y Nicole se ponen a prueba y la relación de Paris y Hunter da un giro importante."
      ],
      [
        "Comprometidos",
        "Mientras el campamento de parejas llega a su fin, Paris y Nicole ayudan a las parejas a renovar sus compromisos en ceremonias. Paris ayuda a un campista con sus problemas de compromiso. Alguien les está haciendo bromas pesadas a las chicas, pero no es quien sospechaban. También deben enfrentar sus propios problemas con el amor."
      ],
      [
        "Conozcan a Myke Hawke",
        "Empieza el campamento de supervivencia en Camp Shawnee y Paris y Nicole tienen que aprender a arreglárselas en la naturaleza. Los campistas son puestos a prueba comiendo insectos, usando cuchillos y encendiendo sus propias fogatas. El campamento resulta demasiado duro para un campista y otro se enamora de Myke Hawke."
      ],
      [
        "Perdidas en el bosque",
        "Las habilidades de “supervivencia” de Paris y Nicole se ponen a prueba cuando se pierden en el bosque. El campamento de supervivencia llega a su fin y los campistas y Myke tienen una despedida muy particular."
      ],
      [
        "Casi sin fama",
        "Comienza el campamento de actuación en Camp Shawnee. Paris y Hunter avanzan en su relación. Sally Kirkland se une al campamento y comparte técnicas y lecciones muy particulares con los campistas. Nicole y Paris tienen varios cruces con Sally."
      ],
      [
        "Final de Hollywood",
        "El final cierra la estadía de las chicas en Camp Shawnee. Se despiden del campamento con “Paris y Nicole: El musical” y una sorpresa para Ed, el director del campamento."
      ]
    ]
  }
};
async function fillMissingEpisodes(){
  let n = 0;
  for (const t of S.titles){
    const map = EP_ES[t.tmdbId]; if (!map || !Array.isArray(t.seasons)) continue;
    let changed = false;
    const seasons = t.seasons.map(s => {
      const arr = map[s.number]; if (!arr) return s;
      return { ...s, episodes: (s.episodes || []).map(e => {
        const x = arr[(+e.number) - 1]; if (!x) return e;
        const blankT = !(e.title || '').trim() || /^(Episodio|Episode)\s*\d+$/i.test(e.title.trim());
        const blankD = !(e.description || '').trim();
        if (!blankT && !blankD) return e;
        changed = true;
        return { ...e, title: blankT ? x[0] : e.title, description: blankD ? x[1] : e.description };
      }) };
    });
    if (changed){ try { await S.db.doc('titles/' + t.id).set({ ...t, seasons, updatedAt: Date.now() }); n++; } catch {} }
  }
  if (n) toast(`Completé los nombres y sinopsis de los episodios de ${n} serie${n > 1 ? 's' : ''}.`);
}
async function fillMissingDescriptions(manual){
  const miss = S.titles.filter(t => !(t.description||'').trim());
  if (!miss.length){ if (manual) toast('Todos los títulos ya tienen descripción.'); return; }
  let n = 0;
  for (const t of miss){
    let d = DESC_ES[t.tmdbId] || '';
    if (!d && t.tmdbId && tmdbKey()){ try { d = await tmdbOverview((t.type==='serie'?'/tv/':'/movie/')+t.tmdbId, null); } catch {} }
    if (!d) continue;
    try { await S.db.doc('titles/'+t.id).set({ ...t, description:d, updatedAt:Date.now() }); n++; } catch {}
  }
  if (n) toast(`Completé la descripción de ${n} título${n>1?'s':''}.`);
  const left = S.titles.filter(t => !(t.description||'').trim()).length;
  if (left && manual) toast(`${left} título${left>1?'s siguen':' sigue'} sin descripción: cargala a mano.`, true);
}
async function tmdbQuickSearch(q){
  const E = S.editing; if (!E || !S.qt) return; S.qt.q = q; S.qt.results = []; S.qt.pick = null; S.qt.status = 'Buscando…'; rerenderPanel();
  try {
    const r = await tmdb(E.type==='serie' ? '/search/tv' : '/search/movie', { query:q, include_adult:'false' });
    S.qt.results = (r.results||[]).slice(0,12);
    S.qt.status = S.qt.results.length ? 'Tocá el resultado correcto' : 'No se encontraron resultados.';
  } catch(err){ S.qt.status = err.message; }
  rerenderPanel(); document.getElementById('qt-q')?.focus();
}
async function tmdbQuickPick(id){
  const E = S.editing; if (!E || !S.qt) return; const isS = E.type==='serie'; const base = (isS?'/tv/':'/movie/')+id;
  S.qt.status = 'Cargando…'; rerenderPanel();
  try {
    const det = await tmdb(base, { append_to_response: isS ? 'content_ratings' : 'release_dates' });
    let cert = '';
    if (isS){ const cr = det.content_ratings?.results||[]; cert = (cr.find(x=>x.iso_3166_1==='AR')||cr.find(x=>x.iso_3166_1==='MX')||cr.find(x=>x.iso_3166_1==='US'))?.rating; }
    else { const rd = det.release_dates?.results||[]; const pk = rd.find(x=>x.iso_3166_1==='AR')||rd.find(x=>x.iso_3166_1==='MX')||rd.find(x=>x.iso_3166_1==='US'); cert = pk?.release_dates?.find(x=>x.certification)?.certification; }
    S.qt.pick = { id, title: det.name||det.title||'', year: (det.first_air_date||det.release_date||'').slice(0,4), rating: mapRating(cert), poster: tmdbImg(det.poster_path,'w500'), overview: await tmdbOverview(base, det), seasons: (det.seasons||[]).filter(x=>x.episode_count>0 || x.season_number>0) };
    S.qt.sel = S.qt.pick.seasons.filter(x=>x.season_number>0).map(x=>x.season_number);
    S.qt.status = '';
  } catch(err){ S.qt.status = err.message; }
  rerenderPanel();
}
async function tmdbImport(id){
  const E = S.editing; const isSerie = E.type==='serie';
  S.tmdb.status = 'Importando datos…'; S.tmdb.results = []; rerenderPanel();
  try {
    const base = isSerie ? `/tv/${id}` : `/movie/${id}`;
    const det = await tmdb(base, { append_to_response: isSerie ? 'aggregate_credits,content_ratings' : 'credits,release_dates' });
    const imgs = await tmdb(base + '/images', { language:'', include_image_language:'es,en,null' }).catch(()=>({}));
    let det2 = det;
    if (!det.overview || !det.tagline){ det2 = await tmdb(base, { language:'es-ES' }).catch(()=>det); }
    E.tmdbId = id;
    E.title = det.name || det.title || E.title;
    E.tagline = det.tagline || det2.tagline || '';
    E.description = det.overview || det2.overview || DESC_ES[id] || await tmdbOverview(base, null);
    const first = det.first_air_date || det.release_date || '';
    E.year = first.slice(0,4) || E.year;
    if (isSerie) E.yearEnd = (det.status === 'Ended' || det.status === 'Canceled') && det.last_air_date && det.last_air_date.slice(0,4) !== E.year ? det.last_air_date.slice(0,4) : '';
    E.genres = (det.genres||[]).map(g => TMDB_GENRE_FIX[g.name] || g.name);
    if (!isSerie) E.duration = fmtRuntime(det.runtime);
    // rating
    let cert = '';
    if (isSerie){ const cr = det.content_ratings?.results || []; cert = (cr.find(x=>x.iso_3166_1==='AR') || cr.find(x=>x.iso_3166_1==='MX') || cr.find(x=>x.iso_3166_1==='US'))?.rating; }
    else { const rd = det.release_dates?.results || []; const pick = rd.find(x=>x.iso_3166_1==='AR') || rd.find(x=>x.iso_3166_1==='MX') || rd.find(x=>x.iso_3166_1==='US'); cert = pick?.release_dates?.find(x=>x.certification)?.certification; }
    const rt = mapRating(cert); if (rt) E.rating = rt;
    // people
    if (isSerie){
      E.director = (det.created_by||[]).map(p=>p.name).join(', ');
      E.cast = (det.aggregate_credits?.cast||[]).slice(0,16).map(c => ({ name:c.name, role:(c.roles||[])[0]?.character || '', photo: tmdbImg(c.profile_path,'w185') }));
    } else {
      E.director = (det.credits?.crew||[]).filter(c=>c.job==='Director').map(c=>c.name).join(', ');
      E.cast = (det.credits?.cast||[]).slice(0,16).map(c => ({ name:c.name, role:c.character || '', photo: tmdbImg(c.profile_path,'w185') }));
    }
    // images
    const bestPoster = (imgs.posters||[]).find(x=>x.iso_639_1==='es')?.file_path || det.poster_path;
    const titled = (imgs.backdrops||[]).filter(x => x.iso_639_1 === 'es' || x.iso_639_1 === 'en').sort((a,b) => (a.iso_639_1==='es'?-1:0) - (b.iso_639_1==='es'?-1:0) || (b.vote_average||0) - (a.vote_average||0))[0];
    if (titled) E.thumbWide = tmdbImg(titled.file_path, 'w1280');
    E.poster = tmdbImg(bestPoster, 'w780');
    const bd = det.backdrop_path || (imgs.backdrops||[])[0]?.file_path;
    E.backdrop = tmdbImg(bd, 'original');
    const logo = pickLogo(imgs.logos); if (logo) E.logo = tmdbImg(logo, 'w500');
    // seasons
    if (isSerie){
      const wanted = (det.seasons||[]).filter(x => S.tmdb.sel ? S.tmdb.sel.includes(x.season_number) : (S.tmdb.specials || x.season_number > 0));
      const old = E.seasons || [];
      const seasons = [];
      for (let i=0;i<wanted.length;i++){
        S.tmdb.status = `Importando temporada ${wanted[i].season_number} (${i+1} de ${wanted.length})…`; rerenderPanel();
        const sd = await tmdb(`/tv/${id}/season/${wanted[i].season_number}`);
        const generic = n => !n || /^(Episodio|Episode)\s*\d+$/i.test(String(n).trim());
        let en = null;
        if ((sd.episodes||[]).some(ep => generic(ep.name) || !ep.overview)) en = await tmdb(`/tv/${id}/season/${wanted[i].season_number}`, { language:'en-US' }).catch(() => null);
        const prev = old.find(x => +x.number === sd.season_number);
        seasons.push({
          id: prev?.id || uid('s'), number: sd.season_number,
          title: sd.name && !/^(Temporada|Season)\s*\d+$/i.test(sd.name) ? sd.name : '',
          extras: prev?.extras || [],
          episodes: (sd.episodes||[]).map(ep => {
            const pe = prev?.episodes?.find(x => +x.number === ep.episode_number);
            const es = EP_ES[id]?.[sd.season_number]?.[ep.episode_number - 1], ee = en?.episodes?.find(x => x.episode_number === ep.episode_number);
            const title = generic(ep.name) ? (es?.[0] || ee?.name || ep.name || '') : ep.name;
            const description = ep.overview || es?.[1] || ee?.overview || '';
            return { id: pe?.id || uid('e'), number: ep.episode_number, title, description, duration: ep.runtime ? `${ep.runtime} min` : '', thumb: tmdbImg(ep.still_path,'w780'), url: pe?.url || '' };
          })
        });
      }
      E.seasons = seasons;
    }
    markDirty();
    S.tmdb = { open:false };
    toast('Datos importados de TMDB. Revisá y tocá Guardar.');
    rerenderPanel(); window.scrollTo(0,0);
  } catch(err){ S.tmdb.status = err.message || 'No se pudo importar.'; rerenderPanel(); }
}

/* --- backup --- */
function downloadBackup(){
  const strip = o => { const c = { ...o }; delete c._new; return c; };
  const data = { app:'reality-vault', version:3, exportedAt:new Date().toISOString(), titles:S.titles.map(strip), banners:S.banners.map(strip), site:S.site, rows:S.frows || [], collections:S.colls || [], live:S.live || null };
  const blob = new Blob([JSON.stringify(data, null, 2)], { type:'application/json' });
  const a = document.createElement('a'); a.href = URL.createObjectURL(blob);
  a.download = `reality-vault-respaldo-${new Date().toISOString().slice(0,10)}.json`;
  document.body.appendChild(a); a.click(); a.remove(); setTimeout(()=>URL.revokeObjectURL(a.href), 5000);
}
async function importBackup(){
  const inp = document.createElement('input'); inp.type='file'; inp.accept='application/json,.json';
  inp.onchange = async () => {
    const f = inp.files[0]; if (!f) return;
    const status = (m) => { const el = document.getElementById('importStatus'); if (el) el.textContent = m; };
    try {
      const data = JSON.parse(await f.text());
      if (!Array.isArray(data.titles)) throw new Error('El archivo no es un respaldo de REALITY VAULT.');
      const cache = new Map();
      async function walk(v, kind){
        // enlaces a archivos de un Supabase que ya no se usa: se dejan vacíos para volver a subirlos (a Cloudflare)
        if (typeof v === 'string' && isSbFile(v) && !v.startsWith(((window.RV_CONFIG || {}).supabaseUrl || '').replace(/\/+$/, '') + '/')) return '';
        if (typeof v === 'string' && v.startsWith('data:image/')){
          if (!cache.has(v)) cache.set(v, dataUrlToStorage(v, kind));
          return cache.get(v);
        }
        if (Array.isArray(v)) return Promise.all(v.map(x => walk(x, kind)));
        if (v && typeof v === 'object'){
          const o = {}; for (const [k,x] of Object.entries(v)) o[k] = await walk(x, ({poster:'poster',backdrop:'backdrop',bannerImage:'banner',image:'banner',logo:'logo',thumb:'thumb',photo:'face',footerLogo:'sitelogo'})[k] || kind);
          return o;
        }
        return v;
      }
      status('Subiendo imágenes…');
      const titles = await walk(data.titles), banners = await walk(data.banners || []), site = await walk(data.site || {});
      status('Guardando títulos…');
      for (const t of titles) await S.db.doc('titles/'+t.id).set(t);
      for (const b of banners) await S.db.doc('banners/'+b.id).set(b);
      if (Object.keys(site).length) await S.db.doc('site/config').set(site);
      if (Array.isArray(data.rows) && data.rows.length) await S.db.doc('site/rows').set({ rows: await walk(data.rows), updatedAt: Date.now() });
      if (Array.isArray(data.collections) && data.collections.length) await S.db.doc('site/collections').set({ list: await walk(data.collections), updatedAt: Date.now() });
      if (data.live && (data.live.channels || []).length) await S.db.doc('site/live').set({ ...(await walk(data.live)), updatedAt: Date.now() });
      status(`Listo: ${titles.length} títulos y ${banners.length} banners importados.`);
      toast('Respaldo importado');
    } catch(err){ status(''); toast(err.message || 'No se pudo importar', true); }
  };
  inp.click();
}

/* --- admin interactions --- */
// Baja una imagen (de un enlace o de Supabase) para poder recortarla. Algunos sitios no lo permiten (CORS).
async function fetchImageBlob(url){
  const r = await fetch(url, { mode:'cors', cache:'force-cache' });
  if (!r.ok) throw new Error('No se pudo descargar');
  const b = await r.blob();
  if (!/^image\//.test(b.type)) throw new Error('No es una imagen');
  return b;
}
const CORS_MSG = 'Ese sitio no deja descargar la imagen para recortarla. Bajala a tu computadora y subila desde ahí.';
async function applyImage(path, ref){
  if (path.startsWith('chlogo:') || path.startsWith('chguide:')){ const [k, id] = path.split(':'); const c = lvCh(id); if (c){ c[k === 'chlogo' ? 'logo' : 'guideImage'] = ref; c[k === 'chlogo' ? 'lk' : 'gk'] = 'own'; lvDirty(); rerenderPanel(); toast('Listo. Tocá Guardar canal.'); } return; }
  if (path.startsWith('colllogo:')){ const c = S.colls.find(x => x.id === path.slice(9)); if (c){ c.logo = ref; await saveColls(true); rerenderPanel(); } return; }
  if (path.startsWith('coll:')){ const c = S.colls.find(x => x.id === path.slice(5)); if (c){ c.image = ref; await saveColls(true); rerenderPanel(); } return; }
  if (path.startsWith('frow:')){ const [, rid, idx] = path.split(':'); const r = S.frows.find(x => x.id === rid); if (r && r.items[+idx]){ r.items[+idx].image = ref; await saveFrows(true); rerenderPanel(); } return; }
  if (path.startsWith('site:')){ await S.db.doc('site/config').set({ ...S.site, [path.slice(5)]:ref, updatedAt:Date.now() }); toast('Imagen actualizada'); }
  else if (path.startsWith('bannerm:')){ await S.db.doc('banners/'+path.slice(8)).update({imageMobile:ref}); toast('Imagen para celular actualizada'); }
  else if (path.startsWith('banner:')){ await S.db.doc('banners/'+path.slice(7)).update({image:ref}); toast('Imagen del banner actualizada'); }
  else { setPath(S.editing, path, ref); markDirty(); rerenderPanel(); }
}
function setPath(obj, path, val){ const p = path.split('.'); let o=obj; for (let i=0;i<p.length-1;i++) o = o[p[i]]; o[p[p.length-1]] = val; }
/* ---------- subir videos y subtítulos desde la ficha (sin el HTML aparte) ----------
   Van a Cloudflare R2 con la misma subida por partes de los videos sueltos (reintenta sola si se corta y se puede
   cancelar). Los MKV/TS tienen su copia web en unos minutos. Los .srt se pasan solos a .vtt. */
const FUP_VID = /\.(mkv|ts|m2ts|mts|mp4|m4v|mov|webm)$/i, FUP_SUB = /\.(vtt|srt)$/i;
const fupType = ext => ({ mkv: 'video/x-matroska', ts: 'video/mp2t', m2ts: 'video/mp2t', mts: 'video/mp2t', webm: 'video/webm', mov: 'video/quicktime' })[ext] || 'video/mp4';
function pickFiles(accept, multi){ return new Promise(res => { const i = document.createElement('input'); i.type = 'file'; i.multiple = !!multi; i.accept = accept; i.onchange = () => res([...i.files]); i.click(); }); }
async function srtToVtt(file){
  let t = await file.text(); t = t.replace(/^﻿/, '').replace(/\r\n?/g, '\n');
  t = t.replace(/(\d{2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2');
  return new File(['WEBVTT\n\n' + t.trim() + '\n'], file.name.replace(/\.srt$/i, '.vtt'), { type: 'text/vtt' });
}
async function fupPut(file, task, base, total){
  if (/\.srt$/i.test(file.name)) file = await srtToVtt(file);
  const isSub = FUP_SUB.test(file.name);
  const ext = (file.name.match(isSub ? FUP_SUB : FUP_VID)?.[1] || 'mp4').toLowerCase();
  return r2Put(file, ext, isSub ? 'text/vtt' : fupType(ext), (p, l) => task.prog(Math.round((base + l) / total * 100), base + l, total), { signal: task.signal });
}
const fmtDur = sec => { const m = Math.round(sec / 60); return m >= 60 ? `${Math.floor(m / 60)} h ${m % 60} min` : `${m} min`; };
// guarda el enlace en el lugar correcto, aunque mientras subía hayas cambiado de pestaña o de título
async function fupApply(tid, path, vals){
  const set = T => {
    let o = T;
    if (path.ep) o = T.seasons?.[path.ep[0]]?.episodes?.[path.ep[1]];
    else if (path.ex) o = (path.ex[0] < 0 ? T.extras : T.seasons?.[path.ex[0]]?.extras)?.[path.ex[1]];
    if (!o) return false;
    for (const [k, v] of Object.entries(vals)) if (v !== undefined && (k !== 'duration' || !o.duration)) o[k] = v;
    return true;
  };
  if (S.editing && S.editing.id === tid){
    if (!set(S.editing)) return false;
    markDirty();
    if (S.route === 'admin' && S.adminTab === 'catalogo') rerenderPanel();
    return 'editing';
  }
  const t = byId(tid); if (!t) return false;
  const copy = JSON.parse(JSON.stringify(t)); if (!set(copy)) return false;
  await S.db.doc('titles/' + tid).update(path.ep || path.ex ? { seasons: copy.seasons } : vals);
  return 'saved';
}
document.addEventListener('click', async e => {
  const b = e.target.closest('[data-fup]'); if (!b || !S.editing || !S.owner) return;
  e.preventDefault();
  const [kind, idx, f0] = b.dataset.fup.split(':');
  const field = kind === 'k' ? idx : f0;
  const path = kind === 'ep' ? { ep: idx.split('.').map(Number) } : kind === 'ex' ? { ex: idx.split('.').map(Number) } : {};
  const isSub = field === 'subs' || field === 'subsEn';
  const [file] = await pickFiles(isSub ? '.vtt,.srt' : 'video/*,.mkv,.ts,.m2ts,.mp4,.m4v,.mov,.webm');
  if (!file) return;
  if (isSub ? !FUP_SUB.test(file.name) : !FUP_VID.test(file.name)){ toast(isSub ? 'Elegí un archivo .vtt o .srt' : 'Elegí un video (MKV, MP4, TS, MOV o WebM)', true); return; }
  const tid = S.editing.id, task = upTask(file.name, file.size);
  toast('Subiendo: mirá el progreso abajo a la derecha. Podés seguir editando.');
  task.start();
  try {
    const url = await fupPut(file, task, 0, file.size);
    task.prog(100, file.size, file.size);
    const vals = { [field]: url };
    if (field === 'url'){ const d = await measureDur(url); if (d) vals.duration = fmtDur(d); }
    const r = await fupApply(tid, path, vals);
    task.ok(url, r === 'editing' ? 'Listo · tocá Guardar' : r === 'saved' ? 'Guardado en el título' : 'Subido (copiá el enlace)');
  } catch (err){ task.fail(err.message); }
});
// varios capítulos de una: se ubican por el número que dice el nombre del archivo
function epNumOf(name){
  const n = name.replace(/\.[^.]+$/, '');
  const m = n.match(/s\d{1,2}[ ._-]*e(\d{1,3})/i) || n.match(/\b\d{1,2}x(\d{1,3})\b/i) || n.match(/(?:^|[ ._-])(?:e|ep|cap|capitulo|capítulo|episodio|episode)[ ._-]*(\d{1,3})(?![\d])/i) || n.match(/^(\d{1,3})(?![\d])/) || n.match(/(?:^|[ ._-])(\d{1,3})(?:[ ._-]|$)/);
  return m ? +m[1] : null;
}
function epTitleOf(name){
  let n = name.replace(/\.[^.]+$/, '').replace(/[._]+/g, ' ').replace(/\s+/g, ' ').trim();
  const m = n.match(/\bs\d{1,2}\s*-?\s*e\d{1,3}(\s*-\s*\d+)?\b|\b\d{1,2}x\d{1,3}\b/i);
  if (m) n = n.slice(m.index + m[0].length).trim() || n.slice(0, m.index).trim();
  n = n.replace(/\b(480p|576p|720p|1080p|2160p|4k|uhd|web|web-?dl|webrip|bluray|blu-ray|bdrip|brrip|hdtv|dvdrip|x ?26[45]|h ?26[45]|hevc|avc|aac|ddp?|dts|atmos|ip|amzn|nf|hmax|dsnp|hulu|remux)\b.*$/i, '');
  n = n.replace(/^[\s\-–:]+|[\s\-–:]+$/g, '').trim();
  return /^(s\d+|e\d+|\d+|ep\s*\d+|cap[ií]tulo\s*\d+|episodio\s*\d+|episode\s*\d+)$/i.test(n) ? '' : n;
}
document.addEventListener('click', async e => {
  const b = e.target.closest('[data-season-up]'); if (!b || !S.editing || !S.owner) return;
  const si = +b.dataset.seasonUp, E = S.editing, season = E.seasons?.[si]; if (!season) return;
  const files = await pickFiles('video/*,.mkv,.ts,.m2ts,.mp4,.m4v,.mov,.webm,.vtt,.srt', true);
  if (!files.length) return;
  const vids = files.filter(f => FUP_VID.test(f.name)), subs = files.filter(f => FUP_SUB.test(f.name));
  files.filter(f => !FUP_VID.test(f.name) && !FUP_SUB.test(f.name)).forEach(f => toast(`${f.name}: no es un video ni un subtítulo`, true));
  const baseOf = n => n.replace(/\.[^.]+$/, '').replace(/[._ -](es|spa|esp|español|es-419|es-la|lat|latino|forced|en|eng|english|ingles|inglés|en-us)$/i, '').toLowerCase().trim();
  const isEn = n => /[._ -](en|eng|english|ingles|inglés|en-us)\.[^.]+$/i.test(n);
  const subFor = (list, f, n) => list.find(x => baseOf(x.name) === baseOf(f.name)) || list.find(x => epNumOf(x.name) === n);
  const subsEs = subs.filter(x => !isEn(x.name)), subsEn = subs.filter(x => isEn(x.name));
  const jobs = [];
  for (const f of vids){
    const n = epNumOf(f.name); if (n == null){ toast(`${f.name}: no encontré el número de capítulo en el nombre`, true); continue; }
    jobs.push({ n, f, sub: subFor(subsEs, f, n), subEn: subFor(subsEn, f, n) });
  }
  // subtítulos solos (sin su video): van al capítulo con ese número
  for (const x of subs) if (!jobs.some(j => j.sub === x || j.subEn === x)){ const n = epNumOf(x.name), en = isEn(x.name); const same = n != null && jobs.find(j => j.n === n && !j.f && !(en ? j.subEn : j.sub)); if (same) same[en ? 'subEn' : 'sub'] = x; else if (n != null) jobs.push(en ? { n, subEn: x } : { n, sub: x }); else toast(`${x.name}: no encontré el número de capítulo`, true); }
  if (!jobs.length) return;
  jobs.sort((a, b) => a.n - b.n);
  // crea los capítulos que falten
  for (const j of jobs){
    let ep = (season.episodes || []).find(x => +x.number === j.n);
    if (!ep){ ep = { id: uid('e'), number: j.n, title: j.f ? epTitleOf(j.f.name) : '', description: '', url: '', subs: '', duration: '', thumb: '' }; (season.episodes ||= []).push(ep); }
    j.id = ep.id;
  }
  season.episodes.sort((a, b) => (+a.number || 0) - (+b.number || 0));
  markDirty(); rerenderPanel();
  const tid = E.id;
  jobs.forEach(j => { j.task = upTask(`T${season.number} · E${j.n} — ${(j.f || j.sub || j.subEn).name}`, (j.f?.size || 0) + (j.sub?.size || 0) + (j.subEn?.size || 0)); });
  toast(`Subiendo ${jobs.length} capítulo${jobs.length > 1 ? 's' : ''}: mirá el progreso abajo a la derecha. Podés seguir editando.`);
  let ok = 0;
  for (const j of jobs){
    const { task } = j; if (task.signal.aborted){ task.fail(); continue; }
    task.start();
    try {
      const total = (j.f?.size || 0) + (j.sub?.size || 0) + (j.subEn?.size || 0), vals = {};
      if (j.f){ vals.url = await fupPut(j.f, task, 0, total); const d = await measureDur(vals.url); if (d) vals.duration = fmtDur(d); }
      if (j.sub) vals.subs = await fupPut(j.sub, task, j.f?.size || 0, total);
      if (j.subEn) vals.subsEn = await fupPut(j.subEn, task, (j.f?.size || 0) + (j.sub?.size || 0), total);
      task.prog(100, total, total);
      const T = S.editing && S.editing.id === tid ? S.editing : byId(tid);
      const se = T?.seasons?.find(x => x.id === season.id) ? T.seasons.findIndex(x => x.id === season.id) : si;
      const ei = T?.seasons?.[se]?.episodes?.findIndex(x => x.id === j.id);
      if (ei == null || ei < 0) throw new Error('El capítulo ya no existe');
      const r = await fupApply(tid, { ep: [se, ei] }, vals);
      ok++; task.ok(vals.url || vals.subs || vals.subsEn, `E${j.n}${j.f && (j.sub || j.subEn) ? ' con subtítulos' : ''}${r === 'editing' ? ' · tocá Guardar' : ''}`);
    } catch (err){ task.fail(err.message); }
  }
  if (ok) toast(`${ok} capítulo${ok > 1 ? 's' : ''} subido${ok > 1 ? 's' : ''}. Revisá los títulos y tocá Guardar.`);
});
function markDirty(){ S.dirty = true; const s = document.getElementById('saveStatus'); if (s) s.textContent = 'Cambios sin guardar'; }
function animatePanel(panel){
  panel = panel || document.getElementById('panel'); if (!panel) return;
  panel.classList.remove('enter'); void panel.offsetWidth; panel.classList.add('enter');
}
/* Actualiza el DOM existente en vez de reemplazarlo: no parpadea ni recarga imágenes */
function morphAttrs(o, n){
  for (const a of [...o.attributes]) if (!n.hasAttribute(a.name)) o.removeAttribute(a.name);
  for (const a of [...n.attributes]) if (o.getAttribute(a.name) !== a.value) o.setAttribute(a.name, a.value);
}
function morph(oldP, newP){
  const on = oldP.childNodes, nn = newP.childNodes;
  for (let i = 0; i < nn.length; i++){
    const n = nn[i], o = on[i];
    if (!o){ oldP.appendChild(n.cloneNode(true)); continue; }
    if (o.nodeType !== n.nodeType || (o.nodeType === 1 && o.tagName !== n.tagName)){ oldP.replaceChild(n.cloneNode(true), o); continue; }
    if (o.nodeType !== 1){ if (o.nodeValue !== n.nodeValue) o.nodeValue = n.nodeValue; continue; }
    if (n.hasAttribute('data-src') && o.dataset.srcDone === n.getAttribute('data-src')) continue;
    if (n.hasAttribute('data-img') && o.dataset.imgDone === n.getAttribute('data-img')) continue;
    morphAttrs(o, n);
    const tag = o.tagName;
    if (tag === 'INPUT'){ if (o.type === 'checkbox' || o.type === 'radio') o.checked = n.checked; else if (o.value !== n.value) o.value = n.value; }
    else if (tag === 'TEXTAREA'){ if (o.value !== n.value) o.value = n.value; }
    else if (tag === 'SELECT'){ morph(o, n); if (o.selectedIndex !== n.selectedIndex) o.selectedIndex = n.selectedIndex; continue; }
    if (tag !== 'TEXTAREA') morph(o, n);
  }
  while (oldP.childNodes.length > nn.length) oldP.removeChild(oldP.lastChild);
}
function rerenderPanel(anim){
  const panel = document.getElementById('panel'); if (!panel) return render();
  const y = window.scrollY;
  const html = admPanelHtml(S.adminTab);
  if (anim === true || !panel.firstElementChild) panel.innerHTML = html;
  else { const tpl = document.createElement('div'); tpl.innerHTML = html; try { morph(panel, tpl); } catch { panel.innerHTML = html; } }
  hydrate(panel); bpFit(); window.scrollTo(0,y);
  if (anim === true) animatePanel(panel);
}
function inlineConfirm(holder, label, onYes){
  if (!holder) return;
  const prev = holder.innerHTML;
  holder.innerHTML = `<span class="confirm">${esc(label)} <button class="btn btn-danger btn-sm" data-yes>Sí, eliminar</button><button class="btn btn-line btn-sm" data-no>No</button></span>`;
  holder.querySelector('[data-yes]').onclick = e => { e.stopPropagation(); onYes(); };
  holder.querySelector('[data-no]').onclick = e => { e.stopPropagation(); holder.innerHTML = prev; };
}
function collectRefs(t){
  const r = [t.poster,t.backdrop,t.logo,t.thumbWide,t.bannerImage,t.bannerImageMobile,t.backdropMobile,t.bannerImageTv,t.backdropTv,t.previewVideo,t.previewVideoMobile,...(t.cast||[]).map(c=>c.photo)];
  (t.seasons||[]).forEach(s=>(s.episodes||[]).forEach(e=>r.push(e.thumb)));
  return r.filter(Boolean);
}
async function deleteTitle(id){
  const t = byId(id); if (!t) return;
  try {
    await S.db.doc('titles/'+id).delete();
    removeMedia(collectRefs(t));
    S.banners.filter(b=>b.titleId===id).forEach(b => S.db.doc('banners/'+b.id).update({titleId:''}).catch(()=>{}));
    if (S.editing?.id===id){ S.editing=null; S.dirty=false; }
    toast('Título eliminado'); rerenderPanel();
  } catch(e){ toast('No se pudo eliminar: ' + (e.message||e.code), true); }
}
async function saveTitle(){
  const E = S.editing;
  if (!E.title.trim()){ toast('Poné un título antes de guardar.', true); document.getElementById('f-title')?.focus(); return; }
  const doc = clone(E); const isNew = doc._new; delete doc._new;
  if (isNew){ doc.code = Math.max(0, ...S.titles.map(t=>t.code||0)) + 1; doc.createdAt = Date.now(); }
  doc.updatedAt = Date.now();
  doc.cast = doc.cast.filter(c=>c.name.trim());
  doc.seasons.forEach(s => { s.number = +s.number || 1; s.episodes.forEach(e => e.number = +e.number || 1); });
  if (doc.type!=='serie') doc.seasons = [];
  const btn = document.querySelector('[data-save]'); if (btn){ btn.disabled = true; btn.textContent='Guardando…'; }
  try {
    await S.db.doc('titles/'+doc.id).set(doc);
    S.editing = clone(doc); S.dirty = false;
    toast(isNew ? 'Título creado' : 'Cambios guardados');
    if (isNew && S.pedNew){ const nm = S.pedNew; S.pedNew = S.pedName = null; S.sb.from('rv_pedidos').update({ status: 'listo', title_id: doc.id }).eq('norm', nm).eq('status', 'abierto').then(prLoad, () => {}); }
    rerenderPanel();
  } catch(e){
    toast(e.code==='invalid_argument' && JSON.stringify(doc).length>250000 ? 'El título es demasiado grande. Probá con menos capítulos por temporada.' : 'No se pudo guardar: ' + (e.message||e.code), true);
    if (btn){ btn.disabled=false; btn.textContent='Guardar'; }
  }
}
function addChip(key, v){
  v = v.trim().replace(/^#/, ''); if (!v) return;
  const list = S.editing[key]; if (!list.some(x=>x.toLowerCase()===v.toLowerCase())) list.push(v);
  markDirty(); rerenderPanel(); document.getElementById('chip-'+key)?.focus();
}

// accept a full embed code (<iframe src="…">) pasted into a video link field: keep only the link
function cleanVideoLink(v){
  const raw = String(v || '').trim();
  const m = raw.match(/<iframe[^>]*\ssrc\s*=\s*["']([^"']+)["']/i);
  let u = m ? m[1] : raw;
  if (u.startsWith('//')) u = 'https:' + u;
  return u.replace(/&amp;/g, '&');
}
app.addEventListener('input', e => {
  const el = e.target;
  if ((el.dataset.k === 'url' || el.dataset.k === 'trailer' || el.dataset.f === 'url' || el.dataset.k === 'urlTv' || el.dataset.f === 'urlTv') && /<iframe/i.test(el.value)) el.value = cleanVideoLink(el.value);
  if (el.id==='adminFilter'){ S.adminFilter = el.value; const pos = el.selectionStart; rerenderPanel(); const n=document.getElementById('adminFilter'); n.focus(); n.setSelectionRange(pos,pos); return; }
  const E = S.editing; if (!E) return;
  if (el.dataset.k && el.type!=='checkbox'){ E[el.dataset.k] = el.value; markDirty(); }
  else if (el.dataset.cast){ E.cast[+el.dataset.cast][el.dataset.f] = el.value; markDirty(); }
  else if (el.dataset.season){ E.seasons[+el.dataset.season][el.dataset.f] = el.value; markDirty(); if (el.dataset.f==='number'){ const n = el.closest('.season-h').querySelector('.num'); n.textContent = 'T'+el.value; } }
  else if (el.dataset.ep){ const [si,ei] = el.dataset.ep.split('.').map(Number); E.seasons[si].episodes[ei][el.dataset.f] = el.value; markDirty(); }
  else if (el.dataset.ex){ const [si,xi] = el.dataset.ex.split('.').map(Number); exArr(E, si)[xi][el.dataset.f] = el.value; markDirty(); }
  else if (el.dataset.skip){
    const [path, i] = el.dataset.skip.split('|'); const k = skipTarget(path).skips[+i]; k[el.dataset.f] = el.value.trim(); markDirty();
    const er = app.querySelector(`[data-skip-err="${CSS.escape(el.dataset.skip)}"]`); if (er) er.textContent = skipState(k);
  }
});
app.addEventListener('change', async e => {
  const el = e.target;
  if (el.id==='tpSeason'){ S.tpSeason = +el.value; const y = window.scrollY; render(); window.scrollTo(0,y); document.getElementById('tpSeason')?.focus(); return; }
  if (el.dataset.site){ try { await S.db.doc('site/config').set({ ...S.site, [el.dataset.site]: el.value.trim(), updatedAt:Date.now() }); toast('Guardado'); } catch(err){ toast('No se pudo guardar', true); } return; }
  if (S.editing && el.type==='checkbox' && el.dataset.k){
    if (el.dataset.k==='featured') S.editing.featured = el.checked;
    if (el.dataset.k==='published') S.editing.status = el.checked ? 'publicado' : 'borrador';
    markDirty();
  }
  if (S.editing && el.type==='checkbox' && el.dataset.fmtw){
    S.editing.formatsWeb = S.editing.formatsWeb || {};
    S.editing.formatsWeb[el.dataset.fmtw] = el.checked;
    markDirty();
  }
  if (S.editing && el.type==='checkbox' && el.dataset.fmt){
    S.editing.formats = S.editing.formats || {};
    S.editing.formats[el.dataset.fmt] = el.checked;
    markDirty();
  }
  if (el.dataset.bf){
    const id = el.closest('[data-banner]').dataset.banner;
    const val = el.type==='checkbox' ? el.checked : el.value;
    const up = el.dataset.bf !== 'titleId' ? { [el.dataset.bf]: val } : val.startsWith('ch:') ? { channelId: val.slice(3), titleId: '' } : { titleId: val, channelId: '' };   // un banner es de un título o de un canal, no de los dos
    try { await S.db.doc('banners/'+id).update(up); if (el.dataset.bf==='titleId'||el.dataset.bf==='active'||el.dataset.bf==='pinned') toast('Banner actualizado'); }
    catch(err){ toast('No se pudo guardar el banner', true); }
  }
});
app.addEventListener('keydown', e => {
  const el = e.target;
  if (el.dataset.chipIn && (e.key==='Enter' || e.key===',')){ e.preventDefault(); addChip(el.dataset.chipIn, el.value); }
  if (el.dataset.chipIn && e.key==='Backspace' && !el.value){ const l = S.editing[el.dataset.chipIn]; if (l.length){ l.pop(); markDirty(); rerenderPanel(); document.getElementById('chip-'+el.dataset.chipIn)?.focus(); } }
  if (el.classList.contains('slot') && (e.key==='Enter'||e.key===' ')){ e.preventDefault(); el.click(); }
});
app.addEventListener('focusout', e => { const el=e.target; if (el.dataset?.chipIn && el.value.trim()) addChip(el.dataset.chipIn, el.value); });

app.addEventListener('click', async e => {
  const t = e.target.closest('button, [data-slot], a, [data-open]'); if (!t) return;
  const d = t.dataset;
  if (d.open){ S.q=''; document.getElementById('q').value=''; const tt = byId(d.open); if (tt) navigate(titlePath(tt)); return; }
  if (d.dd !== undefined){ const w = t.closest('.dd'), o = !w.classList.contains('open'); document.querySelectorAll('.dd.open').forEach(x => x.classList.remove('open')); w.classList.toggle('open', o); t.setAttribute('aria-expanded', o); return; }
  if (d.ddv){ S.br[d.ddv] = d.v; const y = window.scrollY; render(); window.scrollTo(0,y); return; }
  if (d.brRnd){ const l = brList(d.brRnd); const x = l[Math.floor(Math.random() * l.length)]; if (x) navigate(titlePath(x)); return; }
  if (d.fxSeason !== undefined){ const w = t.closest('.fx-season'); if (w.classList.contains('one')) return; const o = w.classList.toggle('open'); t.setAttribute('aria-expanded', o); return; }
  if (d.fxS !== undefined){ S.tpSeason = +d.fxS; const y = window.scrollY; render(); window.scrollTo(0,y); return; }
  if (d.tptab){ S.tpTab = d.tptab; const y = window.scrollY; render(); window.scrollTo(0,y); return; }
  if (d.scroll){ const rail = t.parentElement.querySelector('.rail'); rail.scrollBy({left: +d.scroll * rail.clientWidth * .85, behavior:'smooth'}); return; }
  if (d.dot){ setHero(+d.dot); startHero(); return; }
  if (d.genre !== undefined && t.classList.contains('chip')){ S.genre = d.genre; render(); return; }
  if (d.logout !== undefined){ await doLogout(); return; }
  if (d.admStyle){ try { localStorage.setItem('rv.admin.style', d.admStyle); } catch(_){} render(); return; }
  if (!S.owner) return;
  if (S.editor && ((d.tab && d.tab !== 'catalogo') || d.del || d.bdel || d.seasonX !== undefined || d.epX || d.bulk === 'bor' || d.backupDl !== undefined || d.backupUp !== undefined)){ toast('Tu usuario no tiene permiso para eso', true); return; }
  if (d.backupDl !== undefined){ downloadBackup(); return; }
  if (d.backupUp !== undefined){ importBackup(); return; }
  if (d.tab){ if (S.dirty && S.editing){ toast('Guardá o cancelá los cambios primero', true); return; } if (S.lvEd?.dirty && d.tab !== 'canales'){ toast('Guardá o descartá los cambios del canal primero', true); return; } if (d.tab !== 'canales') S.lvEd = null; S.adminTab = d.tab; S.editing=null; render(); animatePanel(); return; }
  if (d.catfilter){ S.catalogFilter = d.catfilter; document.querySelectorAll('[data-catfilter]').forEach(b=>b.setAttribute('aria-pressed', String(b.dataset.catfilter===d.catfilter))); syncPillSegs(); const g=document.getElementById('catGrid'); if (g){ g.innerHTML = catalogGridHtml(); hydrate(g); g.classList.remove('grid-in'); void g.offsetWidth; g.classList.add('grid-in'); } return; }
  if (d.etab){ S.editorTab = d.etab; rerenderPanel(true); return; }
  if (d.nuevoOpen !== undefined){ S.catalogPicker = true; rerenderPanel(); return; }
  if (apClick(d)) return;
  if (d.pickerClose !== undefined){ if (S.ap?.busy) return; S.ap = null; S.qt = null; S.pedNew = S.pedName = null; S.catalogPicker = false; if (S.quick){ S.quick = false; S.editing = null; S.dirty = false; } rerenderPanel(); return; }
  if (d.quickTmdb !== undefined){ S.qt = { q: S.editing.title||'', results:[], sel:[], status: tmdbKey()?'':'Falta la clave de TMDB (Cambiar clave en el editor).' }; rerenderPanel(); setTimeout(()=>{ const i=document.getElementById('qt-q'); i?.focus(); if (i && i.value.trim()) tmdbQuickSearch(i.value.trim()); },80); return; }
  if (d.fillDesc !== undefined){ fillMissingDescriptions(true); return; }
  if (d.qtBack !== undefined){ if (S.qt?.pick){ S.qt.pick = null; } else S.qt = null; rerenderPanel(); return; }
  if (d.qtSeason !== undefined){ const n = +d.qtSeason, q = S.qt; q.sel = q.sel.includes(n) ? q.sel.filter(x=>x!==n) : [...q.sel, n]; rerenderPanel(); return; }
  if (d.qtSeasall !== undefined){ S.qt.sel = S.qt.pick.seasons.map(x=>x.season_number); rerenderPanel(); return; }
  if (d.qtSeasnone !== undefined){ S.qt.sel = []; rerenderPanel(); return; }
  if (d.qtPick !== undefined){ tmdbQuickPick(d.qtPick); return; }
  if (d.qtConfirm !== undefined){ const id = d.qtConfirm; const sel = S.qt.sel.slice(); S.qt = null; S.quick = false; S.catalogPicker = false; S.tmdb = { open:true, specials:false, sel }; S.editorTab = 'info'; S.openSeasons = new Set(); rerenderPanel(true); tmdbImport(+id); return; }
  if (d.new){ S.tmdb = { open:false }; S.ap = null; S.atv = null; S.catalogPicker = false; S.editing = blankTitle(d.new); if (S.pedName) S.editing.title = S.pedName; S.quick = true; S.dirty=false; S.editorTab='info'; S.openSeasons = new Set(); rerenderPanel(); setTimeout(()=>document.getElementById('f-title')?.focus(), 120); return; }
  if (d.edit){ const otra = S.adminTab !== 'catalogo'; S.adminTab = 'catalogo'; if (S.cola && S.cola.ids[S.cola.i] !== d.edit) S.cola = null; S.edSeason = 0; S.edEp = null; S.tmdb = { open:false }; S.ap = null; S.atv = null; S.enBox = null; S.editing = clone(byId(d.edit)); S.editing.cast ||= []; S.editing.seasons ||= []; S.editing.genres ||= []; S.editing.tags ||= []; S.editing.formats ||= {}; S.editing.formatsWeb ||= {}; S.dirty=false; S.editorTab='info'; S.openSeasons = new Set(S.editing.seasons.length===1 ? [0] : []); if (otra) render(); else rerenderPanel(true); window.scrollTo(0,0); return; }
  if (d.del !== undefined && d.del){ inlineConfirm(t.closest('[data-row]'), '¿Eliminar?', () => deleteTitle(d.del)); return; }
  if (d.back !== undefined){ S.editing=null; S.dirty=false; rerenderPanel(true); return; }
  if (d.save !== undefined){ saveTitle(); return; }
  const E = S.editing;
  if (d.siteClosed !== undefined){
    const v = d.siteClosed === '1';
    const go = async () => { try { await S.db.doc('site/config').set({ ...S.site, closed: v, updatedAt: Date.now() }); S.site = { ...S.site, closed: v }; toast(v ? 'Cerrado: solo entrás vos' : 'Abierto para todos'); rerenderPanel(); } catch(err){ toast('No se pudo guardar', true); } };
    go(); return;
  }
  if (d.atvOpen !== undefined){ S.atv = S.atv?.open ? { ...S.atv, open:false } : { ...(S.atv||{}), open:true, status:S.atv?.status||'' }; rerenderPanel(); if (S.atv.open) document.getElementById('atv-url')?.focus(); return; }
  if (d.atvClose !== undefined){ S.atv = { ...S.atv, open:false }; rerenderPanel(); return; }
  if (d.atvGo !== undefined){ atvImport(); return; }
  if (d.enFill !== undefined){ enFillEditing(); return; }
  if (d.enAll !== undefined){ const b = e.target.closest('[data-en-all]'); b.disabled = true; enFillAll(b).finally(() => { b.disabled = false; }); return; }
  if (d.tmdbOpen !== undefined){ S.tmdb = { ...(S.tmdb||{}), open:true, editKey:false }; rerenderPanel(); document.getElementById(tmdbKey()?'tmdb-q':'tmdb-key')?.focus(); return; }
  if (d.tmdbClose !== undefined){ S.tmdb = { open:false }; rerenderPanel(); return; }
  if (d.tmdbEditkey !== undefined){ S.tmdb.editKey = true; rerenderPanel(); return; }
  if (d.tmdbSavekey !== undefined){ const k = document.getElementById('tmdb-key').value.trim(); setTmdbKey(k); S.tmdb.editKey = false; toast(k ? 'Clave guardada en este navegador' : 'Clave borrada'); rerenderPanel(); document.getElementById('tmdb-q')?.focus(); return; }
  if (d.tmdbPick){ S.tmdb.specials = !!document.getElementById('tmdb-specials')?.checked; tmdbImport(d.tmdbPick); return; }
  if (d.avail && E){ E.availability = d.avail; markDirty(); rerenderPanel(); return; }
  if (d.type && E){ E.type = d.type; if (E.type==='serie' && !E.seasons.length) E.seasons.push({id:uid('s'),number:1,title:'',episodes:[]}); markDirty(); rerenderPanel(); return; }
  if (d.chipX){ E[d.chipX].splice(+d.i,1); markDirty(); rerenderPanel(); return; }
  if (d.chipAdd){ addChip(d.chipAdd, d.v); return; }
  if (d.castAdd !== undefined){ E.cast.push({name:'',role:'',photo:''}); markDirty(); rerenderPanel(); document.getElementById('cast-n-'+(E.cast.length-1))?.focus(); return; }
  if (d.castX !== undefined){ E.cast.splice(+d.castX,1); markDirty(); rerenderPanel(); return; }
  if (d.skipAdd !== undefined){
    const o = skipTarget(d.skipAdd), ks = (o.skips = Array.isArray(o.skips) ? o.skips : []);
    ks.push({ label: ks.length ? 'Saltear créditos' : 'Saltear intro', from: '', to: '' }); markDirty(); rerenderPanel();
    document.getElementById(`sk-f-${d.skipAdd}-${ks.length - 1}`)?.focus(); return;
  }
  if (d.skipX !== undefined){ const [path, i] = d.skipX.split('|'); const o = skipTarget(path); o.skips.splice(+i, 1); if (!o.skips.length) delete o.skips; markDirty(); rerenderPanel(); return; }
  if (d.seasonAdd !== undefined){ const n = Math.max(0,...E.seasons.map(s=>+s.number||0))+1; E.seasons.push({id:uid('s'),number:n,title:'',episodes:[]}); S.openSeasons.add(E.seasons.length-1); S.edSeason = E.seasons.length-1; S.edEp = null; markDirty(); rerenderPanel(); return; }
  if (d.seasonX !== undefined){ const si=+d.seasonX; inlineConfirm(t.closest('[data-row]'), '¿Quitar con sus capítulos?', ()=>{ E.seasons.splice(si,1); S.edSeason = Math.max(0, si - 1); S.edEp = null; markDirty(); rerenderPanel(); }); return; }
  if (d.seaTab !== undefined){ S.edSeason = +d.seaTab; S.edEp = null; rerenderPanel(); return; }
  if (d.epOpen){ S.edEp = d.epOpen; rerenderPanel(); return; }
  if (d.epClose !== undefined){ S.edEp = null; rerenderPanel(); return; }
  if (d.seasonToggle !== undefined){ const si=+d.seasonToggle; S.openSeasons.has(si) ? S.openSeasons.delete(si) : S.openSeasons.add(si); rerenderPanel(); return; }
  if (d.seasonSoon !== undefined){ const s = E.seasons[+d.seasonSoon]; s.availability = s.availability === 'proximamente' ? '' : 'proximamente'; markDirty(); rerenderPanel(); return; }
  if (d.epSoon){ const [si,ei]=d.epSoon.split('.').map(Number); const e2 = E.seasons[si].episodes[ei]; e2.availability = e2.availability === 'proximamente' ? '' : 'proximamente'; markDirty(); rerenderPanel(); return; }
  if (d.epAdd !== undefined){ const s = E.seasons[+d.epAdd]; const n = Math.max(0,...s.episodes.map(x=>+x.number||0))+1; s.episodes.push({id:uid('e'),number:n,title:'',description:'',duration:'',thumb:'',url:''}); S.edEp = `e:${+d.epAdd}:${s.episodes.length-1}`; markDirty(); rerenderPanel(); document.getElementById(`e-t-${d.epAdd}-${s.episodes.length-1}`)?.focus(); return; }
  if (d.epX){ const [si,ei]=d.epX.split('.').map(Number); E.seasons[si].episodes.splice(ei,1); S.edEp = null; markDirty(); rerenderPanel(); return; }
  if (d.exAdd !== undefined){ const xs = exArr(E, d.exAdd); xs.push({ id:uid('x'), title:'', description:'', duration:'', thumb:'', url:'' }); S.edEp = `x:${+d.exAdd}:${xs.length-1}`; markDirty(); rerenderPanel(); document.getElementById(`x-t-${d.exAdd}-${xs.length-1}`)?.focus(); return; }
  if (d.exX){ const [si,xi]=d.exX.split('.').map(Number); exArr(E, si).splice(xi,1); S.edEp = null; markDirty(); rerenderPanel(); return; }
  if (d.exUp){ const [si,xi]=d.exUp.split('.').map(Number); const a = exArr(E, si); [a[xi-1], a[xi]] = [a[xi], a[xi-1]]; S.edEp = `x:${si}:${xi-1}`; markDirty(); rerenderPanel(); return; }
  if (d.clear){ e.stopPropagation();
    if (d.clear.startsWith('chlogo:') || d.clear.startsWith('chguide:')){ const [k, id] = d.clear.split(':'); const c = lvCh(id); if (c){ c[k === 'chlogo' ? 'logo' : 'guideImage'] = ''; c[k === 'chlogo' ? 'lk' : 'gk'] = 'own'; lvDirty(); rerenderPanel(); } return; }
    if (d.clear.startsWith('colllogo:')){ const c = S.colls.find(x => x.id === d.clear.slice(9)); if (c){ c.logo = ''; await saveColls(true); rerenderPanel(); } return; }
    if (d.clear.startsWith('coll:')){ const c = S.colls.find(x => x.id === d.clear.slice(5)); if (c){ c.image = ''; await saveColls(true); rerenderPanel(); } return; }
    if (d.clear.startsWith('frow:')){ const [, rid, idx] = d.clear.split(':'); const r = S.frows.find(x => x.id === rid); if (r && r.items[+idx]){ r.items[+idx].image = ''; await saveFrows(true); rerenderPanel(); } return; }
    if (d.clear.startsWith('site:')){ await S.db.doc('site/config').set({ ...S.site, [d.clear.slice(5)]:'' }).catch(()=>toast('No se pudo quitar',true)); return; }
    if (d.clear.startsWith('bannerm:')){ await S.db.doc('banners/'+d.clear.slice(8)).update({imageMobile:''}).catch(()=>toast('No se pudo quitar',true)); return; }
    if (d.clear.startsWith('banner:')){ const id=d.clear.slice(7); await S.db.doc('banners/'+id).update({image:''}).catch(()=>toast('No se pudo quitar',true)); return; }
    setPath(E, d.clear, ''); markDirty(); rerenderPanel(); return; }
  if (d.slotUrl){ e.stopPropagation();
    const url = (window.prompt('Pegá el enlace de la imagen (https://…)') || '').trim();
    if (!url) return;
    if (!/^https?:\/\//i.test(url)){ toast('El enlace tiene que empezar con https://', true); return; }
    const slotEl = t.closest('.slot'); const kind = slotEl?.dataset.slot; const spec = CROP_SPECS[kind];
    try {
      // con enlace: la bajamos un momento para que la muevas y recortes como quieras
      if (spec){
        let blob = null;
        try { blob = await fetchImageBlob(url); } catch { toast(CORS_MSG + ' Por ahora se guarda el enlace tal cual.', true); }
        if (blob && !/gif|svg/.test(blob.type)){
          slotEl?.classList.add('busy');
          const cropped = await cropImage(blob, spec[0], spec[1], kind);
          if (!cropped){ slotEl?.classList.remove('busy'); return; }
          const ref = await uploadImage(cropped, kind); await applyImage(d.slotUrl, ref); return;
        }
      }
      await applyImage(d.slotUrl, url);
    } catch(err){ slotEl?.classList.remove('busy'); toast(err.message || 'No se pudo guardar', true); }
    return;
  }
  if (d.slotCrop){ e.stopPropagation();
    const slotEl = t.closest('.slot'); const kind = d.slotKind; const spec = CROP_SPECS[kind]; const cur = slotEl?.dataset.srcDone;
    if (!spec || !cur){ toast('Primero poné una imagen', true); return; }
    slotEl.classList.add('busy');
    try {
      let blob; try { blob = await fetchImageBlob(cur); } catch { toast(CORS_MSG, true); slotEl.classList.remove('busy'); return; }
      if (/gif|svg/.test(blob.type)){ toast('Esta imagen no se puede recortar', true); slotEl.classList.remove('busy'); return; }
      const cropped = await cropImage(blob, spec[0], spec[1], kind);
      if (!cropped){ slotEl.classList.remove('busy'); return; }
      const ref = await uploadImage(cropped, kind); await applyImage(d.slotCrop, ref);
    } catch(err){ slotEl.classList.remove('busy'); toast(err.message || 'No se pudo guardar', true); }
    return;
  }
  if (d.slot){
    const file = await pickFile(); if (!file) return;
    if (!file.type.startsWith('image/')){ toast('Elegí un archivo de imagen', true); return; }
    let toUpload = file;
    const spec = CROP_SPECS[d.slot];
    if (spec && !/gif|svg/.test(file.type)){
      try { toUpload = await cropImage(file, spec[0], spec[1], d.slot); } catch { toUpload = file; }
      if (!toUpload) return;
    }
    t.classList.add('busy');
    try {
      const ref = await uploadImage(toUpload, d.slot);
      await applyImage(d.path, ref);
    } catch(err){ toast(err.message || 'No se pudo subir la imagen', true); t.classList.remove('busy'); }
    return;
  }
  if (d.bannerAdd !== undefined){
    const id = uid('b'); const order = Math.max(0,...S.banners.map(b=>b.order||0))+1;
    try { await S.db.doc('banners/'+id).set({ id, titleId: published()[0]?.id || '', image:'', eyebrow:'', headline:'', text:'', cta:'', link:'', active:true, order, createdAt:Date.now() }); toast('Banner creado'); }
    catch(err){ toast('No se pudo crear el banner', true); } return;
  }
  if (d.bmove){
    const bs = S.banners.slice().sort((a,b)=>(a.order||0)-(b.order||0)); const i = bs.findIndex(b=>b.id===d.bmove); const j = i + +d.d;
    if (j<0||j>=bs.length) return;
    [bs[i],bs[j]] = [bs[j],bs[i]];
    try { for (let k=0;k<bs.length;k++) if ((bs[k].order||0)!==k+1) await S.db.doc('banners/'+bs[k].id).update({order:k+1}); } catch(err){ toast('No se pudo reordenar', true); }
    return;
  }
  if (d.bdel){ const b = S.banners.find(x=>x.id===d.bdel); inlineConfirm(t.closest('[data-row]'), '¿Eliminar este banner?', async ()=>{ try{ await S.db.doc('banners/'+d.bdel).delete(); if (b?.image) removeMedia([b.image]); toast('Banner eliminado'); }catch(err){ toast('No se pudo eliminar', true); } }); return; }
  if (d.txDel){ const key=d.txDel, v=d.v; inlineConfirm(t.closest('[data-row]'), `¿Quitar “${v}”?`, async ()=>{
      for (const x of S.titles.filter(x=>(x[key]||[]).includes(v))) await S.db.doc('titles/'+x.id).update({[key]: x[key].filter(y=>y!==v)}).catch(()=>{});
      toast('Quitado de todos los títulos'); }); return; }
  if (d.txRen){ const key=d.txRen, v=d.v; const holder = t.closest('[data-row]'); const prev = holder.innerHTML;
    holder.innerHTML = `<span class="confirm" style="color:var(--fg)"><input class="input" id="ren-in" value="${esc(v)}" style="width:160px"><button class="btn btn-primary btn-sm" data-ren-ok>Guardar</button><button class="btn btn-line btn-sm" data-ren-no>No</button></span>`;
    const inp = holder.querySelector('#ren-in'); inp.focus(); inp.select();
    holder.querySelector('[data-ren-no]').onclick = ev => { ev.stopPropagation(); holder.innerHTML = prev; };
    holder.querySelector('[data-ren-ok]').onclick = async ev => { ev.stopPropagation(); const nv = inp.value.trim(); if (!nv || nv===v) { holder.innerHTML=prev; return; }
      for (const x of S.titles.filter(x=>(x[key]||[]).includes(v))) await S.db.doc('titles/'+x.id).update({[key]: [...new Set(x[key].map(y=>y===v?nv:y))]}).catch(()=>{});
      toast('Renombrado'); };
    return; }
});


/* ---------- title page ---------- */
const ICONS = {
  ig:'<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><rect x="3" y="3" width="18" height="18" rx="5"/><circle cx="12" cy="12" r="4"/><circle cx="17.5" cy="6.5" r="1" fill="currentColor" stroke="none"/></svg>',
  tt:'<svg width="17" height="17" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M16.6 5.82A4.28 4.28 0 0 1 15.54 3h-3.09v12.4a2.59 2.59 0 0 1-2.59 2.5c-1.42 0-2.6-1.16-2.6-2.6 0-1.72 1.66-3.01 3.37-2.48V9.66c-3.45-.46-6.47 2.22-6.47 5.64 0 3.33 2.76 5.7 5.69 5.7 3.14 0 5.69-2.55 5.69-5.7V9.01a7.35 7.35 0 0 0 4.3 1.38V7.3s-1.88.09-3.24-1.48z"/></svg>',
  play:'<svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M6 4l15 8-15 8z"/></svg>',
  trailer:'<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linejoin="round" aria-hidden="true"><path d="M3.5 10h17v9.5a1.5 1.5 0 0 1-1.5 1.5H5a1.5 1.5 0 0 1-1.5-1.5z"/><path d="M3.2 9.9 2.6 7.3a1.5 1.5 0 0 1 1.1-1.8l13.6-3.2a1.5 1.5 0 0 1 1.8 1.1l.6 2.6z"/><path d="m7.6 4.9 2.6 4.1M12.6 3.7l2.6 4.1"/></svg>'
};
function sortedSeasons(t){ return (t.seasons||[]).slice().sort((a,b)=>(a.number||0)-(b.number||0)).map(s=>({...s, episodes:(s.episodes||[]).slice().sort((a,b)=>(a.number||0)-(b.number||0))})); }
const FX_CAL = '<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><rect x="3.5" y="5" width="17" height="15" rx="2"/><path d="M3.5 10h17M8 3v4M16 3v4"/></svg>';
function fxEye(t){
  const isSerie = t.type === 'serie';
  const years = t.yearEnd && t.yearEnd !== t.year ? `${t.year}–${t.yearEnd}` : t.year;
  const genre = (t.genres || [])[0];
  return [t.rating ? `<span>${esc(t.rating)}</span>` : '', years ? `<span>${FX_CAL}${esc(years)}</span>` : '', !isSerie && t.duration ? `<span>${esc(t.duration)}</span>` : '', genre ? `<span class="fx-gen">${esc(genre)}</span>` : '', isSoon(t) ? '<span>Próximamente</span>' : '', ...fmtBadges(t)].filter(Boolean).join('<i class="fx-sep"></i>');
}
const FX_INFO = '<svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 7.6v.1"/></svg>';
const XSTAR = '<svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M12 2l2.9 6.6 7.1.6-5.4 4.7 1.7 7-6.3-3.8-6.3 3.8 1.7-7L2 9.2l7.1-.6z"/></svg>';
const extrasOf = s => (s.extras || []).map((x, xi) => ({ ...x, xi })).filter(x => safeUrl(x.url));
/** Extras de una película: una fila simple de tarjetas (como los tráilers de Apple TV). */
const DMCA_DEFAULT = "DMCA / Aviso legal y derechos de autor\nReality Vault es un catálogo de series y películas de reality. La información de cada título (descripciones, imágenes, reparto) proviene de TMDb y de fuentes públicas, y se usa solo con fines informativos.\nReality Vault no almacena archivos de video en sus propios servidores. Los videos que se reproducen en el sitio están alojados en servicios de terceros.\nRespetamos los derechos de autor. Si sos titular de derechos, o representás a quien lo es, y considerás que algún contenido accesible desde este sitio infringe tus derechos, escribinos al email de contacto que figura abajo con: tu nombre y datos de contacto, el título y el enlace exacto de la página del sitio donde aparece el contenido, una descripción de la obra protegida y una declaración de que la información es correcta y de que sos titular o estás autorizado a actuar en su nombre.\nAl recibir un reclamo completo, retiraremos el enlace o el contenido señalado del sitio en un plazo de hasta 72 horas y te responderemos por el mismo medio. También podés dirigir tu reclamo al servicio que aloja el video.\nLa inclusión de enlaces de terceros no implica que Reality Vault sea propietario de ese contenido. Las marcas, logos e imágenes pertenecen a sus respectivos dueños.\nEste aviso no excluye ni limita ninguna obligación legal que corresponda conforme a la legislación aplicable.\n© 2026 Reality Vault. Todos los derechos reservados.";
const DMCA_EN = "DMCA / Legal notice and copyright\nReality Vault is a catalog of reality series and movies. The information on each title (descriptions, images, cast) comes from TMDb and public sources, and is used for informational purposes only.\nReality Vault does not store video files on its own servers. The videos played on the site are hosted by third-party services.\nWe respect copyright. If you are a rights holder, or represent one, and believe that any content accessible from this site infringes your rights, write to us at the contact email below with: your name and contact details, the title and exact link of the page on the site where the content appears, a description of the protected work, and a statement that the information is accurate and that you are the rights holder or are authorized to act on their behalf.\nOnce we receive a complete claim, we will remove the link or the content from the site within 72 hours and reply to you through the same channel. You can also send your claim to the service hosting the video.\nThe inclusion of third-party links does not imply that Reality Vault owns that content. Trademarks, logos and images belong to their respective owners.\nThis notice does not exclude or limit any legal obligation that applies under the relevant legislation.\n© 2026 Reality Vault. All rights reserved.";
const DMCA_EMAIL_DEFAULT = 'valenrosario6@gmail.com';
function openDmca(){
  closeDmca();
  const raw = ((window.RVI18N && RVI18N.en && !(RAW.site || {}).dmcaText_en) ? DMCA_EN : (S.site.dmcaText || DMCA_DEFAULT)).trim();
  const lines = raw.split(/\n+/).map(l => l.trim()).filter(Boolean);
  const title = lines.length > 1 ? lines.shift() : 'DMCA';
  const mail = String(S.site.dmcaEmail || DMCA_EMAIL_DEFAULT).trim();
  const box = document.createElement('div'); box.className = 'trailer-pop dmca-pop'; box.setAttribute('role','dialog'); box.setAttribute('aria-modal','true'); box.setAttribute('aria-label', title);
  box.innerHTML = `<div class="tp-card dmca-card"><div class="tp-head"><strong>${esc(title)}</strong><button class="pl-btn" data-dmca-close aria-label="Cerrar">✕</button></div>
    <div class="dmca-body">${lines.map(l => `<p>${esc(l)}</p>`).join('')}${/^[^\s@]+@[^\s@]+$/.test(mail) ? `<p>Contacto: <a href="mailto:${esc(mail)}">${esc(mail)}</a></p>` : ''}</div></div>`;
  document.body.appendChild(box); document.body.style.overflow = 'hidden';
  box.querySelector('[data-dmca-close]').focus();
}
function closeDmca(){ const b = document.querySelector('.dmca-pop'); if (b){ b.remove(); document.body.style.overflow = ''; } }
document.addEventListener('click', e => {
  if (e.target.closest('[data-dmca]')){ e.preventDefault(); openDmca(); return; }
  if (e.target.closest('[data-dmca-close]') || e.target.classList?.contains('dmca-pop')) closeDmca();
});
document.addEventListener('keydown', e => { if (e.key === 'Escape' && document.querySelector('.dmca-pop')) closeDmca(); });
function renderFooter(){
  const st = S.site || {};
  const left = st.footerText ?? 'REALITY VAULT';
  const sub = st.footerSub ?? '';
  const ig = safeUrl(st.instagram), tt = safeUrl(st.tiktok);
  return `<footer><div class="foot-l"><div class="foot-brand">${st.footerLogo?`<img class="foot-logo" alt="" data-img="${esc(st.footerLogo)}" hidden>`:''}${left?`<span>${esc(left)}</span>`:''}</div>${sub?`<span style="color:var(--faint)">${esc(sub)}</span>`:''}<button class="foot-link" data-dmca>DMCA</button></div>
    <div class="foot-r">${!S.av.on || !S.session ? '' : '<a class="foot-ask" href="/pedir">Pedir un título</a>'}<button class="ld-lang" data-lang="${window.RVI18N && RVI18N.en ? 'es' : 'en'}" data-noi18n>${window.RVI18N && RVI18N.en ? 'Español' : 'English'}</button>${ig||tt ? `<div class="social">${ig?`<a href="${esc(ig)}" target="_blank" rel="noopener" aria-label="Instagram">${ICONS.ig}</a>`:''}${tt?`<a href="${esc(tt)}" target="_blank" rel="noopener" aria-label="TikTok">${ICONS.tt}</a>`:''}</div>` : ''}</div></footer>`;
}

app.addEventListener('submit', async e => {
  if (e.target.matches('[data-ap-form]')){ e.preventDefault(); const q = document.getElementById('ap-q').value.trim(); if (q) apSearch(q); return; }
  if (e.target.matches('[data-qt-form]')){ e.preventDefault(); const q = document.getElementById('qt-q').value.trim(); if (q) tmdbQuickSearch(q); return; }
  if (e.target.matches('[data-quick-form]')){ e.preventDefault(); if (!S.editing || !S.editing.title.trim()){ toast('Poné un título para crearlo.', true); document.getElementById('f-title')?.focus(); return; } S.quick = false; S.catalogPicker = false; S.editorTab = 'info'; await saveTitle(); animatePanel(); return; }
  if (e.target.id === 'atvForm'){ e.preventDefault(); atvSearch(); return; }
  if (e.target.id === 'enAtvForm'){ e.preventDefault(); enAtvEditing(); return; }
  if (e.target.id === 'tmdbForm'){ e.preventDefault(); S.tmdb.specials = !!document.getElementById('tmdb-specials')?.checked; const q = document.getElementById('tmdb-q').value.trim(); if (q) tmdbSearch(q); return; }
  if (e.target.id !== 'loginForm') return;
  e.preventDefault();
  const msg = document.getElementById('loginMsg'); msg.textContent = ''; e.target.classList.remove('shake');
  const em = document.getElementById('login-email').value.trim(), pw = document.getElementById('login-pass').value;
  if (!em || !pw){ msg.textContent = 'Completá el email y la contraseña.'; void e.target.offsetWidth; e.target.classList.add('shake'); return; }
  const btn = e.target.querySelector('button[type="submit"]'); btn.disabled = true; btn.textContent = 'Entrando…';
  const { error } = await S.sb.auth.signInWithPassword({ email: document.getElementById('login-email').value.trim(), password: document.getElementById('login-pass').value });
  if (error){ msg.textContent = 'Email o contraseña incorrectos.'; btn.disabled = false; btn.textContent = 'Entrar al panel'; void e.target.offsetWidth; e.target.classList.add('shake'); }
});

app.addEventListener('click', e => {
  const b = e.target.closest('[data-toggle-pass]'); if (!b) return;
  const inp = document.getElementById('login-pass'); const show = inp.type === 'password';
  inp.type = show ? 'text' : 'password'; b.classList.toggle('on', show);
  b.setAttribute('aria-label', show ? 'Ocultar contraseña' : 'Mostrar contraseña'); inp.focus();
});

/* ---------- router ---------- */
/* ---------- viewer accounts & Mi lista ---------- */
S.myList = new Set();
const ICON_HEART_FILL = '<svg class="ic-heart" width="24" height="24" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M12 20.5s-7.5-4.6-9.2-9.4C1.6 7.7 3.9 4.5 7.3 4.5c2 0 3.6 1.1 4.7 2.7 1.1-1.6 2.7-2.7 4.7-2.7 3.4 0 5.7 3.2 4.5 6.6-1.7 4.8-9.2 9.4-9.2 9.4z"/></svg>';
const ICON_HEART = '<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true"><path d="M12 20.5s-7.5-4.6-9.2-9.4C1.6 7.7 3.9 4.5 7.3 4.5c2 0 3.6 1.1 4.7 2.7 1.1-1.6 2.7-2.7 4.7-2.7 3.4 0 5.7 3.2 4.5 6.6-1.7 4.8-9.2 9.4-9.2 9.4z"/></svg>';
// Corazón de "Mi lista": se rellena con un pop y salen partículas (animación en CSS, clase .pop)
const ICON_LIST_HEART = (on) => `<span class="lh" data-liked="${!!on}" aria-hidden="true"><span class="t-like-icon"><svg class="t-like-heart" viewBox="0 0 24 24"><path d="M12 20.5s-7.5-4.6-9.2-9.4C1.6 7.7 3.9 4.5 7.3 4.5c2 0 3.6 1.1 4.7 2.7 1.1-1.6 2.7-2.7 4.7-2.7 3.4 0 5.7 3.2 4.5 6.6-1.7 4.8-9.2 9.4-9.2 9.4z"/></svg></span><span class="t-like-particles">${'<i></i>'.repeat(8)}</span></span>`;
// chispas del like: cada vez salen con ángulo, distancia y tamaño un poco distintos
function likeBurst(lh){
  lh.querySelectorAll('.t-like-particles i').forEach((p, i) => {
    const ang = (i / 8) * Math.PI * 2 + (Math.random() - .5) * .6, dist = 20 * (.75 + Math.random() * .6);
    p.style.setProperty('--px', (Math.cos(ang) * dist).toFixed(1) + 'px'); p.style.setProperty('--py', (Math.sin(ang) * dist).toFixed(1) + 'px');
    p.style.setProperty('--pdur', ((520 + Math.random() * 160) | 0) + 'ms'); p.style.setProperty('--pdelay', ((Math.random() * 60) | 0) + 'ms');
    p.style.setProperty('--psize', (.8 + Math.random() * .9).toFixed(2)); p.style.setProperty('--p-end-scale', (.4 + Math.random() * .4).toFixed(2));
  });
  lh.classList.remove('is-bursting'); void lh.offsetWidth; lh.classList.add('is-bursting');
  setTimeout(() => lh.classList.remove('is-bursting'), 900);
}
const ICON_PLUS = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>';
const ICON_CHECK = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>';
function listWide(id){
  const on = S.myList.has(id);
  return `<button class="btn list-wide ${on?'on':''}" data-mylist="${esc(id)}" data-wide="1" aria-pressed="${on}" aria-label="${on?'Quitar de Mi lista':'Agregar a Mi lista'}" title="${on?'Quitar de Mi lista':'Agregar a Mi lista'}">${ICON_LIST_HEART(on)}</button>`;
}
function listBtn(id, cls){
  const on = S.myList.has(id);
  return `<button class="${cls||'round'} list-btn ${on?'on':''}" data-mylist="${esc(id)}" aria-pressed="${on}" aria-label="${on?'Quitar de Mi lista':'Agregar a Mi lista'}" title="${on?'Quitar de Mi lista':'Agregar a Mi lista'}">${ICON_LIST_HEART(on)}</button>`;
}
const userName = () => (S.session?.user?.user_metadata?.name || S.session?.user?.email || '').trim();
/* --- Seguir viendo --- */
S.progress = new Map(); // title_id -> { last_season, last_episode, watched:[], positions:{}, updated_at }
const epKey = (s, e) => `${s}-${e}`;
let noPos = false; // true si todavía no se corrió supabase/07-posicion-de-reproduccion.sql
async function loadProgress(){
  S.progress = new Map();
  if (!S.session || !S.sb) return;
  const q = cols => S.sb.from('watch_progress').select(cols).order('updated_at', { ascending:false });
  let { data, error } = await q('title_id,last_season,last_episode,watched,positions,updated_at');
  noPos = false;
  if (error){ noPos = true; ({ data, error } = await q('title_id,last_season,last_episode,watched,updated_at')); }
  if (!error) (data||[]).filter(r => pfMine(r.title_id)).forEach(r => { const id = pfStrip(r.title_id); S.progress.set(id, { ...r, title_id: id, watched: r.watched || [], positions: r.positions || {} }); });
}
/* --- minuto por el que vas --- */
const posKey = (s, e) => (s == null || s === '') ? 'm' : epKey(s, e);
const lsPos = (tid, k) => `rv.pos.${pfKey(tid)}.${k}`;
const posDone = (t, d) => d > 0 && (d - t <= 45 || t / d >= 0.95);
const posResumable = p => !!p && p.d > 0 && p.t >= 10 && !posDone(p.t, p.d);
function getPos(tid, s, e){
  const k = posKey(s, e);
  const p = S.progress.get(tid)?.positions?.[k];
  if (p) return p;
  try { return JSON.parse(localStorage.getItem(lsPos(tid, k)) || 'null'); } catch { return null; }
}
async function savePos(tid, s, e, t, d){
  if (!tid || !(d > 0) || !isFinite(d)) return;
  const k = posKey(s, e), done = posDone(t, d), val = { t: Math.floor(t), d: Math.floor(d) };
  try { done ? localStorage.removeItem(lsPos(tid, k)) : localStorage.setItem(lsPos(tid, k), JSON.stringify(val)); } catch {}
  const row = S.progress.get(tid);
  if (!S.session || !S.sb || noPos || !row) return;
  const positions = { ...(row.positions || {}) };
  done ? delete positions[k] : (positions[k] = val);
  row.positions = positions;
  const upd = { positions };
  // "Visto" solo cuando terminaste el capítulo (no apenas lo empezás)
  if (done && s != null && s !== ''){ const w = new Set(row.watched || []); w.add(epKey(s, e)); row.watched = [...w]; upd.watched = row.watched; }
  const { error } = await S.sb.from('watch_progress').update(upd).eq('user_id', S.session.user.id).eq('title_id', pfKey(tid));
  if (error){ noPos = true; console.warn('No se pudo guardar el minuto (falta correr 07-posicion-de-reproduccion.sql)', error.message); }
}
function flatEpisodes(t){ const out = []; sortedSeasons(t).forEach(s => s.episodes.forEach(e => out.push({ s, e }))); return out; }
// What "Ver" should play: next episode after the last one opened, else the first one with a link.
function playTarget(t){
  if (isSoon(t)) return null;
  if (t.type !== 'serie') return safeUrl(t.url) ? { url: t.url, label: posResumable(getPos(t.id, null, null)) ? 'Continuar' : S.progress.has(t.id) ? 'Volver a ver' : 'Ver', movie:true } : null;
  const eps = flatEpisodes(t).filter(x => safeUrl(x.e.url) && !seasonSoon(x.s) && !episodeSoon(x.e));
  if (!eps.length) return null;
  const p = S.progress.get(t.id);
  let i = 0, cont = false;
  if (p){
    const j = eps.findIndex(x => +x.s.number === +p.last_season && +x.e.number === +p.last_episode);
    if (j >= 0){ i = posResumable(getPos(t.id, p.last_season, p.last_episode)) || !(p.watched || []).includes(epKey(p.last_season, p.last_episode)) || j + 1 >= eps.length ? j : j + 1; cont = true; }
  }
  const { s, e } = eps[i];
  return { url: e.url, season: s.number, episode: e.number, ep: e, label: `${cont ? 'Continuar' : 'Ver'} T${s.number}:E${e.number}`, cont };
}
// "Empezar desde el principio": solo cuando ya venías mirando algo (a mitad de un capítulo/película, o en un capítulo que no es el primero)
function restartTarget(t){
  if (!S.session || isSoon(t)) return null;
  const tg = playTarget(t); if (!tg) return null;
  // solo si lo que estabas viendo quedó a mitad: vuelve al segundo 0 de ESE capítulo (o de esa película)
  const se = t.type === 'serie' ? tg.season : null, ep = t.type === 'serie' ? tg.episode : null;
  if (!posResumable(getPos(t.id, se, ep))) return null;
  return { season: se, episode: ep };
}
function restartBtn(t, cls = ''){
  const r = restartTarget(t); if (!r) return '';
  return `<a class="round btn-restart ${cls}" data-restart ${watchAttrs(t, r.season, r.episode)} href="${esc(watchHref(t, r.season, r.episode))}" aria-label="Empezar desde el principio" title="Empezar desde el principio"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 12a9 9 0 1 0 3-6.7"/><path d="M3 4v5h5"/></svg></a>`;
}
function watchAttrs(t, season, episode){
  return `data-watch data-tid="${esc(t.id)}" ${season != null ? `data-s="${esc(season)}" data-e="${esc(episode)}"` : ''}`;
}
/* El reproductor tiene su propia dirección (/ver/…): los botones de "Ver" nunca llevan el enlace del archivo. */
function watchHref(t, season, episode, x){
  if (!t) return '/';
  let p = '/ver/' + (t.type === 'serie' ? 'serie' : 'pelicula') + '/' + encodeURIComponent(slugOf(t));
  if (x) p += '/extra/' + x.s + '/' + x.i;
  else if (season != null && season !== '') p += '/' + season + '/' + episode;
  return p;
}
// el enlace real del video sale del catálogo recién al reproducir
function playUrl({ tid, s, e, x }){
  if (x){ const [xt, xs, xi] = String(x).split(':'); return safeUrl(xList(byId(xt), xs)[+xi]?.url); }
  const t = byId(tid); if (!t || isSoon(t)) return '';
  if (t.type === 'serie'){
    if (s === '' || s == null){ const tg = playTarget(t); return tg ? safeUrl(tg.url) : ''; }
    const ep = flatEpisodes(t).find(z => +z.s.number === +s && +z.e.number === +e);
    return ep && !itemSoon(t, ep.s, ep.e) ? safeUrl(ep.e.url) : '';
  }
  return safeUrl(t.url);
}
async function recordWatch(tid, season, episode){
  if (!S.session || !S.sb || !tid) return;
  const prev = S.progress.get(tid);
  const watched = new Set(prev?.watched || []);
  // abrir un capítulo ya no lo marca como visto: se marca al terminarlo (ver savePos)
  const row = { user_id: S.session.user.id, title_id: pfKey(tid), last_season: season === '' || season == null ? null : +season, last_episode: episode === '' || episode == null ? null : +episode, watched: [...watched], updated_at: new Date().toISOString() };
  if (!noPos) row.positions = prev?.positions || {};
  S.progress.delete(tid); S.progress = new Map([[tid, { positions: {}, ...row, title_id: tid }], ...S.progress]);
  let { error } = await S.sb.from('watch_progress').upsert(row);
  if (error && !noPos){ noPos = true; delete row.positions; ({ error } = await S.sb.from('watch_progress').upsert(row)); }
  setTimeout(loadTop10, 800);
  if (error) console.warn('No se pudo guardar el progreso', error.message);
  setTimeout(() => { const y = window.scrollY; render(); window.scrollTo(0, y); }, 400);
}
async function removeProgress(tid){
  S.progress.delete(tid); render();
  await S.sb.from('watch_progress').delete().eq('user_id', S.session.user.id).eq('title_id', pfKey(tid));
  toast('Quitado de Seguir viendo');
}
// Horizontal artwork for Mi lista / Seguir viendo: the "Miniatura horizontal" or the backdrop with the logo on top.
/* --- Top 10 de la semana --- */
S.top10 = [];
async function loadTop10(){
  if (!S.sb) return;
  const { data, error } = await S.sb.rpc('top10');
  if (error || !Array.isArray(data)) return;
  const ids = data.map(r => r.title_id);
  if (ids.join() === S.top10.join()) return;
  S.top10 = ids;
  if (S.route === 'home' && !S.q.trim() && !S.playerOpen){ const y = window.scrollY; render(); window.scrollTo(0, y); }
}
// count a visit to a title page (once per title every 10 minutes in this browser) for "Top 10 de la semana"
function viewerId(){
  if (S.session?.user?.id) return S.session.user.id;
  try { let v = localStorage.getItem('rv-viewer'); if (!v){ v = 'a-' + uid(''); localStorage.setItem('rv-viewer', v); } return v; } catch { return 'a-' + uid(''); }
}
function trackView(tid){
  if (tid && byId(tid)) rememberOpened(tid);
  if (!tid || !S.sb || !byId(tid)) return;
  const key = 'rv-seen-' + tid; let last = 0;
  try { last = +localStorage.getItem(key) || 0; } catch {}
  if (Date.now() - last < 600e3) return;
  try { localStorage.setItem(key, String(Date.now())); } catch {}
  S.sb.from('title_views').insert({ title_id: tid, viewer: viewerId() }).then(({ error }) => { if (!error) setTimeout(loadTop10, 600); });
}


/* ===================== Perfiles =====================
   Hasta 5 perfiles por cuenta, guardados en la cuenta (user_metadata.profiles), así valen en la web, la tele y el celular.
   El perfil principal ("main") usa los datos de siempre; los demás guardan su lista y su progreso con el prefijo
   "p<id>::" en title_id, así no se mezclan entre perfiles. La tele y el celular usan la misma regla (Data.kt). */
const PF_SEP = '::';
const PF_MAX = 5;
const pfId = () => (S.profile && S.profile.id) || 'main';
const pfKey = id => pfId() === 'main' ? id : `p${pfId()}${PF_SEP}${id}`;
const pfMine = tid => pfId() === 'main' ? !String(tid).includes(PF_SEP) : String(tid).startsWith(`p${pfId()}${PF_SEP}`);
const pfStrip = tid => { const x = String(tid); const i = x.indexOf(PF_SEP); return i < 0 ? x : x.slice(i + PF_SEP.length); };
const PF_DEFAULTS = Array.from({ length: 12 }, (_, i) => `https://reality-vault.vercel.app/avatars/d${i + 1}.png`);
const pfAvatars = () => [...((S.site && S.site.avatars) || []), ...PF_DEFAULTS];
function pfList(){
  const m = S.session?.user?.user_metadata || {};
  let L = Array.isArray(m.profiles) ? m.profiles.filter(p => p && p.id && p.name) : [];
  if (!L.find(p => p.id === 'main')) L = [{ id: 'main', name: (m.name || (S.session?.user?.email || '').split('@')[0] || 'Yo').trim(), avatar: AVATARS[m.avatar] || PF_DEFAULTS[0], likes: [] }, ...L];
  return L.slice(0, PF_MAX);
}
async function pfSave(L){
  const { data, error } = await S.sb.auth.updateUser({ data: { profiles: L } });
  if (error) throw error;
  if (data?.user && S.session) S.session = { ...S.session, user: data.user };
  if (S.profile) S.profile = L.find(p => p.id === S.profile.id) || L[0];
}
function pfRestore(){
  if (!S.session){ S.profile = null; return; }
  const L = pfList(); let id = '';
  try { id = localStorage.getItem('rv.pf.' + S.session.user.id) || ''; } catch(_){}
  S.profile = L.find(p => p.id === id) || L[0];
}
async function pfUse(p, anim){
  S.profile = p;
  try { localStorage.setItem('rv.pf.' + S.session.user.id, p.id); } catch(_){}
  const gate = document.getElementById('pfGate');
  if (anim && gate && !matchMedia('(prefers-reduced-motion: reduce)').matches){
    // la foto va al centro con su brillo, todo se va a negro y aparece la app
    const ov = document.createElement('div'); ov.className = 'pk-enter';
    ov.innerHTML = `<span class="pk-enter-av">${pfAv(p, 'xl')}</span>`;
    pfGlow(p.avatar).then(c => ov.style.setProperty('--c', c));
    gate.appendChild(ov);
    await new Promise(r => setTimeout(r, 560));
    gate.classList.add('out'); await new Promise(r => setTimeout(r, 380));
  }
  pfGateClose(); await loadMyList(); await loadProgress(); brandRef = null; render(); renderAccount();
  toast(`Mirando como ${p.name}`);
}
// pop-up de las apps de TV y celular (una vez por visita, al entrar al inicio); solo se cierra con la X
function appPop(){
  if (document.querySelector('.apop')) return;
  try { if (sessionStorage.getItem('rv.apppop') === '1') return; sessionStorage.setItem('rv.apppop', '1'); } catch(_){}
  const pub = published();
  const ps = shuffled(pub.filter(t => t.poster), 'apppop').slice(0, 9);
  const bg = shuffled(pub.filter(t => t.backdrop), 'apppopbg')[0];
  const bgu = bg ? bg.backdrop : (ps[0]?.poster || '');
  const img = u => `style="background-image:url('${esc(u)}')"`;
  const el = document.createElement('div'); el.className = 'apop';
  el.innerHTML = `<div class="apop-card" role="dialog" aria-modal="true" aria-label="Apps de Reality Vault">
    <button class="apop-x" data-apop-x aria-label="Cerrar">✕</button>
    <div class="apop-dev" aria-hidden="true">
      <div class="apop-tv"><div class="apop-scr" ${img(bgu)}><div class="apop-row">${ps.slice(0, 5).map(t => `<i ${img(t.poster)}></i>`).join('')}</div></div><b></b></div>
      <div class="apop-ph"><div>${ps.slice(5, 9).map(t => `<i ${img(t.poster)}></i>`).join('')}</div></div>
    </div>
    <div class="apop-tx"><small>NUEVO</small><h2>Reality Vault, en la tele y en el celu.</h2>
      <p>Bajate la app gratis y seguí mirando donde quieras, con tu misma cuenta y tu progreso guardado.</p>
      <div class="apop-bt"><a href="/tv" class="p"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="3" y="5" width="18" height="12" rx="2"/><path d="M8 20h8"/></svg>App para TV</a><a href="/app"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="7" y="3" width="10" height="18" rx="2"/><path d="M11 18h2"/></svg>App para Android</a></div>
    </div></div>`;
  document.body.appendChild(el);
  requestAnimationFrame(() => el.classList.add('on'));
  el.querySelector('[data-apop-x]').addEventListener('click', () => { el.classList.remove('on'); setTimeout(() => el.remove(), 300); });
}

// no se pregunta quién mira: se entra con el último perfil usado y se cambia desde el menú de la cuenta
function appPopSoon(){ if (S.session && S.route === 'home') setTimeout(() => { if (S.route === 'home' && !pfG) appPop(); }, 1200); }
const pfHue = id => { let h = 0; for (const c of String(id)) h = (h * 31 + c.charCodeAt(0)) >>> 0; return h % 360; };
function pfAv(p, size){
  return p.avatar ? `<span class="pf-av ${size || ''}" style="background-image:url('${esc(p.avatar)}')"></span>`
    : `<span class="pf-av ${size || ''}" style="background:linear-gradient(145deg,hsl(${pfHue(p.id)},85%,62%),hsl(${(pfHue(p.id) + 40) % 360},70%,42%))"><b>${esc((p.name || '?')[0].toUpperCase())}</b></span>`;
}
/* color más fuerte de cada foto (para su resplandor, como en Peacock) */
const pfGlowCache = new Map();
function pfGlow(url){
  if (!url) return Promise.resolve('#ff3d8b');
  if (pfGlowCache.has(url)) return pfGlowCache.get(url);
  const pr = new Promise(res => {
    const im = new Image(); im.crossOrigin = 'anonymous';
    im.onload = () => { try {
      const c = document.createElement('canvas'); c.width = c.height = 40; const x = c.getContext('2d'); x.drawImage(im, 0, 0, 40, 40);
      const d = x.getImageData(0, 0, 40, 40).data; const bins = Array.from({ length: 24 }, () => [0, 0, 0, 0]);
      for (let i = 0; i < d.length; i += 4){ const r = d[i] / 255, g = d[i + 1] / 255, b = d[i + 2] / 255, mx = Math.max(r, g, b), mn = Math.min(r, g, b);
        if (d[i + 3] < 200 || mx === mn) continue; const sat = (mx - mn) / mx, w = sat * sat * mx; if (w < .05) continue;
        let h = mx === r ? ((g - b) / (mx - mn)) % 6 : mx === g ? (b - r) / (mx - mn) + 2 : (r - g) / (mx - mn) + 4; h = (h * 60 + 360) % 360;
        const k = Math.min(23, Math.floor(h / 15)); bins[k][0] += w; bins[k][1] += d[i] * w; bins[k][2] += d[i + 1] * w; bins[k][3] += d[i + 2] * w; }
      const best = bins.reduce((a, v) => v[0] > a[0] ? v : a, [0]);
      res(best[0] ? `rgb(${Math.round(best[1] / best[0])},${Math.round(best[2] / best[0])},${Math.round(best[3] / best[0])})` : '#ff3d8b');
    } catch(_){ res('#ff3d8b'); } };
    im.onerror = () => res('#ff3d8b'); im.src = url;
  });
  pfGlowCache.set(url, pr); return pr;
}
function pfSetGlow(url){ const g = document.getElementById('pfGate'); if (!g) return; pfGlow(url).then(c => { if (g.isConnected) g.style.setProperty('--glow', c); }); }
let pfG = null;   // estado de la ventana de perfiles: screen = avatar · name · taste
// mode: 'new' o 'edit' (el perfil en uso)
function pfGateOpen(mode){
  const L = pfList();
  let draft, screen;
  if (mode === 'new'){ if (L.length >= PF_MAX){ toast(`Podés tener hasta ${PF_MAX} perfiles`, true); return; }
    draft = { isNew: true, id: Math.random().toString(36).slice(2, 8), name: '', avatar: pfAvatars()[L.length % pfAvatars().length], likes: [] }; screen = 'avatar'; }
  if (mode === 'edit'){ const p = L.find(x => x.id === S.profile?.id) || L[0]; draft = { isNew: false, ...p, likes: [...(p.likes || [])] }; screen = 'name'; }
  pfG = { screen, draft, q: '', genre: '', busy: false };
  let el = document.getElementById('pfGate');
  if (!el){ el = document.createElement('div'); el.id = 'pfGate'; el.className = 'pf-gate';
    el.innerHTML = `<div class="pf-glow"></div><div class="pf-body"></div>`;
    document.body.appendChild(el); }
  document.body.style.overflow = 'hidden'; pfGateDraw();
  requestAnimationFrame(() => el.classList.add('on'));
}
function pfGateClose(){ const el = document.getElementById('pfGate'); if (el) el.remove(); pfG = null; document.body.style.overflow = ''; }
// teclado como el de Peacock: 3 filas de 10 teclas iguales (borrar, ABC, 123 y espacio)
function nmKeys(){
  const rows = pfG?.nums ? ['1234567890', "ñ-_.'!?&@", 'áéíóúü#'] : ['qwertyuiop', 'asdfghjkl', 'zxcvbnm'];
  const up = !!pfG?.upper, ic = d => `<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="${d}"/></svg>`;
  return rows.map((r, i) => `<div>${[...r].map(k => `<button data-pf-key="${esc(k)}">${esc(up ? k.toUpperCase() : k)}</button>`).join('')}${i === 1 ? `<button data-pf-key="⌫" aria-label="Borrar">${ic('M8 5h12a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H8l-6-7z M11 9l6 6 M17 9l-6 6')}</button>` : ''}${i === 2 ? `<button data-pf-key="ABC">${up ? 'abc' : 'ABC'}</button><button data-pf-key="123">${pfG?.nums ? 'abc' : '123'}</button><button data-pf-key=" " aria-label="Espacio">${ic('M3 10v4h18v-4')}</button>` : ''}</div>`).join('');
}
function pfGateDraw(){
  const gate = document.getElementById('pfGate'); if (!gate || !pfG) return;
  const el = gate.querySelector('.pf-body'); const d = pfG.draft;
  gate.dataset.screen = pfG.screen; gate.classList.add('pc');
  const pill = (txt, attrs, cls = '') => `<button class="pc-pill ${cls}" ${attrs}>${esc(txt)}</button>`;
  const back = `<button class="pc-back" data-pf-back aria-label="Volver"><svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M14.5 5 7.5 12l7 7"/></svg></button>`;
  // elegí tu avatar: fila grande que se recorre con las flechas
  if (pfG.screen === 'avatar'){
    const all = [...new Set(pfAvatars())];
    el.innerHTML = `<div class="pc-scr pc-blue">${back}
      <h1 class="pc-h">Elegí tu avatar</h1>
      <div class="pc-car-w"><button class="pc-arr l" data-pc-scroll="-1" aria-label="Anteriores"><svg viewBox="0 0 24 24" width="30" height="30" fill="none" stroke="currentColor" stroke-width="1.5"><path d="M15 4 7 12l8 8"/></svg></button>
        <div class="pc-car">${all.map(u => `<button class="pc-av ${u === d.avatar ? 'on' : ''}" data-pf-av="${esc(u)}" aria-label="Elegir esta foto"><span class="pf-av xl" style="background-image:url('${esc(u)}')"></span></button>`).join('')}</div>
        <button class="pc-arr r" data-pc-scroll="1" aria-label="Siguientes"><svg viewBox="0 0 24 24" width="30" height="30" fill="none" stroke="currentColor" stroke-width="1.5"><path d="m9 4 8 8-8 8"/></svg></button></div>
    </div>`;
    const car = el.querySelector('.pc-car'), sync = () => { el.querySelector('.pc-arr.l').hidden = car.scrollLeft < 8; el.querySelector('.pc-arr.r').hidden = car.scrollLeft + car.clientWidth > car.scrollWidth - 8; };
    car.addEventListener('scroll', sync, { passive: true });
    requestAnimationFrame(() => { el.querySelector('.pc-av.on')?.scrollIntoView({ inline: 'center', block: 'nearest' }); sync(); });
    return;
  }
  // nombre: el color de la foto entra desde la derecha
  if (pfG.screen === 'name'){
    el.innerHTML = `<div class="pc-scr pc-tint">${back}
      <h1 class="pc-h">${d.isNew ? '¿Cómo se llama el perfil?' : 'Editar perfil'}</h1>
      <button class="pc-bigav" data-pf-pick aria-label="Cambiar la foto">${pfAv({ ...d, name: d.name || '?' }, 'xl')}<small>CAMBIAR FOTO</small></button>
      <div class="pc-name"><input maxlength="20" value="${esc(d.name)}" data-pf-name autocomplete="off" spellcheck="false" aria-label="Nombre del perfil"></div>
      <div class="pc-foot nm-foot ${d.isNew && !d.name.trim() ? 'empty' : ''}">${d.isNew ? pill('Siguiente', 'data-pf-next') : pill('Guardar', 'data-pf-save') + pill('Gustos', 'data-pf-next') + (d.id !== 'main' ? pill('Eliminar perfil', 'data-pf-del', 'danger') : '')}</div>
    </div>`;
    pfSetGlow(d.avatar);
    const inp = el.querySelector('[data-pf-name]'); setTimeout(() => { inp?.focus(); inp?.setSelectionRange(inp.value.length, inp.value.length); }, 60);
    return;
  }
  // gustos: hasta 5, una fila de 6 por género
  const pub = published().filter(t => t.poster);
  const used = new Set();
  const gs = Object.entries(pub.flatMap(t => t.genres || []).reduce((m, g) => (m[g] = (m[g] || 0) + 1, m), {})).sort((a, b) => b[1] - a[1]).map(x => x[0]);
  if (!pfG.groups) pfG.groups = gs.map(g => { const l = shuffled(pub.filter(t => (t.genres || []).includes(g) && !used.has(t.id)), 'pfg-' + g).slice(0, 6); l.forEach(t => used.add(t.id)); return l.length >= 3 ? { g, l } : null; }).filter(Boolean).slice(0, 8);
  const G = pfG.groups, n = d.likes.length;
  el.innerHTML = `<div class="pc-scr pc-tint pc-taste">${back}
    <h1 class="pc-title sm">Elegí hasta 5 títulos que te interesen<br>para tener mejores recomendaciones</h1>
    ${G.map(x => `<section class="pc-g"><h2>${esc(x.g)}</h2><div class="pc-gl">${x.l.map(t => `<button class="pc-po ${d.likes.includes(t.id) ? 'on' : ''}" data-pf-like="${esc(t.id)}" aria-pressed="${d.likes.includes(t.id)}" title="${esc(t.title)}"><span style="background-image:url('${esc(t.poster)}')"></span><i><svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="m5 12.5 4.5 4.5L19 7.5"/></svg></i></button>`).join('')}</div></section>`).join('')}
    <div class="pc-bar"><span class="pf-count"><b>${n}</b> ${n === 1 ? 'título elegido' : 'títulos elegidos'}</span><span class="pf-sp"></span>${pill('Saltear', 'data-pf-skip')}${pill('Listo', 'data-pf-save', 'y pc-done' + (n ? '' : ' dim'))}</div>
  </div>`;
  pfSetGlow(d.avatar);
}
document.addEventListener('input', e => {
  if (!pfG) return;
  if (e.target.dataset.pfName != null){ pfG.draft.name = e.target.value.trimStart(); document.querySelector('.pc-foot')?.classList.toggle('empty', pfG.draft.isNew && !e.target.value.trim()); }
  if (e.target.dataset.pfQ != null){ pfG.q = e.target.value; const pos = e.target.selectionStart; pfGateDraw(); const n = document.querySelector('[data-pf-q]'); if (n){ n.focus(); n.setSelectionRange(pos, pos); } }
});
document.addEventListener('keydown', e => { if (e.key === 'Enter' && pfG && e.target.dataset?.pfName != null){ e.preventDefault(); document.querySelector('.nm-foot button')?.click(); } });
async function pfSaveDraft(btn){
  const dr = pfG.draft; dr.name = (dr.name || '').trim().slice(0, 20); if (!dr.name){ toast('Ponele un nombre', true); pfG.screen = 'name'; pfGateDraw(); return; }
  pfG.busy = true; if (btn) btn.disabled = true;
  const L = pfList(); const i = L.findIndex(p => p.id === dr.id); const clean = { id: dr.id, name: dr.name, avatar: dr.avatar || '', likes: dr.likes.slice(0, 40) };
  i < 0 ? L.push(clean) : (L[i] = clean);
  try { await pfSave(L); if (dr.isNew){
      S.profile = clean;
      if (clean.likes.length) await S.sb.from('user_lists').insert(clean.likes.map(id => ({ user_id: S.session.user.id, title_id: pfKey(id) }))).then(() => {}, () => {});
      await pfUse(clean, true); } else { if (S.profile?.id === clean.id) S.profile = clean; renderAccount(); render(); pfGateClose(); toast('Perfil guardado'); } }
  catch(err){ pfG.busy = false; if (btn) btn.disabled = false; toast('No se pudo guardar el perfil', true); }
}
document.addEventListener('click', async e => {
  const b = e.target.closest('[data-pf-use],[data-pf-gate],[data-pf-av],[data-pf-pick],[data-pf-next],[data-pf-back],[data-pf-like],[data-pf-save],[data-pf-del],[data-pf-genre],[data-pf-key],[data-pf-skip],[data-pc-scroll]');
  if (!b || !S.session) return;
  const d = b.dataset;
  if (d.pfUse){ const p = pfList().find(x => x.id === d.pfUse); if (p)pfUse(p); return; }
  if (d.pfGate){ pfGateOpen(d.pfGate); return; }
  if (!pfG) return;
  if (d.pcScroll){ const c = document.querySelector('.pc-car'); if (c) c.scrollBy({ left: +d.pcScroll * c.clientWidth * .8, behavior: 'smooth' }); return; }
  if ('pfSkip' in d){ pfG.draft.likes = []; pfSaveDraft(b); return; }
  if (d.pfAv){ pfG.draft.avatar = d.pfAv; pfG.screen = 'name'; pfGateDraw(); return; }
  if ('pfPick' in d){ pfG.screen = 'avatar'; pfGateDraw(); return; }
  if ('pfBack' in d){ const s = pfG.screen, dr = pfG.draft;
    if (s === 'taste') pfG.screen = 'name'; else if (s === 'name' && dr.isNew) pfG.screen = 'avatar'; else if (s === 'avatar' && !dr.isNew) pfG.screen = 'name';
    else { pfGateClose(); return; }
    pfGateDraw(); return; }
  if ('pfNext' in d){ pfG.groups = null; if (!pfG.draft.name.trim()){ toast('Ponele un nombre', true); document.querySelector('[data-pf-name]')?.focus(); return; } pfG.screen = 'taste'; pfGateDraw(); document.querySelector('.pf-body')?.scrollTo(0, 0); return; }
  if (d.pfGenre != null){ pfG.gi = +d.pfGenre; document.querySelectorAll('.ts-g button').forEach((x, i) => x.classList.toggle('on', i === pfG.gi)); document.querySelector(`.ts-blk[data-blk="${pfG.gi}"]`)?.scrollIntoView({ behavior: 'smooth', inline: 'start', block: 'nearest' }); return; }
  if (d.pfKey != null){ const inp = document.querySelector('[data-pf-name]'); if (!inp) return; const k = d.pfKey;
    if (k === '⌫') inp.value = inp.value.slice(0, -1);
    else if (k === 'ABC' || k === '123'){ if (k === 'ABC') pfG.upper = !pfG.upper; else pfG.nums = !pfG.nums; const kb = document.querySelector('.nm-kb'); kb.innerHTML = nmKeys(); kb.querySelector(`[data-pf-key="${k}"]`)?.focus(); return; }
    else if (inp.value.length < 20 && !(k === ' ' && (!inp.value || inp.value.endsWith(' ')))) inp.value += (pfG.upper || !inp.value) && k !== ' ' ? k.toUpperCase() : k;
    pfG.draft.name = inp.value; return; }
  if (d.pfLike){ const L = pfG.draft.likes; const i = L.indexOf(d.pfLike); if (i < 0 && L.length >= 5){ toast('Podés elegir hasta 5'); return; }
    i < 0 ? L.push(d.pfLike) : L.splice(i, 1); document.querySelectorAll(`[data-pf-like="${CSS.escape(d.pfLike)}"]`).forEach(x => { x.classList.toggle('on', i < 0); x.setAttribute('aria-pressed', i < 0); });
    const c = document.querySelector('.pf-count'); if (c) c.innerHTML = `<b>${L.length}</b> ${L.length === 1 ? 'título elegido' : 'títulos elegidos'}`;
    document.querySelector('.pc-done')?.classList.toggle('dim', !L.length); return; }
  if ('pfDel' in d){ if (!b.dataset.sure){ b.dataset.sure = 1; b.textContent = '¿Seguro? Se borra su lista y su progreso'; return; }
    const id = pfG.draft.id; const L = pfList().filter(p => p.id !== id);
    try { await pfSave(L);
      const pre = `p${id}${PF_SEP}%`;
      S.sb.from('user_lists').delete().eq('user_id', S.session.user.id).like('title_id', pre).then(() => {});
      S.sb.from('watch_progress').delete().eq('user_id', S.session.user.id).like('title_id', pre).then(() => {});
      if (S.profile?.id === id){ await pfUse(L[0]); } pfGateClose(); toast('Perfil eliminado'); } catch(err){ toast('No se pudo eliminar', true); } return; }
  if ('pfSave' in d){ pfSaveDraft(b); }
});
document.addEventListener('keydown', e => { if (e.key !== 'Escape' || !pfG) return; document.querySelector('#pfGate [data-pf-back]')?.click(); });

async function loadMyList(){
  S.myList = new Set();
  if (!S.session || !S.sb) return;
  const { data, error } = await S.sb.from('user_lists').select('title_id').order('created_at', { ascending:false });
  if (!error) S.myList = new Set((data||[]).filter(r => pfMine(r.title_id)).map(r => pfStrip(r.title_id)));
}
async function toggleList(id){
  if (!S.session){ openAuth({ reason:'list', titleId:id }); return; }
  const on = S.myList.has(id);
  on ? S.myList.delete(id) : (S.myList = new Set([id, ...S.myList]));
  refreshListButtons();
  const q = on ? S.sb.from('user_lists').delete().eq('user_id', S.session.user.id).eq('title_id', pfKey(id))
               : S.sb.from('user_lists').insert({ user_id: S.session.user.id, title_id: pfKey(id) });
  const { error } = await q;
  if (error){ on ? S.myList.add(id) : S.myList.delete(id); refreshListButtons(); toast('No se pudo actualizar tu lista', true); return; }
  toast(on ? 'Quitado de Mi lista' : 'Agregado a Mi lista');
  if (S.route === 'mi-lista') render();
}
function refreshListButtons(){
  if (document.querySelector('[data-heart]')){ const y = window.scrollY; render(); window.scrollTo(0, y); return; }
  document.querySelectorAll('[data-mylist]').forEach(b => {
    const lh = b.querySelector('.lh');
    if (lh){ // se actualiza en el lugar para que la animación se vea
      const on = S.myList.has(b.dataset.mylist), was = b.classList.contains('on');
      b.classList.toggle('on', on); b.setAttribute('aria-pressed', on);
      const txt = on ? 'Quitar de Mi lista' : 'Agregar a Mi lista'; b.setAttribute('aria-label', txt); if (b.title) b.title = txt;
      lh.dataset.liked = on; if (on && !was) likeBurst(lh);
      return;
    }
    const tmp = document.createElement('div'); tmp.innerHTML = b.dataset.wide ? listWide(b.dataset.mylist) : listBtn(b.dataset.mylist, 'round'); b.replaceWith(tmp.firstElementChild); });
}
function userHue(){
  const id = S.session?.user?.id || S.session?.user?.email || 'x';
  let h = 0; for (const ch of id) h = (h * 33 + ch.charCodeAt(0)) >>> 0;
  return h % 360;
}
const STAR_SVG = '<svg class="ga-star" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2.6l2.75 6.05 6.6.7-4.95 4.45 1.4 6.5L12 16.95 6.2 20.3l1.4-6.5L2.65 9.35l6.6-.7z"/></svg>';
const AVATARS = { a1:'/avatars/a1.jpg', a2:'/avatars/a2.jpg' };
const userAvatar = () => AVATARS[S.session?.user?.user_metadata?.avatar] || '';
function glitterAvatar(size){
  const ph = S.profile?.avatar || userAvatar(); if (ph) return `<span class="glitter-av ${size||''} has-photo" style="background-image:url('${ph}')" aria-hidden="true"></span>`; return `<span class="glitter-av ${size||''}" style="--h:${userHue()}" aria-hidden="true"><span class="ga-sparkle"></span>${STAR_SVG}</span>`; }
function renderAccount(){
  const box = document.getElementById('account'); if (!box) return;
  document.querySelectorAll('[data-r="mi-lista"]').forEach(a => a.hidden = !S.session);
  const I = d => `<svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${d}</svg>`;
  const ic = { list: I('<path d="M6.5 3.5h11v17l-5.5-4-5.5 4z"/>'), tv: I('<path d="M12 4v10M7.5 9.5 12 14l4.5-4.5M5 19.5h14"/>'), pf: I('<circle cx="9" cy="8.5" r="3.2"/><path d="M3.5 19c.6-3.2 2.8-5 5.5-5s4.9 1.8 5.5 5"/><circle cx="17" cy="9.5" r="2.4"/><path d="M15.8 14.3c2.3.2 4 1.8 4.7 4.7"/>') };
  const burger = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M4 7h16M4 12h16M4 17h16"/></svg>';
  if (!S.session){ box.innerHTML = S.sb ? `<a class="icon-btn heart-m" href="/mi-lista" aria-label="Mi lista">${ICON_HEART}</a><button class="menu-btn" data-account-menu aria-haspopup="true" aria-expanded="false" aria-label="Menú">${burger}</button>
    <div class="acc-menu" hidden><a href="/mi-lista">${ic.list}Mi lista</a><a href="/tv">${ic.tv}App para TV</a><button data-lang="${window.RVI18N && RVI18N.en ? 'es' : 'en'}" data-noi18n>${I('<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.5 2.7 3.8 5.7 3.8 9s-1.3 6.3-3.8 9c-2.5-2.7-3.8-5.7-3.8-9S9.5 5.7 12 3z"/>')}${window.RVI18N && RVI18N.en ? 'Español' : 'English'}</button>
      <div class="acc-foot"><button class="acc-pill" data-auth="login">Entrar</button><button class="acc-pill w" data-auth="signup">Crear cuenta</button></div></div>` : ''; return; }
  const n = S.profile?.name || userName();
  const others = pfList().filter(p => p.id !== S.profile?.id);
  box.innerHTML = `<a class="icon-btn heart-m" href="/mi-lista" aria-label="Mi lista">${ICON_HEART}</a><button class="avatar-btn" data-account-menu aria-haspopup="true" aria-expanded="false" title="${esc(n)}" aria-label="Tu cuenta">${glitterAvatar()}</button>
    <div class="acc-menu" hidden>
      ${others.length ? `<div class="acc-pfs">${others.map(p => `<button class="acc-pf" data-pf-use="${esc(p.id)}">${pfAv(p, 'xs')}<span>${esc(p.name)}</span></button>`).join('')}</div><div class="acc-sep"></div>` : ''}
      <a href="/mi-lista">${ic.list}Mi lista</a>
      ${S.wpOn ? `<a href="/watchparty">${I('<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75"/>')}Watch Party</a>` : ''}
      <a href="/tv">${ic.tv}Descargar la app</a>
      <button data-pf-gate="edit">${ic.pf}Editar perfil</button>${others.length < PF_MAX - 1 ? `<button data-pf-gate="new">${I('<path d="M12 5v14M5 12h14"/>')}Nuevo perfil</button>` : ''}<button data-lang="${window.RVI18N && RVI18N.en ? 'es' : 'en'}" data-noi18n>${I('<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.5 2.7 3.8 5.7 3.8 9s-1.3 6.3-3.8 9c-2.5-2.7-3.8-5.7-3.8-9S9.5 5.7 12 3z"/>')}${window.RVI18N && RVI18N.en ? 'Español' : 'English'}</button>${S.owner ? `<a href="/admin">${I('<rect x="3.5" y="4" width="17" height="12" rx="2"/><path d="M8 20h8M12 16v4"/>')}Panel de control</a>` : ''}
      <div class="acc-me"><span class="acc-av">${glitterAvatar()}</span><b>${esc(n)}</b><button class="acc-out" data-logout>Cerrar sesión</button></div></div>`;
}
document.addEventListener('click', e => {
  const m = document.querySelector('.acc-menu');
  const btn = e.target.closest('[data-account-menu]');
  if (btn){ const open = m.hidden; m.hidden = !open; btn.setAttribute('aria-expanded', open); return; }
  const lb = e.target.closest('[data-lang]'); if (lb){ e.preventDefault(); lb.disabled = true; setLang(lb.dataset.lang); return; }
  if (m && !m.hidden && !e.target.closest('.acc-menu')) m.hidden = true;
  if (m && e.target.closest('.acc-menu a, .acc-menu button')) m.hidden = true;
});
const LANDING_LOGO = '/site-logo.png';

/* ---------- landing para visitantes ---------- */
const isLanding = () => S.route==='home' && !S.session && !S.q.trim() && !S.noDb && !!S.sb && S.authReady && S.loaded.t && published().length > 0;
const landIn = k => (S.landSeen && S.landSeen.has(k)) ? ' in' : '';
function renderLanding(){
  const pubs = published();
  const withPoster = pubs.filter(t => t.poster);
  const cards = pubs.filter(t => t.backdrop || t.bannerImage);
  const fill = (arr, n) => { if (!arr.length) return []; const out = []; while (out.length < n) out.push(...arr); return out; };
  const pool = fill(shuffled(withPoster,'land-wall'), 63);
  const col = c => { const ps = pool.slice(c*7, c*7+7).map(t => `<span class="lw-p" data-src="${esc(t.poster)}"></span>`).join(''); return `<div class="lw-col${c%2?' up':''}" style="--off:${(c*41)%80}px">${ps}${ps}</div>`; };
  const wall = withPoster.length ? `<div class="lw-wall" aria-hidden="true">${[0,1,2,3,4,5,6,7,8].map(col).join('')}</div>` : '';
  const card = t => `<button class="lw-card" data-land-open="${esc(t.id)}" aria-label="${esc(t.title)}"><span class="lw-bg" data-src="${esc(t.backdrop||t.bannerImage)}"></span><span class="lw-sh"></span>${t.logo ? `<img class="lw-logo" alt="${esc(t.title)}" data-img="${esc(t.logo)}" hidden><strong class="lw-name logo-fallback" hidden>${esc(t.title)}</strong>` : `<strong class="lw-name">${esc(t.title)}</strong>`}</button>`;
  const sh = shuffled(cards,'land-rows'); const half = Math.ceil(sh.length/2);
  const mk = arr => arr.length ? `<div class="lw-mq"><div class="lw-trk">${arr.map(card).join('')}</div></div>` : '';
  const rows = mk(sh.slice(0, half)) + mk(sh.slice(half));
  // lo que se puede ver hoy: se cuenta del catálogo, sin redondear y sin lo anunciado o sin video
  const now = pubs.filter(t => !isSoon(t)), eps = t => (t.seasons || []).reduce((n, s) => n + (s.episodes || []).filter(e => !itemSoon(t, s, e) && safeUrl(e.url)).length, 0);
  const ser = now.filter(t => t.type === 'serie' && eps(t)), films = now.filter(t => t.type !== 'serie' && safeUrl(t.url)), nE = ser.reduce((n, t) => n + eps(t), 0);
  const last = [...ser, ...films].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0))[0];
  const faq = [
    ['¿Qué es REALITY VAULT?','Un sitio para ver realities, series, películas, documentales y especiales en español.'],
    ['¿Tiene costo?','No. Crear la cuenta es gratis y tarda un minuto.'],
    ['¿Dónde puedo mirar?','Desde el celular, la compu o la tele. Entrás con tu cuenta y listo.'],
    ['¿Retomo donde lo dejé?','Sí. Guardamos tu avance y tu lista, así seguís exactamente donde quedaste.'],
    ['¿Se suman títulos nuevos?','Todo el tiempo. Lo que se agrega al catálogo aparece enseguida.']
  ];
  const bgs = shuffled(cards,'land-end').slice(0,6);
  return `<div class="landing">
    <section class="ld-hero">${wall}<div class="ld-veil"></div>
      <div class="ld-c"><img class="ld-logo" src="${LANDING_LOGO}" alt="REALITY VAULT"><h1>Todo el universo de la reality TV, en un solo lugar.</h1><p>Series, películas y especiales. Mirá cuando quieras, donde quieras.</p>
        <div class="ld-cta"><button class="btn btn-primary ld-btn" data-auth="signup">Crear cuenta</button><button class="btn btn-line ld-btn" data-auth="login">Iniciar sesión</button></div></div>
      <div class="ld-hint">DESLIZÁ ↓</div></section>
    <section class="ld-about ld-rv${landIn('about')}" data-rv="about"><div class="ld-k">¿QUÉ ES REALITY VAULT?</div><h2>El archivo de la reality TV, ahora para mirar.</h2>
      <p>Un lugar propio para ver los realities que marcaron una época y los que están por venir: series completas, películas, documentales y especiales, todo junto y en español.</p>
      ${last ? `<p class="ld-hoy"><span>Hoy podés ver ${nE} episodios de ${ser.length} series y ${films.length} películas, recitales y especiales.</span> <span>Lo último que se sumó: ${esc(last.title)}.</span></p>` : ''}</section>
    ${rows ? `<section class="ld-rows ld-rv${landIn('rows')}" data-rv="rows">${rows}</section>` : ''}
    <section class="ld-faq ld-rv${landIn('faq')}" data-rv="faq"><h2>Preguntas frecuentes</h2>${faq.map(([q,a])=>`<details><summary>${q}</summary><p>${a}</p></details>`).join('')}</section>
    <section class="ld-end ld-rv${landIn('end')}" data-rv="end">${bgs.map((t,i)=>`<div class="ld-endbg${i===0?' on':''}" data-src="${esc(t.backdrop||t.bannerImage)}"></div>`).join('')}<div class="ld-endv"></div>
      <div class="ld-endc"><h2>Empezá en un minuto.</h2><p>Gratis. Entrás y ya está.</p><button class="btn btn-primary ld-btn" data-auth="signup">Crear cuenta</button></div></section>
    <footer class="ld-foot"><img src="${LANDING_LOGO}" alt="REALITY VAULT"><span>© REALITY VAULT</span><button class="ld-lang" data-lang="${window.RVI18N && RVI18N.en ? 'es' : 'en'}" data-noi18n>${window.RVI18N && RVI18N.en ? 'Español' : 'English'}</button></footer>
  </div>`;
}
function landParallax(e){
  const w = document.querySelector('.lw-wall'); if (!w || window.scrollY > innerHeight) return;
  const x = (e.clientX / innerWidth - .5), y = (e.clientY / innerHeight - .5);
  w.style.translate = `${x * -26}px ${y * -18}px`;
  const c = document.querySelector('.ld-c'); if (c) c.style.translate = `${x * 8}px ${y * 6}px`;
}
if (matchMedia('(hover:hover) and (pointer:fine)').matches) document.addEventListener('pointermove', e => { if (document.body.classList.contains('in-landing')) requestAnimationFrame(() => landParallax(e)); }, { passive:true });
function startLanding(){
  clearInterval(S.landTimer); S.landTimer = null;
  const root = document.querySelector('.landing'); if (!root) return;
  const bgs = [...root.querySelectorAll('.ld-endbg')];
  if (bgs.length > 1){ let i = 0; S.landTimer = setInterval(() => { if (!document.body.contains(bgs[0])){ clearInterval(S.landTimer); return; } bgs[i].classList.remove('on'); i = (i+1) % bgs.length; bgs[i].classList.add('on'); }, 4500); }
  if ('IntersectionObserver' in window){
    S.landSeen ||= new Set();
    const io = new IntersectionObserver(es => es.forEach(en => { if (en.isIntersecting){ en.target.classList.add('in'); S.landSeen.add(en.target.dataset.rv); io.unobserve(en.target); } }), { threshold:.12 });
    root.querySelectorAll('.ld-rv:not(.in)').forEach(el => io.observe(el));
  } else root.querySelectorAll('.ld-rv').forEach(el => el.classList.add('in'));
}
function openLandingTitle(id, seasonIdx){
  const t = byId(id); if (!t) return;
  const seasons = (t.seasons||[]).slice().sort((a,b)=>(a.number||0)-(b.number||0));
  const si = Math.min(seasonIdx||0, Math.max(0, seasons.length-1)); const sn = seasons[si];
  const eps = sn ? (sn.episodes||[]).slice().sort((a,b)=>(a.number||0)-(b.number||0)) : [];
  const first = !!overlayRoot.querySelector('.lp');
  const art = t.backdrop || t.bannerImage || t.poster;
  overlayRoot.innerHTML = `<div class="lp-ov${first?' still':''}" data-close-bg><article class="lp" role="dialog" aria-modal="true" aria-label="${esc(t.title)}">
    <div class="lp-hero" ${art?`data-src="${esc(art)}"`:''}><div class="lp-hv"></div><button class="lp-x" data-close aria-label="Cerrar">✕</button>
      <div class="lp-ht">${t.logo ? `<img class="lp-hlogo" alt="${esc(t.title)}" data-img="${esc(t.logo)}" hidden><h2 class="logo-fallback" hidden>${esc(t.title)}</h2>` : `<h2>${esc(t.title)}</h2>`}
        <div class="lp-meta">${[t.type==='serie'?'Serie':'Película', t.year, t.rating, t.type==='serie' ? ((t.seasons||[]).length ? (t.seasons.length+' temporada'+(t.seasons.length>1?'s':'')) : '') : t.duration].filter(Boolean).map(x=>`<span>${esc(x)}</span>`).join('')}${fmtBadges(t).join('')}</div></div></div>
    <div class="lp-body">
      ${(t.genres||[]).length ? `<div class="lp-gen">${t.genres.slice(0,4).map(g=>`<span>${esc(g)}</span>`).join('')}</div>` : ''}
      <p class="lp-desc">${esc(t.description || '')}</p>
      ${t.type==='serie' && seasons.length ? `<div class="lp-eph"><h3>Episodios</h3>${seasons.length>1 ? `<div class="lp-ss">${seasons.map((x,i)=>`<button data-lp-season="${i}" data-lp-id="${esc(t.id)}" aria-pressed="${i===si}">T${esc(x.number||i+1)}</button>`).join('')}</div>` : ''}</div>
        <div class="lp-eps">${eps.slice(0,30).map((ep,i)=>`<div class="lp-ep" style="--i:${Math.min(i,12)}"><span class="lp-et" ${ep.thumb?`data-src="${esc(ep.thumb)}"`:''}><b>${esc(ep.number||i+1)}</b></span><div><strong>${esc(ep.title||('Episodio '+(ep.number||i+1)))}</strong>${ep.description?`<small>${esc(ep.description)}</small>`:''}</div>${ep.duration?`<em>${esc(ep.duration)}</em>`:''}</div>`).join('') || '<p class="lp-none">Los episodios llegan pronto.</p>'}</div>` : ''}
      <div class="lp-cta"><button class="btn btn-primary" data-auth="signup">Crear cuenta para ver</button><button class="btn btn-line" data-auth="login">Ya tengo cuenta</button></div>
    </div></article></div>`;
  document.body.style.overflow = 'hidden';
  hydrate(overlayRoot); logoFallbacks(overlayRoot);
}
document.addEventListener('click', e => {
  const o = e.target.closest('[data-land-open]'); if (o){ e.preventDefault(); openLandingTitle(o.dataset.landOpen); return; }
  const ss = e.target.closest('[data-lp-season]'); if (ss){ const box = overlayRoot.querySelector('.lp'); const y = box?.scrollTop||0; openLandingTitle(ss.dataset.lpId, +ss.dataset.lpSeason); const b2 = overlayRoot.querySelector('.lp'); if (b2) b2.scrollTop = y; }
});
function showWelcome(name, long){
  return new Promise(resolve => {
    const c = S.authCtx || {};
    const favs = (c.favs||[]).map(byId).filter(t => t && t.poster);
    const rest = shuffled(published().filter(t => t.poster && !favs.includes(t)), 'welcome');
    const picks = [...favs, ...rest].slice(0, 7);
    while (picks.length && picks.length < 7) picks.push(picks[picks.length % Math.max(1, favs.length || picks.length)]);
    const n = picks.length, mid = (n - 1) / 2;
    const first = (name || '').trim().split(/\s+/)[0];
    const hello = first ? `Hola, ${first}` : 'Hola';
    const split = str => [...str].map((ch,i) => `<span style="--i:${i}">${ch === ' ' ? '&nbsp;' : esc(ch)}</span>`).join('');
    overlayRoot.innerHTML = `<div class="wl">
      ${picks[0] ? `<div class="wl-amb" data-src="${esc(picks[0].poster)}"></div>` : ''}<div class="wl-grain"></div>
      <div class="wl-stage">
        <div class="wl-deck">${picks.map((t,i) => `<div class="wl-card" data-i="${i}"><span data-src="${esc(t.poster)}"></span></div>`).join('')}</div>
        <div class="wl-lw"><img class="wl-logo" src="${LANDING_LOGO}" alt="REALITY VAULT"><i class="wl-shine" style="-webkit-mask-image:url('${LANDING_LOGO}');mask-image:url('${LANDING_LOGO}')"></i></div>
        <div class="wl-hello">${split(hello)}</div>
        <div class="wl-sub">${long ? 'Tus realities ya te están esperando' : 'Qué bueno tenerte de vuelta'}</div>
      </div></div>`;
    document.body.style.overflow = 'hidden';
    hydrate(overlayRoot);
    const W = overlayRoot.querySelector('.wl'), stage = W.querySelector('.wl-stage'), cards = [...W.querySelectorAll('.wl-card')];
    const logo = W.querySelector('.wl-lw'), shine = W.querySelector('.wl-shine'), hi = W.querySelector('.wl-hello'), sub = W.querySelector('.wl-sub');
    const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
    const k = long ? 1 : 0.62;            // velocidad: más corta al iniciar sesión
    const T = ms => ms * k;
    const ease = 'cubic-bezier(.2,.8,.2,1)', easeIn = 'cubic-bezier(.6,0,.8,.2)';
    const vw = innerWidth, vh = innerHeight, cw = Math.min(170, vw * .24);
    cards.forEach(el => { el.style.width = cw + 'px'; });
    const fan = i => { const d = i - mid; return { x: d * cw * .52, y: Math.abs(d) * Math.abs(d) * 9 - 20, r: d * 9 }; };
    if (reduce){ setTimeout(() => { W.classList.add('out'); setTimeout(resolve, 400); }, 1200); return; }
    // 1. los pósters vuelan desde afuera y forman un abanico
    cards.forEach((el, i) => {
      const f = fan(i), ang = Math.random() * Math.PI * 2, dist = Math.max(vw, vh) * .8;
      el.animate([
        { transform: `translate(${Math.cos(ang)*dist}px,${Math.sin(ang)*dist}px) rotate(${(Math.random()-.5)*120}deg) scale(.7)`, opacity: 0 },
        { opacity: 1, offset: .35 },
        { transform: `translate(${f.x}px,${f.y}px) rotate(${f.r}deg) scale(1)`, opacity: 1 }
      ], { duration: T(950), delay: T(80 * Math.abs(i - mid) + 60 * i * .3), easing: ease, fill: 'forwards' });
    });
    // 2. el abanico respira y se abre un poco más
    const t2 = T(1250);
    cards.forEach((el, i) => { const f = fan(i); el.animate([
      { transform: `translate(${f.x}px,${f.y}px) rotate(${f.r}deg) scale(1)` },
      { transform: `translate(${f.x*1.18}px,${f.y*1.1 - 8}px) rotate(${f.r*1.2}deg) scale(1.03)` }
    ], { duration: T(700), delay: t2, easing: 'ease-in-out', fill: 'forwards' }); });
    // 3. se juntan en una pila, giran y desaparecen dentro del logo
    const t3 = t2 + T(700);
    cards.forEach((el, i) => { const f = fan(i); el.animate([
      { transform: `translate(${f.x*1.18}px,${f.y*1.1 - 8}px) rotate(${f.r*1.2}deg) scale(1.03)`, opacity: 1, filter: 'blur(0px)' },
      { transform: `translate(0px,-10px) rotate(${(i-mid)*2}deg) scale(.9)`, opacity: 1, offset: .55 },
      { transform: `translate(0px,-10px) rotate(${(i-mid)*2 + 180}deg) scale(.15)`, opacity: 0, filter: 'blur(6px)' }
    ], { duration: T(800), delay: t3 + i * T(25), easing: easeIn, fill: 'forwards' }); });
    // 4. aparece el logo con un destello
    const t4 = t3 + T(620);
    logo.animate([{ opacity: 0, transform: 'scale(.55)', filter: 'blur(14px)' }, { opacity: 1, transform: 'scale(1.06)', filter: 'blur(0)', offset: .7 }, { opacity: 1, transform: 'scale(1)', filter: 'blur(0)' }], { duration: T(800), delay: t4, easing: ease, fill: 'forwards' });
    shine.animate([{ backgroundPosition: '-150% 0', opacity: 1 }, { backgroundPosition: '250% 0', opacity: 1 }], { duration: T(900), delay: t4 + T(350), easing: 'ease-in-out', fill: 'forwards' });
    // 5. el saludo letra por letra
    const t5 = t4 + T(520);
    [...hi.children].forEach((sp, i) => sp.animate([{ opacity: 0, transform: 'translateY(.7em) rotate(8deg)', filter: 'blur(6px)' }, { opacity: 1, transform: 'none', filter: 'blur(0)' }], { duration: T(560), delay: t5 + i * T(38), easing: ease, fill: 'forwards' }));
    sub.animate([{ opacity: 0, transform: 'translateY(10px)', letterSpacing: '.3em' }, { opacity: 1, transform: 'none', letterSpacing: '.14em' }], { duration: T(800), delay: t5 + T(420), easing: ease, fill: 'forwards' });
    // 6. zoom hacia adentro y se revela el sitio
    const t6 = t5 + T(1500);
    stage.animate([{ transform: 'scale(1)', opacity: 1, filter: 'blur(0)' }, { transform: 'scale(1.35)', opacity: 0, filter: 'blur(8px)' }], { duration: 650, delay: t6, easing: easeIn, fill: 'forwards' });
    W.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 500, delay: t6 + 250, easing: 'ease', fill: 'forwards' }).onfinish = () => resolve();
  });
}
function openAuth(opts = {}){
  S.authCtx = { mode: opts.mode || 'signup', step: 1, email:'', name:'', favs:[], reason: opts.reason || '', href: opts.href || '', titleId: opts.titleId || '', tid: opts.tid || '', s: opts.s ?? '', e: opts.e ?? '', x: opts.x || '', gate: !!opts.gate, shareName: opts.shareName || '', msg:'' };
  renderAuth();
}
function authSideTitle(){
  const pool = published().filter(t => t.backdrop || t.bannerImage);
  return pool.length ? shuffled(pool, 'auth-side')[0] : null;
}
function renderAuth(){
  const c = S.authCtx; const signup = c.mode === 'signup';
  const side = c._side || (c._side = authSideTitle());
  const lead = c.reason === 'share' ? `Te compartieron ${c.shareName ? '“' + c.shareName + '”' : 'esto'}. Creá tu cuenta gratis para verlo: tarda un minuto.` : c.reason === 'watch' ? 'Para ver necesitás una cuenta. Es gratis y tarda un minuto.' : c.reason === 'list' ? 'Creá una cuenta gratis para guardar tus series y películas en Mi lista.' : '';
  let body;
  if (c.done){
    body = `<h2>¡Listo${c.doneName ? ', ' + esc(c.doneName) : ''}!</h2><p class="au-sub">${esc(c.doneMsg)}</p>
      ${c.href ? `<a class="btn btn-primary au-btn" data-watch ${c.tid ? `data-tid="${esc(c.tid)}"` : ''} ${c.s !== '' ? `data-s="${esc(c.s)}" data-e="${esc(c.e)}"` : ''} ${c.x ? `data-x="${esc(c.x)}"` : ''} href="${esc(c.href)}">▶ Ver ahora</a>` : `<button class="btn btn-primary au-btn" data-close>Seguir</button>`}`;
  } else if (signup && c.step === 5){
    const ap = shuffled(published().filter(t => t.poster), 'au-app').slice(0, 3);
    body = `<div class="au-appart" aria-hidden="true">${ap.map((t, i) => `<span class="au-ap a${i}" data-src="${esc(t.poster)}"></span>`).join('')}</div>
      <h2>Llevate REALITY VAULT en el celular</h2><p class="au-sub">Instalá la app de Android: más cómoda, con avisos de capítulos nuevos y tu lista y tu progreso siempre al día.</p>
      <a class="btn btn-primary au-btn" href="/app">Descargar la app</a>
      <button type="button" class="btn au-btn au-ghost" data-au-appskip>Seguir en el navegador</button>`;
  } else if (signup && c.step === 4){
    const pool = shuffled(published().filter(t => t.poster), 'au-fav').slice(0, 12);
    body = `<div class="au-step">PASO 4 DE 4</div><div class="au-prog"><i class="on"></i><i class="on"></i><i class="on"></i><i class="on"></i></div>
      <h2>Armemos tu inicio</h2><p class="au-sub">Elegí lo que te gusta y lo guardamos en Mi lista.</p>
      <div class="au-pk">${pool.map(t => `<button type="button" class="au-pp${c.favs.includes(t.id)?' s':''}" data-au-fav="${esc(t.id)}" aria-pressed="${c.favs.includes(t.id)}" aria-label="${esc(t.title)}"><span data-src="${esc(t.poster)}"></span><b>✓</b></button>`).join('')}</div>
      <button class="btn btn-primary au-btn" data-au-finish>${c.favs.length ? 'Guardar y entrar' : 'Entrar a REALITY VAULT'}</button>
      <div class="au-foot">${c.favs.length ? `${c.favs.length} elegido${c.favs.length>1?'s':''}` : 'Elegí los que quieras'} · <button class="au-link" data-au-finish data-skip>Saltar</button></div>`;
  } else if (signup && c.step === 2){
    const opts = [['a1','Opción 1'],['a2','Opción 2']];
    body = `<div class="au-step">PASO 2 DE 4</div><div class="au-prog"><i class="on"></i><i class="on"></i><i></i><i></i></div>
      <h2>Elegí tu foto de perfil</h2><p class="au-sub">Así te vamos a ver en REALITY VAULT.</p>
      <div class="au-avs${c.avatar?' has':''}">${opts.map(([k,l]) => `<button type="button" class="au-av${c.avatar===k?' s':''}" data-au-avatar="${k}" aria-pressed="${c.avatar===k}" aria-label="${l}"><span class="au-avimg" style="background-image:url('${AVATARS[k]}')"></span><span class="au-avring"></span><b>✓</b></button>`).join('')}</div>
      <div class="au-avprev ${c.avatar?'on':''}"><span class="au-avmini" style="${c.avatar?`background-image:url('${AVATARS[c.avatar]}')`:''}"></span><span>${c.avatar ? 'Así te vas a ver' : 'Tocá una foto para elegirla'}</span></div>
      <button class="btn btn-primary au-btn" data-au-next ${c.avatar?'':'disabled'}>Continuar</button>
      <div class="au-foot"><button class="au-link" data-au-back>← Volver</button></div>`;
  } else if (signup && c.step === 3){
    body = `<div class="au-step">PASO 3 DE 4</div><div class="au-prog"><i class="on"></i><i class="on"></i><i class="on"></i><i></i></div>
      <h2>Casi listo</h2><p class="au-sub">Un último paso para tener tu cuenta.</p>
      <form id="authForm" class="au-form" novalidate>
        <label class="au-field"><span>¿Cómo te llamamos?</span><input class="au-in" id="au-name" autocomplete="name" required maxlength="40" value="${esc(c.name)}"></label>
        <label class="au-field"><span>Contraseña</span><input class="au-in" id="au-pass" type="password" autocomplete="new-password" minlength="6" required><em>Mínimo 6 caracteres</em></label>
        <button class="btn btn-primary au-btn" type="submit">Crear mi cuenta</button>
        <p class="auth-msg" id="authMsg">${esc(c.msg||'')}</p>
      </form><div class="au-foot"><button class="au-link" data-au-back>← Volver</button></div>`;
  } else if (signup){
    body = `<div class="au-step">PASO 1 DE 4</div><div class="au-prog"><i class="on"></i><i></i><i></i><i></i></div>
      <h2>Creá tu cuenta gratis</h2><p class="au-sub">${esc(lead || 'Es gratis y tarda un minuto.')}</p>
      <form id="authForm" class="au-form" novalidate>
        <label class="au-field"><span>Email</span><input class="au-in" id="au-email" type="email" autocomplete="email" required value="${esc(c.email)}" placeholder="vos@email.com"></label>
        <button class="btn btn-primary au-btn" type="submit">Continuar</button>
        <p class="auth-msg" id="authMsg">${esc(c.msg||'')}</p>
      </form><div class="au-foot">¿Ya tenés cuenta? <button class="au-link" data-auth-mode="login">Ingresá</button></div>`;
  } else {
    body = `<h2>Qué bueno verte de nuevo</h2><p class="au-sub">${esc(lead || 'Entrá con tu cuenta.')}</p>
      <form id="authForm" class="au-form" novalidate>
        <label class="au-field"><span>Email</span><input class="au-in" id="au-email" type="email" autocomplete="email" required value="${esc(c.email)}"></label>
        <label class="au-field"><span>Contraseña</span><input class="au-in" id="au-pass" type="password" autocomplete="current-password" required></label>
        <button class="btn btn-primary au-btn" type="submit">Ingresar</button>
        <p class="auth-msg" id="authMsg">${esc(c.msg||'')}</p>
      </form><div class="au-foot">¿No tenés cuenta? <button class="au-link" data-auth-mode="signup">Creá una gratis</button></div>`;
  }
  const wide = signup && c.step === 4 && !c.done;
  const prev = overlayRoot.querySelector('.au-full');
  if (prev){
    const box = prev.querySelector('.au-box');
    box.className = 'au-box' + (wide ? ' wide' : '');
    box.innerHTML = body; box.style.animation = 'none'; void box.offsetWidth; box.style.animation = '';
    hydrate(box);
    (box.querySelector('#au-name') || box.querySelector('#au-email') || box.querySelector('.au-btn'))?.focus();
    return;
  }
  overlayRoot.innerHTML = `<div class="au-full" role="dialog" aria-modal="true" aria-label="${signup?'Crear cuenta':'Ingresar'}">
    <div class="au-side" ${side ? `data-src="${esc(side.backdrop||side.bannerImage)}"` : ''}><div class="au-side-t">${side ? (side.logo ? `<img alt="${esc(side.title)}" data-img="${esc(side.logo)}" hidden><h3 class="logo-fallback" hidden>${esc(side.title)}</h3>` : `<h3>${esc(side.title)}</h3>`) : ''}<p>${esc(side && side.tagline ? side.tagline : 'The Simple Life completa y galas enteras de los VMA.')}</p></div></div>
    <img class="au-logo" src="${LANDING_LOGO}" alt="REALITY VAULT">
    <button class="au-x" data-close aria-label="Cerrar">✕</button>
    <div class="au-form-wrap"><div class="au-box${wide?' wide':''}" key="${c.mode}${c.step}${c.done?'d':''}">${body}</div></div>
  </div>`;
  document.body.style.overflow = 'hidden';
  hydrate(overlayRoot); logoFallbacks(overlayRoot);
  (overlayRoot.querySelector('#au-name') || overlayRoot.querySelector('#au-email') || overlayRoot.querySelector('.au-btn'))?.focus();
}
function appOfferOk(){
  try { return /Android/i.test(navigator.userAgent) && !window.Capacitor && matchMedia('(max-width: 900px)').matches && !matchMedia('(display-mode: standalone)').matches; } catch { return false; }
}
async function endSignup(c){
  if (c.href){ c.done = true; c.doneMsg = 'Tu cuenta está creada.'; renderAuth(); } else { await showWelcome(c.doneName || userName(), true); closeDetail(); }
}
overlayRoot.addEventListener('click', async e => {
  const c = S.authCtx; if (!c || !overlayRoot.querySelector('.au-full')) return;
  const m = e.target.closest('[data-auth-mode]'); if (m){ c.mode = m.dataset.authMode; c.step = 1; c.msg=''; renderAuth(); return; }
  if (e.target.closest('[data-au-back]')){ c.step = Math.max(1, c.step-1); c.msg=''; renderAuth(); return; }
  if (e.target.closest('[data-au-next]')){ if (c.avatar){ c.step = 3; c.msg=''; renderAuth(); } return; }
  const av = e.target.closest('[data-au-avatar]'); if (av){ c.avatar = av.dataset.auAvatar; const box = overlayRoot.querySelector('.au-avs'); box.classList.add('has'); box.querySelectorAll('.au-av').forEach(b => { const on = b===av; b.classList.toggle('s', on); b.setAttribute('aria-pressed', on); });
    av.classList.remove('pop'); void av.offsetWidth; av.classList.add('pop');
    for (let i=0;i<14;i++){ const p = document.createElement('i'); p.className='au-spark'; const a=(i/14)*Math.PI*2+Math.random()*.4, d=110+Math.random()*50; p.style.setProperty('--dx',Math.cos(a)*d+'px'); p.style.setProperty('--dy',Math.sin(a)*d+'px'); p.style.background=['#ff2e93','#ff9a5a','#fff','#ffd36b'][i%4]; av.appendChild(p); setTimeout(()=>p.remove(),700); }
    const pv = overlayRoot.querySelector('.au-avprev'); pv.classList.add('on'); pv.querySelector('.au-avmini').style.backgroundImage = `url('${AVATARS[c.avatar]}')`; pv.querySelector('span:last-child').textContent = 'Así te vas a ver';
    const nx = overlayRoot.querySelector('[data-au-next]'); if (nx) nx.disabled = false; return; }
  const f = e.target.closest('[data-au-fav]'); if (f){ const id = f.dataset.auFav; const adding = !c.favs.includes(id); c.favs = adding ? [...c.favs, id] : c.favs.filter(x=>x!==id); f.classList.toggle('s'); f.setAttribute('aria-pressed', adding);
    f.classList.remove('pop'); void f.offsetWidth; if (adding){ f.classList.add('pop'); for (let i=0;i<10;i++){ const p = document.createElement('i'); p.className='au-spark'; const a = (i/10)*Math.PI*2 + Math.random()*.5, d = 38 + Math.random()*34; p.style.setProperty('--dx', Math.cos(a)*d+'px'); p.style.setProperty('--dy', Math.sin(a)*d+'px'); p.style.background = ['#ff2e93','#ff9a5a','#fff','#ffd36b'][i%4]; f.appendChild(p); setTimeout(()=>p.remove(), 700); } }
    const fin = overlayRoot.querySelector('.au-btn[data-au-finish]'); if (fin) fin.textContent = c.favs.length ? 'Guardar y entrar' : 'Entrar a REALITY VAULT';
    const ft = overlayRoot.querySelector('.au-foot'); if (ft) ft.firstChild.textContent = (c.favs.length ? `${c.favs.length} elegido${c.favs.length>1?'s':''}` : 'Elegí los que quieras') + ' · '; return; }
  const fin = e.target.closest('[data-au-finish]'); if (fin){
    if (!fin.hasAttribute('data-skip') && c.favs.length && S.session){
      const rows = c.favs.filter(id => !S.myList.has(id)).map(id => ({ user_id: S.session.user.id, title_id: pfKey(id) }));
      if (rows.length){ const { error } = await S.sb.from('user_lists').insert(rows); if (!error){ S.myList = new Set([...rows.map(r=>pfStrip(r.title_id)), ...S.myList]); toast('Guardamos tus favoritas en Mi lista'); } }
    }
    // en un celular Android (web, no la app) ofrecemos instalar la app antes de entrar
    if (appOfferOk() && !c.appSeen){ c.appSeen = true; c.step = 5; c.msg = ''; renderAuth(); return; }
    await endSignup(c); return; }
  if (e.target.closest('[data-au-appskip]')){ await endSignup(c); return; }
});
document.addEventListener('keydown', e => { if (e.key === 'Enter' && S.authCtx?.mode === 'signup' && S.authCtx.step === 2 && S.authCtx.avatar && overlayRoot.querySelector('[data-au-next]') && !e.target.closest('button')){ e.preventDefault(); overlayRoot.querySelector('[data-au-next]').click(); } });
overlayRoot.addEventListener('submit', async e => {
  if (e.target.id !== 'authForm') return;
  e.preventDefault();
  const c = S.authCtx; const btn = e.target.querySelector('button[type="submit"]'); const msg = document.getElementById('authMsg');
  try {
    if (c.mode === 'signup' && c.step === 1){
      const email = document.getElementById('au-email').value.trim();
      if (!/^\S+@\S+\.\S+$/.test(email)){ msg.textContent = 'Revisá el email, no parece válido.'; return; }
      c.email = email; c.step = 2; c.msg = ''; renderAuth(); return;
    }
    btn.disabled = true; msg.textContent = '';
    if (c.mode === 'signup'){
      const name = document.getElementById('au-name').value.trim(); const password = document.getElementById('au-pass').value; c.name = name;
      if (!name){ msg.textContent = 'Decinos cómo te llamamos.'; btn.disabled = false; return; }
      if (password.length < 6){ msg.textContent = 'La contraseña necesita al menos 6 caracteres.'; btn.disabled = false; return; }
      const { data, error } = await S.sb.auth.signUp({ email:c.email, password, options:{ data:{ name, avatar:c.avatar||'', lang: window.RVI18N ? RVI18N.lang : 'es' } } });
      if (error) throw error;
      if (!data.session){ c.done = true; c.doneName = name; c.doneMsg = 'Te mandamos un email para confirmar tu cuenta. Abrilo, tocá el enlace y después ingresá.'; c.href=''; renderAuth(); return; }
      c.doneName = name; await afterLogin();
      if (c.titleId && c.reason === 'list' && !S.myList.has(c.titleId)) await toggleList(c.titleId);
      c.step = 4; renderAuth(); return;
    }
    const email = document.getElementById('au-email').value.trim(), password = document.getElementById('au-pass').value; c.email = email;
    const { error } = await S.sb.auth.signInWithPassword({ email, password });
    if (error) throw error;
    c.done = true; c.doneName = ''; c.doneMsg = 'Ya ingresaste.';
    await afterLogin();
    if (c.titleId && c.reason === 'list' && !S.myList.has(c.titleId)) await toggleList(c.titleId);
    if (!c.href){ closeDetail(); return; }
    renderAuth();
  } catch(err){
    const m = String(err.message||'');
    if (msg) msg.textContent = /Invalid login/i.test(m) ? 'Email o contraseña incorrectos.' : /already registered|already been registered/i.test(m) ? 'Ese email ya tiene una cuenta. Tocá “Ingresá”.' : /Email not confirmed/i.test(m) ? 'Tenés que confirmar tu email antes de ingresar. Revisá tu correo.' : /signups not allowed|Signups not allowed/i.test(m) ? 'El registro está desactivado por ahora.' : /rate limit/i.test(m) ? 'Demasiados intentos. Probá en unos minutos.' : (m || 'No se pudo completar.');
    if (btn) btn.disabled = false;
  }
});
async function afterLogin(){
  await checkOwner(); pfRestore(); await loadMyList(); await loadProgress(); render();
}
// remember what each user opens, for "Seguir viendo"
document.addEventListener('click', e => {
  const a = e.target.closest('a[data-watch][data-tid]');
  if (!a || !S.session) return;
  recordWatch(a.dataset.tid, a.dataset.s ?? null, a.dataset.e ?? null);
});
/* ---------- built-in player ---------- */
function embedFor(url){
  let u; try { u = new URL(url); } catch { return null; }
  const h = u.hostname.replace(/^(www|m)\./,'');
  let id = null;
  if (h === 'youtu.be') id = u.pathname.slice(1).split('/')[0];
  else if (h.endsWith('youtube.com') || h === 'youtube-nocookie.com'){
    id = u.searchParams.get('v');
    if (!id){ const m = u.pathname.match(/\/(embed|shorts|live|v)\/([\w-]{6,})/); if (m) id = m[2]; }
    if (!id && u.searchParams.get('list')) return { type:'iframe', provider:'YouTube', src:`https://www.youtube-nocookie.com/embed/videoseries?list=${encodeURIComponent(u.searchParams.get('list'))}&autoplay=1&rel=0` };
  }
  if (id){
    const t = parseInt(u.searchParams.get('t') || u.searchParams.get('start') || '0', 10);
    return { type:'iframe', provider:'YouTube', src:`https://www.youtube-nocookie.com/embed/${encodeURIComponent(id)}?autoplay=1&rel=0&modestbranding=1&playsinline=1${t ? '&start=' + t : ''}` };
  }
  if (h === 'vimeo.com' || h === 'player.vimeo.com'){
    const m = u.pathname.match(/(\d{5,})(?:\/([0-9a-f]{6,}))?/);
    if (m) return { type:'iframe', provider:'Vimeo', src:`https://player.vimeo.com/video/${m[1]}?autoplay=1${m[2] ? '&h=' + m[2] : (u.searchParams.get('h') ? '&h=' + u.searchParams.get('h') : '')}` };
  }
  if (h === 'drive.google.com'){
    const m = u.pathname.match(/\/file\/d\/([^/]+)/); const fid = m ? m[1] : u.searchParams.get('id');
    if (fid) return { type:'iframe', provider:'Google Drive', src:`https://drive.google.com/file/d/${encodeURIComponent(fid)}/preview` };
  }
  if (h === 'dailymotion.com' || h === 'dai.ly'){
    const m = h === 'dai.ly' ? [null, u.pathname.slice(1)] : u.pathname.match(/video\/([a-z0-9]+)/i);
    if (m && m[1]) return { type:'iframe', provider:'Dailymotion', src:`https://www.dailymotion.com/embed/video/${m[1]}?autoplay=1` };
  }
  if (h === 'ok.ru'){ const m = u.pathname.match(/video(?:embed)?\/(\d+)/); if (m) return { type:'iframe', provider:'OK', src:`https://ok.ru/videoembed/${m[1]}` }; }
  if (h === 'archive.org'){ const m = u.pathname.match(/\/(?:details|embed)\/(.+)/); if (m) return { type:'iframe', provider:'Internet Archive', src:`https://archive.org/embed/${m[1]}` }; }
  if (/\.(mp4|webm|ogv|ogg|mov|m4v|mkv)$/i.test(u.pathname)) return { type:'video', src:url, mkv:/\.mkv$/i.test(u.pathname) };
  if (/\.m3u8$/i.test(u.pathname)) return { type:'hls', src:url };
  if (/\.(ts|m2ts|mts)$/i.test(u.pathname)) return { type:'ts', src:url };
  // archivos propios (Cloudflare R2): siempre dentro del reproductor, nunca sueltos en una pestaña
  if (/\.r2\.dev$|\.r2\.cloudflarestorage\.com$/i.test(u.hostname)) return { type:'video', src:url };
  return { type:'iframe', src:url, generic:true };
}
let hlsLoading = null;
function loadHls(){
  if (window.Hls) return Promise.resolve(window.Hls);
  return hlsLoading ||= new Promise((res, rej) => { const sc = document.createElement('script'); sc.src = 'https://cdn.jsdelivr.net/npm/hls.js@1.5.15/dist/hls.min.js'; sc.onload = () => res(window.Hls); sc.onerror = rej; document.head.appendChild(sc); });
}
/* Archivos .ts (MPEG-TS): el navegador no los reproduce solo (por eso se descargaban).
   Se usa la copia ".web.mp4" si ya existe (la crea GitHub, igual que con los MKV);
   mientras tanto se reproducen con mpegts.js. */
let mtsLoading = null;
function loadMpegts(){
  if (window.mpegts) return Promise.resolve(window.mpegts);
  return mtsLoading ||= new Promise((res, rej) => { const sc = document.createElement('script'); sc.src = 'https://cdn.jsdelivr.net/npm/mpegts.js@1.7.3/dist/mpegts.min.js'; sc.onload = () => res(window.mpegts); sc.onerror = () => { mtsLoading = null; rej(); }; document.head.appendChild(sc); });
}
function playTs(v, src){
  return loadMpegts().then(m => {
    if (!v.isConnected) return;
    if (!m.isSupported()){ toast('Este navegador no puede reproducir archivos .ts. Probá con Chrome o Edge.', true); return; }
    const p = m.createPlayer({ type:'mpegts', isLive:false, url:src }, { enableWorker:true, lazyLoad:false });
    p.attachMediaElement(v); p.load(); const pr = p.play(); if (pr && pr.catch) pr.catch(() => {});
    v._hls = { destroy(){ try { p.destroy(); } catch {} } };
  }).catch(() => toast('No se pudo cargar el video', true));
}
function setTsSource(v, src){
  const alt = src.replace(/\.(ts|m2ts|mts)(?=[?#]|$)/i, '.web.mp4');
  const ctl = new AbortController(); const tm = setTimeout(() => ctl.abort(), 3000);
  fetch(alt, { method:'HEAD', signal: ctl.signal }).then(r => r.ok, () => false).then(ok => {
    clearTimeout(tm); if (!v.isConnected) return;
    if (ok) v.src = alt;
    else { playTs(v, src); toast('La versión completa de este video se está preparando. Mientras tanto se puede ver, pero sin adelantar.'); }
  });
}
function nextAfter(t, season, episode){
  if (!t || t.type !== 'serie' || season == null || season === '') return null;
  const eps = flatEpisodes(t).filter(x => safeUrl(x.e.url) && !seasonSoon(x.s) && !episodeSoon(x.e));
  const i = eps.findIndex(x => +x.s.number === +season && +x.e.number === +episode);
  return i >= 0 && i + 1 < eps.length ? eps[i + 1] : null;
}
/* ============ Reproductor propio de Reality Vault ============ */
/* ---------- Chromecast (y AirPlay en Safari) ----------
   El SDK de Google Cast se carga solo cuando abrís el reproductor. Se manda la copia web (MP4 H.264) cuando existe,
   que es lo que cualquier Chromecast pasa sin problemas, con los subtítulos .vtt y la imagen del título. */
let castReady = null;
function loadCast(){
  if (castReady) return castReady;
  castReady = new Promise(res => {
    window.__onGCastApiAvailable = ok => {
      if (!ok || !window.cast?.framework){ res(null); return; }
      try {
        cast.framework.CastContext.getInstance().setOptions({ receiverApplicationId: chrome.cast.media.DEFAULT_MEDIA_RECEIVER_APP_ID, autoJoinPolicy: chrome.cast.AutoJoinPolicy.ORIGIN_SCOPED });
        res(cast.framework.CastContext.getInstance());
      } catch { res(null); }
    };
    const sc = document.createElement('script'); sc.src = 'https://www.gstatic.com/cv/js/sender/v1/cast_sender.js?loadCastFramework=1'; sc.async = true;
    sc.onerror = () => res(null); document.head.appendChild(sc);
    setTimeout(() => res(null), 12000);
  });
  return castReady;
}
function rvCastAttach(video, rvp, o){
  const btn = rvp.querySelector('[data-a=cast]'); if (!btn) return null;
  const c = o.cast; let alive = true, ctx = null, player = null, ctl = null, saveT = 0;
  const fmt = t => { t = Math.max(0, Math.floor(t || 0)); const h = Math.floor(t / 3600), m = Math.floor(t % 3600 / 60), s = t % 60; return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(s).padStart(2, '0'); };
  // AirPlay (Safari / iPhone): el mismo botón abre la lista de televisores de Apple
  const air = !!window.WebKitPlaybackTargetAvailabilityEvent;
  if (air){
    video.disableRemotePlayback = false; video.setAttribute('x-webkit-airplay', 'allow');
    video.addEventListener('webkitplaybacktargetavailabilitychanged', e => { btn.hidden = e.availability !== 'available'; });
  }
  const ov = document.createElement('div'); ov.className = 'rvc'; ov.hidden = true;
  ov.innerHTML = `${c.image ? `<span class="rvc-bg" style="background-image:url('${esc(c.image)}')"></span>` : ''}<div class="rvc-c">
    <span class="rvc-k"><svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M2.5 17.5a3.5 3.5 0 0 1 3.5 3.5M2.5 13.6a7.4 7.4 0 0 1 7.4 7.4M2.5 9.7A11.3 11.3 0 0 1 13.8 21"/><path d="M5 6.5V5.4A1.4 1.4 0 0 1 6.4 4h13.2A1.4 1.4 0 0 1 21 5.4v13.2a1.4 1.4 0 0 1-1.4 1.4h-3.1"/></svg> <span class="rvc-dev">Transmitiendo</span></span>
    <b class="rvc-t">${esc(c.title)}</b>${c.sub ? `<span class="rvc-s">${esc(c.sub)}</span>` : ''}
    <div class="rvc-bar"><span class="rvc-cur">0:00</span><input type="range" min="0" max="1000" value="0" aria-label="Progreso"><span class="rvc-dur">0:00</span></div>
    <div class="rvc-btns"><button data-c="back" aria-label="Retroceder 10 segundos">−10</button><button data-c="play" class="rvc-play" aria-label="Pausar">❚❚</button><button data-c="fwd" aria-label="Adelantar 10 segundos">+10</button></div>
    <button class="rvc-stop" data-c="stop">Dejar de transmitir</button></div>`;
  rvp.appendChild(ov);
  const range = ov.querySelector('input'); let seeking = false;
  const paint = () => {
    if (!player || !alive) return;
    const d = player.duration || 0, t = player.currentTime || 0;
    ov.querySelector('.rvc-cur').textContent = fmt(t); ov.querySelector('.rvc-dur').textContent = fmt(d);
    if (!seeking && d) range.value = Math.round(t / d * 1000);
    ov.querySelector('.rvc-play').textContent = player.isPaused ? '▶' : '❚❚';
  };
  const show = on => {
    ov.hidden = !on; rvp.classList.toggle('casting', on); btn.classList.toggle('on', on);
    if (on){ ov.querySelector('.rvc-dev').textContent = 'Transmitiendo a ' + (ctx.getCurrentSession()?.getCastDevice()?.friendlyName || 'tu televisor'); }
  };
  const loadMedia = async session => {
    const url = c.url;
    if (!url){ toast('Este video no se puede transmitir', true); return; }
    const mi = new chrome.cast.media.MediaInfo(url, c.hls ? 'application/x-mpegurl' : 'video/mp4');
    mi.streamType = chrome.cast.media.StreamType.BUFFERED;
    const md = new chrome.cast.media.GenericMediaMetadata(); md.title = c.title; if (c.sub) md.subtitle = c.sub;
    if (c.image) md.images = [new chrome.cast.Image(c.image)];
    mi.metadata = md;
    const req = new chrome.cast.media.LoadRequest(mi);
    if (c.subs.length){
      mi.tracks = c.subs.map(([lang, name, u], i) => {
        const tr = new chrome.cast.media.Track(i + 1, chrome.cast.media.TrackType.TEXT);
        tr.trackContentId = u; tr.trackContentType = 'text/vtt'; tr.subtype = chrome.cast.media.TextTrackType.SUBTITLES; tr.name = name; tr.language = lang;
        return tr;
      });
      const st = new chrome.cast.media.TextTrackStyle(); st.backgroundColor = '#00000000'; st.edgeType = chrome.cast.media.TextTrackEdgeType.DROP_SHADOW; st.edgeColor = '#000000CC'; st.fontScale = 1.1;
      mi.textTrackStyle = st;
      const on = [...(video.textTracks || [])].find(t => t.mode === 'showing' || t.mode === 'hidden');
      const k = on ? c.subs.findIndex(x => x[0] === (on.language || '').slice(0, 2)) : -1;
      if (on) req.activeTrackIds = [Math.max(0, k) + 1];
    }
    req.currentTime = video.currentTime || 0; req.autoplay = true;
    try { await session.loadMedia(req); video.pause(); show(true); }
    catch (err){ toast('El televisor no pudo abrir este video' + (/\.(mkv|ts)([?#]|$)/i.test(url) ? ' (todavía se está preparando la versión liviana)' : ''), true); }
  };
  const onSession = e => {
    if (!alive) return;
    const S_ = cast.framework.SessionState;
    if (e.sessionState === S_.SESSION_STARTED) loadMedia(ctx.getCurrentSession());
    else if (e.sessionState === S_.SESSION_RESUMED){ if (player?.isMediaLoaded) show(true); }
    else if (e.sessionState === S_.SESSION_ENDED){
      const t = player?.savedPlayerState?.currentTime ?? player?.currentTime;
      show(false);
      if (t && isFinite(t)){ try { video.currentTime = t; } catch {} }
    }
  };
  const onChange = () => {
    paint();
    if (player?.isMediaLoaded && player.duration && Date.now() - saveT > 8000){ saveT = Date.now(); c.save(player.currentTime, player.duration); }
  };
  loadCast().then(cx => {
    if (!alive) return;
    if (!cx){ if (!air) btn.hidden = true; return; }
    ctx = cx; player = new cast.framework.RemotePlayer(); ctl = new cast.framework.RemotePlayerController(player);
    const upd = () => { btn.hidden = ctx.getCastState() === cast.framework.CastState.NO_DEVICES_AVAILABLE && !air; };
    ctx.addEventListener(cast.framework.CastContextEventType.CAST_STATE_CHANGED, upd); upd();
    ctx.addEventListener(cast.framework.CastContextEventType.SESSION_STATE_CHANGED, onSession);
    ctl.addEventListener(cast.framework.RemotePlayerEventType.ANY_CHANGE, onChange);
    // si ya había una transmisión abierta, se manda este video
    if (ctx.getCurrentSession()) loadMedia(ctx.getCurrentSession());
    btn._cleanup = () => { ctx.removeEventListener(cast.framework.CastContextEventType.CAST_STATE_CHANGED, upd); ctx.removeEventListener(cast.framework.CastContextEventType.SESSION_STATE_CHANGED, onSession); ctl.removeEventListener(cast.framework.RemotePlayerEventType.ANY_CHANGE, onChange); };
  });
  btn.addEventListener('click', e => {
    e.stopPropagation();
    if (ctx){ if (ctx.getCurrentSession()) loadMedia(ctx.getCurrentSession()); else ctx.requestSession().catch(() => {}); return; }
    if (air && video.webkitShowPlaybackTargetPicker) video.webkitShowPlaybackTargetPicker();
  });
  ov.addEventListener('click', e => {
    const b = e.target.closest('[data-c]'); if (!b || !ctl) return; e.stopPropagation();
    const a = b.dataset.c;
    if (a === 'play') ctl.playOrPause();
    else if (a === 'back' || a === 'fwd'){ player.currentTime = Math.max(0, Math.min(player.duration || 0, player.currentTime + (a === 'fwd' ? 10 : -10))); ctl.seek(); }
    else if (a === 'stop'){ if (player.duration) c.save(player.currentTime, player.duration); ctx.endCurrentSession(true); }
  });
  range.addEventListener('input', () => { seeking = true; if (player?.duration) ov.querySelector('.rvc-cur').textContent = fmt(range.value / 1000 * player.duration); });
  range.addEventListener('change', () => { seeking = false; if (player?.duration){ player.currentTime = range.value / 1000 * player.duration; ctl.seek(); } });
  ['pointerdown', 'dblclick', 'keydown'].forEach(ev => ov.addEventListener(ev, e => e.stopPropagation()));
  return () => { alive = false; if (player?.isMediaLoaded && player.duration) c.save(player.currentTime, player.duration); btn._cleanup?.(); ov.remove(); };
}
function rvPlayer(video, o = {}){
  const rvp = video.parentElement, root = video.closest('.player') || rvp;
  video.controls = false; video.removeAttribute('controls');
  // el enlace del archivo no se ofrece: sin menú de clic derecho, sin descargar ni transmitir desde el navegador
  video.setAttribute('controlsList', 'nodownload noremoteplayback'); video.disableRemotePlayback = true; video.setAttribute('draggable', 'false');
  const I = {
    play:'<svg viewBox="0 0 24 24"><path d="M7 4.8v14.4a.7.7 0 0 0 1 .6l12-7.2a.7.7 0 0 0 0-1.2L8 4.2a.7.7 0 0 0-1 .6z" fill="currentColor" stroke="none"/></svg>',
    pause:'<svg viewBox="0 0 24 24"><rect x="6" y="4.5" width="4.2" height="15" rx="1.3" fill="currentColor" stroke="none"/><rect x="13.8" y="4.5" width="4.2" height="15" rx="1.3" fill="currentColor" stroke="none"/></svg>',
    back:'<svg viewBox="0 0 24 24"><path d="M3.6 12a8.4 8.4 0 1 0 2.6-6.1"/><path d="M3.6 4.2v4.5h4.5"/><text x="12" y="15.4" text-anchor="middle" font-size="8.6" font-weight="700" fill="currentColor" stroke="none" font-family="system-ui,sans-serif">10</text></svg>',
    fwd:'<svg viewBox="0 0 24 24"><path d="M20.4 12a8.4 8.4 0 1 1-2.6-6.1"/><path d="M20.4 4.2v4.5h-4.5"/><text x="12" y="15.4" text-anchor="middle" font-size="8.6" font-weight="700" fill="currentColor" stroke="none" font-family="system-ui,sans-serif">10</text></svg>',
    vhigh:'<svg viewBox="0 0 24 24"><path d="M4 9.6h3.4L12 5.6v12.8l-4.6-4H4z"/><path d="M15.6 9.2a4.4 4.4 0 0 1 0 5.6M18.4 6.6a8.2 8.2 0 0 1 0 10.8"/></svg>',
    vlow:'<svg viewBox="0 0 24 24"><path d="M4 9.6h3.4L12 5.6v12.8l-4.6-4H4z"/><path d="M15.6 9.2a4.4 4.4 0 0 1 0 5.6"/></svg>',
    mute:'<svg viewBox="0 0 24 24"><path d="M4 9.6h3.4L12 5.6v12.8l-4.6-4H4z"/><path d="M16 9.6l5 4.8M21 9.6l-5 4.8"/></svg>',
    cc:'<svg viewBox="0 0 24 24"><rect x="3" y="5.5" width="18" height="13" rx="3.2"/><path d="M10.3 10.3a2.3 2.3 0 1 0 0 3.4M17 10.3a2.3 2.3 0 1 0 0 3.4"/></svg>',
    speed:'<svg viewBox="0 0 24 24"><path d="M4.6 17.6a8.4 8.4 0 1 1 14.8 0"/><path d="M12 13.4l3.9-4.4"/><circle cx="12" cy="13.6" r="1.1" fill="currentColor" stroke="none"/></svg>',
    fs:'<svg viewBox="0 0 24 24"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/></svg>',
    fsx:'<svg viewBox="0 0 24 24"><path d="M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5"/></svg>',
    big:'<svg viewBox="0 0 24 24"><path d="M7 4.8v14.4a.7.7 0 0 0 1 .6l12-7.2a.7.7 0 0 0 0-1.2L8 4.2a.7.7 0 0 0-1 .6z"/></svg>',
    next:'<svg viewBox="0 0 24 24"><path d="M6 5l9 7-9 7z"/><path d="M18 5v14"/></svg>',
    eps:'<svg viewBox="0 0 24 24"><rect x="3" y="5" width="18" height="4" rx="1"/><rect x="3" y="11" width="18" height="4" rx="1"/><rect x="3" y="17" width="12" height="3" rx="1"/></svg>'
  };
  const fmt0=t=>{t=Math.floor(t||0);const h=Math.floor(t/3600),m=Math.floor(t%3600/60),s=t%60;return (h?h+':'+String(m).padStart(2,'0'):m)+':'+String(s).padStart(2,'0')};
  rvp.insertAdjacentHTML('beforeend', `
    <div class="rvp-load">${o.bg ? `<span class="rvp-load-bg" style="background-image:url('${esc(o.bg)}')"></span>` : ''}
      <div class="rvp-load-c">${o.logo ? `<img class="rvp-load-logo" src="${esc(o.logo)}" alt="${esc(o.name || '')}">` : `<strong class="rvp-load-name">${esc(o.name || '')}</strong>`}
        ${o.line ? `<span class="rvp-load-ep">${esc(o.line)}</span>` : ''}<span class="rvp-ring"></span>
        <span class="rvp-load-h">${o.resumeAt ? 'Cargando · retomando en ' + fmt0(o.resumeAt) : 'Cargando'}</span></div></div>
    <button class="rvp-sound" hidden>${'<svg viewBox="0 0 24 24"><path d="M4 9.6h3.4L12 5.6v12.8l-4.6-4H4z"/><path d="M16 9.6l5 4.8M21 9.6l-5 4.8"/></svg>'} Activar sonido</button>
    <div class="rvp-pinfo" aria-hidden="true">${o.bg ? `<span class="rvp-pinfo-bg" style="background-image:url('${esc(o.bg)}')"></span>` : ''}<div class="rvp-pinfo-c"><span class="rvp-pinfo-k">Estás viendo</span>
      ${o.logo ? `<img src="${esc(o.logo)}" alt="">` : `<strong class="rvp-load-name">${esc(o.name || '')}</strong>`}${o.line ? `<h3>${esc(o.line)}</h3>` : ''}${o.desc ? `<p>${esc(o.desc)}</p>` : ''}</div></div>
    <div class="rvp-flash" aria-hidden="true"></div>
    ${o.eps && o.eps.length ? `<aside class="rvp-eps" hidden><div class="rvp-eps-h"><b>${esc(o.epsTitle || 'Capítulos')}</b><button class="rvp-b" data-a="epsx" aria-label="Cerrar">✕</button></div>
      <div class="rvp-eps-l">${o.eps.map(e => `<button class="rvp-ep${e.cur ? ' cur' : ''}" ${e.cur || !e.ok ? 'disabled' : ''} data-pl-next="${esc(o.tid)}" data-s="${esc(e.s)}" data-e="${esc(e.n)}">
        <span class="rvp-ep-t" ${e.thumb ? `style="background-image:url('${esc(e.thumb)}')"` : ''}>${e.cur ? '<i>Viendo</i>' : e.soon ? '<i>Próximamente</i>' : ''}</span>
        <span class="rvp-ep-x"><b>${esc(e.n + '. ' + (e.title || 'Episodio ' + e.n))}</b>${e.dur ? `<small>${esc(e.dur)}</small>` : ''}${e.desc ? `<em>${esc(e.desc)}</em>` : ''}</span></button>`).join('')}</div></aside>` : ''}
    <div class="rvp-hit"></div>
    <div class="rvp-subs" aria-hidden="true"></div>
    <div class="rvp-spin"></div>
    <button class="rvp-big" aria-label="Reproducir">${I.big}</button>
    <div class="rvp-err" hidden>No se pudo cargar el video.</div>
    <div class="rvp-menu" data-menu="cc" role="menu" hidden></div>
    <div class="rvp-menu" data-menu="speed" role="menu" hidden></div>
    <div class="rvp-topr">
        ${o.cast ? `<button class="rvp-b" data-a="cast" aria-label="Transmitir al televisor" title="Transmitir (Chromecast)" hidden><svg viewBox="0 0 24 24"><path d="M3 8V6.5A2.5 2.5 0 0 1 5.5 4h13A2.5 2.5 0 0 1 21 6.5v11a2.5 2.5 0 0 1-2.5 2.5H13"/><path d="M3 12.2a8.8 8.8 0 0 1 8.8 8.8M3 16.4a4.6 4.6 0 0 1 4.6 4.6"/><circle cx="3.7" cy="20.3" r=".9" fill="currentColor" stroke="none"/></svg></button>` : ''}
    </div>
    <div class="rvp-ui">
      <div class="rvp-meta"><div class="rvp-tt">${o.logo ? `<img src="${esc(o.logo)}" alt="${esc(o.name || '')}">` : `<strong>${esc(o.name || '')}</strong>`}${o.line ? `<span>${esc(o.line)}</span>` : ''}</div><span class="rvp-time">0:00</span></div>
      <div class="rvp-prog" role="slider" aria-label="Progreso del video" aria-valuemin="0" aria-valuemax="100" aria-valuenow="0">
        <div class="rvp-track"><i class="buf"></i><span class="rvp-marks"></span><i class="played"></i></div><b class="rvp-thumb"></b><span class="rvp-tip"><video class="rvp-pv" muted playsinline preload="none"></video><b>0:00</b></span>
      </div>
      <div class="rvp-row">
        <div class="rvp-l">
</div>
        <div class="rvp-c">
          <button class="rvp-b" data-a="back" aria-label="Retroceder 10 segundos">${I.back}</button>
          <button class="rvp-b rvp-pp" data-a="play" aria-label="Reproducir"></button>
          <button class="rvp-b" data-a="fwd" aria-label="Adelantar 10 segundos">${I.fwd}</button>
        </div>
        <div class="rvp-r">
          <div class="rvp-vol"><button class="rvp-b" data-a="mute" aria-label="Silenciar"></button><input type="range" min="0" max="1" step="0.02" value="1" aria-label="Volumen"></div>
          <button class="rvp-b" data-a="speed" aria-label="Velocidad">${I.speed}</button>
          <button class="rvp-b" data-a="cc" aria-label="Subtítulos" hidden>${I.cc}</button>
          ${o.report ? `<button class="rvp-b" data-a="rep" aria-label="Avisar un problema" title="Avisar un problema">${REP_IC}</button>` : ''}
          <button class="rvp-b" data-a="full" aria-label="Pantalla completa"></button>
        </div>
      </div>
    </div>`);

  const $ = s => rvp.querySelector(s);
  const hit=$('.rvp-hit'), subs=$('.rvp-subs'), big=$('.rvp-big'), err=$('.rvp-err');
  const prog=$('.rvp-prog'), played=$('.played'), buf=$('.buf'), thumb=$('.rvp-thumb'), tip=$('.rvp-tip'), time=$('.rvp-time');
  const vol=$('.rvp-vol input'), bPlay=$('[data-a=play]'), bMute=$('[data-a=mute]'), bCC=$('[data-a=cc]'), bSpeed=$('[data-a=speed]'), bFull=$('[data-a=full]');
  const mCC=$('[data-menu=cc]'), mSp=$('[data-menu=speed]');

  const L=[]; const on=(t,e,f,o)=>{t.addEventListener(e,f,o);L.push([t,e,f,o])};
  on(rvp,'contextmenu',e=>e.preventDefault()); on(rvp,'dragstart',e=>e.preventDefault());
  let dragging=false, dragRatio=0, raf=0, idleT=0, clickT=0, busyT=0, lastType='mouse', wasIdle=false;
  const fmt=t=>{if(!isFinite(t)||t<0)t=0;t=Math.floor(t);const h=Math.floor(t/3600),m=Math.floor(t%3600/60),s=t%60;return (h?h+':'+String(m).padStart(2,'0'):m)+':'+String(s).padStart(2,'0')};
  const dur=()=>isFinite(video.duration)?video.duration:0;

  /* --- progreso --- */
  const paint=r=>{const p=(Math.min(1,Math.max(0,r))*100).toFixed(3)+'%';played.style.width=p;thumb.style.left=p;prog.setAttribute('aria-valuenow',Math.round(r*100))};
  const tick=()=>{const d=dur();const r=d?(dragging?dragRatio:video.currentTime/d):0;paint(r);time.textContent=d?'-'+fmt(Math.max(0,d-(dragging?dragRatio*d:video.currentTime))):''};
  const loop=()=>{tick();raf=requestAnimationFrame(loop)};
  const buffered=()=>{const b=video.buffered,t=video.currentTime,d=dur();let end=0;for(let i=0;i<b.length;i++){if(b.start(i)<=t+.5&&b.end(i)>=t)end=Math.max(end,b.end(i))}buf.style.width=(d?Math.min(100,end/d*100):0)+'%'};
  const rOf=e=>{const r=prog.getBoundingClientRect();return Math.min(1,Math.max(0,(e.clientX-r.left)/r.width))};
  const tipT=tip.querySelector('b'), pv=tip.querySelector('video');
  // vista previa al pasar por la barra: una copia silenciosa del video que salta al minuto (solo archivos directos)
  let pvOk=false, pvT=0, pvWant=-1;
  const pvSrc=()=>{const u=video.currentSrc||'';return /^https?:/.test(u)&&!/\.(mkv|ts|m2ts|mts)([?#]|$)/i.test(u)?u:''};
  on(video,'loadedmetadata',()=>{const u=pvSrc();pvOk=!!u&&matchMedia('(hover:hover)').matches;tip.classList.toggle('pv',pvOk);if(pvOk&&pv.src!==u){pv.src=u}});
  const pvSeek=t=>{pvWant=t;clearTimeout(pvT);pvT=setTimeout(()=>{if(pvOk&&pv.readyState>=1)try{pv.currentTime=pvWant}catch(_){}else if(pvOk){pv.preload='metadata';pv.load()}},90)};
  on(pv,'loadedmetadata',()=>{if(pvWant>=0)try{pv.currentTime=pvWant}catch(_){}});
  const moveTip=e=>{const r=rOf(e),w=prog.clientWidth,half=pvOk?88:30;tipT.textContent=fmt(r*dur());tip.style.left=Math.min(w-half,Math.max(half,r*w))+'px';if(pvOk&&dur())pvSeek(r*dur())};
  on(prog,'pointerdown',e=>{if(e.button>0)return;dragging=true;prog.classList.add('drag');try{prog.setPointerCapture(e.pointerId)}catch(_){}dragRatio=rOf(e);tick();moveTip(e)});
  on(prog,'pointermove',e=>{moveTip(e);if(dragging){dragRatio=rOf(e);tick()}});
  on(prog,'pointerup',e=>{if(!dragging)return;dragging=false;prog.classList.remove('drag');if(dur())video.currentTime=rOf(e)*dur();tick()});
  on(prog,'pointercancel',()=>{dragging=false;prog.classList.remove('drag')});
  on(video,'progress',buffered); on(video,'timeupdate',buffered);
  on(video,'loadedmetadata',()=>{tick();buffered()}); on(video,'durationchange',tick);
  const marks=$('.rvp-marks');
  const drawMarks=()=>{const d=dur();marks.innerHTML=d?(o.skips||[]).map(k=>`<i style="left:${Math.min(100,k.from/d*100)}%;width:${Math.max(.4,Math.min(100,(k.to-k.from)/d*100))}%" title="${esc(k.label)}"></i>`).join(''):''};
  on(video,'durationchange',drawMarks); on(video,'loadedmetadata',drawMarks);

  /* --- reproducir / pausar --- */
  const toggle=()=>{if(video.ended)video.currentTime=0;video.paused?video.play().catch(()=>{}):video.pause()};
  const seek=d=>{if(!dur())return;video.currentTime=Math.min(dur(),Math.max(0,video.currentTime+d));tick()};
  const sync=()=>{const p=video.paused;rvp.classList.toggle('paused',p);bPlay.innerHTML=p?I.play:I.pause;bPlay.setAttribute('aria-label',p?'Reproducir':'Pausar');big.setAttribute('aria-label',p?'Reproducir':'Pausar');cancelAnimationFrame(raf);if(!p)loop();else tick()};
  on(video,'play',sync);on(video,'pause',sync);on(video,'ended',sync);on(video,'playing',sync);

  /* --- volumen --- */
  const saveVol=()=>{try{localStorage.setItem('rv.vol',JSON.stringify({v:video.volume,m:video.muted}))}catch(_){}};
  try{const d=JSON.parse(localStorage.getItem('rv.vol')||'null');if(d){video.volume=d.v;video.muted=!!d.m}}catch(_){}
  const syncVol=()=>{const v=video.muted?0:video.volume;vol.value=v;vol.style.setProperty('--v',(v*100)+'%');bMute.innerHTML=v===0?I.mute:v<.5?I.vlow:I.vhigh;bMute.setAttribute('aria-label',v===0?'Activar sonido':'Silenciar')};
  const setVol=d=>{video.muted=false;video.volume=Math.min(1,Math.max(0,(video.muted?0:video.volume)+d))};
  const mute=()=>{video.muted=!video.muted;if(!video.muted&&video.volume===0)video.volume=.5};
  on(video,'volumechange',()=>{syncVol();saveVol()});
  on(vol,'input',()=>{video.volume=+vol.value;video.muted=+vol.value===0});

  /* --- subtítulos (se dibujan acá, no con los del navegador) --- */
  let tracks=[],cur=null,ccOn=true;
  try{ccOn=localStorage.getItem('rv.cc')!=='0'}catch(_){}
  const saveCC=()=>{try{localStorage.setItem('rv.cc',ccOn?'1':'0')}catch(_){}};
  const renderCue=()=>{
    subs.textContent='';
    const cfg=subCfg();subs.classList.toggle('cc',cfg.style!=='classic');
    if(!cur||!ccOn||!cur.activeCues)return;
    if(cfg.style!=='classic'){
      const st=ccStyleOf(cfg.style);
      const txt=[...cur.activeCues].map(c=>{const b=document.createElement('div');b.appendChild(c.getCueAsHTML());return b.textContent}).join('\n').trim();
      if(!txt)return;
      subs.innerHTML=`<div class="lvp-43">${ccHtml({...st,bottom:st.bottom+cfg.lift},false,ccLinesWeb(txt,st.max||(st.mono?32:42),!!st.upper),cfg.scale)}</div>`;
      return;
    }
    [...cur.activeCues].forEach(c=>{
      const box=document.createElement('div');box.appendChild(c.getCueAsHTML());
      box.innerHTML.split(/\r?\n/).map(s=>s.trim()).filter(Boolean).forEach(l=>{const s=document.createElement('div');s.className='ln';s.innerHTML=l;subs.appendChild(s)});
    });
  };
  const applyCC=()=>{
    tracks.forEach(t=>{t.oncuechange=null;t.mode=(t===cur)?'hidden':'disabled'});
    if(cur)cur.oncuechange=renderCue;
    bCC.classList.toggle('on',ccOn&&!!cur);renderCue();
  };
  const loadTracks=()=>{
    tracks=[...video.textTracks].filter(t=>t.kind==='subtitles'||t.kind==='captions');
    bCC.hidden=tracks.length===0;
    if(!cur||!tracks.includes(cur)){let l='';try{l=localStorage.getItem('rv.subLang')||''}catch(_){}l=l||(document.documentElement.lang||'es').slice(0,2);cur=tracks.find(t=>(t.language||'').slice(0,2)===l)||tracks[0]||null}
    applyCC();
  };
  const toggleCC=()=>{ccOn=!ccOn;saveCC();applyCC()};
  on(video.textTracks,'addtrack',loadTracks);
  on(video.textTracks,'change',()=>{[...video.textTracks].forEach(t=>{if(t.mode==='showing')t.mode='hidden'})});
  on(video,'loadedmetadata',loadTracks);

  /* --- menús --- */
  const menus=[mCC,mSp];
  const menuOpen=()=>menus.some(m=>!m.hidden);
  const closeMenus=()=>menus.forEach(m=>m.hidden=true);
  const item=(m,label,checked,fn)=>{const b=document.createElement('button');b.type='button';b.setAttribute('role','menuitemradio');b.setAttribute('aria-checked',checked);b.textContent=label;b.addEventListener('click',()=>{fn();closeMenus()});m.appendChild(b)};
  const openMenu=m=>{const was=!m.hidden;closeMenus();if(was)return;
    m.textContent='';
    if(m===mCC){const h=document.createElement('h4');h.textContent='Subtítulos';m.appendChild(h);
      item(m,'Desactivados',!ccOn||!cur,()=>{ccOn=false;saveCC();applyCC()});
      tracks.forEach(t=>item(m,t.label||t.language||'Subtítulos',ccOn&&t===cur,()=>{cur=t;ccOn=true;saveCC();try{if(t.language)localStorage.setItem('rv.subLang',t.language.slice(0,2))}catch(_){}applyCC()}));
    }else{const h=document.createElement('h4');h.textContent='Velocidad';m.appendChild(h);
      [.5,.75,1,1.25,1.5,2].forEach(r=>item(m,r===1?'Normal':r+'x',video.playbackRate===r,()=>{video.playbackRate=r;bSpeed.classList.toggle('on',r!==1)}));
    }
    m.hidden=false;
  };
  on(document,'pointerdown',e=>{if(menuOpen()&&!e.target.closest('.rvp-menu,[data-a=cc],[data-a=speed]'))closeMenus()});

  /* --- pantalla completa --- */
  const isFS=()=>document.fullscreenElement||document.webkitFullscreenElement;
  const toggleFS=()=>{
    if(isFS()){(document.exitFullscreen||document.webkitExitFullscreen).call(document)}
    else if(root.requestFullscreen)root.requestFullscreen().catch(()=>{});
    else if(root.webkitRequestFullscreen)root.webkitRequestFullscreen();
    else if(video.webkitEnterFullscreen)video.webkitEnterFullscreen();
  };
  on(document,'fullscreenchange',()=>{bFull.innerHTML=isFS()?I.fsx:I.fs});
  on(document,'webkitfullscreenchange',()=>{bFull.innerHTML=isFS()?I.fsx:I.fs});

  /* --- controles se esconden solos --- */
  const wake=()=>{root.classList.remove('idle');clearTimeout(idleT);idleT=setTimeout(maybeIdle,2800)};
  const maybeIdle=()=>{if(video.paused||dragging||menuOpen()||rvp.querySelector('.rvp-ui:hover')||(eps&&!eps.hidden)){idleT=setTimeout(maybeIdle,1500);return}root.classList.add('idle')};
  on(root,'pointermove',wake);on(root,'pointerdown',wake);on(root,'keydown',wake);

  /* --- botones --- */
  on(rvp,'click',e=>{
    const b=e.target.closest('[data-a]');if(!b)return;
    const a=b.dataset.a;
    if(a==='play')toggle();else if(a==='back')seek(-10);else if(a==='fwd')seek(10);else if(a==='mute')mute();
    else if(a==='full')toggleFS();else if(a==='rep')o.report();else if(a==='speed')openMenu(mSp);
    else if(a==='cc'){if(tracks.length===1)toggleCC();else openMenu(mCC)}
    else if(a==='eps')epsOpen(eps&&eps.hidden);else if(a==='epsx')epsOpen(false);
    if(e.detail)b.blur();
  });
  on(big,'click',()=>{toggle();if(big.blur)big.blur()});

  /* --- clic sobre el video --- */
  on(hit,'pointerdown',e=>{lastType=e.pointerType;wasIdle=root.classList.contains('idle')});
  on(hit,'click',event=>{
    if(menuOpen()){closeMenus();return}
    if(lastType==='touch'){
      const now=Date.now(),x=(event&&event.clientX)||0;
      if(now-lastTap<320&&Math.abs(x-lastX)<120){const d=x<rvp.clientWidth/2?-10:10;seek(d);flashIt(d);lastTap=0;return}
      lastTap=now;lastX=x;
      if(wasIdle)wake();
      else if(!video.paused){root.classList.add('idle');clearTimeout(idleT)}
      return;
    }
    clearTimeout(clickT);clickT=setTimeout(toggle,220);
  });
  on(hit,'dblclick',()=>{clearTimeout(clickT);toggleFS()});

  /* --- teclado --- */
  on(document,'keydown',e=>{
    if(e.defaultPrevented||e.ctrlKey||e.metaKey||e.altKey)return;
    if(e.target.closest&&e.target.closest('input[type=text],textarea,select'))return;
    const k=e.key;
    if(e.target===vol&&k.indexOf('Arrow')===0)return;
    let used=true;
    switch(k){
      case ' ':case 'k':case 'K':toggle();break;
      case 'ArrowLeft':case 'j':case 'J':seek(-10);break;
      case 'ArrowRight':case 'l':case 'L':seek(10);break;
      case 'ArrowUp':setVol(.05);break;
      case 'ArrowDown':setVol(-.05);break;
      case 'm':case 'M':mute();break;
      case 'f':case 'F':toggleFS();break;
      case 'c':case 'C':if(tracks.length)toggleCC();break;
      case 'Escape':if(eps&&!eps.hidden){epsOpen(false);break}used=false;break;
      default:used=false;
    }
    if(used){e.preventDefault();wake()}
  });

  /* --- pantalla de carga: se va recién cuando el video arranca de verdad (nunca más la imagen quieta en pausa) --- */
  const load=$('.rvp-load'), sound=$('.rvp-sound'), pinfo=$('.rvp-pinfo'), flash=$('.rvp-flash'), eps=$('.rvp-eps');
  let started=false, autoTried=false, pinfoT=0;
  rvp.classList.add('starting');
  const ready=()=>{if(started)return;started=true;rvp.classList.remove('starting');load.classList.add('out');setTimeout(()=>load.remove(),700)};
  on(video,'playing',ready);
  on(video,'timeupdate',()=>{if(!started&&video.currentTime>0&&!video.paused)ready()});
  // si el navegador no deja arrancar con sonido, arranca en silencio y ofrece activarlo
  const tryPlay=()=>{if(autoTried||started)return;autoTried=true;
    const p=video.play(); if(!p||!p.catch)return;
    p.catch(err=>{ if(err&&err.name==='NotAllowedError'){ video.muted=true; video.play().then(()=>{sound.hidden=false}).catch(()=>{ready();rvp.classList.add('paused')}) } });
  };
  if(!o.party){on(video,'canplay',tryPlay); on(video,'loadeddata',tryPlay);}
  else { on(video,'loadeddata',()=>{ if(video.paused){ ready(); rvp.classList.add('paused'); } }); on(video,'seeked',()=>{ if(video.paused&&!started){ ready(); rvp.classList.add('paused'); } }); }
  on(sound,'click',e=>{e.stopPropagation();video.muted=false;if(video.volume===0)video.volume=.8;sound.hidden=true});
  on(video,'volumechange',()=>{if(!video.muted)sound.hidden=true});
  // en pausa, a los segundos aparece "Estás viendo" con la sinopsis (como Netflix); cualquier movimiento lo esconde
  const pinfoArm=()=>{clearTimeout(pinfoT);pinfo.classList.remove('on');if(started&&video.paused&&!video.ended&&(o.desc||o.line))pinfoT=setTimeout(()=>{if(video.paused&&!menuOpen()&&!dragging)pinfo.classList.add('on')},4000)};
  on(video,'pause',pinfoArm);on(video,'play',()=>{clearTimeout(pinfoT);pinfo.classList.remove('on')});
  on(root,'pointermove',()=>{if(video.paused)pinfoArm()});
  // lista de capítulos
  const epsOpen=v=>{if(!eps)return;eps.hidden=!v;rvp.classList.toggle('eps-on',v);if(v){const c=eps.querySelector('.cur');if(c)c.scrollIntoView({block:'center'})}};
  // doble toque a los costados en el celular: ±10 s
  let lastTap=0,lastX=0;
  const flashIt=d=>{flash.className='rvp-flash '+(d<0?'l':'r');flash.textContent=(d<0?'−':'+')+'10 s';void flash.offsetWidth;flash.classList.add('go')};

  /* --- cargando / error --- */
  const busy=v=>{clearTimeout(busyT);if(v)busyT=setTimeout(()=>rvp.classList.add('busy'),350);else rvp.classList.remove('busy')};
  on(video,'waiting',()=>busy(true));on(video,'seeking',()=>busy(true));
  ['playing','canplay','seeked','pause','loadeddata'].forEach(ev=>on(video,ev,()=>busy(false)));
  on(video,'error',()=>{ready();busy(false);err.textContent = /\.mkv(\?|#|$)/i.test(video.currentSrc||video.src||'') ? 'Este navegador no puede reproducir este archivo MKV (o su códec de video o audio). Probá con Chrome o Edge en la compu, o mirá en la app de la TV.' : 'No se pudo cargar el video.'; err.hidden=false});
  on(video,'loadeddata',()=>{err.hidden=true});
  // Si el video corre pero el navegador no decodifica el audio (AC3 / E-AC3 / DTS / TrueHD), avisa claro en vez de quedar mudo.
  let audioChecked = false;
  on(video,'playing',()=>{ if (audioChecked) return; audioChecked = true; setTimeout(()=>{
    if (video.paused || video.muted || video.currentTime < 1 || typeof video.webkitAudioDecodedByteCount !== 'number') return;
    if (video.webkitAudioDecodedByteCount === 0) toast('Este archivo tiene un audio (AC3, DTS o similar) que el navegador no puede reproducir. Para la web hay que subir el video con audio AAC.', true);
  }, 3500); });

  syncVol();sync();bFull.innerHTML=I.fs;loadTracks();wake();
  const castOff = o.cast ? rvCastAttach(video, rvp, o) : null;
  return {destroy(){castOff&&castOff();L.forEach(([t,e,f,oo])=>t.removeEventListener(e,f,oo));cancelAnimationFrame(raf);clearTimeout(idleT);clearTimeout(clickT);clearTimeout(busyT);clearTimeout(pinfoT);clearTimeout(pvT);try{pv.removeAttribute('src');pv.load()}catch(_){}tracks.forEach(t=>{t.oncuechange=null});root.classList.remove('idle')}};
}
let playerRoot = null;
let plSess = null;
function endPlayerSession(){
  if (!plSess) return;
  const { v, tid, s, e, rv, timer, off, ready } = plSess; plSess = null;
  clearInterval(timer); off();
  if (ready() && tid && v.duration) savePos(tid, s, e, v.currentTime, v.duration);
  rv?.destroy(); v._hls?.destroy();
}
function openPlayer({ url, tid, s: season, e: episode, x, direct, restart, trailer, party, at }){
  const [xt, xsn, xi] = x ? String(x).split(':') : [];
  const t = tid ? byId(tid) : xt ? byId(xt) : null;
  if (!trailer && !S.session && S.sb){ openAuth({ reason:'watch', href: t ? watchHref(t, season, episode, x ? { s: xsn, i: xi } : null) : '/', tid: tid || '', s: season ?? '', e: episode ?? '', x: x || '' }); return; }
  if (!url) url = playUrl({ tid, s: season, e: episode, x });
  if (t && t.type === 'serie' && !x && (season === '' || season == null)){ const tg = playTarget(t); if (tg){ season = tg.season; episode = tg.episode; } }
  if (!url){ toast('Este video todavía no está disponible.', true); return; }
  const emb = embedFor(url); if (!emb) return;
  endPlayerSession();
  const native = emb.type !== 'iframe';
  let sub = '', subsUrl = '', subsEnUrl = '';
  if (t && t.type === 'serie' && season !== '' && season != null){
    const ep = flatEpisodes(t).find(x => +x.s.number === +season && +x.e.number === +episode)?.e;
    sub = `T${season}:E${episode}${ep?.title ? ' · ' + ep.title : ''}`;
    subsUrl = safeUrl(ep?.subs); subsEnUrl = safeUrl(ep?.subsEn);
  } else if (t && t.type !== 'serie'){ subsUrl = safeUrl(t.subs); subsEnUrl = safeUrl(t.subsEn); }
  let skips = [];
  if (t && t.type === 'serie' && season !== '' && season != null) skips = skipsOf(flatEpisodes(t).find(x => +x.s.number === +season && +x.e.number === +episode)?.e);
  else if (t && t.type !== 'serie') skips = skipsOf(t);
  if (x && t){ const xe = xList(t, xsn)[+xi]; sub = 'Extra' + (xe?.title ? ' · ' + xe.title : ''); subsUrl = safeUrl(xe?.subs); subsEnUrl = safeUrl(xe?.subsEn); skips = skipsOf(xe); }
  // tráiler: mismo reproductor, sin guardar progreso ni capítulos
  if (trailer){ sub = 'Tráiler'; subsUrl = safeUrl(t?.trailerSubs); subsEnUrl = ''; skips = []; }
  const nx = x || trailer ? null : nextAfter(t, season, episode);
  if (!playerRoot){ playerRoot = document.createElement('div'); playerRoot.id = 'playerRoot'; document.body.appendChild(playerRoot); }
  const media = emb.type === 'iframe'
    ? `<iframe src="${esc(emb.src)}" title="${esc(t?.title || 'Video')}" allow="autoplay; fullscreen; picture-in-picture; encrypted-media; clipboard-write" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"></iframe>`
    : `<div class="rvp"><video id="plVideo" autoplay playsinline preload="auto" ${subsUrl || subsEnUrl ? 'crossorigin="anonymous"' : ''}>${subsUrl ? `<track kind="subtitles" src="${esc(subsUrl)}" srclang="es" label="Español" default>` : ''}${subsEnUrl ? `<track kind="subtitles" src="${esc(subsEnUrl)}" srclang="en" label="Inglés" ${subsUrl ? '' : 'default'}>` : ''}</video></div>`;
  // Subtítulos que no son .vtt (un .srt, o un .txt con formato SRT): se pasan a WebVTT, que es lo único que lee el navegador.
  [['es', subsUrl], ['en', subsEnUrl]].filter(([, u]) => u && !/\.vtt([?#]|$)/i.test(u)).forEach(([lang, u]) => setTimeout(async () => {
    try {
      const tr = playerRoot.querySelector(`#plVideo track[srclang="${lang}"]`); if (!tr) return;
      let txt = (await (await fetch(u)).text()).replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
      if (!/^\s*WEBVTT/.test(txt)){ if (!txt.includes('-->')) return; txt = 'WEBVTT\n\n' + txt.replace(/(\d{1,2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2'); }
      tr.src = URL.createObjectURL(new Blob([txt], { type:'text/vtt' }));
    } catch(_){}
  }, 0));
  playerRoot.innerHTML = `<div class="player${native ? ' rv' : ''}" role="dialog" aria-modal="true" aria-label="Reproductor">
    <div class="pl-top">
      <button class="pl-btn" data-pl-close aria-label="Volver">←</button>${native && t?.rating ? `<i class="pl-sep"></i><span class="pl-age">${esc(t.rating)}</span>` : ''}
      <div class="pl-title">${t?.logo && safeUrl(t.logo) ? `<img class="pl-logo" src="${esc(t.logo)}" alt="${esc(t.title || '')}">` : `<strong>${esc(t?.title || '')}</strong>`}${sub ? `<span>${esc(sub)}</span>` : ''}</div>
      ${nx && !native ? `<button class="pl-next" data-pl-next="${esc(t.id)}" data-s="${esc(nx.s.number)}" data-e="${esc(nx.e.number)}">Siguiente episodio ›</button>` : ''}
      <button class="pl-btn" data-pl-full aria-label="Pantalla completa">⛶</button>
    </div>
    <div class="pl-stage">${media}</div>
    ${emb.generic && !/\.r2\.dev\//i.test(url) ? `<p class="pl-note">Si el video no carga, <a href="${esc(url)}" target="_blank" rel="noopener">abrilo en otra pestaña</a>.</p>` : ''}
  </div>`;
  document.body.style.overflow = 'hidden';
  // en la Watch Party la dirección sigue siendo la de la sala (/watchparty/CODIGO)
  const vpath = party ? location.pathname : t && !trailer ? watchHref(t, season, episode, x ? { s: xsn, i: xi } : null) : location.pathname;
  if (direct) S.playerDirect = true;
  if (!S.playerOpen && !direct) history.pushState({ player:true }, '', vpath); else history.replaceState(direct ? null : { player:true }, '', vpath);
  S.playerOpen = true;
  const v = playerRoot.querySelector('#plVideo');
  if (v){
    if (emb.type === 'video' && hasWebCopy(emb.src)){
      // MKV (o un MP4/MOV subido en 4K): si ya existe la copia para la web (".web.mp4", la crea GitHub automáticamente), se usa esa
      const alt = webCopyOf(emb.src), isMkv = /\.mkv([?#]|$)/i.test(emb.src);
      const ctl = new AbortController(); const tm = setTimeout(() => ctl.abort(), 3000);
      fetch(alt, { method: 'HEAD', signal: ctl.signal }).then(r => r.ok, () => false).then(ok => {
        clearTimeout(tm); if (!v.isConnected) return;
        v.src = ok ? alt : emb.src; v.dataset.castSrc = v.src;
        if (!ok && isMkv) toast('La versión web de este video se está preparando. Si no se escucha, probá en unos minutos.');
      });
    }
    else if (emb.type === 'video'){ v.src = emb.src; v.dataset.castSrc = emb.src; }
    else if (emb.type === 'ts'){ setTsSource(v, emb.src); v.dataset.castSrc = emb.src.replace(/\.(ts|m2ts|mts)(?=[?#]|$)/i, '.web.mp4'); }
    else if (v.canPlayType('application/vnd.apple.mpegurl')){ v.src = emb.src; v.dataset.castSrc = emb.src; }
    else if ((v.dataset.castSrc = emb.src, v.dataset.castHls = '1')) loadHls().then(Hls => { if (!v.isConnected) return; const hls = new Hls(); hls.loadSource(emb.src); hls.attachMedia(v); v._hls = hls; }).catch(() => toast('No se pudo cargar el video', true));
    // volver al minuto donde lo dejaste, y guardar el minuto mientras mirás
    const saved = tid && !restart && !trailer ? getPos(tid, season, season === '' ? null : episode) : null;
    // datos para la pantalla de carga, la pausa ("Estás viendo") y la lista de capítulos
    const isEp = t && t.type === 'serie' && season !== '' && season != null && !x;
    const curEp = isEp ? flatEpisodes(t).find(z => +z.s.number === +season && +z.e.number === +episode) : null;
    const xe = x && t ? xList(t, xsn)[+xi] : null;
    const curSeason = curEp ? curEp.s : null;
    const rv = rvPlayer(v, {
      cast: {
        get url(){ return v.dataset.castSrc || (v.currentSrc && !v.currentSrc.startsWith('blob:') ? v.currentSrc : ''); },
        get hls(){ return v.dataset.castHls === '1' || /\.m3u8([?#]|$)/i.test(v.dataset.castSrc || ''); },
        subs: [['es', 'Español', subsUrl], ['en', 'Inglés', subsEnUrl]].filter(x => x[2] && /\.vtt([?#]|$)/i.test(x[2])),
        title: t?.title || '', sub, image: safeUrl(t?.backdrop) || safeUrl(t?.bannerImage) || safeUrl(t?.poster),
        save: (pos, d) => { if (tid && !trailer && d) savePos(tid, season, episode, pos, d); }
      },
      tid: t?.id || '', name: t?.title || '', logo: safeUrl(t?.logo), party: !!party,
      bg: safeUrl(t?.playerBg) || safeUrl(t?.backdrop) || safeUrl(t?.bannerImage) || safeUrl(t?.poster),
      line: sub, desc: (curEp ? curEp.e.description : xe ? xe.description : t?.description) || '',
      mid: t ? `<b>${esc(t.title || '')}</b>${trailer ? ' · Tráiler' : isEp ? ' · T' + esc(season) + ':E' + esc(episode) : x ? ' · Extra' : ''}` : '',
      resumeAt: at || (posResumable(saved) ? saved.t : 0), skips,
      report: t && !trailer && S.av.on ? () => repOpen({ tid: t.id, s: season, e: episode, x, video: v }) : null,
      next: nx ? { s: nx.s.number, e: nx.e.number } : null,
      epsTitle: curSeason ? (curSeason.title ? curSeason.title : 'Temporada ' + curSeason.number) : '',
      eps: curSeason ? (curSeason.episodes || []).map(e => ({ s: curSeason.number, n: e.number, title: e.title, dur: e.duration, desc: e.description, thumb: safeUrl(e.thumb),
        cur: +e.number === +episode, soon: itemSoon(t, curSeason, e), ok: !!safeUrl(e.url) && !itemSoon(t, curSeason, e) })) : []
    });
    let isReady = false;
    v.addEventListener('loadedmetadata', () => {
      if (at && at < v.duration) v.currentTime = at;
      else if (posResumable(saved) && v.duration && saved.t < v.duration - 45) v.currentTime = saved.t;
      isReady = true;
    }, { once:true });
    const save = () => { if (isReady && tid && !trailer && v.duration) savePos(tid, season, episode, v.currentTime, v.duration); };
    const hidden = () => { if (document.hidden) save(); };
    v.addEventListener('pause', save); v.addEventListener('ended', save);
    document.addEventListener('visibilitychange', hidden); window.addEventListener('pagehide', save);
    // botón "Saltear intro / resumen": visible durante el tramo, lleva al minuto elegido
    if (skips.length){
      const sk = document.createElement('button'); sk.className = 'pl-skip'; sk.hidden = true;
      playerRoot.querySelector('.player').appendChild(sk);
      let cur = null;
      const upd = () => {
        const tt = v.currentTime, k = skips.find(z => tt >= z.from && tt < z.to - 0.5) || null;
        if (k === cur) return; cur = k; sk.hidden = !k;
        if (k) sk.innerHTML = `${esc(k.label)}<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="M5 5l8 7-8 7zM14 5l8 7-8 7z" fill="currentColor"/></svg>`;
      };
      v.addEventListener('timeupdate', upd); v.addEventListener('seeked', upd);
      sk.addEventListener('click', e => { e.stopPropagation(); if (cur){ v.currentTime = Math.min(cur.to, (v.duration || Infinity) - 1); cur = null; sk.hidden = true; v.play().catch(() => {}); } });
    }
    if (nx){
      const stageEl = playerRoot.querySelector('.player');
      const nc = document.createElement('div'); nc.className = 'pl-nc'; nc.hidden = true;
      const nth = safeUrl(nx.e.thumb) || safeUrl(t?.backdrop);
      nc.innerHTML = `${nth ? `<img src="${esc(nth)}" alt="">` : ''}<div class="pl-nc-t"><small>Siguiente episodio · en <b data-nc-n>20</b> s</small>
        <strong>${esc(`T${nx.s.number}:E${nx.e.number}${nx.e.title ? ' · ' + nx.e.title : ''}`)}</strong>
        <div class="pl-nc-b"><button class="pl-next" data-pl-next="${esc(t.id)}" data-s="${esc(nx.s.number)}" data-e="${esc(nx.e.number)}">Ver ahora</button><button class="pl-nc-x" data-nc-cancel>Cancelar</button></div></div><span class="pl-nc-bar"><i data-nc-bar></i></span>`;
      stageEl.appendChild(nc);
      let ncOff = false;
      v.addEventListener('timeupdate', () => {
        const r = v.duration - v.currentTime;
        const show = !ncOff && v.duration > 120 && r <= 20 && r > 0;
        nc.hidden = !show;
        if (show){ nc.querySelector('[data-nc-n]').textContent = Math.ceil(r); nc.querySelector('[data-nc-bar]').style.width = ((20 - r) / 20 * 100) + '%'; }
      });
      v.addEventListener('ended', () => { if (!ncOff && v.duration > 120) nc.querySelector('[data-pl-next]').click(); });
      nc.querySelector('[data-nc-cancel]').addEventListener('click', () => { ncOff = true; nc.hidden = true; });
    }
    // al terminar, si no arrancó otro capítulo (final de temporada, un extra, una película…), se cierra solo
    v.addEventListener('ended', () => setTimeout(() => { if (S.playerOpen && plSess?.v === v && v.ended && !party) closePlayer(); }, 1500));
    plSess = { v, tid: trailer ? '' : tid, s: season, e: episode, rv, ready: () => isReady,
      timer: setInterval(() => { if (!v.paused) save(); }, 15000),
      off: () => { v.removeEventListener('pause', save); v.removeEventListener('ended', save); document.removeEventListener('visibilitychange', hidden); window.removeEventListener('pagehide', save); } };
    if (party) wpAttach(v);
  }
}
function closePlayer(fromPop){
  if (!S.playerOpen) return;
  if (S.playerDirect){ S.playerDirect = false; history.replaceState(null, '', location.pathname.replace(/^\/ver\/(serie|pelicula)\/([^/]+).*$/, '/$1/$2')); fromPop = true; }
  S.playerOpen = false;
  if (WP.v) wpDetach();
  const hadSess = !!plSess, tid = plSess?.tid;
  endPlayerSession();
  if (playerRoot) playerRoot.innerHTML = '';
  document.body.style.overflow = '';
  if (hadSess && tid && S.session){ const y = window.scrollY; render(); window.scrollTo(0, y); }
  if (!fromPop && history.state?.player){ S.ignorePop = true; history.back(); }
}
document.addEventListener('click', e => {
  if (e.target.closest('[data-pl-close]')){ closePlayer(); return; }
  if (e.target.closest('[data-pl-full]')){ const st = document.querySelector('.player'); (st.requestFullscreen ? st.requestFullscreen() : Promise.reject()).catch(() => {}); return; }
  const n = e.target.closest('[data-pl-next]');
  if (n){
    const t = byId(n.dataset.plNext); const ep = flatEpisodes(t).find(x => +x.s.number === +n.dataset.s && +x.e.number === +n.dataset.e);
    if (!ep) return;
    recordWatch(t.id, n.dataset.s, n.dataset.e);
    S.playerOpen = true; openPlayer({ url: ep.e.url, tid: t.id, s: n.dataset.s, e: n.dataset.e });
  }
});
document.addEventListener('keydown', e => { if (e.key === 'Escape' && S.playerOpen && !document.fullscreenElement) closePlayer(); });
/* --- trailer pop-up (no account needed) --- */
function openTrailer(id){
  const t = byId(id); if (!t || !safeUrl(t.trailer)) return;
  const emb = embedFor(t.trailer); if (!emb) return;
  // tráiler subido como archivo: se abre en el reproductor completo (con subtítulos, volumen, pantalla completa)
  if (emb.type !== 'iframe'){ openPlayer({ url: t.trailer, tid: t.id, trailer: true }); return; }
  const box = document.createElement('div'); box.className = 'trailer-pop'; box.setAttribute('role','dialog'); box.setAttribute('aria-modal','true'); box.setAttribute('aria-label','Tráiler de ' + (t.title||''));
  const media = emb.type === 'iframe'
    ? `<iframe src="${esc(emb.src)}" title="Tráiler" allow="autoplay; fullscreen; picture-in-picture; encrypted-media" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"></iframe>`
    : `<video controls controlsList="nodownload noremoteplayback" disableRemotePlayback autoplay playsinline oncontextmenu="return false" ${emb.type === 'ts' ? '' : `src="${esc(emb.src)}"`}></video>`;
  box.innerHTML = `<div class="tp-card"><div class="tp-head"><strong>Tráiler · ${esc(t.title||'')}</strong><button class="pl-btn" data-trailer-close aria-label="Cerrar">✕</button></div><div class="tp-frame">${media}</div></div>`;
  document.body.appendChild(box); document.body.style.overflow = 'hidden';
  const v = box.querySelector('video');
  if (v && emb.type === 'ts') setTsSource(v, emb.src);
  if (v && emb.type === 'hls'){ v.removeAttribute('src'); if (v.canPlayType('application/vnd.apple.mpegurl')) v.src = emb.src; else loadHls().then(Hls => { const h = new Hls(); h.loadSource(emb.src); h.attachMedia(v); v._hls = h; }); }
  if (v && emb.type === 'video' && hasWebCopy(emb.src)){
    // MKV (o MP4 subido en 4K): se usa la copia para la web (".web.mp4") si ya está; si no, el original
    v.removeAttribute('src');
    const alt = webCopyOf(emb.src);
    const ctl = new AbortController(); const tm = setTimeout(() => ctl.abort(), 3000);
    fetch(alt, { method: 'HEAD', signal: ctl.signal }).then(r => r.ok, () => false).then(ok => { clearTimeout(tm); if (v.isConnected) v.src = ok ? alt : emb.src; });
    v.addEventListener('error', () => { const f = box.querySelector('.tp-frame'); if (f && !f.querySelector('.tp-err')) f.insertAdjacentHTML('beforeend', '<p class="tp-err">El tráiler se está preparando para la web. Probá en unos minutos o miralo en la app.</p>'); });
  }
  // subtítulos del tráiler (mismo estilo que los capítulos)
  const sU = safeUrl(t.trailerSubs);
  if (v && sU){
    const layer = document.createElement('div'); layer.className = 'rvp-subs tp-subs'; box.querySelector('.tp-frame').appendChild(layer);
    lvLoadSubs(sU).then(cues => {
      let last = '';
      const draw = () => {
        const tt = v.currentTime, txt = cues.filter(c => tt >= c.s && tt < c.e).map(c => c.text).join('\n');
        if (txt === last) return; last = txt;
        const cfg = subCfg(); layer.classList.toggle('cc', cfg.style !== 'classic');
        if (!txt){ layer.innerHTML = ''; return; }
        if (cfg.style !== 'classic'){ const st = ccStyleOf(cfg.style); layer.innerHTML = `<div class="lvp-43">${ccHtml({ ...st, bottom: st.bottom + cfg.lift }, false, ccLinesWeb(txt, st.max || (st.mono ? 32 : 42), !!st.upper), cfg.scale)}</div>`; }
        else layer.innerHTML = txt.split('\n').map(l => `<div class="ln">${esc(l)}</div>`).join('');
      };
      v.addEventListener('timeupdate', draw); v.addEventListener('seeked', draw);
    });
  }
  box.querySelector('[data-trailer-close]').focus();
}
function closeTrailer(){
  const b = document.querySelector('.trailer-pop'); if (!b) return;
  const v = b.querySelector('video'); if (v?._hls) v._hls.destroy();
  b.remove(); if (!S.playerOpen && !overlayRoot.firstChild) document.body.style.overflow = '';
}
document.addEventListener('click', e => {
  const tr = e.target.closest('[data-trailer]'); if (tr){ e.preventDefault(); openTrailer(tr.dataset.trailer); return; }
  if (e.target.closest('[data-trailer-close]') || e.target.classList?.contains('trailer-pop')) closeTrailer();
});
document.addEventListener('keydown', e => { if (e.key === 'Escape' && document.querySelector('.trailer-pop')) closeTrailer(); });

// signed-in viewers: play inside the site instead of leaving it
const newTab = e => e.metaKey || e.ctrlKey || e.shiftKey || e.button > 0;
document.addEventListener('click', e => {
  const a = e.target.closest('a[data-watch]');
  if (!a || !S.session || newTab(e)) return;
  e.preventDefault();
  if (a.closest('.auth-card, .au-full')) closeDetail();
  const href = a.getAttribute('href') || '';
  openPlayer({ url: href.startsWith('/ver/') ? '' : href, tid: a.dataset.tid || '', s: a.dataset.s ?? '', e: a.dataset.e ?? '', x: a.dataset.x || '', restart: a.hasAttribute('data-restart') });
}, true);

// gate every "watch" link behind an account (capture phase, before navigation)
document.addEventListener('click', e => {
  const a = e.target.closest('a[data-watch]');
  if (!a || S.session || !S.sb || newTab(e)) return;
  if (a.closest('.auth-card')) return;
  e.preventDefault(); e.stopPropagation();
  openAuth({ reason:'watch', href: a.getAttribute('href'), tid: a.dataset.tid || '', s: a.dataset.s ?? '', e: a.dataset.e ?? '', x: a.dataset.x || '' });
}, true);
document.addEventListener('click', e => {
  const cw = e.target.closest('[data-cw-remove]'); if (cw){ e.preventDefault(); e.stopPropagation(); removeProgress(cw.dataset.cwRemove); return; }
  const b = e.target.closest('[data-mylist]'); if (b){ e.preventDefault(); e.stopPropagation(); toggleList(b.dataset.mylist); return; }
  const au = e.target.closest('[data-auth]'); if (au){ e.preventDefault(); openAuth({ mode: au.dataset.auth }); }
}, true);
document.addEventListener('click', async e => {
  if (!e.target.closest('[data-logout]') || e.target.closest('#app .side, #app .lock')) return;
  await doLogout();
});
async function doLogout(){
  try { await Promise.race([ S.sb.auth.signOut({ scope:'local' }), new Promise(r => setTimeout(r, 3000)) ]); } catch {}
  try { Object.keys(localStorage).filter(k => /^sb-.*-auth-token/.test(k)).forEach(k => localStorage.removeItem(k)); } catch {}
  S.session = null; S.owner = false; S.myList = new Set(); S.progress = new Map(); S.editing = null; S.dirty = false;
  toast('Sesión cerrada');
  if (S.route === 'mi-lista' || S.route === 'admin') navigate('/'); else render();
}

/* ---------- activar la tele con el celular (/activar) ---------- */
const ACT_CHARS = 'ABCDEFGHJKLMNPRSTUVWXYZ23456789';
function actCode(){
  if (S.act == null){
    let c = '';
    try { c = (new URLSearchParams(location.search).get('c') || '').toUpperCase().replace(/[^A-Z0-9]/g,'').slice(0,6); } catch {}
    S.act = { code: c, state: 'idle', msg: '' };
  }
  return S.act;
}
const ICON_TV = '<svg width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true"><path d="M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v8.5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><path d="M8.5 2.5 12 6l3.5-3.5"/></svg>';
function renderActivate(){
  const a = actCode();
  if (a.state === 'done') return `<main class="act"><div class="act-card">
    <div class="act-ok"><svg width="40" height="40" viewBox="0 0 24 24" fill="none" stroke="#000" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg></div>
    <h1>¡Tu tele está activada!</h1><p>Ya podés mirar Reality Vault en tu televisor. Mi lista y Seguir viendo aparecen allá también.</p>
    <a class="btn btn-play act-btn" href="/">Volver al inicio</a></div></main>`;
  const boxes = Array.from({length:6}, (_,i) => `${i===3?'<i class="act-sep"></i>':''}<input class="act-in" data-act="${i}" inputmode="text" autocomplete="off" autocapitalize="characters" spellcheck="false" aria-label="Carácter ${i+1} del código" data-v="${esc(a.code[i]||'')}" value="${esc(a.code[i]||'')}">`).join('');
  const email = S.session?.user?.email || '';
  return `<main class="act"><div class="act-card">
    <div class="act-ic">${ICON_TV}</div>
    <h1>Activar tu tele</h1>
    ${!S.session ? `<p>Primero entrá con tu cuenta (o creala gratis). Después escribís el código que aparece en tu televisor.</p>
      <div class="act-actions"><button class="btn btn-play act-btn" data-auth="login">Entrar</button><button class="btn act-ghost" data-auth="signup">Crear cuenta</button></div>`
    : `<p>Escribí el código que aparece en la pantalla de tu televisor.</p>
      <div class="act-code" role="group" aria-label="Código de la tele">${boxes}</div>
      <div class="act-who">Vas a activarla con la cuenta ${esc(email)}</div>
      ${a.msg ? `<div class="act-err" role="alert">${esc(a.msg)}</div>` : ''}
      <button class="btn btn-play act-btn" data-act-go ${a.state==='busy'?'disabled':''}>${a.state==='busy'?'Activando…':'Activar'}</button>`}
  </div></main>`;
}
function actRead(){ return [...document.querySelectorAll('.act-in')].map(i => i.value).join(''); }
function actClean(v){ return String(v||'').toUpperCase().replace(/[^A-Z0-9]/g,''); }
app.addEventListener('input', e => {
  const el = e.target; if (!el.classList?.contains('act-in')) return;
  const ins = [...document.querySelectorAll('.act-in')], i = +el.dataset.act;
  let v = actClean(el.value);
  if (v.length === 2 && e.inputType !== 'insertFromPaste'){ const prev = el.dataset.v || ''; v = v[0] === prev ? v[1] : v[1] === prev ? v[0] : v[1]; }
  if (v.length > 1){ v.split('').slice(0, 6 - i).forEach((ch, k) => { ins[i+k].value = ch; }); ins[Math.min(5, i + v.length)].focus(); }
  else { el.value = v; if (v && i < 5) ins[i+1].focus(); }
  ins.forEach(x => { x.dataset.v = x.value; });
  actCode().code = actRead(); actCode().msg = '';
  document.querySelector('.act-err')?.remove();
});
app.addEventListener('keydown', e => {
  const el = e.target; if (!el.classList?.contains('act-in')) return;
  const ins = [...document.querySelectorAll('.act-in')], i = +el.dataset.act;
  if (e.key === 'Backspace' && !el.value && i > 0){ ins[i-1].focus(); ins[i-1].value = ''; e.preventDefault(); }
  else if (e.key === 'ArrowLeft' && i > 0) ins[i-1].focus();
  else if (e.key === 'ArrowRight' && i < 5) ins[i+1].focus();
  else if (e.key === 'Enter') document.querySelector('[data-act-go]')?.click();
});
app.addEventListener('focusin', e => { const el = e.target; if (el.classList?.contains('act-in')) setTimeout(() => el.select(), 0); });
app.addEventListener('click', async e => {
  if (!e.target.closest('[data-act-go]')) return;
  const a = actCode(); a.code = actRead();
  if (a.code.length !== 6){ a.msg = 'Completá los 6 caracteres del código.'; render(); document.querySelector('.act-in')?.focus(); return; }
  a.state = 'busy'; a.msg = ''; render();
  try {
    const { data, error } = await S.sb.rpc('tv_code_claim', { p_code: a.code });
    if (error) throw error;
    if (data === 'ok'){ a.state = 'done'; }
    else if (data === 'sin-sesion'){ a.state = 'idle'; a.msg = 'Entrá con tu cuenta para activar la tele.'; }
    else { a.state = 'idle'; a.msg = 'Ese código no es válido o ya venció. Fijate el que aparece ahora en la tele.'; }
  } catch(err){ a.state = 'idle'; a.msg = 'No se pudo activar. Probá de nuevo en un momento.'; }
  render();
  if (a.state === 'idle') document.querySelector('.act-in')?.focus();
});

/* ---------- clean URLs: /serie/nombre, /pelicula/nombre, /series, /peliculas, /admin ---------- */
function slugify(str){
  return String(str||'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase()
    .replace(/&/g,' y ').replace(/[^a-z0-9]+/g,'-').replace(/^-+|-+$/g,'') || 'titulo';
}
function slugOf(t){
  const base = slugify(t.title);
  const same = S.titles.filter(x => x.type === t.type && slugify(x.title) === base);
  if (same.length <= 1) return base;
  const withYear = base + (t.year ? '-' + t.year : '');
  const sameYear = same.filter(x => (x.year||'') === (t.year||''));
  return sameYear.length <= 1 ? withYear : withYear + '-' + String(t.id).slice(-4);
}
function titlePath(t){ return (t.type === 'serie' ? '/serie/' : '/pelicula/') + slugOf(t); }
function findBySlug(kind, slug){
  const type = kind === 'serie' ? 'serie' : 'pelicula';
  return S.titles.find(t => (t.type === 'serie' ? 'serie' : 'pelicula') === type && slugOf(t) === slug)
      || S.titles.find(t => slugOf(t) === slug) || byId(slug);
}
/* =====================================================================
   WATCH PARTY · ver con amigos, sincronizado
   - Estado oficial en Supabase (wp_rooms): posición medida en un instante del servidor,
     pausa y versión (rev). Solo cambia por funciones que validan permisos (11-watch-party.sql).
   - Cambios a todos por Supabase Realtime (postgres_changes) + Presence (quién está conectado).
   - Cada navegador calcula dónde debería estar con el reloj del servidor (compensa latencia y
     diferencias de hora) y corrige: desfasaje chico = acelera o frena un poquito; grande = salta.
   ===================================================================== */
const wpI = d => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${d}</svg>`;
const WPI = {
  users: wpI('<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75"/>'),
  invite: wpI('<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M19 8v6M22 11h-6"/>'),
  chat: wpI('<path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/>'),
  link: wpI('<path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71"/><path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71"/>'),
  copy: wpI('<rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>'),
  share: wpI('<path d="M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8"/><path d="M16 6l-4-4-4 4M12 2v13"/>'),
  sliders: wpI('<path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6"/>'),
  crown: wpI('<path d="M3 18h18M4 7l4 4.5L12 5l4 6.5L20 7l-1.6 9H5.6z"/>'),
  x: wpI('<path d="M18 6 6 18M6 6l12 12"/>'),
  send: wpI('<path d="M22 2 11 13"/><path d="M22 2 15 22l-4-9-9-4z"/>'),
  out: wpI('<path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/><path d="M16 17l5-5-5-5M21 12H9"/>'),
  more: wpI('<circle cx="12" cy="5" r="1.2"/><circle cx="12" cy="12" r="1.2"/><circle cx="12" cy="19" r="1.2"/>'),
  play: '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 4.8v14.4a.7.7 0 0 0 1 .6l12-7.2a.7.7 0 0 0 0-1.2L8 4.2a.7.7 0 0 0-1 .6z" fill="currentColor"/></svg>',
  lock: wpI('<rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>'),
  unlock: wpI('<rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 7.9-.9"/>'),
  refresh: wpI('<path d="M21 12a9 9 0 1 1-3-6.7L21 8"/><path d="M21 3v5h-5"/>'),
  panel: wpI('<rect x="3" y="3" width="18" height="18" rx="2"/><path d="M15 3v18"/>'),
  film: wpI('<rect x="3" y="3" width="18" height="18" rx="2"/><path d="M7 3v18M17 3v18M3 8h4M3 16h4M17 8h4M17 16h4"/>'),
  mute: wpI('<path d="M2 2l20 20"/><path d="M8.5 3H19a2 2 0 0 1 2 2v10a2 2 0 0 1-.6 1.4M15.5 17H7l-4 4V5c0-.6.2-1.1.6-1.4"/>'),
  check: wpI('<path d="M20 6 9 17l-5-5"/>'),
  party: wpI('<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75"/>')
};
const WP = {
  code: '', id: null, view: '', err: '', peek: null, room: null, cur: null,
  members: new Map(), msgs: [], firstId: 0, lastId: 0, more: true, presence: {},
  ch: null, chOk: false, wasDown: false, off: 0, rtt: 9e9, ping: 0, tick: 0, side: null,
  tab: 'chat', sideOn: !matchMedia('(max-width:820px) and (orientation:landscape)').matches, unread: 0,
  v: null, vOff: null, guard: { play: 0, pause: 0, seekTo: -1, seekUntil: 0 }, seekT: 0, blocked: false, myState: 'lobby',
  sendAt: 0, pendingSeen: new Set(), behind: 0
};
const wpNorm = c => String(c || '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 8);
const wpFmt = c => c ? c.slice(0, 4) + '-' + c.slice(4) : '';
const wpLink = c => location.origin + '/watchparty/' + c;
const wpNow = () => Date.now() + WP.off;                       // hora del servidor (ms)
const wpIsHost = () => !!(WP.room && S.session && WP.room.host_id === S.session.user.id);
const wpCanCtl = () => wpIsHost() || !!WP.room?.guest_control;
const wpTs = s => { if (!s) return 0; const m = String(s).match(/^(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(\.\d+)?(Z|[+-]\d\d:?\d\d)?$/) || String(s).replace(' ', 'T').match(/^(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(\.\d+)?(Z|[+-]\d\d:?\d\d)?$/);
  if (!m) return Date.parse(s) || 0; const ms = m[2] ? Math.round(parseFloat('0' + m[2]) * 1000) : 0; let z = m[3] || 'Z'; if (/^[+-]\d\d$/.test(z)) z += ':00'; if (/^[+-]\d{4}$/.test(z)) z = z.slice(0, 3) + ':' + z.slice(3);
  return Date.parse(m[1] + z) + ms; };
// dónde debería estar el video ahora mismo según la sala (segundos)
const wpExpected = () => { const r = WP.room; if (!r) return 0; return r.paused ? r.pos : r.pos + Math.max(0, (wpNow() - wpTs(r.at)) / 1000); };
const wpMe = () => S.session ? WP.members.get(S.session.user.id) : null;
const wpProfile = () => ({ name: (S.profile?.name || userName() || 'Invitado').slice(0, 40), avatar: S.profile?.avatar || userAvatar() || '' });
function wpErrMsg(e){
  const m = e?.message || String(e || '');
  if (/Failed to fetch|NetworkError|network/i.test(m)) return 'Sin conexión. Probá de nuevo en un momento.';
  if (/function .* does not exist|wp_\w+.*not find|schema cache/i.test(m)) return 'Watch Party todavía no está activado en la base de datos.';
  return m.replace(/^.*?ERROR:\s*/, '') || 'Algo salió mal';
}
async function wpRpc(fn, args){ const { data, error } = await S.sb.rpc(fn, args); if (error) throw error; return data; }

/* ---------- notificaciones discretas ---------- */
function wpNote(msg, kind){
  let box = document.getElementById('wpNotes');
  if (!box){ box = document.createElement('div'); box.id = 'wpNotes'; box.className = 'wp-notes'; box.setAttribute('aria-live', 'polite'); }
  const host = document.querySelector('.player.wp') || document.body; if (box.parentElement !== host) host.appendChild(box);
  if ([...box.children].some(n => n.textContent === msg)) return;
  const n = document.createElement('div'); n.className = 'wp-note' + (kind ? ' ' + kind : ''); n.textContent = msg;
  box.appendChild(n); requestAnimationFrame(() => n.classList.add('on'));
  while (box.children.length > 3) box.firstElementChild.remove();
  setTimeout(() => { n.classList.remove('on'); setTimeout(() => n.remove(), 300); }, kind === 'sticky' ? 6000 : 3200);
}

/* ---------- reloj del servidor (como NTP: varias muestras, me quedo con la de menor demora) ---------- */
async function wpClock(n = 4){
  for (let i = 0; i < n; i++){
    try {
      const t0 = Date.now(); const srv = await wpRpc('wp_now'); const t1 = Date.now(); const rtt = t1 - t0;
      if (typeof srv === 'number' && (rtt <= WP.rtt * 1.5 || i === 0 && WP.rtt > 5000)){ WP.off = srv - (t0 + t1) / 2; WP.rtt = Math.min(rtt, WP.rtt); }
    } catch(_){ break; }
  }
}

/* ---------- entrar: /watchparty/CODIGO ---------- */
function renderParty(){
  const code = S.wpCode;
  if (code !== WP.code) setTimeout(() => wpOpen(code), 0);
  const v = WP.view;
  const shell = inner => `<main class="wpp">${WP.peekBg ? `<div class="wpp-bg" style="background-image:url('${esc(WP.peekBg)}')"></div>` : ''}<div class="wpp-in">${inner}</div></main>`;
  if (!code || v === 'code') return shell(`<section class="wpj"><span class="wpj-ic">${WPI.users}</span><h1>Watch Party</h1>
      <p>Mirá con tus amigos, sincronizado y con chat. Entrá con el código que te pasaron.</p>
      <form class="wpj-code" data-wp-codeform><input id="wpCodeIn" name="code" autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="9" placeholder="ABCD-1234" aria-label="Código de la sala" value="${esc(wpFmt(WP.typed || ''))}">
      <button class="wpb pri" type="submit">Entrar</button></form>${WP.err ? `<p class="wpj-err">${esc(WP.err)}</p>` : ''}
      <small class="wpj-hint">Para crear una sala, entrá a una serie o película y tocá <b>Ver con amigos</b>.</small></section>`);
  if (v === 'auth') return shell(`<section class="wpj"><span class="wpj-ic">${WPI.users}</span><h1>Te invitaron a una Watch Party</h1><p>Entrá a tu cuenta para unirte a la sala <b>${esc(wpFmt(code))}</b>.</p>
      <div class="wpj-b"><button class="wpb pri" data-auth="login">Entrar</button><button class="wpb" data-auth="signup">Crear cuenta</button></div></section>`);
  if (!v || v === 'loading') return shell(`<section class="wpj"><span class="wpj-spin" aria-label="Cargando"></span></section>`);
  if (v === 'gone' || v === 'ended' || v === 'kicked' || v === 'left' || v === 'error'){
    const T = { gone: ['Este enlace ya no está disponible', 'Puede que la sala haya terminado o que el anfitrión haya generado un enlace nuevo.'],
      ended: ['La Watch Party terminó', 'Gracias por mirar juntos. Podés seguir viendo por tu cuenta cuando quieras.'],
      kicked: ['No podés entrar a esta sala', WP.err || 'El anfitrión te sacó de la Watch Party.'],
      left: ['Saliste de la Watch Party', 'Podés volver a entrar con el mismo enlace mientras la sala siga abierta.'],
      error: ['No pudimos entrar a la sala', WP.err || 'Probá de nuevo en un momento.'] }[v];
    const t = WP.room ? byId(WP.room.title_id) : WP.peek ? byId(WP.peek.title_id) : null;
    return shell(`<section class="wpj"><span class="wpj-ic dim">${v === 'error' ? WPI.refresh : WPI.users}</span><h1>${esc(T[0])}</h1><p>${esc(T[1])}</p>
      <div class="wpj-b">${v === 'left' || v === 'error' ? `<button class="wpb pri" data-wp-retry>${v === 'left' ? 'Volver a entrar' : 'Reintentar'}</button>` : ''}${t ? `<a class="wpb${v === 'left' || v === 'error' ? '' : ' pri'}" href="${esc(titlePath(t))}">Ver ${esc(t.title)}</a>` : ''}<a class="wpb" href="/">Ir al inicio</a></div></section>`);
  }
  if (v === 'join' || v === 'pending'){
    const p = WP.peek, t = byId(p.title_id);
    const what = t ? (t.type === 'serie' && p.season != null ? `T${p.season}:E${p.episode}` + ((flatEpisodes(t).find(x => +x.s.number === +p.season && +x.e.number === +p.episode)?.e.title) ? ' · ' + flatEpisodes(t).find(x => +x.s.number === +p.season && +x.e.number === +p.episode).e.title : '') : (t.year || '')) : '';
    const full = p.count >= p.max_people, closed = p.locked || (p.started && !p.late_join && !p.me);
    return shell(`<section class="wpj wide">
      <div class="wpj-poster">${t?.poster ? `<img src="${esc(t.poster)}" alt="">` : ''}</div>
      <div class="wpj-info"><small class="wpk">WATCH PARTY · ${esc(wpFmt(p.code))}</small>
        ${t?.logo ? `<img class="wpj-logo" src="${esc(t.logo)}" alt="${esc(t.title)}">` : `<h1>${esc(t?.title || 'Watch Party')}</h1>`}
        ${what ? `<p class="wpj-what">${esc(what)}</p>` : ''}
        <div class="wpj-host">${wpAv(p.host_name, p.host_avatar)}<span><b>${esc(p.host_name || 'Anfitrión')}</b> te invitó a mirar juntos</span></div>
        <div class="wpj-stats"><span><i class="wpdot ${p.started ? 'live' : ''}"></i>${p.started ? 'Reproduciendo ahora' : 'En la sala de espera'}</span><span>${WPI.users}${p.count} de ${p.max_people}</span>${p.privacy === 'private' ? `<span>${WPI.lock}Privada</span>` : ''}</div>
        ${v === 'pending' ? `<div class="wpj-wait"><span class="wpj-spin sm"></span><span>Esperando que <b>${esc(p.host_name || 'el anfitrión')}</b> te acepte…</span></div>
          <div class="wpj-b"><button class="wpb" data-wp-cancel>Cancelar</button></div>`
        : `${WP.err ? `<p class="wpj-err">${esc(WP.err)}</p>` : ''}<div class="wpj-b">
          <button class="wpb pri" data-wp-join ${full || closed ? 'disabled' : ''}>${WPI.play}${full ? 'La sala está llena' : closed ? 'La sala está cerrada' : p.privacy === 'private' ? 'Pedir para entrar' : 'Entrar a la sala'}</button><a class="wpb" href="/">Ahora no</a></div>
          <small class="wpj-me">Vas a entrar como ${wpAv(wpProfile().name, wpProfile().avatar, 'xs')}<b>${esc(wpProfile().name)}</b></small>`}
      </div></section>`);
  }
  // sala (sala de espera, o la página detrás del reproductor)
  const r = WP.room, t = byId(r.title_id), host = WP.members.get(r.host_id);
  const ep = t && t.type === 'serie' && r.season != null ? flatEpisodes(t).find(x => +x.s.number === +r.season && +x.e.number === +r.episode) : null;
  const what = ep ? `T${r.season}:E${r.episode}${ep.e.title ? ' · ' + ep.e.title : ''}` : t?.year || '';
  const playable = wpUrl() && embedFor(wpUrl())?.type !== 'iframe';
  return `<main class="wpp room"><div class="wpp-bg" ${t ? `style="background-image:url('${esc(t.backdrop || t.bannerImage || t.poster || '')}')"` : ''}></div>
    <div class="wpr">
      <section class="wpr-main">
        <small class="wpk">${r.started ? '<i class="wpdot live"></i>WATCH PARTY · EN CURSO' : 'WATCH PARTY · SALA DE ESPERA'}</small>
        ${t?.logo ? `<img class="wpr-logo" src="${esc(t.logo)}" alt="${esc(t.title)}">` : `<h1 class="wpr-ttl">${esc(t?.title || 'Título no disponible')}</h1>`}
        ${what ? `<p class="wpr-what">${esc(what)}</p>` : ''}
        <div class="wpj-host">${wpAv(host?.name, host?.avatar)}<span>Anfitrión: <b>${esc(host?.name || '—')}</b>${wpIsHost() ? ' (vos)' : ''}</span></div>
        <div class="wpr-code"><span>Código</span><b>${esc(wpFmt(r.code))}</b><button class="wpb sm" data-wp-invite>${WPI.invite}Invitar</button></div>
        <div class="wpr-act">
          ${!playable ? `<p class="wpj-err">Este video no se puede sincronizar (es un video incrustado de otra página).</p>` : r.started
            ? `<button class="wpb pri big" data-wp-watch>${WPI.play}Volver a la reproducción</button>`
            : wpCanCtl() ? `<button class="wpb pri big" data-wp-start>${WPI.play}Empezar a mirar</button><span class="wpr-note">No hace falta esperar a todos: quien llegue después se suma donde estén.</span>`
            : `<div class="wpj-wait"><span class="wpj-spin sm"></span><span>Esperando que <b>${esc(host?.name || 'el anfitrión')}</b> empiece…</span></div>`}
        </div>
        <div class="wpr-foot">${wpIsHost() ? `<button class="wpb ghost" data-wp-settings>${WPI.sliders}Opciones</button><button class="wpb ghost" data-wp-content>${WPI.film}Cambiar título</button>` : ''}<button class="wpb ghost" data-wp-leave>${WPI.out}Salir</button></div>
      </section>
      <div class="wpr-side" id="wpSideMount"></div>
    </div></main>`;
}
function wpAv(name, avatar, size){
  const a = avatar && (/^\/avatars\//.test(avatar) || /^https:\/\//.test(avatar)) ? avatar : '';
  const h = [...String(name || '?')].reduce((s, c) => (s * 31 + c.charCodeAt(0)) % 360, 7);
  return a ? `<span class="wpav ${size || ''}" style="background-image:url('${esc(a)}')"></span>`
    : `<span class="wpav ${size || ''}" style="background:linear-gradient(145deg,hsl(${h},70%,58%),hsl(${(h + 40) % 360},60%,40%))"><b>${esc(String(name || '?').trim()[0]?.toUpperCase() || '?')}</b></span>`;
}
function wpUrl(r = WP.room){ if (!r) return ''; return playUrl({ tid: r.title_id, s: r.season ?? '', e: r.episode ?? '' }); }

async function wpOpen(code){
  if (code === WP.code && WP.view && WP.view !== 'code') return;
  wpTeardown();
  WP.code = code || ''; WP.err = ''; WP.peek = null; WP.peekBg = '';
  if (!code){ WP.view = 'code'; return; }
  if (!S.sb){ WP.view = 'error'; WP.err = 'Falta conectar la base de datos.'; return wpRender(); }
  if (!S.authReady){ WP.view = 'loading'; const w = setInterval(() => { if (S.authReady){ clearInterval(w); WP.code = ''; wpOpen(code); } }, 150); return; }
  if (!S.session){ WP.view = 'auth'; return wpRender(); }
  WP.view = 'loading'; wpRender();
  try {
    const p = await wpRpc('wp_peek', { p_code: code });
    if (WP.code !== code) return;
    if (!p || !p.found || p.status !== 'open'){ WP.view = p && p.found ? 'ended' : 'gone'; return wpRender(); }
    WP.peek = p; const t = byId(p.title_id); WP.peekBg = t ? (t.backdrop || t.bannerImage || t.poster || '') : '';
    if (p.me === 'kicked'){ WP.view = 'kicked'; return wpRender(); }
    if (p.me === 'in' || p.is_host || (p.me === 'left' && WP.autoJoin)){ WP.autoJoin = false; return wpJoin(); }   // ya estaba adentro (volvió o recargó): entra directo
    WP.view = p.me === 'pending' ? 'pending' : 'join'; wpRender();
    if (p.me === 'pending') wpWaitAdmit(p.id);
  } catch(e){ WP.view = 'error'; WP.err = wpErrMsg(e); wpRender(); }
}
function wpRender(){ if (S.route === 'party') render(); }
async function wpJoin(){
  const pf = wpProfile();
  try {
    const j = await wpRpc('wp_join', { p_code: WP.code, p_name: pf.name, p_avatar: pf.avatar || null });
    if (j.state === 'pending'){ WP.view = 'pending'; wpRender(); wpWaitAdmit(j.id); return; }
    await wpEnter(j.id);
  } catch(e){
    const m = wpErrMsg(e);
    if (/te sacó/.test(m)){ WP.view = 'kicked'; WP.err = m; }
    else if (/terminó/.test(m)) WP.view = 'ended';
    else { WP.err = m; if (!WP.peek) WP.view = 'error'; }
    wpRender();
  }
}
// sala privada: espera a que el anfitrión acepte (escucha su propia fila)
function wpWaitAdmit(id){
  if (WP.ch) return;
  S.sb.realtime.setAuth(S.session.access_token);
  WP.ch = S.sb.channel('wpw:' + id + ':' + Math.random().toString(36).slice(2))
    .on('postgres_changes', { event: 'UPDATE', schema: 'public', table: 'wp_members', filter: 'room_id=eq.' + id }, ({ new: m }) => {
      if (m.user_id !== S.session?.user.id) return;
      if (m.state === 'in'){ const c = WP.ch; WP.ch = null; S.sb.removeChannel(c); wpEnter(id); }
      else if (m.state === 'kicked'){ WP.view = 'kicked'; WP.err = 'El anfitrión no aceptó tu solicitud.'; wpTeardown(true); wpRender(); }
    }).subscribe();
  WP.waitT = setInterval(async () => { try { const p = await wpRpc('wp_peek', { p_code: WP.code }); if (p?.me === 'in'){ clearInterval(WP.waitT); if (WP.ch){ S.sb.removeChannel(WP.ch); WP.ch = null; } wpEnter(id); } else if (p?.me === 'kicked'){ WP.view = 'kicked'; WP.err = 'El anfitrión no aceptó tu solicitud.'; wpTeardown(true); wpRender(); } } catch(_){} }, 8000);
}

/* ---------- adentro de la sala ---------- */
async function wpEnter(id){
  WP.id = id; WP.view = 'loading';
  await wpClock();
  try { await wpFetchAll(); } catch(e){ WP.view = 'error'; WP.err = wpErrMsg(e); return wpRender(); }
  if (WP.room.status !== 'open'){ WP.view = 'ended'; return wpRender(); }
  WP.view = 'room'; WP.cur = { t: WP.room.title_id, s: WP.room.season, e: WP.room.episode };
  wpBuildSide(); wpRenderChat(); wpRenderPeople(); wpRenderHead(); wpRenderChatInput(); wpSubscribe();
  clearInterval(WP.ping); WP.ping = setInterval(wpPing, 20000);
  clearInterval(WP.tick); WP.tick = setInterval(wpTick, 500);
  WP.onVis = () => { if (!document.hidden && WP.id){ wpFetchAll().then(() => wpApply(true)).catch(() => {}); wpClock(2); } };
  WP.onOnline = () => { if (WP.id){ wpNote('La conexión se restableció'); wpFetchAll().then(() => wpApply(true)).catch(() => {}); } };
  WP.onOffline = () => wpNote('Sin conexión. Reconectando con la sala…', 'warn');
  document.addEventListener('visibilitychange', WP.onVis); window.addEventListener('online', WP.onOnline); window.addEventListener('offline', WP.onOffline);
  wpRender();
  if (WP.room.started && wpUrl()) wpWatch();
}
async function wpFetchAll(){
  const [r, m] = await Promise.all([
    S.sb.from('wp_rooms').select('*').eq('id', WP.id).maybeSingle(),
    S.sb.from('wp_members').select('room_id,user_id,name,avatar,state,muted,joined_at,last_seen').eq('room_id', WP.id)
  ]);
  if (r.error) throw r.error; if (m.error) throw m.error;
  if (!r.data){ const me = (m.data || []).find(x => x.user_id === S.session.user.id); if (me?.state === 'kicked'){ wpKicked(); return; } throw new Error('La Watch Party terminó'); }
  WP.members = new Map((m.data || []).map(x => [x.user_id, x]));
  wpSetRoom(r.data, true);
  // mensajes: los últimos 80 la primera vez, después solo los nuevos
  const q = S.sb.from('wp_messages').select('id,user_id,name,avatar,kind,body,created_at').eq('room_id', WP.id);
  const { data, error } = WP.lastId ? await q.gt('id', WP.lastId).order('id', { ascending: true }).limit(200) : await q.order('id', { ascending: false }).limit(80);
  if (error) throw error;
  const list = WP.lastId ? data : (data || []).reverse();
  if (!WP.lastId){ WP.msgs = []; WP.more = (data || []).length === 80; }
  wpAddMsgs(list, !WP.lastId);
  wpRenderPeople(); wpRenderHead();
}
function wpSubscribe(){
  if (WP.ch){ S.sb.removeChannel(WP.ch); WP.ch = null; }
  S.sb.realtime.setAuth(S.session.access_token);
  const uid = S.session.user.id, id = WP.id;
  const ch = S.sb.channel('wp:' + id, { config: { presence: { key: uid + ':' + Math.random().toString(36).slice(2, 7) } } });
  ch.on('postgres_changes', { event: 'UPDATE', schema: 'public', table: 'wp_rooms', filter: 'id=eq.' + id }, ({ new: r }) => wpSetRoom(r))
    .on('postgres_changes', { event: '*', schema: 'public', table: 'wp_members', filter: 'room_id=eq.' + id }, ({ new: m, eventType }) => { if (eventType !== 'DELETE' && m?.user_id) wpMember(m); })
    .on('postgres_changes', { event: 'INSERT', schema: 'public', table: 'wp_messages', filter: 'room_id=eq.' + id }, ({ new: msg }) => wpAddMsgs([msg]))
    .on('presence', { event: 'sync' }, () => {
      const st = ch.presenceState(), P = {};
      Object.values(st).flat().forEach(p => { if (!p.uid) return; const o = P[p.uid]; if (!o || p.st === 'ok') P[p.uid] = p; });
      WP.presence = P; wpRenderPeople(); wpRenderHead();
    })
    .subscribe(async status => {
      if (WP.ch !== ch) return;
      if (status === 'SUBSCRIBED'){
        WP.chOk = true; wpTrack(true);
        if (WP.wasDown){ WP.wasDown = false; wpNote('La conexión se restableció'); try { await wpFetchAll(); wpApply(true); } catch(_){} }
      } else if (status === 'CHANNEL_ERROR' || status === 'TIMED_OUT' || status === 'CLOSED'){
        if (WP.chOk) wpNote('Reconectando con la sala…', 'warn');
        WP.chOk = false; WP.wasDown = true;
        // supabase reintenta solo; si en 8 s no volvió, armamos el canal de nuevo
        clearTimeout(WP.reT); WP.reT = setTimeout(() => { if (WP.id && !WP.chOk) wpSubscribe(); }, 8000);
      }
    });
  WP.ch = ch;
}
// estado de cada uno para la lista (conectado / cargando / esperando para tocar play / en la sala de espera)
function wpTrack(force){
  if (!WP.ch || !WP.chOk) return;
  const st = WP.v ? (WP.blocked ? 'blocked' : WP.v.readyState < 3 && !WP.v.paused ? 'buf' : 'ok') : 'lobby';
  if (!force && st === WP.myState) return; WP.myState = st;
  WP.ch.track({ uid: S.session.user.id, st, at: Date.now() }).catch(() => {});
}
async function wpPing(){
  if (!WP.id) return;
  try {
    const t0 = Date.now(); const r = await wpRpc('wp_ping', { r: WP.id }); const t1 = Date.now();
    if (r?.ended){ wpEnded(); return; }
    if (r && r.ok === false){ await wpFetchAll(); return; }
    if (r?.now && t1 - t0 < WP.rtt * 1.5){ WP.off = r.now - (t0 + t1) / 2; WP.rtt = Math.min(WP.rtt, t1 - t0); }
    if (t1 - t0 > 4000) WP.rtt = Math.max(WP.rtt, 500);
    wpTrack(true); wpRenderPeople();
  } catch(_){}
}

/* ---------- llega un estado nuevo de la sala ---------- */
function wpSetRoom(r, initial){
  const old = WP.room;
  if (old && r.rev != null && +r.rev < +old.rev) r = { ...r, paused: old.paused, pos: old.pos, at: old.at, rev: old.rev, season: old.season, episode: old.episode, title_id: old.title_id, started: old.started };
  WP.room = r;
  if (initial && !old) return;
  if (r.status !== 'open'){ wpEnded(); return; }
  if (old && old.host_id !== r.host_id){
    if (r.host_id === S.session.user.id) wpNote('Ahora sos el anfitrión de la sala');
    wpCtlClass(); wpRenderPeople(); wpRenderHead(); if (!S.playerOpen) wpRender();
  }
  if (old && (old.guest_control !== r.guest_control)){ wpCtlClass(); if (!wpIsHost()) wpNote(r.guest_control ? 'Ahora todos pueden controlar la reproducción' : 'Solo el anfitrión controla la reproducción'); }
  if (old && (old.chat_on !== r.chat_on || old.locked !== r.locked || old.code !== r.code || old.max_people !== r.max_people || old.privacy !== r.privacy)){ wpRenderHead(); wpRenderChatInput(); if (!S.playerOpen) wpRender(); }
  const changed = !WP.cur || WP.cur.t !== r.title_id || +WP.cur.s !== +r.season || +WP.cur.e !== +r.episode;
  if (changed){
    WP.cur = { t: r.title_id, s: r.season, e: r.episode };
    // el aviso llega por el chat ("… pasó al T1:E2" / "… cambió lo que están mirando")
    if (!r.started){ if (S.playerOpen) closePlayer(); wpRender(); return; }
    wpWatch(); return;
  }
  if (r.started && (!old || !old.started) && !S.playerOpen){ wpRender(); wpWatch(); return; }
  if (old && old.rev !== r.rev) wpApply(true);
  if (!S.playerOpen && old && (old.started !== r.started)) wpRender();
}
function wpMember(m){
  const prev = WP.members.get(m.user_id), me = S.session.user.id;
  WP.members.set(m.user_id, { ...prev, ...m });
  if (m.user_id === me){
    if (m.state === 'kicked'){ wpKicked(); return; }
    if (prev && prev.muted !== m.muted){ wpNote(m.muted ? 'El anfitrión te silenció en el chat' : 'Ya podés volver a escribir en el chat'); wpRenderChatInput(); }
  }
  if (m.state === 'pending' && wpIsHost() && !WP.pendingSeen.has(m.user_id)){ WP.pendingSeen.add(m.user_id); wpNote(`${m.name} quiere entrar a la sala`, 'sticky'); WP.tab = 'people'; wpShowTab(); }
  wpRenderPeople(); wpRenderHead();
}
function wpKicked(){ WP.view = 'kicked'; WP.err = 'El anfitrión te sacó de la Watch Party.'; wpTeardown(true); if (S.playerOpen) closePlayer(); wpRender(); }
function wpEnded(){
  if (!WP.id) return;
  WP.view = 'ended'; wpTeardown(true); if (S.playerOpen) closePlayer();
  wpRender(); wpNote('La Watch Party terminó');
}
function wpTeardown(keepView){
  if (WP.ch){ try { S.sb.removeChannel(WP.ch); } catch(_){} WP.ch = null; }
  clearInterval(WP.ping); clearInterval(WP.tick); clearInterval(WP.waitT); clearTimeout(WP.reT); clearTimeout(WP.seekT);
  if (WP.onVis){ document.removeEventListener('visibilitychange', WP.onVis); window.removeEventListener('online', WP.onOnline); window.removeEventListener('offline', WP.onOffline); WP.onVis = null; }
  wpDetach();
  WP.id = null; WP.chOk = false; WP.wasDown = false; WP.presence = {}; WP.members = new Map(); WP.msgs = []; WP.lastId = 0; WP.firstId = 0; WP.unread = 0; WP.pendingSeen = new Set();
  if (!keepView){ WP.room = null; WP.cur = null; }
  WP.side?.remove(); WP.side = null; document.getElementById('wpNotes')?.remove();
  document.querySelectorAll('.wpm').forEach(m => m.remove());
}

/* ---------- reproductor ---------- */
function wpWatch(){
  const r = WP.room, url = wpUrl();
  if (!url){ wpNote('Este capítulo no está disponible en el catálogo', 'warn'); return; }
  if (embedFor(url)?.type === 'iframe'){ wpNote('Este video no se puede sincronizar', 'warn'); return; }
  S.wpOpening = true;
  openPlayer({ url, tid: r.title_id, s: r.season ?? '', e: r.episode ?? '', restart: true, party: true });
  S.wpOpening = false;
}
// lo llama openPlayer cuando el video de la sala ya está en pantalla
function wpAttach(v){
  wpDetach();
  WP.v = v; WP.blocked = false;
  const pl = v.closest('.player'); pl.classList.add('wp'); wpCtlClass();
  pl.classList.toggle('side-on', WP.sideOn);
  if (WP.side) pl.appendChild(WP.side);
  pl.insertAdjacentHTML('beforeend', `<div class="wp-bar"><button class="wp-chip" data-wp-side aria-label="Chat y participantes">${WPI.chat}<span class="wp-badge" hidden></span><span class="wp-cnt">${WPI.users}<b>0</b></span></button><button class="wp-chip" data-wp-invite aria-label="Invitar">${WPI.invite}</button></div>
    <button class="wp-tap" hidden>${WPI.play}<span>Tocá para sumarte a la reproducción</span></button>`);
  const n = document.getElementById('wpNotes'); if (n) pl.appendChild(n);
  const on = (e, f) => v.addEventListener(e, f), L = [];
  const add = (e, f) => { on(e, f); L.push([e, f]); };
  const now = () => performance.now();
  add('loadedmetadata', () => wpApply(true));
  let firstCan = true; add('canplay', () => { if (firstCan){ firstCan = false; wpApply(false); } });
  add('play', () => {
    if (!WP.room || !WP.room.paused || now() < WP.guard.play) return;
    wpUser('play');
  });
  add('pause', () => {
    if (!WP.room || WP.room.paused || v.ended || document.hidden || now() < WP.guard.pause) return;
    wpUser('pause');
  });
  add('seeked', () => {
    if (!WP.room) return;
    if (now() < WP.guard.seekUntil && Math.abs(v.currentTime - WP.guard.seekTo) < 1.5) return;
    if (Math.abs(v.currentTime - wpExpected()) < 1.5) return;
    if (!wpCanCtl()){ wpUser('seek'); return; }
    // mi pantalla ya queda en la posición nueva; al servidor va la última (al arrastrar la barra llegan muchas)
    WP.room = { ...WP.room, pos: v.currentTime, at: new Date(wpNow()).toISOString() };
    clearTimeout(WP.seekT); WP.seekT = setTimeout(() => wpUser('seek'), 250);
  });
  add('waiting', () => wpTrack()); add('playing', () => { WP.blocked = false; v.closest('.player')?.querySelector('.wp-tap')?.setAttribute('hidden', ''); wpTrack(); });
  add('ended', () => { if (wpCanCtl() && !nextAfter(byId(WP.room.title_id), WP.room.season, WP.room.episode)) wpCtl('pause', v.duration || v.currentTime); });
  WP.vOff = () => L.forEach(([e, f]) => v.removeEventListener(e, f));
  pl.querySelector('.wp-tap').addEventListener('click', e => { e.stopPropagation(); WP.blocked = false; e.currentTarget.hidden = true; wpApply(true, true); });
  wpRenderHead(); wpTrack(true);
}
function wpDetach(){ if (WP.vOff){ WP.vOff(); WP.vOff = null; } WP.v = null; WP.blocked = false; }
function wpCtlClass(){ const pl = document.querySelector('.player.wp'); if (pl) pl.classList.toggle('wp-ctl', wpCanCtl()); }
const wpGuard = (k, ms = 900) => { WP.guard[k] = performance.now() + ms; };
function wpSeekTo(t){ const v = WP.v; if (!v) return; WP.guard.seekTo = t; WP.guard.seekUntil = performance.now() + 2500; try { v.currentTime = t; } catch(_){} }
// pone el video donde dice la sala
function wpApply(hard, gesture){
  const v = WP.v, r = WP.room; if (!v || !r || v.readyState < 1) return;
  const dur = v.duration || Infinity; let exp = wpExpected();
  if (exp >= dur - 0.3){ exp = dur - 0.3; }
  if (r.paused){
    if (!v.paused){ wpGuard('pause'); v.pause(); }
    if (Math.abs(v.currentTime - exp) > 0.35) wpSeekTo(exp);
    v.playbackRate = 1;
    return;
  }
  if (v.ended && exp >= dur - 1) return;
  const d = v.currentTime - exp;
  if (hard || Math.abs(d) > 2.5) { if (Math.abs(d) > 0.5) wpSeekTo(exp + (v.paused ? 0 : 0.2)); v.playbackRate = 1; }
  if (v.paused){
    wpGuard('play', 1500);
    const p = v.play();
    if (p && p.catch) p.catch(err => {
      if (err?.name !== 'NotAllowedError' || !WP.v) return;
      // el navegador no deja arrancar con sonido: probamos en silencio y ofrecemos activarlo; si tampoco, un botón para tocar
      v.muted = true; wpGuard('play', 1500);
      v.play().then(() => { const s = v.parentElement.querySelector('.rvp-sound'); if (s) s.hidden = false; })
        .catch(() => { WP.blocked = true; v.closest('.player')?.querySelector('.wp-tap')?.removeAttribute('hidden'); wpTrack(); });
    });
  }
}
// corrección continua: chiquito = velocidad 0.95–1.05 hasta alcanzar; grande = salto
function wpTick(){
  const v = WP.v, r = WP.room;
  if (!v || !r) return;
  wpTrack();
  if (r.paused || v.paused || v.seeking || v.readyState < 3 || v.ended) { if (v.playbackRate !== 1 && (r.paused || v.paused)) v.playbackRate = 1; return; }
  const d = v.currentTime - wpExpected();
  const a = Math.abs(d);
  if (a > 2.5){
    WP.behind++; wpSeekTo(wpExpected() + 0.3); v.playbackRate = 1;
    if (WP.behind === 3) wpNote('Tu conexión va lenta: estás sincronizando con la reproducción', 'warn');
    return;
  }
  if (a < 0.12){ if (v.playbackRate !== 1) v.playbackRate = 1; WP.behind = 0; return; }
  if (a < 0.25 && v.playbackRate === 1) return;
  const rate = 1 - Math.max(-0.06, Math.min(0.06, d * 0.08));
  v.playbackRate = Math.round(rate * 100) / 100;
}
// el usuario tocó play / pausa / adelantó
async function wpUser(kind){
  const v = WP.v; if (!v || !WP.room) return;
  if (!wpCanCtl()){
    wpNote('Solo el anfitrión controla la reproducción');
    wpApply(true); return;
  }
  const pos = v.currentTime;
  if (kind === 'seek') return wpCtl('seek', pos);
  wpCtl(kind, pos);
}
async function wpCtl(action, pos, extra = {}){
  const r = WP.room; if (!r) return;
  // se aplica ya en mi pantalla; la respuesta del servidor confirma (o corrige)
  const opt = { ...r, pos, at: new Date(wpNow()).toISOString(), paused: action === 'pause' ? true : action === 'seek' ? r.paused : false };
  if (action === 'play' || action === 'pause' || action === 'seek') WP.room = opt;
  try {
    const row = await wpRpc('wp_control', { r: r.id, p_action: action, p_pos: pos, p_rev: +r.rev, p_season: extra.s ?? null, p_episode: extra.e ?? null, p_title: extra.t ?? null });
    if (row && row.id) wpSetRoom(row);
  } catch(e){
    wpNote(wpErrMsg(e), 'warn');
    try { await wpFetchAll(); } catch(_){} wpApply(true);
  }
}

/* ---------- panel lateral: chat y participantes ---------- */
function wpBuildSide(){
  if (WP.side) return;
  const el = document.createElement('aside'); el.className = 'wps'; el.setAttribute('aria-label', 'Watch Party');
  el.innerHTML = `<header class="wps-h"><div class="wps-t"><b>Watch Party</b><button class="wps-code" data-wp-copycode title="Copiar código"></button></div>
      <div class="wps-hb"><button class="wpib" data-wp-invite aria-label="Invitar" title="Invitar">${WPI.invite}</button><button class="wpib host-only" data-wp-settings aria-label="Opciones de la sala" title="Opciones">${WPI.sliders}</button><button class="wpib wps-close" data-wp-side aria-label="Ocultar panel" title="Ocultar">${WPI.x}</button></div></header>
    <nav class="wps-tabs" role="tablist"><button role="tab" data-wp-tab="chat">${WPI.chat}Chat<span class="wp-badge" hidden></span></button><button role="tab" data-wp-tab="people">${WPI.users}Personas <span class="wps-n"></span></button></nav>
    <section class="wps-chat" role="tabpanel"><div class="wps-msgs" tabindex="0" aria-live="polite"></div><button class="wps-new" hidden>Mensajes nuevos ↓</button>
      <form class="wps-in" data-wp-chatform autocomplete="off"><input type="text" maxlength="300" enterkeyhint="send" placeholder="Escribí un mensaje…" aria-label="Mensaje"><button class="wpib send" type="submit" aria-label="Enviar">${WPI.send}</button></form></section>
    <section class="wps-people" role="tabpanel" hidden><div class="wps-pend"></div><ul class="wps-list"></ul>
      <div class="wps-pfoot"><button class="wpb ghost sm" data-wp-leave>${WPI.out}Salir de la sala</button><button class="wpb ghost sm danger host-only" data-wp-end>Terminar para todos</button></div></section>`;
  WP.side = el;
  const box = el.querySelector('.wps-msgs'), nb = el.querySelector('.wps-new');
  box.addEventListener('scroll', () => {
    if (wpAtBottom()){ nb.hidden = true; }
    if (box.scrollTop < 40 && WP.more && !WP.loadingOld) wpOlder();
  });
  nb.addEventListener('click', () => { box.scrollTop = box.scrollHeight; nb.hidden = true; });
  wpShowTab(); wpRenderChatInput();
}
function wpMountSide(){
  const mount = document.getElementById('wpSideMount');
  if (mount && WP.side && !S.playerOpen){ mount.appendChild(WP.side); wpRenderHead(); wpRenderPeople(); }
}
function wpShowTab(){
  const el = WP.side; if (!el) return;
  el.querySelectorAll('[data-wp-tab]').forEach(b => { const on = b.dataset.wpTab === WP.tab; b.classList.toggle('on', on); b.setAttribute('aria-selected', on); });
  el.querySelector('.wps-chat').hidden = WP.tab !== 'chat'; el.querySelector('.wps-people').hidden = WP.tab !== 'people';
  if (WP.tab === 'chat'){ WP.unread = 0; wpRenderHead(); const b = el.querySelector('.wps-msgs'); b.scrollTop = b.scrollHeight; }
}
const wpSideVisible = () => !!WP.side && WP.side.isConnected && (!S.playerOpen || document.querySelector('.player.wp')?.classList.contains('side-on'));
function wpRenderHead(){
  const r = WP.room, el = WP.side;
  const inRoom = [...WP.members.values()].filter(m => m.state === 'in').length;
  if (el && r){
    el.querySelector('.wps-code').innerHTML = `${esc(wpFmt(r.code))}${WPI.copy}`;
    el.querySelector('.wps-n').textContent = inRoom;
    el.classList.toggle('is-host', wpIsHost());
    const tb = el.querySelector('[data-wp-tab=chat] .wp-badge'); tb.hidden = !WP.unread || WP.tab === 'chat'; tb.textContent = WP.unread > 9 ? '9+' : WP.unread;
  }
  const bar = document.querySelector('.player.wp .wp-bar');
  if (bar){ bar.querySelector('.wp-cnt b').textContent = inRoom; const bb = bar.querySelector('.wp-badge'); const show = WP.unread > 0 && !wpSideVisible(); bb.hidden = !show; bb.textContent = WP.unread > 9 ? '9+' : WP.unread; }
}
function wpStatus(m){
  const p = WP.presence[m.user_id];
  if (p) return { k: 'on', t: p.st === 'buf' ? 'Cargando…' : p.st === 'blocked' ? 'Tiene que tocar play' : p.st === 'lobby' ? 'En la sala de espera' : WP.room?.started ? 'Mirando' : 'Conectado' };
  const seen = wpTs(m.last_seen);
  if (wpNow() - seen < 45000) return { k: 're', t: 'Reconectando…' };
  return { k: 'off', t: 'Desconectado' };
}
function wpRenderPeople(){
  const el = WP.side; if (!el || !WP.room) return;
  const me = S.session.user.id, host = WP.room.host_id, isHost = wpIsHost();
  const list = [...WP.members.values()].filter(m => m.state === 'in')
    .sort((a, b) => (b.user_id === host) - (a.user_id === host) || (b.user_id === me) - (a.user_id === me) || wpTs(a.joined_at) - wpTs(b.joined_at));
  el.querySelector('.wps-list').innerHTML = list.map(m => { const s = wpStatus(m);
    return `<li class="wpp-row">${wpAv(m.name, m.avatar)}<i class="wpdot ${s.k}" title="${esc(s.t)}"></i>
      <span class="wpm-n"><b>${esc(m.name)}${m.user_id === me ? ' <em>(vos)</em>' : ''}</b><small>${m.user_id === host ? `<span class="wp-host">${WPI.crown}Anfitrión</span>` : ''}${m.muted ? `<span class="wp-muted">${WPI.mute}Silenciado</span>` : ''}${esc(s.t)}</small></span>
      ${isHost && m.user_id !== me ? `<button class="wpib" data-wp-mmenu="${esc(m.user_id)}" aria-label="Opciones de ${esc(m.name)}">${WPI.more}</button>` : ''}</li>`; }).join('')
    || `<li class="wps-empty">${WPI.users}<span>Todavía no hay nadie más.<br>Invitá a tus amigos con el código.</span></li>`;
  const pend = isHost ? [...WP.members.values()].filter(m => m.state === 'pending') : [];
  el.querySelector('.wps-pend').innerHTML = pend.length ? `<small class="wpk">Quieren entrar</small>` + pend.map(m => `<div class="wpp-row pend">${wpAv(m.name, m.avatar)}<span class="wpm-n"><b>${esc(m.name)}</b></span>
      <button class="wpb sm pri" data-wp-admit="${esc(m.user_id)}">Aceptar</button><button class="wpib" data-wp-deny="${esc(m.user_id)}" aria-label="Rechazar">${WPI.x}</button></div>`).join('') : '';
}
function wpAtBottom(){ const b = WP.side?.querySelector('.wps-msgs'); return !b || b.scrollHeight - b.scrollTop - b.clientHeight < 60; }
function wpMsgHtml(m){
  if (m.kind === 'system') return `<div class="wpmsg sys" data-id="${m.id}"><span>${esc(m.body)}</span></div>`;
  const t = new Date(wpTs(m.created_at)); const hh = t.toLocaleTimeString('es-AR', { hour: '2-digit', minute: '2-digit' });
  const isHost = m.user_id === WP.room?.host_id, mine = m.user_id === S.session?.user.id;
  return `<div class="wpmsg${mine ? ' me' : ''}" data-id="${m.id}">${wpAv(m.name, m.avatar, 'sm')}<div class="wpmsg-b"><div class="wpmsg-h"><b>${esc(m.name || 'Alguien')}</b>${isHost ? `<span class="wp-host">${WPI.crown}</span>` : ''}<time>${hh}</time></div><p>${esc(m.body)}</p></div></div>`;
}
function wpAddMsgs(list, initial){
  list = (list || []).filter(m => m && m.id > WP.lastId);
  if (!list.length){ if (initial) wpRenderChat(); return; }
  WP.msgs.push(...list); if (WP.msgs.length > 400) WP.msgs.splice(0, WP.msgs.length - 400);
  WP.lastId = Math.max(WP.lastId, ...list.map(m => m.id)); WP.firstId = WP.msgs[0]?.id || 0;
  if (initial){ wpRenderChat(); return; }
  const box = WP.side?.querySelector('.wps-msgs'); if (!box) return;
  const stick = wpAtBottom(); box.querySelector('.wps-empty')?.remove();
  box.insertAdjacentHTML('beforeend', list.map(wpMsgHtml).join(''));
  const me = S.session.user.id;
  // avisos discretos de lo que pasa en la sala (no los de mis propias acciones)
  const myName = wpMe()?.name || wpProfile().name;
  for (const m of list) if (m.kind === 'system' && !m.body.startsWith(myName + ' ')) wpNote(m.body.replace(/^(.+) (pausó|reanudó) /, (x, n, v) => (n === WP.members.get(WP.room?.host_id)?.name ? 'El anfitrión ' : n + ' ') + v + ' '));
  const others = list.filter(m => m.kind === 'user' && m.user_id !== me).length;
  if (stick || list.some(m => m.user_id === me)) box.scrollTop = box.scrollHeight;
  else if (others) WP.side.querySelector('.wps-new').hidden = false;
  if (others && (!wpSideVisible() || WP.tab !== 'chat')){ WP.unread += others; wpRenderHead(); }
}
function wpRenderChat(){
  const box = WP.side?.querySelector('.wps-msgs'); if (!box) return;
  box.innerHTML = (WP.more ? '<div class="wps-old"><span class="wpj-spin sm"></span></div>' : '') +
    (WP.msgs.length ? '' : `<div class="wps-empty">${WPI.chat}<span>Todavía no hay mensajes.<br>¡Saludá a la sala!</span></div>`) + WP.msgs.map(wpMsgHtml).join('');
  box.scrollTop = box.scrollHeight;
}
async function wpOlder(){
  if (!WP.firstId || !WP.id) return; WP.loadingOld = true;
  try {
    const { data } = await S.sb.from('wp_messages').select('id,user_id,name,avatar,kind,body,created_at').eq('room_id', WP.id).lt('id', WP.firstId).order('id', { ascending: false }).limit(50);
    const old = (data || []).reverse(); WP.more = old.length === 50;
    const box = WP.side.querySelector('.wps-msgs'), h = box.scrollHeight;
    WP.msgs.unshift(...old); WP.firstId = WP.msgs[0]?.id || 0;
    box.querySelector('.wps-old')?.remove();
    box.insertAdjacentHTML('afterbegin', (WP.more ? '<div class="wps-old"><span class="wpj-spin sm"></span></div>' : '') + old.map(wpMsgHtml).join(''));
    box.scrollTop = box.scrollHeight - h + box.scrollTop;
  } catch(_){}
  WP.loadingOld = false;
}
function wpRenderChatInput(){
  const f = WP.side?.querySelector('.wps-in'); if (!f || !WP.room) return;
  const i = f.querySelector('input'), me = wpMe();
  const why = !WP.room.chat_on ? 'El anfitrión desactivó el chat' : me?.muted ? 'El anfitrión te silenció en el chat' : '';
  i.disabled = !!why; f.querySelector('button').disabled = !!why; i.placeholder = why || 'Escribí un mensaje…';
}
async function wpSend(text){
  text = text.trim(); if (!text || !WP.id) return;
  if (Date.now() - WP.sendAt < 700){ wpNote('Esperá un segundo entre mensajes'); return false; }
  WP.sendAt = Date.now();
  try { await wpRpc('wp_send', { r: WP.id, p_body: text.slice(0, 300) }); return true; }
  catch(e){ wpNote(wpErrMsg(e), 'warn'); return false; }
}

/* ---------- ventanitas (crear, invitar, opciones, confirmar) ---------- */
function wpModal(html, cls){
  document.querySelectorAll('.wpm').forEach(m => m.remove());
  const m = document.createElement('div'); m.className = 'wpm'; m.setAttribute('role', 'dialog'); m.setAttribute('aria-modal', 'true');
  m.innerHTML = `<div class="wpm-card ${cls || ''}"><button class="wpib wpm-x" data-wpm-close aria-label="Cerrar">${WPI.x}</button>${html}</div>`;
  (document.querySelector('.player.wp') || document.body).appendChild(m);
  requestAnimationFrame(() => m.classList.add('on'));
  m.addEventListener('click', e => { if (e.target === m || e.target.closest('[data-wpm-close]')) wpModalClose(); });
  setTimeout(() => m.querySelector('input:not([type=checkbox]),select,button.pri')?.focus({ preventScroll: true }), 60);
  return m;
}
function wpModalClose(){ document.querySelectorAll('.wpm').forEach(m => { m.classList.remove('on'); setTimeout(() => m.remove(), 220); }); }
const wpToggle = (name, label, hint, on) => `<label class="wpt"><span><b>${label}</b><small>${hint}</small></span><input type="checkbox" name="${name}" ${on ? 'checked' : ''}><i></i></label>`;
function wpCreateModal(tid){
  const t = byId(tid); if (!t) return;
  if (!S.session){ openAuth({ reason: 'watch', href: titlePath(t) }); return; }
  const tg = playTarget(t);
  const eps = t.type === 'serie' ? flatEpisodes(t).filter(x => safeUrl(x.e.url) && !itemSoon(t, x.s, x.e)) : [];
  const url = t.type === 'serie' ? (eps.length ? eps[0].e.url : '') : t.url;
  if (!safeUrl(url)){ toast('Este título todavía no tiene video', true); return; }
  if (embedFor(t.type === 'serie' ? (tg?.url || url) : url)?.type === 'iframe'){ toast('Este video no se puede ver en Watch Party (es un video incrustado de otra página)', true); return; }
  const sel = tg ? `${tg.season}:${tg.episode}` : eps[0] ? `${eps[0].s.number}:${eps[0].e.number}` : '';
  const m = wpModal(`<div class="wpm-head">${t.poster ? `<img src="${esc(t.poster)}" alt="">` : ''}<div><small class="wpk">VER CON AMIGOS</small><h2>${esc(t.title)}</h2><p>Creá una sala, pasales el enlace y miren todo sincronizado, con chat.</p></div></div>
    <form class="wpm-f" data-wp-create="${esc(t.id)}">
      ${eps.length ? `<label class="wpsel"><span>Qué van a mirar</span><select name="ep">${sortedSeasons(t).map(s => { const L = eps.filter(x => x.s.number === s.number); return L.length ? `<optgroup label="${esc(s.title || 'Temporada ' + s.number)}">${L.map(x => `<option value="${x.s.number}:${x.e.number}" ${`${x.s.number}:${x.e.number}` === sel ? 'selected' : ''}>T${x.s.number}:E${x.e.number}${x.e.title ? ' · ' + esc(x.e.title) : ''}</option>`).join('')}</optgroup>` : ''; }).join('')}</select></label>` : ''}
      <div class="wpm-seg" role="radiogroup" aria-label="Acceso"><label><input type="radio" name="privacy" value="link" checked><span><b>Con enlace</b><small>Entra quien tenga el enlace o el código</small></span></label><label><input type="radio" name="privacy" value="private"><span><b>Privada</b><small>Vos aceptás a cada persona</small></span></label></div>
      <details class="wpm-more"><summary>Más opciones</summary>
        ${wpToggle('guest', 'Todos pueden controlar', 'Pausar, adelantar y cambiar de capítulo', false)}
        ${wpToggle('chat', 'Chat', 'Mensajes durante la reproducción', true)}
        ${wpToggle('late', 'Entrar con la reproducción empezada', 'Quien llegue tarde se suma donde estén', true)}
        <label class="wpsel row"><span>Máximo de personas</span><select name="max">${[2, 3, 4, 5, 6, 8, 10, 12, 15, 20].map(n => `<option ${n === 8 ? 'selected' : ''}>${n}</option>`).join('')}</select></label>
      </details>
      <button class="wpb pri big" type="submit">${WPI.users}Crear sala</button></form>`, 'create');
  return m;
}
async function wpCreate(form){
  const t = byId(form.dataset.wpCreate), fd = new FormData(form), btn = form.querySelector('[type=submit]');
  const [s, e] = String(fd.get('ep') || '').split(':');
  btn.disabled = true; btn.classList.add('busy');
  const pf = wpProfile();
  try {
    const room = await wpRpc('wp_create', { p_title: t.id, p_season: s ? +s : null, p_episode: e ? +e : null, p_name: pf.name, p_avatar: pf.avatar || null,
      p_privacy: fd.get('privacy') || 'link', p_guest_control: !!fd.get('guest'), p_chat: !!fd.get('chat'), p_late: !!fd.get('late'), p_max: +fd.get('max') || 8 });
    wpModalClose(); if (S.playerOpen) closePlayer();
    navigate('/watchparty/' + room.code);
    setTimeout(() => wpInviteModal(true), 700);
  } catch(err){ btn.disabled = false; btn.classList.remove('busy'); toast(wpErrMsg(err), true); }
}
function wpInviteModal(fresh){
  const r = WP.room; if (!r) return;
  const link = wpLink(r.code), host = wpIsHost();
  wpModal(`<div class="wpm-ic">${WPI.invite}</div><h2>${fresh ? '¡Sala creada! Invitá a tus amigos' : 'Invitar a la Watch Party'}</h2>
    <p class="wpm-sub">Compartí el enlace o el código. ${r.privacy === 'private' ? 'Vas a tener que aceptar a cada persona.' : 'Entran directo a esta sala.'}</p>
    <div class="wpm-link"><span>${esc(link.replace(/^https?:\/\//, ''))}</span><button class="wpb sm" data-wp-copy="${esc(link)}">${WPI.copy}Copiar enlace</button></div>
    <div class="wpm-codebox"><small>Código</small><b>${esc(wpFmt(r.code))}</b><button class="wpib" data-wp-copy="${esc(wpFmt(r.code))}" aria-label="Copiar código" title="Copiar código">${WPI.copy}</button></div>
    <div class="wpm-row">${navigator.share ? `<button class="wpb" data-wp-share>${WPI.share}Compartir</button>` : ''}
      <span class="wpm-state ${r.locked ? 'off' : ''}">${r.locked ? WPI.lock + 'Sala cerrada' : WPI.unlock + 'Sala abierta'}</span></div>
    ${host ? `<div class="wpm-row end"><button class="wpb ghost sm" data-wp-lock>${r.locked ? WPI.unlock + 'Abrir la sala' : WPI.lock + 'Cerrar la sala'}</button><button class="wpb ghost sm" data-wp-newcode>${WPI.refresh}Nuevo enlace</button></div>` : ''}`, 'invite');
}
function wpSettingsModal(){
  const r = WP.room; if (!r || !wpIsHost()) return;
  wpModal(`<h2>Opciones de la sala</h2><form class="wpm-f" data-wp-setform>
    ${wpToggle('guest', 'Todos pueden controlar', 'Pausar, adelantar y cambiar de capítulo', r.guest_control)}
    ${wpToggle('chat', 'Chat', 'Mensajes durante la reproducción', r.chat_on)}
    ${wpToggle('late', 'Entrar con la reproducción empezada', 'Quien llegue tarde se suma donde estén', r.late_join)}
    ${wpToggle('private', 'Sala privada', 'Vos aceptás a cada persona nueva', r.privacy === 'private')}
    ${wpToggle('locked', 'Cerrar la sala', 'No entra nadie más', r.locked)}
    <label class="wpsel row"><span>Máximo de personas</span><select name="max">${[2, 3, 4, 5, 6, 8, 10, 12, 15, 20].map(n => `<option ${n === r.max_people ? 'selected' : ''}>${n}</option>`).join('')}</select></label>
    <div class="wpm-row end"><button type="button" class="wpb ghost sm" data-wp-content>${WPI.film}Cambiar título</button><button type="button" class="wpb ghost sm danger" data-wp-end>Terminar para todos</button></div>
    <button class="wpb pri" type="submit">Guardar</button></form>`, 'settings');
}
function wpConfirm(title, text, okLabel, danger){
  return new Promise(res => {
    const m = wpModal(`<h2>${esc(title)}</h2><p class="wpm-sub">${esc(text)}</p><div class="wpm-row end"><button class="wpb" data-wpm-close>Cancelar</button><button class="wpb pri${danger ? ' danger' : ''}" data-ok>${esc(okLabel)}</button></div>`, 'confirm');
    const obs = new MutationObserver(() => { if (!m.isConnected){ obs.disconnect(); res(false); } }); obs.observe(m.parentElement, { childList: true });
    m.querySelector('[data-ok]').addEventListener('click', () => { obs.disconnect(); wpModalClose(); res(true); });
  });
}
function wpContentModal(){
  if (!wpIsHost()) return;
  const pool = published().filter(t => { const u = t.type === 'serie' ? flatEpisodes(t).find(x => safeUrl(x.e.url))?.e.url : t.url; return safeUrl(u) && embedFor(u)?.type !== 'iframe' && !isSoon(t); });
  const m = wpModal(`<h2>Cambiar lo que miran</h2><p class="wpm-sub">Todos vuelven a la sala de espera con el título nuevo.</p>
    <input class="wpm-search" type="text" placeholder="Buscar serie o película…" aria-label="Buscar">
    <div class="wpm-grid"></div>`, 'content');
  const grid = m.querySelector('.wpm-grid'), inp = m.querySelector('.wpm-search');
  const draw = () => { const q = srchNorm(inp.value); grid.innerHTML = pool.filter(t => !q || srchNorm(t.title).includes(q)).slice(0, 30).map(t =>
    `<button class="wpm-tile" data-wp-pick="${esc(t.id)}">${t.poster ? `<img src="${esc(t.poster)}" alt="" loading="lazy">` : ''}<span>${esc(t.title)}</span></button>`).join('') || '<p class="wpm-sub">No encontramos nada con ese nombre.</p>'; };
  inp.addEventListener('input', draw); draw();
}

/* ---------- clics y formularios ---------- */
document.addEventListener('click', async e => {
  const q = s => e.target.closest(s);
  let b;
  if ((b = q('[data-wp-new]'))){ e.preventDefault(); wpCreateModal(b.dataset.wpNew); return; }
  // en la Watch Party, "siguiente capítulo" y la lista de capítulos pasan por la sala
  if (WP.v && S.playerOpen && (b = q('[data-pl-next]'))){
    e.preventDefault(); e.stopImmediatePropagation();
    if (!wpCanCtl()){ wpNote('Solo el anfitrión cambia de capítulo'); return; }
    wpCtl('episode', 0, { s: +b.dataset.s, e: +b.dataset.e }); return;
  }
  if ((b = q('[data-wp-join]'))){ b.disabled = true; WP.err = ''; await wpJoin(); return; }
  if (q('[data-wp-retry]')){ const c = WP.code; WP.autoJoin = WP.view === 'left'; WP.code = ''; wpOpen(c); return; }
  if (q('[data-wp-cancel]')){ try { await wpRpc('wp_leave', { r: WP.peek.id }); } catch(_){} wpTeardown(); WP.code = ''; navigate('/'); return; }
  if (q('[data-wp-start]')){ wpCtl('start', 0); return; }
  if (q('[data-wp-watch]')){ wpWatch(); return; }
  if (q('[data-wp-invite]')){ wpInviteModal(); return; }
  if (q('[data-wp-settings]')){ wpSettingsModal(); return; }
  if (q('[data-wp-content]')){ wpContentModal(); return; }
  if ((b = q('[data-wp-pick]'))){
    const t = byId(b.dataset.wpPick); const ep = t.type === 'serie' ? flatEpisodes(t).find(x => safeUrl(x.e.url) && !itemSoon(t, x.s, x.e)) : null;
    wpModalClose(); wpCtl('content', 0, { t: t.id, s: ep ? +ep.s.number : null, e: ep ? +ep.e.number : null }); return;
  }
  if (q('[data-wp-copycode]')){ wpCopy(wpFmt(WP.room?.code), 'Código copiado'); return; }
  if ((b = q('[data-wp-copy]'))){ wpCopy(b.dataset.wpCopy, /^https?:/.test(b.dataset.wpCopy) ? 'Enlace copiado' : 'Código copiado'); return; }
  if (q('[data-wp-share]')){ try { await navigator.share({ title: 'Watch Party · Reality Vault', text: `Mirá conmigo en Reality Vault. Código: ${wpFmt(WP.room.code)}`, url: wpLink(WP.room.code) }); } catch(_){} return; }
  if (q('[data-wp-lock]')){ try { wpSetRoom(await wpRpc('wp_settings', { r: WP.id, p_guest_control: null, p_chat: null, p_late: null, p_max: null, p_locked: !WP.room.locked, p_privacy: null })); wpInviteModal(); } catch(err){ wpNote(wpErrMsg(err), 'warn'); } return; }
  if (q('[data-wp-newcode]')){
    if (!await wpConfirm('¿Generar un enlace nuevo?', 'El enlace y el código actuales dejan de funcionar. Quienes ya están en la sala siguen adentro.', 'Generar')) return;
    try { const row = await wpRpc('wp_new_invite', { r: WP.id }); wpSetRoom(row); WP.code = row.code; history.replaceState(history.state, '', '/watchparty/' + row.code); S.wpCode = row.code; wpInviteModal(); } catch(err){ wpNote(wpErrMsg(err), 'warn'); } return;
  }
  if (q('[data-wp-side]')){
    const pl = document.querySelector('.player.wp'); if (!pl) return;
    WP.sideOn = !pl.classList.contains('side-on'); pl.classList.toggle('side-on', WP.sideOn);
    if (WP.sideOn && WP.tab === 'chat'){ WP.unread = 0; const bx = WP.side?.querySelector('.wps-msgs'); if (bx) bx.scrollTop = bx.scrollHeight; }
    wpRenderHead(); return;
  }
  if ((b = q('[data-wp-tab]'))){ WP.tab = b.dataset.wpTab; wpShowTab(); return; }
  if ((b = q('[data-wp-mmenu]'))){ wpMemberMenu(b); return; }
  if ((b = q('[data-wp-maction]'))){
    const [uid, act] = b.dataset.wpMaction.split('|'); document.querySelector('.wp-pop')?.remove();
    const m = WP.members.get(uid);
    if (act === 'kick' && !await wpConfirm(`¿Sacar a ${m?.name || 'esta persona'}?`, 'No va a poder volver a entrar a esta sala.', 'Sacar', true)) return;
    if (act === 'host' && !await wpConfirm(`¿Pasarle el control a ${m?.name || 'esta persona'}?`, 'Va a ser el nuevo anfitrión y vos pasás a ser participante.', 'Pasar el control')) return;
    try { await wpRpc('wp_member', { r: WP.id, p_user: uid, p_action: act }); if (act === 'host'){ WP.room = { ...WP.room, host_id: uid }; wpCtlClass(); wpRenderPeople(); wpRenderHead(); if (!S.playerOpen) wpRender(); } } catch(err){ wpNote(wpErrMsg(err), 'warn'); }
    return;
  }
  if ((b = q('[data-wp-admit]')) || (b = q('[data-wp-deny]'))){
    const ok = !!b.dataset.wpAdmit, uid = b.dataset.wpAdmit || b.dataset.wpDeny;
    try { await wpRpc('wp_admit', { r: WP.id, p_user: uid, p_ok: ok }); } catch(err){ wpNote(wpErrMsg(err), 'warn'); } return;
  }
  if (q('[data-wp-leave]')){
    if (!await wpConfirm('¿Salir de la Watch Party?', wpIsHost() ? 'El control pasa a otra persona y la sala sigue sin vos.' : 'Los demás siguen mirando. Podés volver con el mismo enlace.', 'Salir')) return;
    const id = WP.id; try { await wpRpc('wp_leave', { r: id }); } catch(_){}
    if (S.playerOpen) closePlayer(); wpTeardown(true); WP.view = 'left'; wpRender(); return;
  }
  if (q('[data-wp-end]')){
    if (!await wpConfirm('¿Terminar la Watch Party?', 'Se termina para todos y el enlace deja de funcionar.', 'Terminar para todos', true)) return;
    try { await wpRpc('wp_end', { r: WP.id }); wpEnded(); } catch(err){ wpNote(wpErrMsg(err), 'warn'); } return;
  }
  if (!q('.wp-pop') && !q('[data-wp-mmenu]')) document.querySelector('.wp-pop')?.remove();
}, true);
function wpMemberMenu(btn){
  document.querySelector('.wp-pop')?.remove();
  const uid = btn.dataset.wpMmenu, m = WP.members.get(uid); if (!m) return;
  const pop = document.createElement('div'); pop.className = 'wp-pop'; pop.setAttribute('role', 'menu');
  pop.innerHTML = `<button role="menuitem" data-wp-maction="${esc(uid)}|host">${WPI.crown}Hacer anfitrión</button>
    <button role="menuitem" data-wp-maction="${esc(uid)}|${m.muted ? 'unmute' : 'mute'}">${WPI.mute}${m.muted ? 'Dejar escribir en el chat' : 'Silenciar en el chat'}</button>
    <button role="menuitem" class="danger" data-wp-maction="${esc(uid)}|kick">${WPI.out}Sacar de la sala</button>`;
  WP.side.appendChild(pop);
  const r = btn.getBoundingClientRect(), sr = WP.side.getBoundingClientRect();
  pop.style.top = Math.min(r.bottom - sr.top + 4, sr.height - pop.offsetHeight - 8) + 'px'; pop.style.right = '12px';
}
async function wpCopy(text, ok){
  try { await navigator.clipboard.writeText(text); wpNote(ok); }
  catch(_){ const ta = document.createElement('textarea'); ta.value = text; ta.style.cssText = 'position:fixed;opacity:0'; document.body.appendChild(ta); ta.select(); try { document.execCommand('copy'); wpNote(ok); } catch(__){ wpNote('No se pudo copiar'); } ta.remove(); }
}
document.addEventListener('submit', async e => {
  const f = e.target;
  if (f.matches('[data-wp-create]')){ e.preventDefault(); wpCreate(f); }
  else if (f.matches('[data-wp-codeform]')){ e.preventDefault(); const c = wpNorm(f.code.value); if (c.length !== 8){ WP.typed = c; WP.err = 'El código tiene 8 caracteres (por ejemplo ABCD-1234).'; render(); return; } WP.err = ''; navigate('/watchparty/' + c); }
  else if (f.matches('[data-wp-chatform]')){ e.preventDefault(); const i = f.querySelector('input'); const v = i.value; if (!v.trim()) return; i.value = ''; if (await wpSend(v) === false && !i.value) i.value = v; i.focus(); }
  else if (f.matches('[data-wp-setform]')){
    e.preventDefault(); const fd = new FormData(f);
    try { wpSetRoom(await wpRpc('wp_settings', { r: WP.id, p_guest_control: !!fd.get('guest'), p_chat: !!fd.get('chat'), p_late: !!fd.get('late'), p_max: +fd.get('max'), p_locked: !!fd.get('locked'), p_privacy: fd.get('private') ? 'private' : 'link' })); wpModalClose(); wpNote('Opciones guardadas'); }
    catch(err){ wpNote(wpErrMsg(err), 'warn'); }
  }
}, true);
document.addEventListener('input', e => { if (e.target.id === 'wpCodeIn'){ const c = wpNorm(e.target.value); e.target.value = c.length > 4 ? wpFmt(c) : c; } });
document.addEventListener('keydown', e => { if (e.key === 'Escape' && document.querySelector('.wpm')){ e.stopImmediatePropagation(); wpModalClose(); } }, true);
// el teclado del celular: el chat sube con él
if (window.visualViewport) visualViewport.addEventListener('resize', () => { document.documentElement.style.setProperty('--vvh', visualViewport.height + 'px'); });
window.addEventListener('pagehide', () => { if (WP.ch) try { WP.ch.untrack(); } catch(_){} });


function routeFromPath(){
  // old links with # (…/#t-id, …/#admin) still work
  const h = location.hash.replace('#','');
  if (h){
    if (h.startsWith('t-')){ const t = byId(h.slice(2)); if (t){ history.replaceState(null,'',titlePath(t)); } else { S.pendingId = h.slice(2); } }
    else if (['series','peliculas','admin','mi-lista','activar'].includes(h)) history.replaceState(null,'','/'+h);
  }
  const parts = decodeURIComponent(location.pathname).replace(/\/+$/,'').split('/').filter(Boolean);
  if (S.pendingId){ S.titleSlug = null; S.titleKind = null; return 'title'; }
  // /ver/serie/<slug>/<temporada>/<capítulo> · /ver/pelicula/<slug> · /ver/serie/<slug>/extra/<t>/<n>: la página propia del reproductor
  if (parts[0] === 'ver' && parts.length >= 3 && (parts[1] === 'serie' || parts[1] === 'pelicula')){
    S.titleKind = parts[1]; S.titleSlug = parts[2];
    S.watchReq = parts[3] === 'extra' ? { x: [parts[4], parts[5]] } : parts.length >= 5 ? { s: parts[3], e: parts[4] } : {};
    return 'title';
  }
  if (parts[0] === 'watchparty'){ S.wpCode = wpNorm(parts[1] || ''); return 'party'; }
  if (parts.length === 2 && parts[0] === 'persona'){ S.personSlug = parts[1]; return 'persona'; }
  if (parts.length === 2 && parts[0] === 'coleccion'){ S.collSlug = parts[1]; return 'coleccion'; }
  if (parts.length === 2 && (parts[0] === 'serie' || parts[0] === 'pelicula')){ S.titleKind = parts[0]; S.titleSlug = parts[1]; return 'title'; }
  if (parts.length === 1 && ['series','peliculas','admin','mi-lista','activar','en-vivo','buscar','proximamente','pedir'].includes(parts[0])) return parts[0];
  return 'home';
}
function currentTitleId(){
  if (S.pendingId){ const t = byId(S.pendingId); if (t){ S.pendingId = null; S.titleKind = t.type === 'serie' ? 'serie' : 'pelicula'; S.titleSlug = slugOf(t); history.replaceState(null,'',titlePath(t)); return t.id; } return S.pendingId; }
  const t = findBySlug(S.titleKind, S.titleSlug); return t ? t.id : null;
}
function onRoute(){
  const r = routeFromPath();
  if (r !== 'party' && WP.code){ wpTeardown(); WP.code = ''; WP.view = ''; WP.room = null; }
  if (r !== S.route) S.cola = null; S.route = r; S.genre=''; S.tpTab=''; S.tpSeason=0; if (r === 'series' || r === 'peliculas') S.br = { q: '', genre: '', dec: '', sort: '' };
  if (r !== 'buscar'){ S.q=''; document.getElementById('q').value=''; }
  render(); window.scrollTo(0,0);
}
function navigate(path){
  if (path === '/') escInicio();
  if (path === location.pathname && !location.hash) { window.scrollTo(0,0); return; }
  history.pushState(null, '', path); onRoute();
}
document.addEventListener('click', e => {
  const a = e.target.closest('a[href]');
  if (e.defaultPrevented || !a || a.target === '_blank' || e.metaKey || e.ctrlKey || e.shiftKey || e.button) return;
  const href = a.getAttribute('href');
  if (!href.startsWith('/') || href.startsWith('//')) return;
  if (/^\/(tv|app)([?#]|$)/.test(href)) return; // las páginas de las apps (TV y celular) son archivos aparte
  e.preventDefault(); navigate(href);
});
window.addEventListener('popstate', () => {
  if (S.ignorePop){ S.ignorePop = false; return; }
  if (S.playerOpen){ closePlayer(true); return; }
  onRoute();
});
/* =====================================================================
   Estrenos con fecha, avisos, reportes, pedidos, frases y las pantallas
   nuevas del panel (Resumen, Catálogo en lista, Página de inicio, Pedidos)
   ===================================================================== */
const MES_ES = ['enero','febrero','marzo','abril','mayo','junio','julio','agosto','septiembre','octubre','noviembre','diciembre'];
function fechaDe(t){
  if (/^\d{4}-\d\d-\d\d$/.test(t.releaseAt || '')) return t.releaseAt;
  const m = String(t.releaseDate || '').trim().toLowerCase().match(/^(\d{1,2})\s+(?:de\s+)?([a-z]+)(?:\s+(?:de\s+)?(\d{4}))?$/); if (!m) return '';
  const mi = MES_ES.indexOf(m[2] === 'setiembre' ? 'septiembre' : m[2]); if (mi < 0) return '';
  const now = new Date(); let y = +m[3] || now.getFullYear();
  if (!m[3] && new Date(y, mi, +m[1]) - now < -150 * 864e5) y++;
  return `${y}-${String(mi + 1).padStart(2, '0')}-${String(m[1]).padStart(2, '0')}`;
}
const fechaTexto = iso => { const [, m, d] = iso.split('-'); return `${+d} de ${MES_ES[+m - 1]}`; };
function fechaLarga(iso, week){
  const en = !!(window.RVI18N && RVI18N.en);
  const s = new Date(iso + 'T12:00:00').toLocaleDateString(en ? 'en-US' : 'es-AR', { ...(week ? { weekday: 'long' } : {}), day: 'numeric', month: 'long' }).replace(/^([a-záéíóú]+),/, '$1');
  return s[0].toUpperCase() + s.slice(1);
}

/* ---------- Próximamente (/proximamente) ---------- */
function avBtn(id, big){
  if (!S.av.on) return '';
  const on = S.av.mine.has(id);
  return `<button class="px-b${big ? ' big' : ''}${on ? ' on' : ''}" data-avisame="${esc(id)}" aria-pressed="${on}">${on ? 'Te avisamos' : big ? 'Avisame cuando salga' : 'Avisame'}</button>`;
}

/* ---------- avisos de cada cuenta (tablas rv_* · supabase/13-pedidos-y-reportes.sql) ---------- */
S.av = { on: null, top: [], mine: new Set(), notices: [] };
const listoParaVer = t => !!t && t.status !== 'borrador' && !isSoon(t) && !!watchLink(t);
async function avLoad(){
  if (!S.sb) return;
  const redraw = () => { avDraw(); if (S.route === 'proximamente' || S.route === 'pedir'){ const y = scrollY; render(); scrollTo(0, y); } };
  const { data, error } = await S.sb.rpc('rv_pedidos_top');
  if (error){ if (/rv_pedidos_top|PGRST202|404/i.test((error.code || '') + ' ' + (error.message || ''))) S.av.on = false; redraw(); return; }
  S.av.on = true; S.av.top = data || []; S.av.mine = new Set(); S.av.notices = [];
  if (S.session){
    const me = S.session.user.id;
    const [a, p, r] = await Promise.all([S.sb.from('rv_avisame').select('title_id').eq('user_id', me), S.sb.from('rv_pedidos').select('id,name,norm,title_id').eq('user_id', me).eq('seen', false).neq('status', 'no'), S.sb.from('rv_reportes').select('id,title_id,season,episode,kind').eq('user_id', me).eq('status', 'listo').eq('seen', false)]);
    S.av.mine = new Set((a.data || []).map(x => x.title_id));
    const N = [];
    for (const id of S.av.mine){ const t = byId(id); if (listoParaVer(t)) N.push({ k: 'avisame', id, t, txt: `Ya podés ver ${t.title}` }); }
    for (const x of p.data || []){ const t = x.title_id ? byId(x.title_id) : published().find(z => srchNorm(z.title) === x.norm); if (listoParaVer(t)) N.push({ k: 'pedido', id: x.id, t, txt: `Lo pediste y ya está: ${t.title}` }); }
    for (const x of r.data || []){ const t = byId(x.title_id); if (t) N.push({ k: 'reporte', id: x.id, t, s: x.season, e: x.episode, txt: `Ya lo arreglamos: ${t.title}${x.season != null ? ` T${x.season}:E${x.episode}` : ''}` }); }
    S.av.notices = N;
  }
  redraw();
}
function avDraw(){
  let b = document.getElementById('avBox'); const n = S.av.notices[0];
  if (!n || S.route === 'admin' || S.playerOpen){ b?.remove(); return; }
  if (!b){ b = document.createElement('div'); b.id = 'avBox'; b.setAttribute('role', 'status'); document.body.appendChild(b); }
  b.innerHTML = `<span>${esc(n.txt)}</span><a href="${esc(titlePath(n.t))}" data-av-go>Ver</a><button data-av-x aria-label="Cerrar este aviso">✕</button>`;
}
async function avSeen(){
  const n = S.av.notices.shift(); avDraw(); if (!n) return;
  if (n.k === 'avisame'){ S.av.mine.delete(n.id); await S.sb.from('rv_avisame').delete().eq('user_id', S.session.user.id).eq('title_id', n.id); }
  else await S.sb.rpc('rv_visto', { que: n.k, fila: n.id });
}
async function avToggle(id){
  if (!S.session){ openAuth({ reason: 'list' }); return; }
  const on = S.av.mine.has(id), q = S.sb.from('rv_avisame');
  const { error } = on ? await q.delete().eq('user_id', S.session.user.id).eq('title_id', id) : await q.insert({ title_id: id });
  if (error && error.code !== '23505'){ toast('No se pudo guardar. Probá de nuevo en un momento.', true); return; }
  if (on) S.av.mine.delete(id); else S.av.mine.add(id);
  document.querySelectorAll(`[data-avisame="${CSS.escape(id)}"]`).forEach(b => { b.outerHTML = avBtn(id, b.classList.contains('big')); });
  if (!on) toast('Te avisamos acá cuando se pueda ver');
}

/* ---------- pedir un título (/pedir) ---------- */
function pedirList(){
  const top = S.av.top;
  return top.length ? `<h2>Lo más pedido</h2>${top.map(x => `<div class="pd-r"><span><b>${esc(x.name)}</b><small>${x.n} persona${+x.n === 1 ? '' : 's'}</small></span><button class="px-b${x.mine ? ' on' : ''}" data-pedir="${esc(x.name)}" ${x.mine ? 'disabled' : ''}>${x.mine ? 'Pedido' : 'Yo también'}</button></div>`).join('')}` : '';
}
function renderPedir(){
  return `<main class="pd"><h1>¿Qué querés ver?</h1>${S.av.on === false ? '<p class="empty-note">Los pedidos todavía no están activados.</p>' : `
    <form data-pedir-form><input id="pdq" maxlength="90" autocomplete="off" placeholder="Nombre de la serie o película" aria-label="Nombre de la serie o película"><button class="px-b" type="submit">Pedir</button></form>
    <p class="pd-m" id="pdMsg" role="status"></p><div id="pdList">${pedirList()}</div><p class="pd-n">Cuando esté en Reality Vault te aparece un aviso al entrar.</p>`}</main>`;
}
async function pedir(name){
  name = name.trim().replace(/\s+/g, ' '); const norm = srchNorm(name), msg = document.getElementById('pdMsg');
  if (norm.length < 2) return;
  const ya = published().find(t => srchNorm(t.title) === norm);
  if (ya){ if (msg) msg.innerHTML = `<a href="${esc(titlePath(ya))}">${esc(ya.title)}</a> <span>ya está en Reality Vault.</span>`; return; }
  if (!S.session){ openAuth({ reason: 'list' }); return; }
  const { error } = await S.sb.from('rv_pedidos').insert({ name, norm });
  if (error && error.code !== '23505'){ toast(/tope/.test(error.message || '') ? 'Llegaste al máximo de pedidos por hoy.' : 'No se pudo guardar. Probá de nuevo en un momento.', true); return; }
  toast(error ? 'Ya lo habías pedido' : 'Anotado, gracias');
  const { data } = await S.sb.rpc('rv_pedidos_top'); if (data) S.av.top = data;
  const i = document.getElementById('pdq'), l = document.getElementById('pdList'); if (i) i.value = ''; if (msg) msg.textContent = ''; if (l) l.innerHTML = pedirList();
}

/* ---------- avisar un problema (botón del reproductor) ---------- */
const REP_K = ['No se escucha', 'Subtítulos corridos', 'Se corta o no carga', 'Es otro video', 'Otra cosa'];
const REP_IC = '<svg viewBox="0 0 24 24"><path d="M6 21V4M6 4.6c4-2.4 7 2.2 12 0v9c-5 2.2-8-2.4-12 0"/></svg>';
function repOpen(o){
  document.getElementById('repBox')?.remove();
  const v = o.video, was = v && !v.paused; v?.pause();
  const at = Math.round(v?.currentTime || 0), t = byId(o.tid); let k = -1;
  const b = document.createElement('div'); b.id = 'repBox';
  const sub = `${t?.title || ''}${o.s !== '' && o.s != null && !o.x ? ` T${o.s}:E${o.e}` : ''}`;
  const draw = () => { b.innerHTML = `<div class="rep" role="dialog" aria-modal="true" aria-label="Avisar un problema"><button class="rep-x" data-x aria-label="Cerrar">✕</button><h2>¿Qué pasa con este video?</h2><p data-noi18n>${esc(sub)}</p>
    <div role="group" aria-label="Problema">${REP_K.map((n, i) => `<button class="rep-o" data-k="${i}" aria-pressed="${i === k}"><span>${n}</span><i></i></button>`).join('')}</div>
    ${k === 4 ? '<textarea id="repNote" maxlength="400" rows="2" placeholder="Contanos qué pasa" aria-label="Contanos qué pasa"></textarea>' : ''}
    <small>Mandamos también el minuto y el aparato que usás.</small><button class="px-b rep-s" data-s ${k < 0 ? 'disabled' : ''}>Enviar</button></div>`; };
  const close = () => { b.remove(); if (was) v.play().catch(() => {}); };
  draw(); (document.fullscreenElement || document.body).appendChild(b); b.querySelector('.rep-o').focus();
  b.addEventListener('keydown', e => { e.stopPropagation(); if (e.key === 'Escape') close(); });
  b.addEventListener('click', async e => {
    e.stopPropagation(); const el = e.target.closest('button');
    if (e.target === b || el?.dataset.x !== undefined){ close(); return; }
    if (el?.dataset.k){ k = +el.dataset.k; draw(); (b.querySelector('#repNote') || b.querySelector(`[data-k="${k}"]`)).focus(); return; }
    if (el?.dataset.s === undefined || k < 0) return;
    el.disabled = true; const note = b.querySelector('#repNote')?.value.trim() || '';
    const num = x => x === '' || x == null || isNaN(+x) ? null : +x;
    const { error } = await S.sb.from('rv_reportes').insert({ title_id: o.tid, season: o.x ? null : num(o.s), episode: o.x ? null : num(o.e), kind: REP_K[k], note: (o.x ? 'En un extra. ' : '') + note, at_sec: at, device: /Android|iPhone|iPad|Mobile/i.test(navigator.userAgent) ? 'web, celular' : 'web, compu' });
    close(); toast(error ? (/tope/.test(error.message || '') ? 'Ya mandaste varios avisos hoy.' : 'No se pudo enviar. Probá de nuevo en un momento.') : 'Gracias, ya nos llegó. Te avisamos cuando esté arreglado.', !!error);
  });
}

/* ---------- buscar por frase (api/frases.js) ---------- */
S.fr = { q: '', busy: false, data: null, i: 0 };
const tmMin = s => { const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = String(Math.floor(s % 60)).padStart(2, '0'); return h ? `${h}:${String(m).padStart(2, '0')}:${x}` : `${m}:${x}`; };
function frMark(line, q){
  const A = { a: 'aáàâä', e: 'eéèêë', i: 'iíìîï', o: 'oóòôö', u: 'uúùûü', n: 'nñ' };
  const qs = srchNorm(q).replace(/ /g, ''); if (!qs) return esc(line);
  let m = null; try { m = new RegExp([...qs].map(c => `[${A[c] || c}]`).join('[^\\p{L}\\p{N}]*'), 'iu').exec(line); } catch (_) {}
  return m ? esc(line.slice(0, m.index)) + '<b>' + esc(m[0]) + '</b>' + esc(line.slice(m.index + m[0].length)) : esc(line);
}
function frInfo(x){
  const t = byId(x.t); if (!t) return null;
  const ep = x.s != null ? flatEpisodes(t).find(z => +z.s.number === x.s && +z.e.number === x.e)?.e : null;
  return { t, ep, img: safeUrl(ep?.thumb) || safeUrl(t.backdrop) || safeUrl(t.thumbWide) || safeUrl(t.poster) || '', cod: x.s != null ? `T${x.s}:E${x.e}` : '' };
}
function frHtml(){
  const f = S.fr; if (!f.q || srchNorm(S.q) !== f.q) return '';
  if (f.busy) return '<p class="fr-w">Buscando en los subtítulos…</p>';
  const L = (f.data?.scenes || []).map(x => ({ x, i: frInfo(x) })).filter(z => z.i); if (!L.length) return '';
  const k = Math.min(f.i, L.length - 1), c = L[k], n = Math.max(f.data.n, L.length);
  return `<h2 class="sr-h">${n === 1 ? 'Lo dicen en 1 escena' : `Lo dicen en ${n} escenas`}</h2><div class="fr">
    <div class="fr-a"><div class="fr-i"><span ${c.i.img ? `data-src="${esc(c.i.img)}"` : ''}></span><p data-noi18n>${esc(c.x.line)}</p></div>
      <div class="fr-f"><div data-noi18n><strong>${esc(c.i.t.title)}</strong><small>${esc([c.i.cod, c.i.ep?.title].filter(Boolean).join('. '))}</small></div><button class="px-b" data-fr-play="${k}">Ver desde ${tmMin(c.x.at)}</button></div></div>
    <div class="fr-l">${L.map((z, i) => `<button data-fr="${i}" aria-pressed="${i === k}"><span class="fr-t" ${z.i.img ? `data-src="${esc(z.i.img)}"` : ''}></span><span data-noi18n><q>${frMark(z.x.line, S.q)}</q><small>${esc([z.i.t.title, z.i.cod, tmMin(z.x.at)].filter(Boolean).join(', '))}</small></span></button>`).join('')}</div></div>`;
}
function frDraw(){ const b = document.getElementById('srFr'); if (!b) return; b.innerHTML = frHtml(); hydrate(b); }
function frRun(){
  clearTimeout(S.frT); const q = srchNorm(S.q);
  if (q === S.fr.q && (S.fr.data || S.fr.busy)) return;
  S.fr = { q: '', busy: false, data: null, i: 0 }; frDraw();
  if (q.replace(/ /g, '').length < 4) return;
  S.frT = setTimeout(async () => {
    S.fr = { q, busy: true, data: null, i: 0 }; frDraw();
    let d = null; try { const r = await fetch(`/api/frases?q=${encodeURIComponent(q)}&lang=${window.RVI18N && RVI18N.en ? 'en' : 'es'}`); if (r.ok) d = await r.json(); } catch (_) {}
    if (S.fr.q !== q) return;
    S.fr = { q, busy: false, data: d || { n: 0, scenes: [] }, i: 0 }; frDraw();
  }, 600);
}
const pedirHint = () => !S.av.on ? '' : '<p class="sr-ask">¿No está lo que buscás? <a href="/pedir">Pedilo</a></p>';

document.addEventListener('submit', e => { if (e.target.matches('[data-pedir-form]')){ e.preventDefault(); pedir(document.getElementById('pdq').value); } });
document.addEventListener('click', e => {
  const b = e.target.closest('[data-avisame],[data-pedir],[data-av-x],[data-av-go],[data-fr],[data-fr-play]'); if (!b) return; const d = b.dataset;
  if (d.avisame) avToggle(d.avisame);
  else if (d.pedir) pedir(d.pedir);
  else if (d.avX !== undefined || d.avGo !== undefined) avSeen();
  else if (d.fr){ S.fr.i = +d.fr; frDraw(); if (innerWidth < 900) document.getElementById('srFr').scrollIntoView({ block: 'start', behavior: 'smooth' }); }
  else if (d.frPlay){ const x = (S.fr.data?.scenes || []).filter(z => frInfo(z))[+d.frPlay]; if (x) openPlayer({ tid: x.t, s: x.s ?? '', e: x.e ?? '', at: Math.max(1, x.at - 2) }); }
});

/* ---------- panel: qué le falta a cada título ---------- */
const conVideo = t => t.type === 'serie' ? (t.seasons || []).some(s => (s.episodes || []).some(e => safeUrl(e.url))) : !!safeUrl(t.url);
const epsDe = t => t.type === 'serie' ? (t.seasons || []).flatMap(s => (s.episodes || []).map(e => ({ s, e }))) : [];
const sinSubs = t => t.type === 'serie' ? epsDe(t).filter(x => safeUrl(x.e.url) && !(x.e.subs || x.e.subsEn || '').trim()).length : safeUrl(t.url) && !(t.subs || t.subsEn || '').trim() ? 1 : 0;
const esPub = t => t.status !== 'borrador', marcaPronto = t => t.availability === 'proximamente';
const PEND = {
  sinvideo: ['Publicados sin video', t => esPub(t) && !isSoon(t) && !conVideo(t)],
  prontocon: ['En Próximamente y ya con video', t => esPub(t) && marcaPronto(t) && conVideo(t) && !(fechaDe(t) >= hoyAr()) && !relReady(t)],
  sinmini: ['Sin miniatura', t => esPub(t) && !t.thumbWide],
  sinlogo: ['Sin logo', t => esPub(t) && !t.logo],
  sinsubs: ['Con video y sin subtítulos', t => esPub(t) && sinSubs(t) > 0],
  sindesc: ['Capítulos sin descripción', t => esPub(t) && epsDe(t).some(x => !(x.e.description || '').trim())],
  algo: ['Con algo pendiente', t => esPub(t) && falta(t).length > 0],
  pronto: ['Próximamente', t => esPub(t) && marcaPronto(t)],
  borrador: ['Borradores', t => !esPub(t)]
};
function falta(t){
  const f = [], n = sinSubs(t);
  if (!conVideo(t) && (!isSoon(t) || fechaDe(t))) f.push('Video');
  if (!t.thumbWide) f.push('Miniatura');
  if (!t.logo) f.push('Logo');
  if (!t.poster) f.push('Póster');
  if (!t.backdrop) f.push('Fondo');
  if (!(t.description || '').trim()) f.push('Descripción');
  if (n) f.push(t.type === 'serie' ? `Subtítulos en ${n} cap.` : 'Subtítulos');
  return f;
}
const pendDe = k => S.titles.filter(PEND[k][1]);
function renderResumen(){
  const pub = S.titles.filter(esPub), ok = pub.filter(t => !falta(t).length).length, names = l => { const a = l.slice(0, 3).map(t => t.title); return a.join(', ') + (l.length > 3 ? ` y ${l.length - 3} más` : ''); };
  const th = l => `<span class="rs-th">${l.slice(0, 2).map(t => { const i = t.thumbWide || t.backdrop || t.poster; return i ? `<i data-src="${esc(i)}"></i>` : ''; }).join('')}</span>`;
  const row = (k, n, title, d, btns, hot) => { const l = pendDe(k); return l.length ? `<div class="rs-r"><b class="${hot ? 'hot' : ''}">${n ?? l.length}</b><div class="rs-t"><h3>${title}</h3><p>${d(l)}</p></div>${th(l)}<div class="rs-a">${btns}</div></div>` : ''; };
  const ver = (k, l, p) => `<button class="btn ${p ? 'btn-primary' : 'btn-line'}" data-pend="${k}" ${p ? 'data-all' : ''}>${l}</button>`, cola = (k, tab) => `<button class="btn btn-line" data-cola="${k}" data-tabx="${tab}">Una por una</button>`, tm = k => `<button class="btn btn-line" data-tmdb-pend="${k}">Buscar en TMDB</button>`;
  const nSub = pendDe('sinsubs').reduce((a, t) => a + sinSubs(t), 0), nDesc = pendDe('sindesc').reduce((a, t) => a + epsDe(t).filter(x => !(x.e.description || '').trim()).length, 0);
  const rows = row('sinvideo', null, 'Publicados sin video', l => `${esc(names(l))}. Aparecen en la página, pero no se pueden mirar.`, ver('sinvideo', 'Resolver', 1), 1)
    + row('prontocon', null, 'Dicen “Próximamente” y ya tienen video', l => esc(names(l)), ver('prontocon', 'Resolver', 1), 1)
    + row('sinmini', null, 'Sin miniatura', () => 'En las tarjetas se ve la foto de fondo, sin el título.', tm('sinmini') + cola('sinmini', 'imagenes'))
    + row('sinlogo', null, 'Sin logo', () => 'La ficha muestra el título escrito en vez del logo.', tm('sinlogo') + cola('sinlogo', 'imagenes'))
    + row('sinsubs', nSub, 'Videos sin subtítulos', l => esc(names(l)), cola('sinsubs', 'contenido'))
    + row('sindesc', nDesc, 'Capítulos sin descripción', l => esc(names(l)), cola('sindesc', 'contenido'));
  const hoy = hoyAr(), est = S.titles.filter(t => esPub(t) && isSoon(t)).map(t => ({ t, d: fechaDe(t) })), con = est.filter(x => x.d && x.d >= hoy).sort((a, b) => a.d < b.d ? -1 : 1), sin = est.filter(x => !x.d), venc = est.filter(x => x.d && x.d < hoy);
  const eRow = (x, txt, hot) => { const i = x.t.thumbWide || x.t.backdrop || x.t.poster; return `<button class="rs-e" data-edit="${esc(x.t.id)}"><i ${i ? `data-src="${esc(i)}"` : ''}></i><span><b>${esc(x.t.title)}</b><small class="${hot ? 'hot' : ''}">${txt}</small></span></button>`; };
  const rep = repGroups();
  return `<div class="panel-head rs-h"><h1>Qué falta hoy</h1><p>${esc(fechaLarga(hoy, true))}. ${ok} de los ${pub.length} títulos publicados están completos.</p></div>
    <div class="rs"><section class="fs rs-l">${rows || '<p class="empty-note" style="padding:20px 0">Está todo completo.</p>'}</section>
    <div class="rs-s"><section class="fs"><h3>Estrenos</h3>
      ${venc.map(x => eRow(x, `La fecha ya pasó (${fechaTexto(x.d)})${conVideo(x.t) ? '' : ' y falta el video'}`, 1)).join('')}${con.map(x => eRow(x, `${x.d === hoy ? 'Hoy' : esc(fechaLarga(x.d, true))}${conVideo(x.t) ? '' : ', falta el video'}`, x.d === hoy && !conVideo(x.t))).join('')}
      <p class="hint">${sin.length ? `Hay ${sin.length} título${sin.length === 1 ? '' : 's'} en Próximamente sin una fecha exacta. ` : ''}Con fecha y video cargados, se habilitan solos ese día.</p>${sin.length ? ver('pronto', 'Poner fechas') : ''}</section>
    <section class="fs"><h3>Lo que avisó la gente</h3>${S.av.on === false ? '<p class="hint">Falta activar los pedidos y reportes, una sola vez.</p>' : rep.length ? rep.slice(0, 3).map(g => `<p class="rs-p"><b>${esc(g.kind)}</b><span>${esc(g.name)}, ${g.n} persona${g.n === 1 ? '' : 's'}</span></p>`).join('') : '<p class="hint">No hay problemas avisados.</p>'}
      <button class="btn btn-line" data-tab="pedidos">Ver pedidos y reportes</button></section></div></div>`;
}

/* ---------- panel: catálogo en lista, con cambios en grupo ---------- */
S.catSel = new Set(); S.catPend = '';
S.catView = (() => { try { return localStorage.getItem('rv.cat.view') || 'lista'; } catch (_) { return 'lista'; } })();
function catListHtml(){
  const list = catalogList(), sel = S.catSel;
  for (const id of [...sel]) if (!byId(id)) sel.delete(id);
  if (!list.length) return `<p class="empty-note" style="padding:20px 0">${S.titles.length ? 'Ningún título coincide con el filtro.' : 'El catálogo está vacío. Empezá con “Nuevo”.'}</p>`;
  const all = list.every(t => sel.has(t.id)), gs = [...new Set([...S.titles.flatMap(t => t.genres || []), ...GENRE_SUGGEST])].sort((a, b) => a.localeCompare(b, 'es'));
  const cap = t => { const E = epsDe(t); return t.type === 'serie' ? `${E.filter(x => safeUrl(x.e.url)).length} de ${E.length}` : safeUrl(t.url) ? 'Cargado' : 'Sin video'; };
  return `<div class="cl-w"><table class="cl"><thead><tr><th><button class="cl-c" data-cl-all aria-pressed="${all}" aria-label="Elegir todos"><i></i></button></th><th>Título</th><th>Estado</th><th class="cl-v">Video</th><th class="cl-f">Falta</th></tr></thead><tbody>${list.map(t => { const f = falta(t), d = fechaDe(t), i = t.thumbWide || t.backdrop || t.poster;
    return `<tr class="${sel.has(t.id) ? 'on' : ''}"><td><button class="cl-c" data-cl="${esc(t.id)}" aria-pressed="${sel.has(t.id)}" aria-label="Elegir ${esc(t.title || '')}"><i></i></button></td>
      <td><button class="cl-t" data-edit="${esc(t.id)}"><span class="cl-i" ${i ? `data-src="${esc(i)}"` : ''}></span><span><b>${esc(t.title || 'Sin título')}</b><small>${esc([t.type === 'serie' ? 'Serie' : 'Película', t.year].filter(Boolean).join(', '))}</small></span></button></td>
      <td class="${!esPub(t) ? 'dr' : marcaPronto(t) && isSoon(t) ? 'so' : ''}">${!esPub(t) ? 'Borrador' : isSoon(t) ? 'Próximamente' : 'Publicado'}${esPub(t) && isSoon(t) && d ? `<small>${fechaTexto(d)}</small>` : ''}</td>
      <td class="cl-v">${cap(t)}</td><td class="cl-f">${f.length ? esc(f.join(', ')) : '<span class="mut">Nada</span>'}</td></tr>`; }).join('')}</tbody></table></div>
    ${sel.size ? `<div class="cl-bar"><b>${sel.size} elegido${sel.size === 1 ? '' : 's'}</b>
      <button class="btn btn-primary btn-sm" data-bulk="pub">Publicar</button><button class="btn btn-line btn-sm" data-bulk="bor">Pasar a borrador</button><button class="btn btn-line btn-sm" data-bulk="disp">Dejar disponible</button><button class="btn btn-line btn-sm" data-bulk="pronto">Próximamente</button>
      <label class="cl-d">Fecha de estreno <input type="date" data-bulk-date min="${hoyAr()}"></label>
      <select class="select" data-bulk-genre aria-label="Agregar género"><option value="">Agregar género</option>${gs.map(g => `<option>${esc(g)}</option>`).join('')}</select>
      ${(S.colls || []).length ? `<select class="select" data-bulk-coll aria-label="Sumar a una colección"><option value="">Sumar a una colección</option>${S.colls.map(c => `<option value="${esc(c.id)}">${esc(c.name || 'Sin nombre')}</option>`).join('')}</select>` : ''}
      <button class="btn btn-line btn-sm" data-bulk="tmdb">Completar con TMDB</button><button class="btn btn-line btn-sm cl-z" data-bulk="nada">Limpiar</button></div>` : ''}`;
}
function catPendHtml(){
  const K = ['algo', 'pronto', 'borrador'], cur = S.catPend;
  return `<div class="cl-p"><button data-pend="" aria-pressed="${!cur}">Todos</button>${K.map(k => `<button data-pend="${k}" aria-pressed="${cur === k}">${PEND[k][0]}</button>`).join('')}${cur && !K.includes(cur) ? `<button data-pend="" aria-pressed="true">${PEND[cur][0]} ✕</button>` : ''}
    <span class="cl-sp"></span><button data-tab="etiquetas">Géneros y etiquetas</button><button data-cat-view="${S.catView === 'lista' ? 'grid' : 'lista'}">${S.catView === 'lista' ? 'Ver pósters' : 'Ver en lista'}</button></div>`;
}
function catRefresh(){
  const g = document.getElementById('catGrid'); if (!g) return;
  const tpl = document.createElement('div'); tpl.innerHTML = catalogGridHtml(); try { morph(g, tpl); } catch { g.innerHTML = tpl.innerHTML; } hydrate(g);
}
async function bulk(fn, msg){
  const ids = [...S.catSel]; let n = 0, bad = 0;
  document.querySelectorAll('.cl-bar button,.cl-bar select,.cl-bar input').forEach(x => x.disabled = true);
  for (const id of ids){
    const raw = (RAW.titles || []).find(t => t.id === id) || byId(id), p = raw && fn(raw); if (!p) continue;
    try { await S.db.doc('titles/' + id).update({ ...p, updatedAt: Date.now() }); Object.assign(raw, p); const v = byId(id); if (v && v !== raw) Object.assign(v, p); n++; } catch (_) { bad++; }
  }
  toast(bad ? `${n} listos y ${bad} no se pudieron guardar.` : n ? `${msg} (${n})` : 'No había nada para cambiar.', !!bad); rerenderPanel();
}
const ponerFecha = iso => ({ availability: 'proximamente', releaseAt: iso, releaseDate: iso ? fechaTexto(iso) : '' });

/* ---------- panel: recorrer títulos uno por uno ---------- */
function colaBar(){
  const q = S.cola; if (!q || !S.editing || S.editing.id !== q.ids[q.i]) return '';
  return `<div class="cola"><b>${esc(PEND[q.k][0])}: ${q.i + 1} de ${q.ids.length}</b><button class="btn btn-primary btn-sm" data-cola-n="1">${q.i + 1 < q.ids.length ? 'Guardar y seguir' : 'Guardar y terminar'}</button>${q.i + 1 < q.ids.length ? '<button class="btn btn-line btn-sm" data-cola-n="0">Saltear</button>' : ''}<button class="btn btn-line btn-sm" data-cola-n="x">Salir</button></div>`;
}
function colaGo(){
  const q = S.cola; S.adminTab = 'catalogo'; S.catalogFilter = 'todo';
  const id = q.ids[q.i], t = byId(id); if (!t){ S.cola = null; S.editing = null; S.adminTab = 'resumen'; render(); return; }
  const b = document.createElement('button'); b.dataset.edit = id; b.hidden = true; app.appendChild(b); S.editing = null; b.click(); b.remove();
  S.editorTab = q.tab;
  if (t.type === 'serie' && q.tab === 'contenido'){ const m = q.k === 'sinsubs' ? e => safeUrl(e.url) && !(e.subs || e.subsEn || '').trim() : e => !(e.description || '').trim(); const si = S.editing.seasons.findIndex(s => (s.episodes || []).some(m)); if (si >= 0) S.edSeason = si; }
  render(); scrollTo(0, 0);
}

/* ---------- panel: Página de inicio ---------- */
const HOME_SEC = [['hero', 'Banner principal'], ['cont', 'Seguir viendo', 'Automática, distinta para cada perfil'], ['top10', 'Top 10 de la semana', 'Automática'], ['rec', 'Recomendado', 'Automática, distinta para cada perfil'], ['list', 'Mi lista', 'Lo que guardó cada perfil'], ['feat', 'Destacados', 'Los títulos con la marca Destacado'], ['new', 'Novedades', 'Lo último que subiste'], ['series', 'Series'], ['movies', 'Películas'], ['genres', 'Géneros', 'Tres filas que van rotando']];
const INI_TABS = [['inicio', 'Orden'], ['banners', 'Banners'], ['filas', 'Filas destacadas'], ['colecciones', 'Colecciones']];
function homeSecs(){
  const base = [...HOME_SEC.map(x => ({ id: x[0], n: x[1], d: x[2] || '' })), ...(S.frows || []).map(r => ({ id: 'f:' + r.id, n: r.title || 'Fila sin nombre', d: `Fila destacada, ${(r.items || []).length} títulos` })), ...(S.colls || []).map(c => ({ id: 'c:' + c.id, n: c.name || 'Colección sin nombre', d: `Colección, ${(c.items || []).length} títulos` }))];
  const sv = Array.isArray(S.site.homeOrder) ? S.site.homeOrder : [], m = new Map(base.map(b => [b.id, b])), out = [];
  for (const o of sv) if (m.has(o.id)){ out.push({ ...m.get(o.id), off: !!o.off }); m.delete(o.id); }
  const rest = [...m.values()].map(b => ({ ...b, off: false }));
  // lo que se creó después de ordenar (una fila o colección nueva) entra debajo de "Novedades"
  if (out.length && rest.length){ const i = out.findIndex(x => x.id === 'new'); out.splice(i < 0 ? out.length : i + 1, 0, ...rest); } else out.push(...rest);
  const h = out.findIndex(x => x.id === 'hero'); if (h > 0) out.unshift(out.splice(h, 1)[0]);
  return out;
}
let homeT = null;
function homeSave(list){
  S.site = { ...S.site, homeOrder: list ? list.map(x => ({ id: x.id, ...(x.off ? { off: true } : {}) })) : null }; rerenderPanel();
  clearTimeout(homeT); homeT = setTimeout(async () => { try { await S.db.doc('site/config').set({ ...S.site, updatedAt: Date.now() }); toast('Inicio guardado'); } catch (_) { toast('No se pudo guardar', true); } }, 700);
}
function iniNav(){ return `<div class="cl-p ini-nav">${INI_TABS.map(([k, l]) => `<button data-tab="${k}" aria-pressed="${S.adminTab === k}">${l}</button>`).join('')}</div>`; }
function renderInicioAdmin(){
  const secs = homeSecs(), pub = published(), cel = S.iniCel, by = f => pub.filter(f), nw = [...pub].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
  const src = { cont: nw.filter(conVideo), top10: (S.top10 || []).map(byId).filter(Boolean), rec: by(t => (t.genres || []).length), list: by(t => t.featured).slice(3), feat: by(t => t.featured), new: nw, series: by(t => t.type === 'serie'), movies: by(t => t.type !== 'serie'), genres: by(t => (t.genres || []).includes('Música')) };
  const of = id => id.startsWith('f:') ? (S.frows.find(r => 'f:' + r.id === id)?.items || []).map(i => byId(i.titleId)).filter(Boolean) : id.startsWith('c:') ? collItems(S.colls.find(c => 'c:' + c.id === id)) : src[id] || [];
  const ban = S.banners.filter(b => b.active !== false).sort((a, b) => (b.pinned ? 1 : 0) - (a.pinned ? 1 : 0) || (a.order || 0) - (b.order || 0))[0], bt = ban && byId(ban.titleId), bi = ban ? (ban.image || bt?.bannerImage || bt?.backdrop) : nw[0]?.backdrop;
  const nBan = S.banners.filter(b => b.active !== false).length;
  return `<div class="panel-head"><h1>Página de inicio</h1>${Array.isArray(S.site.homeOrder) ? '<button class="btn btn-line" data-home-auto>Volver al orden automático</button>' : ''}</div>${iniNav()}
    <p class="hint" style="margin:0">${Array.isArray(S.site.homeOrder) ? 'Este es el orden que se ve en la web.' : 'Ahora las filas se mezclan solas en cada visita. En cuanto muevas u ocultes una, la web pasa a respetar este orden.'} Los cambios se guardan solos.</p>
    <div class="ini"><section class="fs ini-l">${secs.map((x, i) => `<div class="ini-r${x.off ? ' off' : ''}"><span><b>${esc(x.n)}</b><small>${x.id === 'hero' ? `${nBan} banner${nBan === 1 ? '' : 's'}, siempre arriba` : esc(x.d)}</small></span><button data-home-v="${esc(x.id)}">${x.off ? 'Mostrar' : 'Ocultar'}</button>${x.id === 'hero' ? '<i></i><i></i>' : `<button class="ar" data-home-m="${esc(x.id)}" data-d="-1" aria-label="Subir ${esc(x.n)}" ${i <= 1 ? 'disabled' : ''}>↑</button><button class="ar" data-home-m="${esc(x.id)}" data-d="1" aria-label="Bajar ${esc(x.n)}" ${i === secs.length - 1 ? 'disabled' : ''}>↓</button>`}</div>`).join('')}</section>
    <section class="ini-v"><div class="cl-p"><button data-ini-cel="" aria-pressed="${!cel}">Compu</button><button data-ini-cel="1" aria-pressed="${!!cel}">Celular</button></div>
      <div class="ini-s${cel ? ' cel' : ''}" aria-label="Vista previa">${secs.filter(x => !x.off).map(x => { if (x.id === 'hero') return `<div class="ini-h" ${bi ? `data-src="${esc(bi)}"` : ''}><b>${esc(ban?.headline || bt?.title || '')}</b></div>`;
        const l = of(x.id).slice(0, 7); return l.length ? `<div class="ini-f"><b>${esc(x.n)}</b><div>${l.map(t => { const i = t.thumbWide || t.backdrop || t.poster; return `<i ${i ? `data-src="${esc(i)}"` : ''}></i>`; }).join('')}</div></div>` : ''; }).join('')}</div>
      <p class="hint">Vista simplificada. “Seguir viendo”, “Recomendado” y “Mi lista” cambian según el perfil.</p></section></div>`;
}

/* ---------- panel: pedidos y reportes ---------- */
S.pr = null;
async function prLoad(){
  if (S.av.on === false || !S.sb || !S.owner) return;
  const [r, p] = await Promise.all([S.sb.from('rv_reportes').select('*').eq('status', 'abierto').order('created_at', { ascending: false }).limit(500), S.sb.from('rv_pedidos').select('id,name,norm,user_id').eq('status', 'abierto').limit(1000)]);
  if (r.error){ if (/rv_reportes|PGRST205|42P01/i.test((r.error.code || '') + (r.error.message || ''))) S.av.on = false; S.pr = { r: [], p: [] }; }
  else S.pr = { r: r.data || [], p: p.data || [] };
  if (S.route === 'admin' && S.owner){ const c = document.querySelector('[data-tab="pedidos"] [data-n]'); if (c) c.textContent = prCount() || ''; if (['resumen', 'pedidos'].includes(S.adminTab) && !S.editing) rerenderPanel(); }
}
function repGroups(){
  const m = new Map();
  for (const x of S.pr?.r || []){ const k = [x.title_id, x.season, x.episode, x.kind].join('|'); const g = m.get(k) || { ids: [], u: new Set(), dev: new Set(), notes: [], at: x.at_sec, kind: x.kind, x }; g.ids.push(x.id); g.u.add(x.user_id); if (x.device) g.dev.add(x.device); if (x.note.trim()) g.notes.push(x.note.trim()); m.set(k, g); }
  return [...m.values()].map(g => ({ ...g, n: g.u.size, t: byId(g.x.title_id), name: (byId(g.x.title_id)?.title || 'Título borrado') + (g.x.season != null ? ` T${g.x.season}:E${g.x.episode}` : '') })).sort((a, b) => b.n - a.n);
}
function pedGroups(){
  const m = new Map(); for (const x of S.pr?.p || []){ const g = m.get(x.norm) || { norm: x.norm, name: x.name, n: 0 }; g.n++; m.set(x.norm, g); }
  return [...m.values()].sort((a, b) => b.n - a.n);
}
const prCount = () => S.pr ? repGroups().length + pedGroups().length : 0;
function renderPedidos(){
  if (S.av.on === false) return `<div class="panel-head"><h1>Pedidos y reportes</h1></div><div class="fs"><h3>Falta un paso <small>una sola vez</small></h3>
    <p class="hint" style="margin:0 0 10px">Para guardar los “Avisame”, los reportes y los pedidos, Supabase necesita unas tablas nuevas. Tocá <b>Copiar</b>, abrí el editor SQL, pegá y tocá <b>Run</b>. Después volvé y tocá <b>Ya lo hice</b>.</p>
    <div class="toolbar"><button class="btn btn-primary" data-pr-copy>Copiar</button><a class="btn btn-line" href="https://supabase.com/dashboard/project/iyfcbxehgahfoncqlxbt/sql/new" target="_blank" rel="noopener">Abrir el editor SQL</a><button class="btn btn-line" data-pr-again>Ya lo hice</button></div></div>`;
  if (!S.pr){ prLoad(); return '<div class="panel-head"><h1>Pedidos y reportes</h1></div><p class="hint">Cargando…</p>'; }
  const R = repGroups(), P = pedGroups();
  return `<div class="panel-head"><h1>Pedidos y reportes</h1><button class="btn btn-line btn-sm" data-pr-again>Actualizar</button></div><div class="pr">
    <section class="fs"><h3>Problemas para mirar</h3>${R.length ? R.map((g, i) => { const im = g.t && (g.t.thumbWide || g.t.backdrop || g.t.poster); return `<div class="pr-r"><i ${im ? `data-src="${esc(im)}"` : ''}></i><div><b>${esc(g.kind)}</b><span>${esc(g.name)}${g.at ? `, minuto ${tmMin(g.at)}` : ''}</span><small>${g.n} persona${g.n === 1 ? '' : 's'}${g.dev.size ? ` · ${esc([...g.dev].join(' y '))}` : ''}</small>${g.notes.slice(0, 3).map(n => `<small>“${esc(n)}”</small>`).join('')}</div>
      <div class="pr-a">${g.t ? `<button class="btn btn-line btn-sm" data-pr-ed="${i}">Abrir en el editor</button>` : ''}<button class="btn btn-primary btn-sm" data-pr-ok="${i}">Ya está</button></div></div>`; }).join('') + '<p class="hint">Con “Ya está”, a quien lo reportó le aparece un aviso la próxima vez que entre.</p>' : '<p class="hint">No hay problemas avisados.</p>'}</section>
    <section class="fs"><h3>Títulos que piden</h3>${P.length ? P.map((g, i) => `<div class="pr-p"><strong>${g.n}</strong><b>${esc(g.name)}</b><button class="btn btn-line btn-sm" data-pr-new="${i}">Crear</button><button class="btn btn-line btn-sm" data-pr-no="${i}">Descartar</button></div>`).join('') + '<p class="hint">“Crear” abre TMDB con ese nombre. Cuando lo publiques con video, les aparece un aviso a quienes lo pidieron.</p>' : '<p class="hint">Todavía nadie pidió nada.</p>'}</section></div>`;
}

document.addEventListener('change', e => {
  const el = e.target, d = el.dataset; if (!S.owner || !d) return;
  if (d.relAt !== undefined && S.editing){ Object.assign(S.editing, ponerFecha(el.value)); markDirty(); rerenderPanel(); return; }
  if (d.bulkDate !== undefined && el.value) bulk(() => ponerFecha(el.value), 'Fecha puesta');
  else if (d.bulkGenre !== undefined && el.value){ const g = el.value; bulk(t => (t.genres || []).includes(g) ? null : { genres: [...(t.genres || []), g] }, `Género ${g} agregado`); }
  else if (d.bulkColl !== undefined && el.value){ const c = S.colls.find(x => x.id === el.value); if (!c) return; const add = [...S.catSel].filter(id => !(c.items || []).includes(id)); c.items = [...(c.items || []), ...add]; saveColls(true); toast(`${add.length} sumado${add.length === 1 ? '' : 's'} a ${c.name || 'la colección'}`); el.value = ''; }
});
document.addEventListener('click', async e => {
  if (!S.owner || S.route !== 'admin') return;
  const b = e.target.closest('[data-pend],[data-cola],[data-cola-n],[data-tmdb-pend],[data-cat-view],[data-cl],[data-cl-all],[data-bulk],[data-home-m],[data-home-v],[data-home-auto],[data-ini-cel],[data-pr-copy],[data-pr-again],[data-pr-ed],[data-pr-ok],[data-pr-new],[data-pr-no]'); if (!b) return; const d = b.dataset;
  if (d.pend !== undefined){ S.catPend = d.pend; S.catSel = new Set(d.all !== undefined ? pendDe(d.pend).map(t => t.id) : []); if (S.adminTab !== 'catalogo'){ S.adminTab = 'catalogo'; S.catView = 'lista'; S.catalogFilter = 'todo'; S.adminFilter = ''; S.editing = null; render(); scrollTo(0, 0); } else rerenderPanel(); }
  else if (d.cola){ S.cola = { k: d.cola, ids: pendDe(d.cola).map(t => t.id), i: 0, tab: d.tabx }; colaGo(); }
  else if (d.colaN !== undefined){ const q = S.cola; if (!q) return;
    if (d.colaN === '1' && S.dirty){ await saveTitle(); if (S.dirty) return; }
    if (d.colaN === 'x' && S.dirty){ toast('Guardá o cancelá los cambios primero', true); return; }
    S.dirty = false; S.editing = null; q.i++; if (d.colaN === 'x' || q.i >= q.ids.length){ S.cola = null; S.adminTab = 'resumen'; render(); scrollTo(0, 0); } else colaGo(); }
  else if (d.tmdbPend) refillFromTmdb(b, pendDe(d.tmdbPend).map(t => t.id));
  else if (d.catView){ S.catView = d.catView; try { localStorage.setItem('rv.cat.view', d.catView); } catch (_) {} rerenderPanel(true); }
  else if (d.cl){ S.catSel.has(d.cl) ? S.catSel.delete(d.cl) : S.catSel.add(d.cl); catRefresh(); }
  else if (d.clAll !== undefined){ const l = catalogList(), all = l.every(t => S.catSel.has(t.id)); l.forEach(t => all ? S.catSel.delete(t.id) : S.catSel.add(t.id)); catRefresh(); }
  else if (d.bulk){ const k = d.bulk;
    if (k === 'nada'){ S.catSel.clear(); catRefresh(); }
    else if (k === 'tmdb') refillFromTmdb(b, [...S.catSel]);
    else if (k === 'pub') bulk(t => t.status === 'borrador' ? { status: 'publicado' } : null, 'Publicados');
    else if (k === 'bor') bulk(t => t.status !== 'borrador' ? { status: 'borrador' } : null, 'Pasados a borrador');
    else if (k === 'disp') bulk(t => t.availability === 'proximamente' ? { availability: 'disponible' } : null, 'Disponibles para ver');
    else if (k === 'pronto') bulk(t => t.availability !== 'proximamente' ? { availability: 'proximamente' } : null, 'Pasados a Próximamente'); }
  else if (d.homeV){ homeSave(homeSecs().map(x => x.id === d.homeV ? { ...x, off: !x.off } : x)); }
  else if (d.homeM){ const l = homeSecs(), i = l.findIndex(x => x.id === d.homeM), j = i + +d.d; if (i < 1 || j < 1 || j >= l.length) return; [l[i], l[j]] = [l[j], l[i]]; homeSave(l); }
  else if (d.homeAuto !== undefined) homeSave(null);
  else if (d.iniCel !== undefined){ S.iniCel = !!d.iniCel; rerenderPanel(); }
  else if (d.prCopy !== undefined){ try { await navigator.clipboard.writeText(await (await fetch('/supabase/13-pedidos-y-reportes.sql', { cache: 'no-store' })).text()); toast('Copiado: pegalo en el editor SQL y tocá Run'); } catch (_) { toast('No se pudo copiar', true); } }
  else if (d.prAgain !== undefined){ b.disabled = true; S.pr = null; S.av.on = null; await avLoad(); if (S.av.on === false) toast('Todavía no encuentro las tablas nuevas.', true); await prLoad(); rerenderPanel(); }
  else if (d.prEd !== undefined){ const g = repGroups()[+d.prEd], t = g?.t; if (!t) return; S.cola = null; const x = document.createElement('button'); x.dataset.edit = t.id; x.hidden = true; app.appendChild(x); S.adminTab = 'catalogo'; x.click(); x.remove();
    S.editorTab = 'contenido'; if (g.x.season != null){ const si = S.editing.seasons.findIndex(s => +s.number === g.x.season), ei = si < 0 ? -1 : S.editing.seasons[si].episodes.findIndex(z => +z.number === g.x.episode); if (si >= 0) S.edSeason = si; if (ei >= 0) S.edEp = `e:${si}:${ei}`; } render(); }
  else if (d.prOk !== undefined){ const g = repGroups()[+d.prOk]; b.disabled = true; const { error } = await S.sb.from('rv_reportes').update({ status: 'listo' }).in('id', g.ids); if (error){ toast('No se pudo guardar', true); b.disabled = false; return; } toast('Listo, le avisamos a quien lo reportó'); await prLoad(); }
  else if (d.prNo !== undefined){ const g = pedGroups()[+d.prNo]; b.disabled = true; const { error } = await S.sb.from('rv_pedidos').update({ status: 'no' }).eq('norm', g.norm).eq('status', 'abierto'); if (error){ toast('No se pudo guardar', true); b.disabled = false; return; } await prLoad(); }
  else if (d.prNew !== undefined){ const g = pedGroups()[+d.prNew]; S.pedNew = g.norm; S.pedName = g.name; S.adminTab = 'catalogo'; S.cola = null; S.editing = null; S.quick = false; S.catalogPicker = true; render(); }
});

let brandRef = null;
function renderBrand(){
  const ref = S.site.logo || '';
  const key = ref + '|' + (S.siteLoaded ? 1 : 0);
  if (key === brandRef) return; brandRef = key;
  const img = document.getElementById('siteLogo'), txt = document.getElementById('brandText');
  if (!ref){ img.hidden = true; txt.style.display = (S.siteLoaded || S.noDb) ? 'contents' : 'none'; return; }
  mediaUrl(ref).then(u => { if (u && brandRef === key){ img.src = u; img.hidden = false; txt.style.display = 'none'; } });
}
/* Enlaces compartidos: el reproductor (/ver/…) abre directo si hay cuenta; si no, pide crearla. Igual con una ficha o colección. */
S.shareCheck = true;
function deepLinks(){
  if (!S.authReady || !S.loaded.t || !S.sb) return;
  if (S.site.closed && !S.owner) return;
  if (S.watchReq){
    const w = S.watchReq; S.watchReq = null;
    const t = findBySlug(S.titleKind, S.titleSlug); if (!t) return;
    S.shareCheck = false;
    const x = w.x ? `${t.id}:${w.x[0]}:${w.x[1]}` : '';
    if (S.session) openPlayer({ tid: t.id, s: w.s ?? '', e: w.e ?? '', x, direct: true });
    else openAuth({ reason: 'share', gate: true, shareName: t.title, href: watchHref(t, w.s, w.e, w.x ? { s: w.x[0], i: w.x[1] } : null), tid: t.id, s: w.s ?? '', e: w.e ?? '', x });
    return;
  }
  if (S.shareCheck){
    S.shareCheck = false;
    if (S.session || overlayRoot.querySelector('.au-full')) return;
    if (S.route === 'title'){ const id = currentTitleId(), t = id && byId(id); if (t) openAuth({ reason: 'share', gate: true, shareName: t.title, href: watchHref(t, null, null), tid: t.id }); }
    else if (S.route === 'coleccion'){ const c = (S.colls || []).find(x => collSlug(x) === S.collSlug || x.id === S.collSlug); openAuth({ reason: 'share', gate: true, shareName: c?.name || '' }); }
  }
}
document.addEventListener('click', async e => { if (e.target.closest && e.target.closest('[data-closed-out]')){ try { await S.sb.auth.signOut(); } catch(_){} location.reload(); } });
function renderClosed(){
  const msg = String(S.site.closedMsg || '').trim() || 'Estamos haciendo cambios. Volvé a intentar más tarde.';
  return `<div class="lock closed-screen">${S.site.logo && safeUrl(S.site.logo) ? `<img src="${esc(S.site.logo)}" alt="REALITY VAULT" style="max-width:240px;max-height:90px">` : ''}
    <h1>No disponible por ahora</h1><p>${esc(msg)}</p>
    ${S.session ? `<button class="btn btn-line btn-sm" data-closed-out>Cerrar sesión</button>` : ''}</div>`;
}
/* >>> web nueva >>> */
const nCompu = () => matchMedia('(min-width:761px) and (hover:hover)').matches;
const nTope = (v, a, b) => Math.min(b, Math.max(a, v));

/* --- datos --- */
/* en inglés, los renglones armados con varios datos se traducen por partes */
const nT = s => window.RVI18N ? RVI18N.tr(s) : s, nTE = (s, e) => `${window.RVI18N && RVI18N.en ? 'S' : 'T'}${s}:E${e}`;
const nFoto = t => t.backdrop || t.bannerImage || t.thumbWide || t.poster || '';
const nAnios = t => t.yearEnd && t.yearEnd !== t.year ? `${t.year} – ${t.yearEnd}` : t.year;
function nDatos(t){ const n = (t.seasons || []).length; return [t.rating, nAnios(t), t.type === 'serie' ? (n ? nT(`${n} temporada${n > 1 ? 's' : ''}`) : '') : t.duration, nT((t.genres || [])[0])].filter(Boolean).join(', '); }
const nMin = m => m >= 60 ? `${Math.floor(m / 60)} h${m % 60 ? ` ${m % 60} min` : ''}` : `${m} min`;
/** Lo que falta de lo que venís mirando: porcentaje y texto. */
function nQueda(t){
  const p = S.progress.get(t.id); if (!p) return null; const tg = playTarget(t); if (!tg) return null;
  const s = t.type === 'serie', lp = getPos(t.id, s ? tg.season : null, s ? tg.episode : null); if (!posResumable(lp)) return s && tg.cont ? { pct: 0, txt: nTE(tg.season, tg.episode) } : null;
  const falta = nT(`Quedan ${nMin(Math.max(1, Math.round((lp.d - lp.t) / 60)))}`); return { pct: nTope(lp.t / lp.d * 100, 3, 100), falta, txt: (s ? nTE(tg.season, tg.episode) + '. ' : '') + falta };
}
const nOrden = l => [...l.filter(t => !isSoon(t)), ...l.filter(isSoon)];       // primero lo que ya se puede ver
/** Las filas del inicio como datos. Cada una arranca con títulos que no estén ya al principio de las de arriba. */
function nFilas(){
  const pub = published(), prof = tasteProfile(), vistos = new Set(), out = [];
  const add = (k, n, l, x = {}) => {
    l = [...new Set(l)].filter(Boolean); if (!l.length) return;
    if (!x.fijo) l = [0, 1, 2, 3].flatMap(g => l.filter(t => (isSoon(t) ? 2 : 0) + (vistos.has(t.id) ? 1 : 0) === g));
    if (!x.canales) l.slice(0, 5).forEach(t => vistos.add(t.id));
    out.push({ k, n, l, ...x });
  };
  const R = {
    cont: () => add('cont', 'Seguir viendo', [...S.progress.values()].map(p => byId(p.title_id)).filter(t => t && t.status !== 'borrador' && playTarget(t)).slice(0, 20), { fijo: true }),
    top10: () => add('top', 'Top 10 de la semana', S.top10.map(byId).filter(t => t && t.status !== 'borrador').slice(0, 10), { fijo: true }),
    rec: () => { if (!prof.size) return; const ya = new Set([...S.progress.keys(), ...recentOpened().slice(0, 3)]); const l = byTaste(pub.filter(t => t.poster && !ya.has(t.id) && !isSoon(t) && tasteScore(t, prof) > 0), 'rec', prof).slice(0, 20); if (l.length >= 3) add('rec', 'Recomendado para vos', l); },
    list: () => add('list', 'Mi lista', nOrden([...S.myList].map(byId).filter(t => t && t.status !== 'borrador')), { fijo: true }),
    vivo: () => { const l = lvWebChannels(); if (l.length) add('vivo', 'En vivo ahora', l, { canales: true, fijo: true }); },
    feat: () => add('feat', 'Destacados', nOrden(byTaste(pub.filter(t => t.featured), 'feat', prof))),
    new: () => add('new', 'Novedades', [...pub].filter(t => !isSoon(t)).sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0)).slice(0, 20)),
    series: () => add('series', 'Series', nOrden(byTaste(pub.filter(t => t.type === 'serie'), 'series', prof)), { href: '/series' }),
    movies: () => add('movies', 'Películas', nOrden(byTaste(pub.filter(t => t.type !== 'serie'), 'movies', prof)), { href: '/peliculas' }),
    soon: () => { const l = pub.filter(isSoon), f = l.filter(t => fechaDe(t)); add('soon', 'Próximamente', [...f.sort((a, b) => fechaDe(a) < fechaDe(b) ? -1 : 1), ...l.filter(t => !fechaDe(t))].slice(0, 20), { href: '/proximamente', fijo: true }); },
    genres: () => { const g = {}; pub.forEach(t => (t.genres || []).forEach(x => (g[x] ||= []).push(t))); const rg = rng('genres'), mx = Math.max(1, ...prof.values());
      Object.entries(g).filter(([, l]) => l.length >= 6).map(([x, l]) => ({ x, l, s: (prof.get(x) || 0) / mx + rg() * 1.2 })).sort((a, b) => b.s - a.s).slice(0, 3).forEach(({ x, l }) => add('g-' + x, x, nOrden(byTaste(l, 'g-' + x, prof)))); }
  };
  const frow = r => add('f-' + r.id, r.title || 'Destacados', (r.items || []).map(i => byId(i.titleId)).filter(t => t && t.status !== 'borrador'), { fijo: true });
  const coll = c => { const l = collItems(c); if (l.length) add('c-' + c.id, c.name || 'Colección', nOrden(l), { col: c, href: '/coleccion/' + collSlug(c), fijo: true }); };
  if (Array.isArray(S.site.homeOrder)) homeSecs().filter(x => !x.off && x.id !== 'hero').forEach(x => { if (x.id.startsWith('f:')) { const r = S.frows.find(f => 'f:' + f.id === x.id); if (r) frow(r); } else if (x.id.startsWith('c:')) { const c = S.colls.find(c => 'c:' + c.id === x.id); if (c) coll(c); } else R[x.id]?.(); });
  else { R.cont(); R.rec(); R.top10(); R.vivo(); R.list(); R.new(); (S.frows || []).forEach(frow); (S.colls || []).forEach(coll); R.series(); R.movies(); R.feat(); R.genres(); R.soon(); }
  return out;
}
/** Un canal, visto como algo que se puede poner en pantalla: lo que está al aire ahora. */
function nCanal(ch){
  const n = liveNow(ch), it = n?.b?.it, t = it && byId(it.titleId), fin = n?.next?.[0]?.e, ep = it && lvEp(it), pct = n && n.b ? nTope((n.t - n.b.start) / (n.b.end - n.b.start) * 100, 2, 100) : 0;
  const que = !it ? '' : +it.season > 0 ? `${lvName(it)}, ${nTE(it.season, it.episode)}${ep?.title ? ' ' + ep.title : ''}` : lvName(it);
  return { it, t, que, pct, fin: fin ? clock(fin) : '', foto: (it && (lvEp(it)?.thumb || lvThumb(it))) || ch.guideImage || '', grande: (t && nFoto(t)) || (it && lvThumb(it)) || ch.guideImage || '' };
}

/* --- piezas --- */
const N_I = {
  play: '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M7 4.2c0-.9 1-1.5 1.8-1L20.300 10.900c.8.5.8 1.700 0 2.200L8.800 20.800c-.8.500-1.800-.1-1.800-1z"/></svg>',
  info: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 7.700v.1"/></svg>',
  trailer: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true"><path d="M3.500 10h17v9a1.500 1.500 0 0 1-1.500 1.500H5A1.500 1.500 0 0 1 3.500 19z"/><path d="m3.500 10-.7-3 16.200-3.900.7 2.900z"/><path d="m8 5.800 2.300 3M13 4.600l2.300 3"/></svg>',
  otra: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 12a8 8 0 1 0 2.600-5.900L4 8.500"/><path d="M4 4v4.500h4.500"/></svg>',
  izq: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.200" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m15 5-7 7 7 7"/></svg>',
  der: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.200" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m9 5 7 7-7 7"/></svg>',
  casa: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true"><path d="M4 10.500 12 4l8 6.500V20h-5.500v-5.500h-5V20H4z"/></svg>',
  lupa: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="10.800" cy="10.800" r="6.800"/><path d="m16 16 4.500 4.500"/></svg>',
  tele: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="3" y="7.500" width="18" height="12.500" rx="1.500"/><path d="m8 3 4 4.500L16 3"/></svg>'
};
const nTitulo = (t, cls = '') => t.logo ? `<img class="n-logo ${cls}" alt="${esc(t.title)}" data-nl="${esc(t.logo)}">` : `<h1 class="n-tit ${cls}">${esc(t.title)}</h1>`;
/** Todos los logos pesan lo mismo a la vista: se iguala la superficie, no el ancho. */
const nMedidas = new Map();
function nLogos(root){
  root.querySelectorAll('img[data-nl]').forEach(im => {
    const u = im.dataset.nl; im.removeAttribute('data-nl'); const k = +im.dataset.k || 1;
    const pone = () => {
      const w = im.naturalWidth || nMedidas.get(u)?.[0] || 300, h = im.naturalHeight || nMedidas.get(u)?.[1] || 150, a = w / h, fija = im.closest('.ba-fija'), cel = !fija && !nCompu(), ba = !cel && im.closest('.ba'), e = cel ? nTope(innerWidth / 1000, .62, .9) : nTope(innerWidth / 1440, .78, 1.5); nMedidas.set(u, [w, h]);
      let W = Math.sqrt((ba ? 47000 : 33000) * a) * e * k, H = W / a; const mw = (ba ? 540 : 440) * e * Math.max(1, k); let mh = (ba ? Math.min(210, innerHeight - 470) : im.closest('.esc') ? 150 : 176) * e * Math.max(1, k); const ec = im.closest('.esc-copia'); if (ec){ const e2 = im.closest('.esc-in'); mh = Math.min(mh, Math.max(58, ec.offsetTop + ec.offsetHeight - 100 - (e2.offsetHeight - im.offsetHeight))); } if (W > mw){ H *= mw / W; W = mw; } if (H > mh){ W *= mh / H; H = mh; }
      im.style.width = W.toFixed(1) + 'px'; im.style.height = H.toFixed(1) + 'px'; im.classList.add('ok');
    };
    im.onload = pone; if (nMedidas.has(u)){ im.classList.add('ya'); pone(); }
    im.onerror = () => { const h = document.createElement('h1'); h.className = 'n-tit'; h.textContent = im.alt; im.replaceWith(h); };
    im.src = u;
  });
}
const nPronto = t => { const d = fechaDe(t), h = hoyAr(); return d && d >= h ? (d === h ? 'Se estrena hoy' : `Se estrena el ${fechaLarga(d)}`) : 'Próximamente'; };
const nRot = tg => { const m = /^(\D+?) T(\d+):E(\d+)$/.exec(tg.label || 'Ver'); return m ? `${nT(m[1])} ${nTE(m[2], m[3])}` : tg.label || 'Ver'; };
const nVer = (t, tg, cta) => isSoon(t) ? `<span class="n-b quieto">${esc(nPronto(t))}</span>` : tg ? `<a class="n-b" ${watchAttrs(t, tg.season, tg.episode)} href="${esc(watchHref(t, tg.season, tg.episode))}">${N_I.play}<span>${esc((!tg.cont && cta) || nRot(tg))}</span></a>` : '';
function nBotones(t, ficha, cta){
  const tg = playTarget(t), rs = ficha ? restartTarget(t) : null, on = S.myList.has(t.id);
  return nVer(t, tg, cta) + `<button class="n-b s i list-btn ${on ? 'on' : ''}" data-mylist="${esc(t.id)}" aria-pressed="${on}" aria-label="${on ? 'Quitar de Mi lista' : 'Agregar a Mi lista'}" title="${on ? 'Quitar de Mi lista' : 'Agregar a Mi lista'}">${ICON_LIST_HEART(on)}<em>Mi lista</em></button>`
    + (ficha ? (rs ? `<a class="n-b s i" data-restart ${watchAttrs(t, rs.season, rs.episode)} href="${esc(watchHref(t, rs.season, rs.episode))}" aria-label="Desde el principio" title="Desde el principio">${N_I.otra}<em>De cero</em></a>` : '')
      + (safeUrl(t.trailer) ? `<button class="n-b s" data-trailer="${esc(t.id)}">${N_I.trailer}<span>Tráiler</span></button>` : '')
      + (tg && !isSoon(t) && S.wpOn ? `<button class="n-b s" data-wp-new="${esc(t.id)}">${WPI.users}<span>Ver con amigos</span></button>` : '')
      : `<button class="n-b s i" data-open="${esc(t.id)}" aria-label="Más información" title="Más información">${N_I.info}<em>Más info</em></button>`);
}
const nBadges = t => { const b = fmtBadges(t); return b.length ? `<span class="n-fmt">${b.join('')}</span>` : ''; };
/** Miniatura apaisada. Si el título no tiene una propia, va su foto con el logo encima. */
function nMini(t){
  const u = t.thumbWide || '';
  return `<img class="n-im" src="${esc(u || nFoto(t))}" alt="" loading="lazy" decoding="async" draggable="false">${u ? '' : t.logo ? `<span class="n-vel"></span><img class="n-lch" src="${esc(t.logo)}" alt="" loading="lazy" draggable="false">` : `<span class="n-vel"></span><b class="n-nch">${esc(t.title)}</b>`}`;
}
document.addEventListener('error', e => { const i = e.target; if (i.matches?.('.nv .n-im') && !i.dataset.u && !i.classList.contains('falta')){ i.classList.add('falta'); const n = i.closest('[aria-label]')?.getAttribute('aria-label')?.replace(/^(Ver|Continuar T\d+:E\d+) /, '') || ''; if (n && !i.parentElement.querySelector('.n-nch')) i.insertAdjacentHTML('afterend', `<b class="n-sin" style="--h:${hue(n)}">${esc(n)}</b>`); } }, true);
const nBarra = q => q && q.pct ? `<span class="n-pb"><i style="width:${q.pct.toFixed(1)}%"></i></span>` : '';

/* --- color y fondo --- */
async function nTinte(us){ for (const u of us){ if (!u) continue; const c = await heroColor(u); if (c === 'gris') return '#0c0c0e'; const m = c && /hsl\((\d+),(\d+)%/.exec(c); if (m) return `hsl(${m[1]},${Math.min(58, +m[2])}%,8.500%)`; } return '#0b0b0d'; }
/** Cambia la foto de fondo con un fundido; el color de base sale de la misma foto. */
const nTintes = new Map();   // fotos que ya se mostraron, con su color: si la página se vuelve a dibujar no parpadea
async function nFondo(caja, foto, otras = []){
  if (!caja || caja.dataset.u === foto) return; caja.dataset.u = foto; const pinta = c => { if (!caja.closest('.en-ban')) caja.closest('.n-raiz')?.style.setProperty('--tinte', c); if (caja.closest('.nf')) document.body.style.setProperty('--barra', c); };
  if (!caja.childElementCount && nTintes.has(foto)){ const c = nTintes.get(foto); caja.innerHTML = `<div class="n-f on ya" style="--tinte:${c}"><img src="${esc(foto)}" alt="" draggable="false"></div>`; pinta(c); return; }
  const l = document.createElement('div'), im = new Image(); l.className = 'n-f'; im.alt = ''; im.draggable = false; im.src = foto;
  const [c] = await Promise.all([nTinte([foto, ...otras]), im.decode().catch(() => {})]);
  if (!caja.isConnected || caja.dataset.u !== foto) return;
  nTintes.set(foto, c); l.style.setProperty('--tinte', c); l.appendChild(im); caja.appendChild(l); pinta(c);
  requestAnimationFrame(() => requestAnimationFrame(() => l.classList.add('on')));
  const limpia = () => { while (l.previousElementSibling) l.previousElementSibling.remove(); }; l.addEventListener('transitionend', e => { if (e.target === l) limpia(); }); setTimeout(limpia, 1100);   // apenas tapa a los de abajo, se van
}

/* --- vidrio: en Chrome y Edge el borde dobla lo que pasa por detrás; en los demás queda esmerilado --- */
const nCromo = (navigator.userAgentData?.brands || []).some(b => /Chromium/.test(b.brand));
let nvN = 0;
function nVidrio(el){
  if (!nCromo){ document.documentElement.classList.add('sin-lente'); return; } if (!el) return; const w = Math.round(el.offsetWidth), h = Math.round(el.offsetHeight), k = w + 'x' + h; if (w < 8 || h < 8 || el.dataset.vg === k) return; el.dataset.vg = k;
  const c = document.createElement('canvas'); c.width = w; c.height = h; const g = c.getContext('2d'), d = g.createImageData(w, h), R = Math.min(h, w) / 2, B = Math.min(24, R * .86), M = 30;
  for (let y = 0, i = 0; y < h; y++) for (let x = 0; x < w; x++, i += 4){
    const px = x + .5 - w / 2, py = y + .5 - h / 2, qx = Math.abs(px) - (w / 2 - R), qy = Math.abs(py) - (h / 2 - R), ax = Math.max(qx, 0), ay = Math.max(qy, 0), L = Math.hypot(ax, ay), dd = L + Math.min(Math.max(qx, qy), 0) - R;
    let nx = 0, ny = 0; if (dd > -B){ if (L > 0){ nx = ax / L * Math.sign(px); ny = ay / L * Math.sign(py); } else if (qx > qy) nx = Math.sign(px); else ny = Math.sign(py); const u = nTope(1 + dd / B, 0, 1), m = 1 - Math.sqrt(1 - u * u); nx *= m; ny *= m; }
    d.data[i] = 127.5 - nx * 127.5; d.data[i + 1] = 127.5 - ny * 127.5; d.data[i + 2] = 128; d.data[i + 3] = 255;
  }
  g.putImageData(d, 0, 0);
  let sv = document.getElementById('nVidrios'); if (!sv){ document.body.insertAdjacentHTML('beforeend', '<svg id="nVidrios" width="0" height="0" style="position:absolute" aria-hidden="true"></svg>'); sv = document.getElementById('nVidrios'); }
  const id = el.dataset.vid || (el.dataset.vid = 'nvd' + (++nvN)); document.getElementById(id)?.remove();
  sv.insertAdjacentHTML('beforeend', `<filter id="${id}" filterUnits="userSpaceOnUse" x="0" y="0" width="${w}" height="${h}" color-interpolation-filters="sRGB"><feGaussianBlur in="SourceGraphic" stdDeviation="3.200" result="b"/><feImage href="${c.toDataURL()}" x="0" y="0" width="${w}" height="${h}" result="m"/><feDisplacementMap in="b" in2="m" scale="${M * 2}" xChannelSelector="R" yChannelSelector="G"/></filter>`);
  el.style.setProperty('--vg', `url(#${id}) saturate(1.500)`);
}
const nVidrios = () => { if (S.route === 'admin') return; document.querySelectorAll('.top .nav,.top .top-right,.n-abajo').forEach(e => { e.classList.add('n-vidrio'); nVidrio(e); }); };
new ResizeObserver(nVidrios).observe(document.querySelector('.top .nav'));

/** Dónde está lo interesante de una foto, de 0 a 1 a lo ancho: pesa la piel y el detalle (o sea, las caras). */
const nFocos = new Map();
const nPunto = t => !t ? .5 : t.foco ?? nFoco(nFoto(t));
/* puntos ya revisados para las fotos cargadas hasta ahora; las nuevas se calculan solas */
const FOCOS = {"1x4a0ts":0.46,"i48pix":0.546,"1eitrjw":0.483,"7k2ldp":0.557,"grms2f":0.677,"nghjfj":0.62,"k581dy":0.392,"1rpomi3":0.557,"177b7g7":0.568,"1ciw4wj":0.495,"1ulngcv":0.66,"16w4u4w":0.33,"1qu5j7o":0.511,"151n6u1":0.648,"1jjsjh7":0.762,"11kaao":0.5,"1s3mie2":0.44,"1qnq76p":0.483,"cz5pes":0.574,"kho6ro":0.534,"13fdyxf":0.728,"vhx8hg":0.68,"1u0rfra":0.52,"12j37h2":0.574,"3rytai":0.5,"k00q":0.454,"1j64tjz":0.6,"chzb55":0.506,"1fln7qa":0.45,"9voadt":0.84,"rpdf8l":0.68,"macwb9":0.603,"1vba0rb":0.705,"1em2hs":0.55,"43ugsh":0.785,"1ht4y8m":0.45,"9ezdws":0.682,"1srgp9t":0.5,"vdycdi":0.569,"1wsc3y6":0.295,"poo6ct":0.483,"gq9xo":0.78,"10jzvym":0.688,"phi9wq":0.534,"1l2gwk7":0.5,"2afc52":0.728,"430ok1":0.397,"16htkfm":0.471,"ju95ck":0.4,"1tw0xwz":0.58,"ylp1t5":0.5,"q5e623":0.55,"1q6z0mx":0.5,"18w67zd":0.705,"1vog5hp":0.757,"1fc8uel":0.648,"1nl177i":0.5,"1nqqr37":0.546,"zka3n5":0.747,"16f381m":0.74,"nhv7rn":0.389,"a9u8aj":0.215,"i6ujmb":0.5,"1f7swle":0.45,"1hjhe1f":0.494,"1bjheys":0.215,"bz0855":0.5,"q3w4rs":0.5,"r3nwzc":0.45,"1y5pmex":0.472,"1q9c0z7":0.5,"jealsj":0.76,"1ulkduh":0.785,"mppszz":0.757,"atvtg8":0.5,"yuy6oc":0.397,"1pf6yqi":0.5,"paslku":0.5,"18k8sl0":0.5,"xsanir":0.468,"1emwx4q":0.722,"h3fvh4":0.677};
const nClave = u => { let h = 5381; for (let i = 0; i < u.length; i++) h = (h * 33 ^ u.charCodeAt(i)) >>> 0; return h.toString(36); };
function nFoco(url){
  const ya = FOCOS[nClave(url)]; if (ya != null) return ya;
  const u = url.replace('/t/p/original/', '/t/p/w300/'); if (nFocos.has(u)) return nFocos.get(u);
  const p = new Promise(ok => { const im = new Image(); im.crossOrigin = 'anonymous'; im.onerror = () => ok(.5); im.onload = () => { try {
    const W = 96, H = 54, k = document.createElement('canvas'); k.width = W; k.height = H; const g = k.getContext('2d'); g.drawImage(im, 0, 0, W, H); const d = g.getImageData(0, 0, W, H).data, col = new Float32Array(W);
    for (let y = 2; y < H * .78; y++) for (let x = 1; x < W - 1; x++){ const i = (y * W + x) * 4, r = d[i], v = d[i + 1], b = d[i + 2], mx = Math.max(r, v, b), mn = Math.min(r, v, b), s = mx ? (mx - mn) / mx : 0;
      const piel = r > 90 && r > v && v >= b * .9 && s > .14 && s < .62 && r - v > 8 && r - v < 95 ? 1 : 0, l = q => d[q] * .3 + d[q + 1] * .59 + d[q + 2] * .11, bor = Math.min(1, (Math.abs(l(i + 4) - l(i - 4)) + Math.abs(l(i + W * 4) - l(i - W * 4))) / 150);
      col[x] += piel * (.55 + bor) + bor * .16; }
    let mej = -1, en = W / 2; const n = 6; for (let x = n; x < W - n; x++){ let t = 0; for (let j = -n; j <= n; j++) t += col[x + j] * (1 - Math.abs(j) / (n + 2)); t *= 1 - Math.abs(x / W - .5) * .35; if (t > mej){ mej = t; en = x; } }
    ok((en + .5) / W); } catch (_) { ok(.5); } }; im.src = u; });
  nFocos.set(u, p); return p;
}
/* ---------- ficha ---------- */
S.nTab = '';
function nEpisodios(t, ss){
  const s = ss[S.tpSeason] || ss[0]; if (!s) return '';
  return `${ss.length > 1 && !nCompu() ? `<div class="nf-ts" role="tablist" aria-label="Temporadas">${ss.map((x, i) => `<button role="tab" data-nf-s="${i}" aria-selected="${i === S.tpSeason}">Temporada ${esc(x.number)}</button>`).join('')}</div>` : ''}
    <div class="nf-eps">${s.episodes.map(e => { const pr = itemSoon(t, s, e), u = pr ? '' : safeUrl(e.url), tag = u ? 'a' : 'div', ps = getPos(t.id, s.number, e.number), va = posResumable(ps), visto = (S.progress.get(t.id)?.watched || []).includes(epKey(s.number, e.number)) && !va;
      return `<${tag} class="nf-ep" ${u ? `${watchAttrs(t, s.number, e.number)} href="${esc(watchHref(t, s.number, e.number))}"` : ''}><span class="nf-et">${e.thumb ? `<img class="n-im" src="${esc(e.thumb)}" alt="" loading="lazy" decoding="async">` : `<img class="n-im tenue" src="${esc(nFoto(t))}" alt="" loading="lazy">`}${u ? `<i class="nf-pl">${N_I.play}</i>` : ''}${va ? nBarra({ pct: ps.t / ps.d * 100 }) : ''}</span>
        <b>${esc(e.number)}. ${esc(e.title || 'Episodio ' + e.number)}</b><small>${esc([pr ? 'Próximamente' : e.duration, va ? `quedan ${nMin(Math.max(1, Math.round((ps.d - ps.t) / 60)))}` : visto ? 'visto' : ''].filter(Boolean).join(', '))}</small>${e.description ? `<p>${esc(e.description)}</p>` : ''}</${tag}>`; }).join('')}</div>`;
}
function nExtras(t, l){ return `<div class="nf-eps">${l.map(({ x, n }) => `<a class="nf-ep" data-watch data-x="${esc(t.id)}:${n}:${x.xi}" href="${esc(watchHref(t, null, null, { s: n, i: x.xi }))}"><span class="nf-et"><img class="n-im" src="${esc(x.thumb || nFoto(t))}" alt="" loading="lazy" decoding="async"><i class="nf-pl">${N_I.play}</i></span><b>${esc(x.title || 'Extra')}</b><small>${esc(x.duration || '')}</small>${x.description ? `<p>${esc(x.description)}</p>` : ''}</a>`).join('')}</div>`; }
function nReparto(t){
  const g = [...(t.cast || []).filter(c => c.name), ...String(t.director || '').split(',').map(x => x.trim()).filter(Boolean).map(name => ({ name, role: t.type === 'serie' ? 'Creación' : 'Dirección', photo: '' }))];
  return `<div class="nf-gente">${g.map(c => `<a href="/persona/${esc(slugify(c.name))}"><span class="nf-cara">${c.photo ? `<img src="${esc(c.photo)}" alt="" loading="lazy">` : `<b>${esc(c.name.split(/\s+/).map(w => w[0]).slice(0, 2).join('').toUpperCase())}</b>`}</span><b>${esc(c.name)}</b>${c.role ? `<small>${esc(c.role === 'Self' ? 'Como sí mismo/a' : c.role)}</small>` : ''}</a>`).join('')}</div>`;
}
function nSugeridos(t){
  const g = new Set((t.genres || []).map(x => x.toLowerCase())), tt = new Set((t.tags || []).map(x => String(x).toLowerCase())), gente = new Set((t.cast || []).map(c => c.name));
  return nOrden(published().filter(x => x.id !== t.id && x.poster).map(x => [x, (x.genres || []).filter(y => g.has(y.toLowerCase())).length * 3 + (x.tags || []).filter(y => tt.has(String(y).toLowerCase())).length + (x.cast || []).filter(c => gente.has(c.name)).length * 4 + (x.type === t.type ? 1 : 0)]).filter(r => r[1] > 0).sort((a, b) => b[1] - a[1]).slice(0, 18).map(r => r[0]));
}
const nAfiche = t => `<button class="n-af" data-open="${esc(t.id)}" aria-label="${esc(t.title)}"><img class="n-im" src="${esc(t.poster || nFoto(t))}" alt="" loading="lazy" decoding="async" draggable="false">${isSoon(t) ? '<span class="n-pro">Próximamente</span>' : ''}</button>`;
function nSecciones(t){
  const se = t.type === 'serie', ss = se ? sortedSeasons(t) : [], ex = se ? ss.flatMap(s => extrasOf(s).map(x => ({ x, n: s.number }))) : extrasOf({ extras: t.extras }).map(x => ({ x, n: 0 })), su = nSugeridos(t), re = (t.cast || []).some(c => c.name) || t.director;
  return [ss.length && ['ep', 'Episodios', () => nEpisodios(t, ss)], ex.length && ['ex', 'Extras', () => nExtras(t, ex)], su.length && ['su', 'Sugeridos', () => `<div class="nf-afs">${su.map(nAfiche).join('')}</div>`], re && ['re', 'Reparto', () => nReparto(t)]].filter(Boolean);
}
/** En la compu queda un solo botón. Lo demás son dibujos que no se mueven, y el nombre del señalado sale siempre al final de la fila. */
function nIconos(t){
  const tg = playTarget(t), rs = restartTarget(t), on = S.myList.has(t.id), ic = (tag, at, d, n) => `<${tag} class="nf-i" ${at}>${d}<em>${n}</em></${tag}>`;
  return `<div class="nf-is"><button class="nf-i${on ? ' on' : ''}" data-mylist="${esc(t.id)}" aria-pressed="${on}" aria-label="${on ? 'Quitar de Mi lista' : 'Agregar a Mi lista'}">${ICON_LIST_HEART(on)}<em>Mi lista</em></button>`
    + (rs ? ic('a', `data-restart ${watchAttrs(t, rs.season, rs.episode)} href="${esc(watchHref(t, rs.season, rs.episode))}"`, N_I.otra, 'Desde el principio') : '')
    + (safeUrl(t.trailer) ? ic('button', `data-trailer="${esc(t.id)}"`, N_I.trailer, 'Tráiler') : '')
    + (tg && !isSoon(t) && S.wpOn ? ic('button', `data-wp-new="${esc(t.id)}"`, WPI.users, 'Ver con amigos') : '') + '</div>';
}
/** Las temporadas, en la misma línea que las pestañas: la elegida lleva la palabra y las demás son solo el número. */
const nTemporadas = ss => ss.length < 2 ? '' : `<div class="nf-ns${ss.length > 10 ? ' mu' : ''}${S.nTab === 'ep' ? '' : ' no'}" role="tablist" aria-label="Temporadas">${ss.map((x, i) => `<button role="tab" data-nf-s="${i}" aria-selected="${i === S.tpSeason}" aria-label="Temporada ${esc(x.number)}"><span><b>Temporada</b></span>${esc(x.number)}</button>`).join('')}</div>`;
/** Si son tantas que no entran, la fila se corre hasta la elegida y se esfuma del lado donde hay más. */
function nNumeros(f, como = 'instant'){
  const n = f.querySelector('.nf-ns'), x = n?.querySelector('[aria-selected="true"]'); if (!x) return;
  n.onscroll = () => { n.style.setProperty('--i', Math.min(40, n.scrollLeft) + 'px'); n.style.setProperty('--d', Math.min(40, n.scrollWidth - n.clientWidth - n.scrollLeft) + 'px'); };
  n.scrollTo({ left: x.offsetLeft - (n.clientWidth - x.offsetWidth) / 2, behavior: como }); n.onscroll();
}
function renderFichaN(id){
  const t = byId(id); if (!t || (t.status === 'borrador' && !S.owner)) return `<div class="lock"><h1>No encontramos este título</h1><p>Puede que lo hayan quitado del catálogo.</p><a class="btn btn-line" href="/">Volver al inicio</a></div>`;
  if (S.nPara !== t.id){ S.nPara = t.id; S.nTab = ''; const tg = playTarget(t); S.tpSeason = Math.max(0, sortedSeasons(t).findIndex(s => tg && +s.number === +tg.season)); }
  if (!(S.tpSeason < (t.seasons || []).length)) S.tpSeason = 0;
  const sec = nSecciones(t); if (!sec.some(x => x[0] === S.nTab)) S.nTab = sec[0]?.[0] || ''; const q = nQueda(t), c = nCompu();
  const pes = `<nav class="nf-tabs" role="tablist">${sec.map(x => `<button role="tab" data-nf-t="${x[0]}" aria-selected="${x[0] === S.nTab}">${x[1]}</button>`).join('')}</nav>`;
  return `<div class="nf n-raiz${c ? ' nf-c' : ''}" data-nf="${esc(t.id)}"><div class="n-fondo" aria-hidden="true"></div>
    <section class="nf-arr"><div class="nf-copia">${nTitulo(t)}<p class="n-datos">${esc(nDatos(t))}${nBadges(t)}</p>${t.description || t.tagline ? `<p class="n-desc">${esc(t.description || t.tagline)}</p>` : ''}
      <div class="n-bs">${c ? nVer(t, playTarget(t)) + nIconos(t) : nBotones(t, true)}</div>${q && q.pct ? `<div class="nf-va">${nBarra(q)}<span>${esc(c ? q.falta : q.txt)}</span></div>` : ''}</div></section>
    ${sec.length ? `${c ? `<div class="nf-barra">${pes}${t.type === 'serie' ? nTemporadas(sortedSeasons(t)) : ''}</div>` : pes}<section class="nf-sec">${sec.find(x => x[0] === S.nTab)[2]()}</section>` : ''}</div>`;
}
/** En el celular la foto se recorta angosta: la deja centrada en lo importante. */
function nCorte(caja, p){ const v = caja.clientWidth / caja.clientHeight / 1.7778; caja.parentElement.style.setProperty('--fo', `${(nTope((p - v / 2) / (1 - v), 0, 1) * 100).toFixed(1)}%`); }
function nFichaArranca(){
  const f = app.querySelector('.nf:not(.nv-p)'); if (!f) return; const caja = f.querySelector('.n-fondo'), t = byId(f.dataset.nf), foto = f.dataset.foto || (!nCompu() && t.backdropMobile) || nFoto(t);
  if (!nCompu()) Promise.resolve(foto === t?.backdropMobile ? .5 : t ? nPunto(t) : nFoco(foto)).then(p => { nCorte(caja, p); });
  nFondo(caja, foto, t ? [nFoto(t), t.poster] : []); nNumeros(f);
}
let nSalto = false;
document.addEventListener('click', e => {
  const b = e.target.closest?.('[data-nf-t],[data-nf-s]'); if (!b) return; const f = b.closest('.nf'), t = byId(f.dataset.nf); if (b.dataset.nfT) S.nTab = b.dataset.nfT; else S.tpSeason = +b.dataset.nfS;
  f.querySelectorAll('[data-nf-t]').forEach(x => x.setAttribute('aria-selected', x.dataset.nfT === S.nTab)); const s = f.querySelector('.nf-sec'); s.innerHTML = nSecciones(t).find(x => x[0] === S.nTab)[2](); s.classList.remove('entra');
  const ba = f.querySelector('.nf-barra'), d = f.getBoundingClientRect().top + s.offsetTop - (ba ? ba.getBoundingClientRect().bottom : 0); s.classList.add('entra'); if (!ba) return;
  ba.querySelector('.nf-ns')?.classList.toggle('no', S.nTab !== 'ep'); ba.querySelectorAll('[data-nf-s]').forEach((x, i) => x.setAttribute('aria-selected', i === S.tpSeason)); setTimeout(() => nNumeros(f, 'smooth'), 430);
  if (d < -1){ nSalto = true; scrollBy({ top: d, behavior: 'instant' }); }   // la barra queda a la vista al bajar: si se cambia desde ahí, lo nuevo se muestra desde el principio
});
/* ---------- filas y tarjetas ---------- */
/** Afiche que al pasar el mouse se abre a lo ancho: la foto, el logo y los datos. */
const nAbre = t => `<div class="nx" data-nx="${esc(t.id)}"><button class="nx-c" data-open="${esc(t.id)}" aria-label="${esc(t.title)}"><img class="n-im" src="${esc(t.poster || nFoto(t))}" alt="" loading="lazy" decoding="async" draggable="false">${isSoon(t) ? '<span class="n-pro">Próximamente</span>' : ''}
  <span class="nx-a" aria-hidden="true"><img class="n-im" alt="" data-u="${esc(nFoto(t))}" draggable="false"><span class="n-vel"></span><span class="nx-t">${t.logo ? `<img alt="" data-u="${esc(t.logo)}" draggable="false">` : `<b>${esc(t.title)}</b>`}<small>${esc(isSoon(t) ? nPronto(t) : nDatos(t))}</small></span></span></button></div>`;
const nApaisada = (t, sub, q, quita) => `<div class="nr-c"><button class="nr-i" data-open="${esc(t.id)}" aria-label="${esc(t.title)}">${nMini(t)}${isSoon(t) ? '<span class="n-pro">Próximamente</span>' : ''}${nBarra(q)}</button>${quita ? `<button class="nr-x" data-mylist="${esc(t.id)}" data-heart="1" aria-label="Quitar de Mi lista" title="Quitar de Mi lista">${ICON_HEART_FILL}</button>` : ''}<b>${esc(t.title)}</b><small>${esc(sub)}</small></div>`;
const nSigue = t => { const q = nQueda(t), tg = playTarget(t); return `<div class="nr-c"><a class="nr-i" ${watchAttrs(t, tg.season, tg.episode)} href="${esc(watchHref(t, tg.season, tg.episode))}" aria-label="${esc((tg.label || 'Ver') + ' ' + t.title)}">${nMini(t)}<i class="nf-pl">${N_I.play}</i>${nBarra(q)}</a><button class="nr-n" data-open="${esc(t.id)}">${esc(t.title)}</button><small>${esc(q ? q.txt : nDatos(t))}</small></div>`; };
const nCanalC = c => { const n = nCanal(c); return `<div class="nr-c"><button class="nr-i" data-lvw-watch="${esc(c.id)}" aria-label="Ver ${esc(c.name)}"><img class="n-im" src="${esc(n.foto)}" alt="" loading="lazy" draggable="false"><span class="n-vivo">EN VIVO</span><i class="nf-pl">${N_I.play}</i>${nBarra({ pct: n.pct })}</button><b>${esc(c.name)}</b><small>${esc([n.que, n.fin && nT(`Termina a las ${n.fin}`)].filter(Boolean).join('. '))}</small></div>`; };
function nBanda(f){
  const c = f.col, foto = c.image || nFoto(f.l.find(t => t.backdrop && t.thumbWide) || f.l[0]);
  return `<section class="nb"><div class="nb-f" aria-hidden="true"><img src="${esc(foto)}" alt="" loading="lazy" draggable="false"></div><div class="nb-t">${safeUrl(c.logo) ? `<img class="nb-l" src="${esc(c.logo)}" alt="${esc(c.name)}">` : `<h2>${esc(c.name)}</h2>`}${c.tagline ? `<p>${esc(c.tagline)}</p>` : ''}<a class="n-b" href="${esc(f.href)}">Ver los ${f.l.length} títulos</a></div>
    <div class="nr-r">${f.l.map(nAbre).join('')}</div></section>`;
}
function nFila(f){
  if (f.col) return nBanda(f);
  const g = f.k === 'cont' ? ['nr-tseg', f.l.map(nSigue)] : f.k === 'top' ? ['nr-ttop', f.l.map((t, i) => `<div class="nr-10"><i aria-hidden="true">${i + 1}</i>${nAfiche(t)}</div>`)] : f.canales ? ['nr-tviv', f.l.map(nCanalC)] : f.k === 'soon' ? ['nr-tpro', f.l.map(t => nApaisada(t, fechaDe(t) ? nPronto(t) : 'Todavía sin fecha'))] : f.k === 'new' || f.k === 'list' || f.k === 'feat' ? ['nr-tmini', f.l.map(t => nApaisada(t, isSoon(t) ? nPronto(t) : nDatos(t)))] : ['nr-taf', f.l.map(nAbre)];
  return `<section class="nr ${g[0]}"><div class="nr-h"><h2>${esc(f.n)}</h2>${f.href ? `<a href="${esc(f.href)}">Ver todo</a>` : ''}</div><div class="nr-w"><div class="nr-r">${g[1].join('')}</div><button class="nr-f l" data-nr="-1" aria-label="Anteriores" hidden>${N_I.izq}</button><button class="nr-f r" data-nr="1" aria-label="Siguientes">${N_I.der}</button></div></section>`;
}
/** Accesos con foto: series, películas, colecciones y géneros. */
function nAccesos(){
  const pub = published().filter(t => !isSoon(t)), usadas = new Set(), foto = l => { const t = l.find(t => t.backdrop && !usadas.has(t.id)) || l[0]; if (t) usadas.add(t.id); return t ? nFoto(t) : ''; };
  const g = {}; pub.forEach(t => (t.genres || []).forEach(x => (g[x] ||= []).push(t)));
  const l = [['Series', '/series', foto(pub.filter(t => t.type === 'serie'))], ['Películas', '/peliculas', foto(pub.filter(t => t.type !== 'serie'))], ...(S.colls || []).map(c => [c.name, '/coleccion/' + collSlug(c), c.image || foto(collItems(c))]), ...Object.entries(g).filter(x => x[1].length > 2).sort((a, b) => b[1].length - a[1].length).slice(0, 6).map(([x, t]) => [x, '', foto(t)])];
  return `<nav class="na" aria-label="Explorar">${l.map(([n, h, f]) => `<a ${h ? `href="${esc(h)}"` : `href="/peliculas" data-n-gen="${esc(n)}"`}><img class="n-im" src="${esc(f)}" alt="" loading="lazy" draggable="false"><b>${esc(n)}</b></a>`).join('')}</nav>`;
}
const nApps = () => `<section class="n-apps"><h2>Reality Vault también está en la tele y en el celular</h2><div class="n-bs"><a class="n-b s" href="/tv">App para la tele</a><a class="n-b s" href="/app">App para Android</a></div></section>`;
document.addEventListener('click', e => {
  const f = e.target.closest?.('[data-nr]'); if (f){ const r = f.parentElement.querySelector('.nr-r'); r.scrollBy({ left: +f.dataset.nr * r.clientWidth * .82, behavior: 'smooth' }); return; }
  const g = e.target.closest?.('[data-n-gen]'); if (g){ e.preventDefault(); e.stopPropagation(); const n = g.dataset.nGen, l = published().filter(t => (t.genres || []).includes(n)); navigate(l.filter(t => t.type === 'serie').length * 2 > l.length ? '/series' : '/peliculas'); S.br.genre = n; render(); }
}, true);
document.addEventListener('scroll', e => { const r = e.target; if (!(r instanceof Element) || !r.matches('.nr-r')) return; const w = r.parentElement, a = w.querySelector('.nr-f.l'), b = w.querySelector('.nr-f.r'); if (a) a.hidden = r.scrollLeft < 8; if (b) b.hidden = r.scrollLeft + r.clientWidth > r.scrollWidth - 8; }, true);
(function nxAbre(){
  if (!matchMedia('(hover:hover) and (pointer:fine)').matches) return; let cur = null, ta = 0, tc = 0;
  const corre = (r, i) => [...r.children].forEach((x, j) => x.classList.toggle('nx-s', i >= 0 && j > i));
  const cierra = () => { if (!cur) return; cur.classList.remove('nx-o'); corre(cur.parentElement, -1); cur = null; };
  const abre = c => { clearTimeout(tc); const r = c.parentElement; if (cur && cur !== c){ cur.classList.remove('nx-o'); if (cur.parentElement !== r) corre(cur.parentElement, -1); } cur = c; corre(r, [...r.children].indexOf(c)); c.classList.add('nx-o');
    const p = r.children[0], falta = p.getBoundingClientRect().left + c.offsetLeft - p.offsetLeft + c.offsetWidth * 2.667 + 24 - innerWidth; if (falta > 0) r.scrollBy({ left: falta, behavior: 'smooth' }); };
  app.addEventListener('mouseover', e => { const c = e.target.closest('.nx'); if (!c) return; c.querySelectorAll('img[data-u]').forEach(i => { i.src = i.dataset.u; i.removeAttribute('data-u'); }); clearTimeout(tc); if (c === cur) return; clearTimeout(ta); ta = setTimeout(() => abre(c), cur && cur.parentElement === c.parentElement ? 60 : 260); });
  app.addEventListener('mouseout', e => { const c = e.target.closest('.nx'); if (!c || c.contains(e.relatedTarget)) return; if (e.relatedTarget?.closest?.('.nx')?.parentElement === c.parentElement) return; clearTimeout(ta); tc = setTimeout(cierra, 140); });
})();

/* ---------- banners deslizables: avanzan solos, se arrastran con el mouse o el dedo y dan la vuelta ---------- */
const BAN = { i: 0, pos: 0, meta: 0, v: 0, lleva: 0, raf: 0, reloj: 0, el: null, s: [], l: [], n: 0, de: '', d: null, corrio: 0 }, BAN_MS = 7500, BAN_FOTO = 3500;
const nCalmo = matchMedia('(prefers-reduced-motion:reduce)');
const conBanners = () => !Array.isArray(S.site.homeOrder) || homeSecs().some(x => x.id === 'hero' && !x.off);
const nLaminas = () => heroSlides().map(({ b, t }) => ({ b, t, c: t ? null : heroChan(b) })).filter(x => x.t || x.c || x.b.headline);
/** Centra la foto en lo importante cuando el recorte es angosto. f va de 0 a 1, a lo ancho de la foto. */
function nEncuadra(im, f, y = 0){ const c = im.clientWidth / im.clientHeight, v = c / (im.naturalWidth / im.naturalHeight); if (v < 1) im.style.objectPosition = `${(nTope((f - v / 2) / (1 - v), 0, 1) * 100).toFixed(1)}% ${y}%`; }
/** Un banner. Usa la foto, el logo, los textos y el encuadre que se cargaron en Panel → Banners; lo que falte sale del título. */
function nLamina(x, cel = !nCompu()){
  const { b, t, c } = x, n = c && nCanal(c), fr = b.frame, tit = b.headline || t?.title || c?.name || '', logo = bLogo(b, t), txt = b.text || t?.description || n?.t?.description || '';
  const alta = cel ? b.imageMobile || t?.bannerImageMobile || t?.backdropMobile || '' : '', foto = alta || b.image || n?.grande || t?.bannerImage || t?.backdrop || t?.thumbWide || t?.poster || '';
  x.fotos = [...new Set([foto, t?.backdrop, t?.thumbWide, t?.poster, n?.foto].filter(Boolean))]; x.corta = cel && !alta ? b.focoM ?? (b.image ? nFoco(b.image) : nPunto(t)) : null;
  const enc = cel || !foto ? '' : !(fr && +fr.ar > 0) ? ' der' : ` enc" style="--fx:${frN(fr.x, 50)};--fy:${frN(fr.y, 50)};--fz:${+fr.z || 1};--far:${+fr.ar}`;
  const dat = x.dia ? '' : n ? [n.que, n.fin && nT(`Termina a las ${n.fin}`)].filter(Boolean).join('. ') : [nT(b.eyebrow), t && nDatos(t)].filter(Boolean).join(', ');
  const vid = safeUrl((cel && (b.videoMobile || t?.previewVideoMobile)) || b.video || t?.previewVideo || '');
  const bot = x.dia ? avBtn(t.id, true) || `<button class="n-b" data-open="${esc(t.id)}">Más información</button>` : c ? `<button class="n-b" data-lvw-watch="${esc(c.id)}">${N_I.play}<span>${esc(b.cta || 'Ver canal')}</span></button>` : t ? nBotones(t, false, b.cta) : safeUrl(b.link) ? `<a class="n-b" href="${esc(b.link)}" target="_blank" rel="noopener"><span>${esc(b.cta || 'Ver más')}</span></a>` : '';
  return `<article class="ba-l" role="group" aria-roledescription="banner" aria-label="${esc(tit)}"${vid ? ` data-video="${esc(vid)}"` : ''}><div class="ba-f"><img class="ba-i${enc}" alt="" draggable="false" decoding="async"></div>
    ${t || c ? `<button class="ba-t" tabindex="-1" aria-hidden="true" ${t ? `data-open="${esc(t.id)}"` : `data-lvw-watch="${esc(c.id)}"`}></button>` : ''}
    <div class="ba-c">${c ? '<span class="n-vivo">EN VIVO</span>' : ''}${logo ? `<img class="n-logo" alt="${esc(tit)}" data-nl="${esc(logo)}" data-k="${fr?.v === 2 ? +fr.ls || 1 : 1}">` : `<h1 class="n-tit"${fr?.v === 2 && +fr.ls !== 1 ? ` style="font-size:calc(clamp(40px,4.700vw,84px) * ${+fr.ls || 1})"` : ''}>${esc(tit)}</h1>`}${x.dia ? `<p class="ba-dia">${esc(x.dia)}</p>` : ''}${dat ? `<p class="n-datos">${esc(dat)}${t && !cel ? nBadges(t) : ''}</p>` : ''}${txt && (!cel || x.dia) ? `<p class="n-desc">${esc(txt)}</p>` : ''}<div class="n-bs">${bot}</div></div></article>`;
}
const nBanners = l => `<section class="ba${nCompu() ? '' : ' cel'}" aria-roledescription="carrusel" aria-label="Destacados">${l.map(x => nLamina(x)).join('')}${l.length > 1 ? `<button class="ba-fl l" data-ba-d="-1" aria-label="Anterior">${N_I.izq}</button><button class="ba-fl r" data-ba-d="1" aria-label="Siguiente">${N_I.der}</button><div class="ba-p">${l.map((_, i) => `<button data-ba-ir="${i}" aria-label="Destacado ${i + 1} de ${l.length}"><i></i></button>`).join('')}</div>` : ''}</section>`;
/** Pone cada banner en su lugar. La foto va más lento que el resto, así se siente la profundidad. */
function banPon(){
  const { n, pos } = BAN; BAN.s.forEach((s, k) => { const d = ((k - pos) % n + n * 1.5) % n - n / 2, ve = Math.abs(d) < .9995; if (s._ve !== ve){ s._ve = ve; s.style.visibility = ve ? 'visible' : 'hidden'; } if (ve){ s.style.transform = `translate3d(${(d * 100).toFixed(3)}%,0,0)`; s.firstElementChild.style.transform = `translate3d(${(d * -36).toFixed(3)}%,0,0)`; } });
}
/** Resorte sin rebote desde donde esté, con la velocidad que traiga: se puede agarrar en cualquier momento. */
function banVa(meta, resp = .95){
  cancelAnimationFrame(BAN.raf); BAN.meta = meta; if (nCalmo.matches){ BAN.pos = meta; BAN.v = 0; BAN.raf = 0; return banPon(); }
  const w = 2 * Math.PI / resp, A = BAN.pos - meta, B = BAN.v + w * A, t0 = performance.now();
  const paso = now => { const t = Math.max(0, now - t0) / 1000, e = Math.exp(-w * t), x = (A + B * t) * e; BAN.v = (B - w * (A + B * t)) * e; if (Math.abs(x) < .0003 && Math.abs(BAN.v) < .01){ BAN.pos = meta; BAN.v = 0; BAN.raf = 0; } else { BAN.pos = meta + x; BAN.raf = requestAnimationFrame(paso); } banPon(); };
  BAN.raf = requestAnimationFrame(paso);
}
/** Al siguiente o al anterior (d = 1 o -1), o directo al banner k por el camino más corto. */
function banIr(k, d, resp){
  const n = BAN.n; if (n < 2) return; const base = Math.round(BAN.meta), meta = d ? base + d : base + Math.round(((k - base) % n + n * 1.5) % n - n / 2);
  BAN.i = ((meta % n) + n) % n; BAN.lleva = 0; banCarga(); banVa(meta, resp);
}
function banTinte(){ const r = BAN.el?.closest('.n-raiz'), c = BAN.s[BAN.i]?.style.getPropertyValue('--tinte'); if (r && c && !(r.classList.contains('esc') && ESC.r >= 0)) r.style.setProperty('--tinte', c); }
function banCarga(){
  const { s, n, i, l } = BAN; s.forEach((x, k) => {
    const im = x.querySelector('.ba-i'); x.inert = k !== i; if (k !== i) x.querySelector('.ba-v')?.remove();
    if (im._ya || ![i, (i + 1) % n, (i + n - 1) % n].includes(k)) return; im._ya = true; const f = [...l[k].fotos];
    im.onload = () => { if (l[k].corta != null || !nCompu()) Promise.resolve(l[k].corta ?? .5).then(p => nEncuadra(im, p)); im.classList.add('ok'); }; im.onerror = () => { im.classList.remove('enc'); const q = f.shift(); if (q) im.src = q; }; im.onerror(); im.classList.toggle('enc', im.hasAttribute('style')); if (im.complete && im.naturalWidth){ im.classList.add('ya'); im.onload(); }   // ya estaba bajada: aparece de una, sin fundido
  });
  BAN.el.querySelectorAll('[data-ba-ir]').forEach((b, k) => { b.classList.toggle('on', k === i); b.setAttribute('aria-current', k === i); b.firstElementChild.style.transform = ''; }); banTinte();
}
function banMonta(){
  const el = app.querySelector('.ba:not(.ba-fija)'); cancelAnimationFrame(BAN.raf); clearInterval(BAN.reloj); Object.assign(BAN, { el, raf: 0, v: 0, lleva: 0, d: null }); if (!el) return;
  if (BAN.de !== S.route){ BAN.de = S.route; BAN.i = 0; } BAN.s = [...el.querySelectorAll('.ba-l')]; BAN.n = BAN.s.length; BAN.i = Math.min(BAN.i, BAN.n - 1); BAN.pos = BAN.meta = BAN.i;
  BAN.s.forEach((s, k) => nTinte(BAN.l[k].fotos).then(c => { s.style.setProperty('--tinte', c); if (k === BAN.i) banTinte(); }));
  banPon(); banCarga(); BAN.reloj = setInterval(banTic, 250);
}
const banQuieto = el => document.hidden || S.playerOpen || BAN.d || nCalmo.matches || (el.closest('.esc') && ESC.r >= 0) || scrollY > el.offsetHeight * .6 || !!el.querySelector('.n-bs :is(:hover,:focus-visible)') || !!document.querySelector('.acc-menu:not([hidden]),.overlay,.trailer-pop,#pfGate,.au-full');
/** Cada cuarto de segundo: suma tiempo si nadie lo está usando. Si el banner tiene video, el video manda. */
function banTic(){
  const { el, n, i, s } = BAN; if (!el?.isConnected) return clearInterval(BAN.reloj); const v = s[i].querySelector('.ba-v'); if (banQuieto(el)){ v?.pause(); return; }
  if (v){ if (v.paused) v.play().catch(() => {}); const d = Math.min(v.duration || 0, 20); if (d){ BAN.lleva = BAN_FOTO + (BAN_MS - BAN_FOTO - 1) * Math.min(1, v.currentTime / d); if (v.currentTime >= d - .1 && v.duration > 20){ v.pause(); v.onended(); } } }   // un video largo no frena los banners: a los 20 segundos pasa al siguiente
  else { if (n < 2 && !s[i].dataset.video) return; if (!BAN.raf) BAN.lleva += 250; }
  const src = s[i].dataset.video; if (src && !v && BAN.lleva >= BAN_FOTO && BAN.lleva < BAN_FOTO + 250){
    const q = document.createElement('video'); q.className = 'ba-v'; q.muted = q.defaultMuted = q.playsInline = true; q.setAttribute('muted', ''); q.setAttribute('playsinline', ''); q.setAttribute('aria-hidden', 'true'); q.src = src;
    const fin = () => { q.classList.remove('ok'); setTimeout(() => q.remove(), 700); if (n > 1) banIr(0, 1); else BAN.lleva = 0; }; q.onplaying = () => q.classList.add('ok'); q.onended = fin; q.onerror = () => { q.remove(); BAN.lleva = BAN_FOTO + 250; }; s[i].firstElementChild.appendChild(q); q.play().catch(() => {}); return;
  }
  const p = el.querySelector('.ba-p .on i'); if (p) p.style.transform = `scaleX(${Math.min(1, BAN.lleva / BAN_MS)})`; if (n > 1 && BAN.lleva >= BAN_MS) banIr(0, 1);
}
(function banManos(){
  app.addEventListener('pointerdown', e => { const el = e.target.closest('.ba'); if (!el || el !== BAN.el || e.button > 0 || BAN.n < 2 || e.target.closest('.ba-fl,.ba-p')) return; BAN.d = { id: e.pointerId, x: e.clientX, y: e.clientY, w: el.clientWidth, si: false, h: [] }; });
  document.addEventListener('pointermove', e => {
    const d = BAN.d; if (!d || e.pointerId !== d.id) return; const dx = e.clientX - d.x, dy = e.clientY - d.y;
    if (!d.si){ if (Math.hypot(dx, dy) < 8) return; if (Math.abs(dx) <= Math.abs(dy)){ BAN.d = null; return; } d.si = true; cancelAnimationFrame(BAN.raf); BAN.raf = 0; d.p0 = BAN.pos + dx / d.w; d.i0 = Math.round(BAN.meta); try { BAN.el.setPointerCapture(e.pointerId); } catch (_) {} BAN.el.classList.add('mano'); }
    d.h.push([e.timeStamp, e.clientX]); if (d.h.length > 5) d.h.shift(); BAN.pos = d.p0 - dx / d.w; banPon();
  });
  const suelta = e => {
    const d = BAN.d; if (!d || e.pointerId !== d.id) return; BAN.d = null; if (!d.si) return; BAN.el.classList.remove('mano'); BAN.corrio = performance.now();
    const a = d.h[0], z = d.h[d.h.length - 1], px = z && z[0] > a[0] && e.timeStamp - z[0] < 90 ? (z[1] - a[1]) / (z[0] - a[0]) * 1000 : 0; BAN.v = -px / d.w;
    const co = BAN.pos + BAN.v * .32 - d.i0, meta = d.i0 + (co > .2 ? 1 : co < -.2 ? -1 : 0); BAN.i = ((meta % BAN.n) + BAN.n) % BAN.n; BAN.lleva = 0; banCarga(); banVa(meta, .55);
  };
  document.addEventListener('pointerup', suelta); document.addEventListener('pointercancel', suelta);
  document.addEventListener('dragstart', e => { if (e.target.closest?.('.ba')) e.preventDefault(); });
  app.addEventListener('click', e => { if (performance.now() - BAN.corrio < 350 && e.target.closest('.ba')){ e.preventDefault(); e.stopPropagation(); return; } const b = e.target.closest('[data-ba-d],[data-ba-ir]'); if (b){ e.stopPropagation(); b.dataset.baD ? banIr(0, +b.dataset.baD, .75) : banIr(+b.dataset.baIr, 0, .75); } }, true);
})();

/* ---------- inicio en la compu: los banners y, al bajar, el Escenario (la pantalla entera es lo que tenés señalado, como en la tele) ---------- */
const ESC = { r: -1, c: {}, x: {}, t: 0, filas: [], F: [], a: null, m: null, ban: false };
function renderEscenario(){
  BAN.l = conBanners() ? nLaminas() : []; ESC.ban = BAN.l.length > 0; ESC.filas = nFilas(); const n = ESC.filas.length; ESC.r = nTope(ESC.r, ESC.ban ? -1 : 0, n);
  return `<div class="esc n-raiz${ESC.r < 0 ? ' en-ban' : ''}"><div class="n-fondo" aria-hidden="true"></div><div class="esc-copia"></div>${ESC.ban ? nBanners(BAN.l) : ''}
    <div class="esc-filas" style="--n:${n}">${ESC.filas.map((f, r) => `<section class="esc-fila" data-r="${r}"><h2>${esc(f.n)}</h2><div class="esc-riel">${f.l.map((t, c) => {
      if (f.canales){ const n = nCanal(t); return `<button class="esc-c" data-c="${c}" data-lvw-watch="${esc(t.id)}" aria-label="${esc(t.name)}"><span class="esc-v"><img class="n-im" src="${esc(n.foto)}" alt="" draggable="false"><span class="n-vivo">EN VIVO</span><span class="n-vel"></span><b class="n-nch">${esc(t.name)}</b>${nBarra({ pct: n.pct })}</span></button>`; }
      return `<button class="esc-c" data-c="${c}" data-open="${esc(t.id)}" aria-label="${esc(t.title)}"><span class="esc-v">${nMini(t)}${isSoon(t) ? '<span class="n-pro">Próximamente</span>' : ''}${f.k === 'cont' ? nBarra(nQueda(t)) : ''}</span></button>`; }).join('')}</div>
      <button class="esc-fl l" data-esc-x="-1" tabindex="-1" aria-label="Anteriores">${N_I.izq}</button><button class="esc-fl r" data-esc-x="1" tabindex="-1" aria-label="Siguientes">${N_I.der}</button></section>`).join('')}<section class="esc-pie">${nApps()}${renderFooter()}</section></div></div>`;
}
/** Medidas: w y h, la tarjeta común; W y H, la elegida; p, de una a la siguiente; d, lo que crece; ve, el ancho donde entran enteras. */
function escMide(){
  const e = app.querySelector('.esc'), c = e.querySelector('.esc-c'), W = c ? parseFloat(getComputedStyle(c).width) : 320, H = W * .5625, w = W / 1.44, r = e.querySelector('.esc-riel');
  ESC.m = { W, H, w, h: H / 1.44, p: w + 14, d: W - w, ve: r ? r.offsetWidth : innerWidth - 160 };
}
const escDonde = el => { const m = new DOMMatrixReadOnly(getComputedStyle(el).transform); return [m.m41, m.m42, m.m11]; }, escDibujo = ([x, y, s]) => `translate3d(${x}px,${y}px,0) scale(${s})`;
/**
 * Lleva cada elemento a su lugar ([x, y, escala]) desde donde esté ahora, aunque venga moviéndose. Salen todos juntos y con la misma
 * curva, así la separación entre tarjetas no cambia nunca. Se mueve solo el dibujo: cambiar el ancho y el alto de verdad las hacía temblar.
 */
function escMueve(l, quieto){
  const otro = (el, a) => !el._t || el._t.some((v, i) => v !== a[i]); if (!l.some(([el, a]) => otro(el, a) || (quieto && el._a))) return; quieto = quieto || nCalmo.matches;
  l.filter(([el, a]) => el._a || otro(el, a)).map(([el, a]) => [el, a, quieto || !el._t ? null : el._a ? escDonde(el) : el._t]).forEach(([el, a, de]) => {
    el._a?.cancel(); el._a = null; el._t = a; el.style.transform = escDibujo(a); if (!de) return;
    const an = el._a = el.animate([{ transform: escDibujo(de) }, { transform: escDibujo(a) }], { duration: 460, easing: 'cubic-bezier(.22,.8,.2,1)' }); an.onfinish = () => { if (el._a === an) el._a = null; };
  });
}
/** Acomoda las tarjetas de una fila: la elegida abierta y las que siguen corridas. Las que están lejos de la pantalla van directo. */
function escPone(F, quieto){
  const m = ESC.m, act = F === ESC.a, on = act ? F.on : -1, cerca = [], lejos = [];
  F.cs.forEach((c, j) => { const x = Math.round(j * m.p + (on >= 0 && j > on ? m.d : 0)); (Math.abs(x - F.x - m.ve / 2) < m.ve + m.W ? cerca : lejos).push([c, [x, act ? 0 : Math.round(m.h - m.H), j === on ? 1 : m.w / m.W]]); });
  escMueve(lejos, true); escMueve(cerca, quieto);
  if (act) for (let j = Math.max(0, Math.floor(F.x / m.p) - 1); j < Math.min(F.n, (F.x + m.ve * 2.2) / m.p); j++) if (!F.cs[j]._ya){ F.cs[j]._ya = true; F.cs[j].querySelectorAll('img').forEach(i => { i.loading = 'eager'; }); }   // las de la pantalla que sigue se van bajando
}
/** Corre la fila hasta x, sin pasarse de las puntas. */
function escCorre(F, x, quieto){
  const m = ESC.m, max = F.max = Math.max(0, Math.round(F.n * m.p - 14 + m.d - m.ve)); F.x = nTope(Math.round(x), 0, max); ESC.x[F.k] = F.x / m.p;   // se guarda en tarjetas: si cambia el tamaño de la ventana, queda en la misma
  escMueve([[F.riel, [-F.x, 0, 1]]], quieto); F.el.classList.toggle('hay-i', F.x > 2); F.el.classList.toggle('hay-d', F.x < max - 2);
}
/** A la fila r (-1: los banners; la última: el pie) y, si se dice, a la tarjeta c. La fila se corre lo justo para que la elegida se vea entera, o hasta x. */
function escIr(r, c, como, x){
  const root = app.querySelector('.esc'); if (!root) return; const n = ESC.F.length, q = ESC.r = nTope(r, ESC.ban ? -1 : 0, n), quieto = como === 'ya', deja = ESC.a, F = ESC.a = ESC.F[q] || null, m = ESC.m;
  root.classList.toggle('en-ban', q < 0); root.classList.toggle('en-pie', q === n); root.querySelector('.esc-filas').style.setProperty('--r', Math.max(0, q)); if (BAN.el) BAN.el.inert = q >= 0; root.querySelector('.esc-pie').inert = q !== n;
  ESC.F.forEach((f, j) => { f.el.classList.toggle('esc-a', j === q); f.el.classList.toggle('pas', j < q); }); if (deja && deja !== F) escPone(deja, quieto); clearTimeout(ESC.t); if (q < 0){ banTinte(); return; } if (!F) return;
  const i = nTope(c ?? F.on, 0, F.n - 1); F.cs[F.on]?.classList.remove('on'); F.cs[i].classList.add('on'); F.on = ESC.c[F.k] = i;
  if (x == null){ const a = i * m.p; x = Math.min(Math.max(F.x, a + m.W - m.ve), a); } escCorre(F, x, quieto); escPone(F, quieto);
  ESC.t = setTimeout(() => escMostrar(ESC.filas[q], ESC.filas[q].l[i]), como === 'mouse' ? 170 : 40);   // al pasar rápido el fondo espera a que te quedes en una
}
/** Al volver a Inicio desde el menú: los banners, y cada fila desde su primer título. */
function escInicio(){ const act = ESC.a; ESC.c = {}; ESC.x = {}; ESC.r = -1; if (S.route !== 'home') return; ESC.F.forEach(F => { F.cs[F.on]?.classList.remove('on'); F.on = 0; escCorre(F, 0, F !== act); escPone(F, F !== act); }); escIr(-1); }
/** Una pantalla para el costado: la primera que quedó cortada pasa a ser la primera entera, así no se saltea ninguna. */
function escPagina(d){
  const F = ESC.a, m = ESC.m; if (!F) return; const izq = j => j * m.p + (j > F.on ? m.d : 0) - F.x, der = j => izq(j) + (j === F.on ? m.W : m.w); let j;
  if (d > 0){ j = F.cs.findIndex((_, k) => der(k) > m.ve + 2); if (j < 0) j = F.n - 1; } else { const a = F.cs.findIndex((_, k) => izq(k) > -2); j = Math.max(0, (a < 0 ? F.n : a) - Math.max(1, Math.floor((m.ve - m.d + 14) / m.p))); }
  escIr(ESC.r, j, '', j * m.p);
}
function escMostrar(f, x){
  const root = app.querySelector('.esc'); if (!root || !x || ESC.r < 0) return; const cop = root.querySelector('.esc-copia'), can = f.canales, id = (can ? 'c' : 't') + x.id, n = can ? nCanal(x) : null, q = can ? null : nQueda(x);
  nFondo(root.querySelector('.n-fondo'), can ? n.grande : nFoto(x), can ? [n.foto] : [x.thumbWide, x.poster]); if (cop.dataset.id === id) return; cop.dataset.id = id;
  const html = can ? `<span class="n-vivo">EN VIVO</span><h1 class="n-tit">${esc(x.name)}</h1><p class="n-datos">${esc([n.que, n.fin && nT(`Termina a las ${n.fin}`)].filter(Boolean).join('. '))}</p>${n.t?.description ? `<p class="n-desc">${esc(n.t.description)}</p>` : ''}<div class="n-bs"><button class="n-b" data-lvw-watch="${esc(x.id)}">${N_I.play}<span>Ver canal</span></button><a class="n-b s" href="/en-vivo">Ver la guía</a></div>`
    : `${nTitulo(x)}<p class="n-datos">${esc(q ? q.txt : nDatos(x))}</p>${x.description ? `<p class="n-desc">${esc(x.description)}</p>` : ''}<div class="n-bs">${nBotones(x)}</div>`;
  cop.classList.add('sale'); clearTimeout(ESC.cp); ESC.cp = setTimeout(() => { cop.innerHTML = `<div class="esc-in">${html}</div>`; nLogos(cop); cop.classList.remove('sale'); }, cop.firstChild ? 130 : 0);
}
function escArranca(){
  const root = app.querySelector('.esc'); document.documentElement.classList.toggle('n-quieta', !!root); ESC.F = []; ESC.a = null; if (!root) return; root.classList.add('ya'); escMide();
  ESC.F = [...root.querySelectorAll('.esc-fila')].map((el, r) => { const k = ESC.filas[r].k, cs = [...el.querySelectorAll('.esc-c')], F = { el, k, cs, n: cs.length, riel: el.querySelector('.esc-riel'), on: nTope(ESC.c[k] || 0, 0, cs.length - 1) }; escCorre(F, (ESC.x[k] || 0) * ESC.m.p, true); escPone(F, true); return F; });
  escIr(ESC.r, null, 'ya'); requestAnimationFrame(() => requestAnimationFrame(() => root.classList.remove('ya')));
}
(function escMandos(){
  let mx = -1, my = -1, ac = 0, traba = 0, tq = null, tm = 0, tc = -1; const hay = () => app.querySelector('.esc') && !S.playerOpen && !pfG, corre = d => ESC.r < 0 ? banIr(0, d, .75) : ESC.a && escIr(ESC.r, ESC.a.on + d);
  document.addEventListener('mousemove', e => { if (e.clientX === mx && e.clientY === my) return; mx = e.clientX; my = e.clientY; const c = e.target.closest?.('.esc-a .esc-c'), F = ESC.a, m = ESC.m; if (!c || !F){ clearTimeout(tm); tm = 0; return; } const i = +c.dataset.c; if (i === F.on || (tm && tc === i)) return; clearTimeout(tm); tm = 0; const l = i * m.p + (i > F.on ? m.d : 0) - F.x;
    // una que asoma cortada corre la fila: solo si el mouse se queda, no si va de paso a la flecha
    if (l < -2 || l + m.w > m.ve + 2){ tc = i; tm = setTimeout(() => { tm = 0; if (F === ESC.a && document.elementFromPoint(mx, my)?.closest('.esc-c') === c) escIr(ESC.r, i, 'mouse'); }, 160); } else escIr(ESC.r, i, 'mouse'); });
  app.addEventListener('focusin', e => { const c = e.target.closest('.esc-c'); if (c && c.matches(':focus-visible')) escIr(+c.closest('.esc-fila').dataset.r, +c.dataset.c); });
  // tocar una fila que asoma la trae; recién ahí se abre lo que tiene
  app.addEventListener('click', e => { const c = e.target.closest('.esc-fila:not(.esc-a)'); if (!c) return; e.preventDefault(); e.stopPropagation(); const t = e.target.closest('.esc-c'); escIr(+c.dataset.r, t ? +t.dataset.c : null, t ? 'mouse' : ''); }, true);
  // deslizar para el costado: la fila acompaña a los dedos y, al frenar, queda elegida la que está abajo del mouse
  const D = { F: null, x: 0, meta: 0, raf: 0, t: 0, fin: 0, hasta: 0 }, desliza = now => {
    const F = D.F; if (F !== ESC.a || !F.el.isConnected){ D.raf = 0; return; } D.x += (D.meta - D.x) * (1 - Math.exp(-Math.min(50, now - D.t) / 45)); D.t = now; const ya = Math.abs(D.meta - D.x) < .5; escCorre(F, ya ? D.meta : D.x, true); D.raf = ya ? 0 : requestAnimationFrame(desliza);
  }, frena = () => { const F = ESC.a, m = ESC.m; if (!F || F !== D.F) return; if (D.raf){ D.fin = setTimeout(frena, 60); return; } const c = document.elementFromPoint(mx, my)?.closest('.esc-a .esc-c'), i = F.on * m.p - F.x; if (c) escIr(ESC.r, +c.dataset.c, 'mouse'); else if (i < -2 || i + m.W > m.ve + 2) escIr(ESC.r, Math.ceil((F.x - 2) / m.p), 'mouse'); };
  document.addEventListener('wheel', e => {
    if (!hay() || e.ctrlKey || e.target.closest?.('.acc-menu,.overlay,.trailer-pop')) return; e.preventDefault(); const now = performance.now(), lado = Math.abs(e.deltaX) > Math.abs(e.deltaY), v = lado ? e.deltaX : e.deltaY, F = ESC.a;
    if (lado && F){ if (!D.raf || D.F !== F){ D.F = F; D.x = D.meta = -escDonde(F.riel)[0]; D.t = now; D.raf = requestAnimationFrame(desliza); } D.meta = nTope(D.meta + v * (e.deltaMode ? 40 : 1), 0, F.max); D.hasta = now + 160; ac = 0; clearTimeout(D.fin); D.fin = setTimeout(frena, 160); return; }
    if (now < D.hasta) return; if (now < traba){ if (Math.abs(v) > 4) traba = Math.max(traba, now + 90); return; } ac += v; if (Math.abs(ac) < (lado ? 60 : 40)) return;
    lado ? corre(Math.sign(ac)) : escIr(ESC.r + Math.sign(ac)); ac = 0; traba = now + 430;
  }, { passive: false });
  document.addEventListener('touchstart', e => { const t = e.touches[0]; tq = app.querySelector('.esc') && e.target.closest?.('.esc') ? [t.clientX, t.clientY] : null; }, { passive: true });
  document.addEventListener('touchend', e => { if (!tq) return; const t = e.changedTouches[0], dx = t.clientX - tq[0], dy = t.clientY - tq[1]; tq = null; if (Math.max(Math.abs(dx), Math.abs(dy)) < 45) return; if (Math.abs(dy) > Math.abs(dx)) escIr(ESC.r - Math.sign(dy)); else if (ESC.r >= 0) escPagina(-Math.sign(dx)); });
  app.addEventListener('click', e => { const b = e.target.closest('[data-esc-x]'); if (b) escPagina(+b.dataset.escX); });
  document.addEventListener('keydown', e => { if (!hay() || /INPUT|TEXTAREA|SELECT/.test(e.target.tagName) || e.metaKey || e.ctrlKey || e.altKey) return;
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight'){ e.preventDefault(); corre(e.key === 'ArrowRight' ? 1 : -1); } else if (['ArrowUp', 'ArrowDown', 'PageUp', 'PageDown'].includes(e.key)){ e.preventDefault(); escIr(ESC.r + (/Down/.test(e.key) ? 1 : -1)); } else if (e.key === 'Home') escIr(-1);
    else if (e.key === 'Enter' && e.target === document.body) (ESC.r < 0 ? BAN.s[BAN.i]?.querySelector('.n-b') : app.querySelector('.esc-a .esc-c.on'))?.click(); });
})();

/* ---------- inicio en el celular: igual que la app ---------- */
function renderMovil(){
  BAN.l = conBanners() ? nLaminas() : [];
  return `<div class="mv n-raiz${BAN.l.length ? '' : ' sin-ba'}">${BAN.l.length ? nBanners(BAN.l) : ''}${nAccesos()}<main class="nm">${nFilas().map(nFila).join('')}${nApps()}</main></div>`;
}
function renderInicioN(){ return !published().length ? renderHero() : nCompu() ? renderEscenario() : renderMovil(); }
/** Los botones de vidrio de abajo, como en la app del celular. */
function nAbajo(){
  let n = document.querySelector('.n-abajo'); const va = !nCompu() && S.session && S.route !== 'admin' && !document.body.classList.contains('in-landing') && !document.body.classList.contains('site-closed'); document.body.classList.toggle('con-abajo', !!va); if (!va){ n?.remove(); return; }
  const it = [['home', '/', 'Inicio', N_I.casa], ['buscar', '/buscar', 'Buscar', N_I.lupa], ['en-vivo', '/en-vivo', 'En vivo', N_I.tele], ['mi-lista', '/mi-lista', 'Mi Vault', '']], yo = glitterAvatar();
  if (!n){ n = document.createElement('nav'); n.className = 'n-abajo n-vidrio'; n.setAttribute('aria-label', 'Secciones'); n.innerHTML = `<span class="ab-l"></span>${it.map(([k, h, t, i]) => `<a href="${h}" data-ab="${k}">${i || '<span class="ab-y"></span>'}<em>${t}</em></a>`).join('')}`; document.body.appendChild(n); }
  const y = n.querySelector('.ab-y'); if (y._yo !== yo){ y._yo = yo; y.innerHTML = yo; }
  const k = ['title', 'coleccion', 'series', 'peliculas', 'persona', 'proximamente'].includes(S.route) ? 'home' : S.route === 'pedir' ? 'buscar' : S.route, a = n.querySelector(`[data-ab="${k}"]`); n.querySelectorAll('a').forEach(x => { x.classList.toggle('on', x === a); x === a ? x.setAttribute('aria-current', 'page') : x.removeAttribute('aria-current'); });
  const L = n.querySelector('.ab-l'); L.hidden = !a; if (a) L.style.setProperty('--i', [...n.querySelectorAll('a')].indexOf(a)); nVidrio(n);
}

/* ---------- las demás páginas ---------- */
const nEquis = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6 6 18"/></svg>', nDado = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5"/></svg>';
const nCuantos = l => { const s = l.filter(t => t.type === 'serie').length, p = l.length - s; return [s && nT(`${s} serie${s > 1 ? 's' : ''}`), p && nT(`${p} película${p > 1 ? 's' : ''}`)].filter(Boolean).join(', '); };
const nSub = t => isSoon(t) ? nPronto(t) : nDatos(t);

/* series y películas */
function renderCatalogoN(kind){
  const base = brBase(kind), que = kind === 'series' ? 'series' : 'películas', g = new Map(); base.forEach(t => (t.genres || []).forEach(x => g.set(x, (g.get(x) || 0) + 1)));
  const gs = [...g].sort((a, b) => b[1] - a[1]).map(x => x[0]), decs = [...new Set(base.map(t => +t.year).filter(Boolean).map(y => String(Math.floor(y / 10) * 10)))].sort((a, b) => b - a);
  return `<main class="np"><header class="np-h"><h1>${kind === 'series' ? 'Series' : 'Películas'}</h1><div class="np-t"><label class="np-q">${N_I.lupa}<input id="brq" data-kind="${kind}" type="search" value="${esc(S.br.q)}" placeholder="Buscar ${que}" autocomplete="off" aria-label="Buscar ${que}"></label>${decs.length > 1 ? ddMenu('dec', S.br.dec, [['', 'Todos los años'], ...decs.map(d => [d, `Años ${d}`])]) : ''}${ddMenu('sort', S.br.sort, BR_SORTS)}<button class="np-b" data-br-rnd="${kind}" aria-label="Elegir uno al azar" title="Elegir uno al azar">${nDado}</button></div></header>
    ${gs.length > 1 ? `<div class="nf-ts np-g" role="tablist" aria-label="Géneros">${['', ...gs].map(x => `<button role="tab" data-ddv="genre" data-v="${esc(x)}" aria-selected="${x === S.br.genre}">${esc(x || 'Todo')}</button>`).join('')}</div>` : ''}
    <div class="ng" id="brGrid">${brGrid(kind)}</div></main>`;
}

/* buscar */
function renderBuscarN(){
  return `<main class="np"><div class="nq">${N_I.lupa}<input id="sq" type="search" value="${esc(S.q)}" placeholder="Título, participante o género" autocomplete="off" spellcheck="false" aria-label="Buscar"><button class="nq-x" data-sr-clear aria-label="Borrar la búsqueda" ${S.q ? '' : 'hidden'}>${nEquis}</button></div><div id="srRes">${srResults()}</div><div id="srFr">${frHtml()}</div></main>`;
}
const nBusca = l => `<div class="ngw">${l.map(t => nApaisada(t, nSub(t))).join('')}</div>`;

/* mi lista (en el celular es Mi Vault: también está la cuenta, porque ahí no hay menú arriba) */
function renderMiListaN(){
  if (!S.session) return `<div class="lock"><h1>Mi lista</h1><p>Creá una cuenta gratis para guardar tus series y películas.</p><button class="btn btn-primary" data-auth="signup">Crear cuenta</button><button class="btn btn-line" data-auth="login">Ya tengo cuenta</button></div>`;
  const l = nOrden([...S.myList].map(byId).filter(t => t && t.status !== 'borrador')), en = window.RVI18N && RVI18N.en;
  const grilla = l.length ? `<div class="ngw">${l.map(t => nApaisada(t, nSub(t), null, true)).join('')}</div>` : '<p class="np-n">Tocá el corazón en cualquier serie o película para guardarla acá.</p>';
  if (nCompu()) return `<main class="np"><header class="np-h"><h1>Mi lista</h1></header>${grilla}</main>`;
  const cont = nFilas().find(f => f.k === 'cont'), otros = pfList().filter(p => p.id !== S.profile?.id);
  return `<main class="np my"><header class="my-h"><button class="my-a" data-pf-gate="edit" aria-label="Editar perfil">${glitterAvatar()}</button><h1>${esc(S.profile?.name || userName())}</h1>${otros.length ? `<div class="my-o">${otros.map(p => `<button data-pf-use="${esc(p.id)}" aria-label="Cambiar a ${esc(p.name)}">${pfAv(p, 'xs')}<span>${esc(p.name)}</span></button>`).join('')}</div>` : ''}</header>
    ${cont ? nFila(cont) : ''}<section class="np-s"><h2>Mi lista</h2>${grilla}</section>
    <nav class="my-l" aria-label="Tu cuenta"><button data-pf-gate="edit">Editar perfil</button>${otros.length < PF_MAX - 1 ? '<button data-pf-gate="new">Nuevo perfil</button>' : ''}<a href="/proximamente">Próximamente</a>${S.wpOn ? '<a href="/watchparty">Ver con amigos</a>' : ''}${S.av.on ? '<a href="/pedir">Pedir un título</a>' : ''}<a href="/tv">Descargar la app</a><button data-lang="${en ? 'es' : 'en'}" data-noi18n>${en ? 'Español' : 'English'}</button>${S.owner ? '<a href="/admin">Panel de control</a>' : ''}<button data-logout>Cerrar sesión</button></nav></main>`;
}

/* colección */
function renderColeccionN(slug){
  const c = (S.colls || []).find(x => collSlug(x) === slug || x.id === slug), l = c ? nOrden(collItems(c)) : [];
  if (!l.length) return `<div class="lock"><h1>No encontramos esta colección</h1><p>Puede que ya no esté disponible.</p><a class="btn btn-line" href="/">Volver al inicio</a></div>`;
  return `<div class="nf nc n-raiz" data-foto="${esc(c.image || nFoto(l.find(t => t.backdrop) || l[0]))}"><div class="n-fondo" aria-hidden="true"></div><section class="nf-arr"><div class="nf-copia">${safeUrl(c.logo) ? `<img class="n-logo" alt="${esc(c.name)}" data-nl="${esc(c.logo)}" data-k="1.2">` : `<h1 class="n-tit">${esc(c.name || 'Colección')}</h1>`}${c.tagline ? `<p class="n-desc">${esc(c.tagline)}</p>` : ''}<p class="n-datos">${nCuantos(l)}</p></div></section><section class="nf-sec"><div class="ng">${l.map(nAfiche).join('')}</div></section></div>`;
}

/* persona */
function renderPersonaN(slug){
  let name = '', photo = ''; const cr = [];
  published().forEach(t => {
    const r = []; (t.cast || []).forEach(c => { if (c.name && slugify(c.name) === slug){ name ||= c.name; photo ||= c.photo; r.push(c.role || 'Reparto'); } });
    String(t.director || '').split(',').map(x => x.trim()).filter(Boolean).forEach(d => { if (slugify(d) === slug){ name ||= d; r.push(t.type === 'serie' ? 'Creación' : 'Dirección'); } }); if (r.length) cr.push({ t, r: [...new Set(r)] });
  });
  if (!cr.length) return `<div class="lock"><h1>No encontramos a esta persona</h1><p>Puede que ya no tenga títulos en el catálogo.</p><a class="btn btn-line" href="/">Volver al inicio</a></div>`;
  cr.sort((a, b) => isSoon(a.t) - isSoon(b.t) || (+b.t.year || 0) - (+a.t.year || 0));
  return `<main class="np"><header class="np-p"><span class="nf-cara">${photo ? `<img src="${esc(photo)}" alt="">` : `<b>${esc(name.split(/\s+/).map(w => w[0]).slice(0, 2).join('').toUpperCase())}</b>`}</span><div><h1>${esc(name)}</h1><p class="n-datos">${nCuantos(cr.map(x => x.t))}</p></div></header><div class="ng">${cr.map(({ t, r }) => `<div class="np-cr">${nAfiche(t)}<small>${esc(r.filter(x => !/^(him|her)?self\b/i.test(x)).join(', '))}</small></div>`).join('')}</div></main>`;
}

/* próximamente: los que ya tienen fecha van en banners; abajo, el resto */
function renderProxN(){
  const hoy = hoyAr(), l = published().filter(isSoon), con = l.map(t => ({ t, d: fechaDe(t) })).filter(x => x.d && x.d >= hoy).sort((a, b) => a.d < b.d ? -1 : 1), ids = new Set(con.map(x => x.t.id)), sin = l.filter(t => !ids.has(t.id)).sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
  const dia = d => d === hoy ? 'Hoy' : fechaLarga(d, true), ban = con.filter(x => x.t.backdrop || x.t.bannerImage || x.t.thumbWide); BAN.l = ban.map(x => { const b = S.banners.find(b => b.titleId === x.t.id && (b.image || b.frame || b.imageMobile)) || {}; return { b: { image: b.image, imageMobile: b.imageMobile, frame: b.frame, focoM: b.focoM }, t: x.t, c: null, dia: dia(x.d) }; });
  const g = (h, a) => a.length ? `<section class="np-s"><h2>${h}</h2><div class="ngw">${a.map(({ t, d }) => `<div class="nr-c"><button class="nr-i" data-open="${esc(t.id)}" aria-label="${esc(t.title)}">${nMini(t)}</button><div class="npx"><span><b>${esc(t.title)}</b>${d ? `<small>${esc(dia(d))}</small>` : ''}</span>${avBtn(t.id)}</div></div>`).join('')}</div></section>` : '';
  return `<main class="nx-p n-raiz${ban.length ? '' : ' np'}">${ban.length ? nBanners(BAN.l) : '<header class="np-h"><h1>Próximamente</h1></header>'}${g('Con fecha', con.length > 1 ? con : [])}${g('Todavía sin fecha', sin.map(t => ({ t })))}${l.length ? '' : '<p class="np-n">Por ahora no hay estrenos anunciados.</p>'}</main>`;
}

/* ---------- la guía de En vivo ---------- */
const gvSub = it => String(lvSub(it) || '').replace(/^T(\d+)\s*·\s*E(\d+)\s*(·\s*)?/, (_, a, b) => nTE(a, b) + ' ').replace(/\s*·\s*/g, ', ').trim();
const GV_PX = 8.6;   // píxeles por minuto
function lvxHero(sel, now){
  if (!sel) return ''; const { ch, z } = sel, it = z.b.it, t = byId(it.titleId), ep = lvEp(it), live = now >= z.s && now < z.e, soon = z.s > now, g = sel.cell && sel.cell.items, sub = gvSub(it);
  const cuando = live ? `De ${clock(z.s)} a ${clock(z.e)}, quedan ${Math.max(1, Math.ceil((z.e - now) / 60000))} min` : soon ? `Empieza a las ${clock(z.s)}` : `Terminó a las ${clock(z.e)}`, d = g ? '' : (ep && (ep.description || ep.overview)) || t?.description || '';
  const sig = g ? g.slice(Math.max(0, g.indexOf(z)) + 1).slice(0, 3) : [];
  return `<section class="nf-arr gv-a"><div class="nf-copia"><span class="n-vivo${live ? '' : ' no'}">${live ? 'EN VIVO' : soon ? 'Más tarde' : 'Ya se emitió'}</span>${t?.logo && !g ? nTitulo(t) : `<h1 class="n-tit">${esc(lvName(it))}</h1>`}<p class="n-datos">${esc([`${ch.name || 'Canal ' + ch.number}`, sub].filter(x => x && x !== lvName(it)).join(', '))}</p><p class="n-datos gv-c">${cuando}</p>
    ${d ? `<p class="n-desc">${esc(d)}</p>` : ''}${sig.length ? `<p class="gv-s">Después: ${esc(sig.map(q => lvName(q.b.it)).join(', '))}</p>` : ''}<div class="n-bs"><button class="n-b" data-lvw-watch="${esc(ch.id)}">${N_I.play}<span>Ver canal</span></button></div></div></section>`;
}
function gvSeccion(){
  const chans = lvWebChannels(), now = lvNowMs(), m0 = now - 12 * 60000, t0 = m0 - (m0 % (30 * 60000)), t1 = t0 + LVW_HOURS * 3600000, x = ms => (ms - t0) / 60000 * GV_PX, sel = chans.length ? lvxPick(chans, t0, t1, now) : null;
  const horas = []; for (let m = t0; m < t1; m += 30 * 60000) horas.push(`<span style="left:${x(m)}px">${clock(m)}</span>`); const it = sel?.z.b.it, t = it && byId(it.titleId);
  S.gvFoto = it ? [t ? nFoto(t) : '', lvEp(it)?.thumb || '', lvThumb(it) || '', sel.ch.guideImage || ''].filter(Boolean) : [];
  if (!RAW.live && S.sb) return '<div class="gv"></div>'; if (!chans.length) return `<div class="gv"><div class="lock"><h1>En vivo</h1><p>${S.session || !S.sb ? 'Todavía no hay canales al aire.' : 'Entrá con tu cuenta para ver los canales.'}</p>${S.session || !S.sb ? '' : '<button class="btn btn-primary" data-auth="signup">Crear cuenta</button><button class="btn btn-line" data-auth="login">Ya tengo cuenta</button>'}</div></div>`;
  return `<div class="gv">${lvxHero(sel, now)}<div class="gv-h"><h2>Guía</h2><div><button class="np-b tx" data-lvx-now>Ahora</button><button class="np-b" data-lvx-go="-1" aria-label="Más temprano">${N_I.izq}</button><button class="np-b" data-lvx-go="1" aria-label="Más tarde">${N_I.der}</button></div></div>
    <div class="gv-r" data-lvw-scroll><div class="gv-in" data-lvw-in style="--tl:${LVW_HOURS * 60 * GV_PX}px;--nowx:${x(now)}px"><div class="gv-t"><span></span><div>${horas.join('')}</div></div>
      ${chans.map(ch => { const sc = lvWebSched(ch), bl = lvBlocksBetween(sc, ch, t0, t1), cur = lvCurBlock(bl, now).z;
        return `<div class="gv-f"><button class="gv-ch" data-lvw-watch="${esc(ch.id)}" aria-label="Ver ${esc(ch.name)}">${ch.logo ? `<img src="${esc(ch.logo)}" alt="">` : `<b>${esc(ch.name || '')}</b>`}</button><div class="gv-l">${lvxCells(bl, ch, t0, t1).map(z => { const live = now >= z.s && now < z.e, l = Math.max(0, x(z.s)), w = x(z.e) - l - 6; if (w < 8) return '';
          const on = sel && sel.ch.id === ch.id && sel.cell && sel.cell.s === z.s, q = lvxSub(z, now), g = z.items, i = z.b?.it || q.b.it, ti = !g && lvName(i) === ch.name && lvEp(i)?.title, sub = ti ? nTE(i.season, i.episode) : gvSub(i);
          return `<button class="gv-b${live ? ' now' : ''}${on ? ' sel' : ''}${w < 76 ? ' chico' : ''}" style="left:${l}px;width:${w}px" data-lvx-sel="${esc(ch.id)}|${z.s}" title="${esc(z.cont ? z.title : `${lvName(q.b.it)}, ${clock(z.s)} a ${clock(z.e)}`)}"><b>${esc(z.cont ? z.title : ti || lvName(q.b.it))}</b><span>${z.cont ? `Ahora: ${esc(lvName(q.b.it))}` : g ? `y ${g.length - 1} más` : esc(sub)}</span><small>${z.cont ? 'Las 24 horas' : live ? `Hasta las ${clock(z.e)}` : z === cur ? 'A continuación' : clock(z.s)}</small>${live && !z.cont ? nBarra({ pct: nTope((now - z.s) / (z.e - z.s) * 100, 1, 100) }) : ''}</button>`; }).join('')}</div></div>`; }).join('')}
      <i class="gv-n"><em>${clock(now)}</em></i></div></div></div>`;
}
function renderLiveGuideWeb(){ return `<main class="nf nv-p n-raiz"><div class="n-fondo" aria-hidden="true"></div>${gvSeccion()}</main>`; }
function gvFondo(){ const f = app.querySelector('.nv-p .n-fondo'), l = S.gvFoto || []; if (!f || !l.length) return; const u = l[0]; nFondo(f, u, l); if (!nCompu()) Promise.resolve(nFoco(u)).then(p => nCorte(f, p)); }
function lvxRefresh(){
  const g = app.querySelector('.gv'); if (!g) return; const s0 = g.querySelector('[data-lvw-scroll]')?.scrollLeft || 0, y = scrollY, d = document.createElement('div'); d.innerHTML = gvSeccion(); g.replaceWith(d.firstElementChild);
  const s = app.querySelector('[data-lvw-scroll]'); if (s) s.scrollLeft = s0; scrollTo(0, y); nLogos(app); gvFondo();
}
function lvxInitScroll(){ const s = app.querySelector('[data-lvw-scroll]'); if (s) s.scrollLeft = 0; }

/* ---------- panel: el banner se acomoda viendo exactamente cómo queda en el inicio ---------- */
function banFija(b, t){ const x = { b, t, c: b.channelId ? heroChan(b) : null }, h = nLamina(x, false); return `<section class="ba ba-fija" data-fotos="${esc(JSON.stringify(x.fotos))}">${h}</section>`; }
function banFijas(){
  document.querySelectorAll('.ba-fija[data-fotos]').forEach(el => { const f = JSON.parse(el.dataset.fotos), l = el.firstElementChild, im = l.querySelector('.ba-i'); delete el.dataset.fotos; l.inert = true; nTinte(f).then(c => l.style.setProperty('--tinte', c)); im.onload = () => im.classList.add('ok'); im.onerror = () => { const u = f.shift(); if (u) im.src = u; }; im.onerror(); nLogos(el); });
}
function beBuild(){
  const st0 = beSt, stage = document.querySelector('.be-stage'); if (!st0 || !stage) return; const img = beImg(st0), f = st0.f, b = { ...st0.b, image: img, frame: { ...f, ar: f.auto ? 0 : f.ar || 1.7778, v: 2 } };
  if (st0.p.logo !== undefined){ b.logo = st0.p.logo; b.logoOff = false; } if (st0.p.logoOff !== undefined) b.logoOff = st0.p.logoOff; const lg = bLogo(b, st0.t);
  stage.classList.add('nv-v'); stage.style.cssText = `width:${st0.W}px;height:${st0.H}px`;
  stage.innerHTML = banFija(b, st0.t) + '<div class="be-bar" aria-hidden="true"><i>Inicio</i><i>Películas</i><i>Series</i><i>Próximamente</i><i>En vivo</i></div><div class="be-sel" hidden><span class="be-h h-tl" data-h="tl"></span><span class="be-h h-tr" data-h="tr"></span><span class="be-h h-bl" data-h="bl"></span><span class="be-h h-br" data-h="br"></span></div>'; banFijas();
  stage.querySelectorAll('.n-logo').forEach(l => l.addEventListener('load', () => beApply())); if (img){ const im = new Image(); im.onload = () => { if (beSt === st0){ f.ar = im.naturalWidth / im.naturalHeight; beApply(); } }; im.src = img; }
  if (st0.fit) st0.fit(); const q = s => document.querySelector(s), thI = q('[data-be-th="img"]'), thL = q('[data-be-th="logo"]'), a = q('[data-be-src="img"]'), c = q('[data-be-src="logo"]');
  if (thI) thI.style.backgroundImage = img ? `url("${img}")` : 'none'; if (thL) thL.innerHTML = lg ? `<img src="${esc(lg)}" alt="">` : '<em>Sin logo: se muestra el título en texto</em>';
  if (a) a.textContent = st0.p.image !== undefined ? 'Propia (sin guardar)' : st0.b.image ? 'Propia del banner' : 'Del título'; if (c) c.textContent = (st0.p.logoOff ?? st0.b.logoOff) ? 'Texto' : st0.p.logo !== undefined ? 'Propio (sin guardar)' : st0.b.logo ? 'Propio del banner' : 'Del título'; beApply();
}
const beLogo = () => document.querySelector('.be-stage .ba-c .n-logo') || document.querySelector('.be-stage .ba-c h1');
function beApply(dirty){
  if (!beSt) return; if (dirty === true) beSt.dirty = true; const f = beSt.f, stage = document.querySelector('.be-stage'), im = stage?.querySelector('.ba-i'); if (!im) return;
  im.classList.toggle('enc', !f.auto); im.classList.toggle('der', !!f.auto); [['--fx', f.x], ['--fy', f.y], ['--fz', f.z], ['--far', f.ar || 1.7778]].forEach(([k, v]) => im.style.setProperty(k, v));
  const lg = beLogo(); if (lg?.matches('.n-logo')){ if (+lg.dataset.k !== f.ls && lg.src){ lg.dataset.k = f.ls; lg.dataset.nl = lg.src; nLogos(stage); } } else if (lg) lg.style.fontSize = f.ls === 1 ? '' : `calc(clamp(40px,4.700vw,84px) * ${f.ls})`;
  document.querySelectorAll('[data-be-r]').forEach(r => { if (document.activeElement !== r) r.value = f[r.dataset.beR]; }); const vz = document.querySelector('[data-be-v="z"]'), vl = document.querySelector('[data-be-v="ls"]'); if (vz) vz.textContent = Math.round(f.z * 100) + '%'; if (vl) vl.textContent = Math.round(f.ls * 100) + '%';
  document.querySelectorAll('[data-be-sel]').forEach(x => x.classList.toggle('on', x.dataset.beSel === beSt.sel)); const box = stage.querySelector('.be-sel');
  if (lg && beSt.sel === 'logo'){ const sr = stage.getBoundingClientRect(), r = lg.getBoundingClientRect(), k = beSt.k || 1; box.hidden = false; box.style.cssText = `left:${(r.left - sr.left) / k - 6}px;top:${(r.top - sr.top) / k - 6}px;width:${r.width / k + 12}px;height:${r.height / k + 12}px`; } else if (box) box.hidden = true;
}
/** Qué parte de la foto se ve en el celular: se arrastra el recuadro. que = 't' (el título que se está editando) o el id de un banner. */
const nFocoCtl = (que, url, f, ar) => !url ? '' : `<div class="fo" data-fo="${esc(que)}" data-ar="${ar}" ${f != null ? `data-f="${f}"` : ''}><img src="${esc(url)}" alt="" draggable="false"><i></i></div><span class="hint">Lo que se ve en el celular: arrastrá el recuadro.</span>`;
function nFocos2(){
  document.querySelectorAll('.fo:not([data-ya])').forEach(el => { el.dataset.ya = 1; const im = el.firstElementChild, w = im.nextElementSibling;
    const va = f => { const v = Math.min(1, +el.dataset.ar / (im.naturalWidth / im.naturalHeight)); el._v = v; el._f = f; w.style.width = v * 100 + '%'; w.style.left = nTope(f - v / 2, 0, 1 - v) * 100 + '%'; };
    const ya = () => Promise.resolve(el.dataset.f != null ? +el.dataset.f : nFoco(im.src)).then(va); im.complete && im.naturalWidth ? ya() : im.onload = ya;
    el.addEventListener('pointerdown', e => { e.preventDefault(); el.setPointerCapture(e.pointerId); const r = el.getBoundingClientRect(), mv = q => va(nTope((q.clientX - r.left) / r.width, el._v / 2, 1 - el._v / 2)); mv(e);
      const up = async () => { el.removeEventListener('pointermove', mv); const f = +el._f.toFixed(3); if (el.dataset.fo === 't'){ if (S.editing){ S.editing.foco = f; markDirty(); } } else try { await S.db.doc('banners/' + el.dataset.fo).update({ focoM: f }); toast('Banner actualizado'); } catch (_) { toast('No se pudo guardar el banner', true); } };
      el.addEventListener('pointermove', mv); el.addEventListener('pointerup', up, { once: true }); });
  });
}

/* la barra se va al bajar y vuelve al subir */
(function barraN(){ let y0 = 0; addEventListener('scroll', () => { const y = scrollY, d = y - y0; if (nSalto){ nSalto = false; y0 = y; return; } if (Math.abs(d) < 6) return; document.body.classList.toggle('n-baja', d > 0 && y > 90); document.body.classList.toggle('n-lejos', y > 90); y0 = y; const ab = document.querySelector('.n-abajo'); if (ab) setTimeout(() => nVidrio(ab), 520); }, { passive: true }); })();
/* antes y después de dibujar cada página */
new MutationObserver(() => { if (S.route === 'admin'){ banFijas(); nFocos2(); } }).observe(app, { childList: true, subtree: true });
let nEra = null, nAnt = innerWidth;
const nPrevia = () => { document.body.classList.toggle('nv', S.route !== 'admin'); nEra = nCompu(); };
function nArranca(){
  if (S.route === 'admin'){ document.documentElement.classList.remove('n-quieta'); document.querySelector('.n-abajo')?.remove(); document.body.classList.remove('n-alto', 'con-abajo', 'n-baja', 'n-lejos'); banMonta(); bpFit(); return; }
  if (!['title', 'coleccion', 'en-vivo'].includes(S.route)) document.body.style.removeProperty('--barra'); document.body.classList.toggle('n-alto', !!app.querySelector('.n-raiz')); document.body.classList.remove('n-baja');
  nAbajo(); nVidrios(); escArranca(); nFichaArranca(); nLogos(app); banMonta(); gvFondo();
  const c = app.querySelector('.np-g'), x = c?.querySelector('[aria-selected="true"]'); if (x) c.scrollLeft = x.offsetLeft - (c.clientWidth - x.offsetWidth) / 2;
}
addEventListener('resize', () => { clearTimeout(ESC.rz); ESC.rz = setTimeout(() => { if (innerWidth === nAnt || S.route === 'admin') return; nAnt = innerWidth; if (nCompu() !== nEra && !S.playerOpen) return render(); app.querySelectorAll('.n-logo.ok').forEach(i => { i.dataset.nl = i.src; }); nLogos(app); escArranca(); nNumeros(app); nVidrios(); }, 180); });
/* <<< web nueva <<< */
function render(){
  nPrevia(); queueMicrotask(deepLinks);
  clearInterval(S.heroTimer); renderBrand();
  document.body.classList.toggle('home', S.route==='home' && !S.q.trim() && !S.noDb);
  document.body.classList.toggle('in-admin', S.route==='admin');
  document.body.classList.toggle('r-title', S.route==='title');
  document.body.classList.toggle('in-landing', isLanding());
  renderAccount();
  if (S.route==='admin' && S.loaded.t && !S._descRun){ S._descRun = true; setTimeout(()=>{ fillMissingDescriptions(false); fillMissingEpisodes(); }, 800); }
  document.querySelectorAll('.nav a').forEach(a => { if (a.dataset.r===S.route && !S.q) a.setAttribute('aria-current','page'); else a.removeAttribute('aria-current'); });
  // Interruptor "sitio cerrado" (Admin → Sitio): solo entra la cuenta admin.
  const shutPending = !!S.site.closed && S.sb && !S.authReady && S.route !== 'admin';
  const shut = !!S.site.closed && !S.owner && S.route !== 'admin' && !shutPending;
  document.body.classList.toggle('site-closed', shut || shutPending);
  if (shut && playerRoot && playerRoot.firstChild) try { closePlayer(); } catch(_){}
  let html;
  if (shut){ app.innerHTML = renderClosed(); return; }
  if (S.noDb) html = `<div class="lock"><div class="dial" style="width:64px;height:64px" aria-hidden="true"></div><h1>Falta conectar la base de datos</h1><p>Completá <code>config.js</code> con los datos de tu proyecto de Supabase. Los pasos están en el archivo README.</p></div>`;
  else if ((shutPending || !S.loaded.t || (S.sb && !S.authReady && S.route==='home')) && S.route!=='admin') html = `<div class="skel" aria-hidden="true"><div class="skel-hero"></div><div class="skel-row"><i></i><i></i><i></i><i></i><i></i><i></i></div></div>`;
  else if (S.route==='admin') html = renderAdmin();
  else if (isLanding()) html = renderLanding();
  else if (S.route==='buscar') html = renderBuscarN();
  else if (S.route==='proximamente') html = renderProxN();
  else if (S.route==='pedir') html = renderPedir();
  else if (S.q.trim()) html = renderSearch();
  else if (S.route==='title'){ const tid = currentTitleId(); html = renderFichaN(tid); trackView(tid); }
  else if (S.route==='mi-lista') html = renderMiListaN();
  else if (S.route==='party') html = renderParty();
  else if (S.route==='en-vivo') html = renderLiveGuideWeb();
  else if (S.route==='activar') html = renderActivate();
  else if (S.route==='persona') html = renderPersonaN(S.personSlug);
  else if (S.route==='coleccion') html = renderColeccionN(S.collSlug);
  else if (S.route==='series' || S.route==='peliculas') html = renderCatalogoN(S.route);
  else html = renderInicioN();
  const landNow = isLanding();
  if (landNow && app.firstElementChild && app.firstElementChild.classList.contains('landing')){ const tpl = document.createElement('div'); tpl.innerHTML = html; try { morph(app, tpl); } catch { app.innerHTML = html; } }
  else app.innerHTML = html + (S.route==='admin' || landNow || html.includes('esc-pie') ? '' : renderFooter());
  hydrate(app); logoFallbacks(app); applyTints(app); bpFit(); startHero(); startLanding(); slideChips(); slideNav(); if (S.route==='en-vivo') lvxInitScroll(); if (S.route==='party') wpMountSide(); nArranca();
  if (S.route==='buscar' && !S.playerOpen && !document.getElementById('pfGate')){ const i = document.getElementById('sq'); if (i){ i.focus(); i.setSelectionRange(i.value.length, i.value.length); } }
  document.getElementById('searchToggle')?.classList.toggle('on', S.route==='buscar'); if (S.route==='buscar') frRun(); avDraw();
}

document.getElementById('q').addEventListener('input', e => { S.q = e.target.value; if (S.route==='admin'){ history.pushState(null,'','/'); S.route='home'; } render(); });

/* ---------- header over hero ---------- */
const topEl = document.querySelector('.top');
function syncTop(){
  document.documentElement.style.setProperty('--top-h', topEl.offsetHeight + 'px');
  topEl.classList.toggle('clear', window.scrollY < 24);
}
new ResizeObserver(syncTop).observe(topEl);
window.addEventListener('scroll', syncTop, { passive:true });
syncTop();


/* ---------- boot ---------- */
document.getElementById('searchToggle')?.addEventListener('click', () => {
  if (S.route === 'buscar'){ if (history.length > 1) history.back(); else navigate('/'); } else navigate('/buscar');
});

try { localStorage.removeItem('rv-theme2'); } catch {}
document.documentElement.removeAttribute('data-theme');

/* ---------- instant start: last catalog saved in this browser ---------- */
const CACHE_KEY = 'rv-cache-v1';
/* ---------- idioma: los datos llegan en español (con campos _en) y, si la cuenta está en inglés,
   se muestran con el texto en inglés. Al admin se le muestran siempre tal cual (así el panel edita el original). ---------- */
const RAW = { titles:null, banners:null, site:null, frows:null, colls:null, live:null };
const locOn = () => !!(window.RVI18N && RVI18N.en && !S.owner);
const LC = v => (v && locOn()) ? RVI18N.loc(v) : v;
function relocalize(){
  if (RAW.titles) S.titles = LC(RAW.titles);
  if (RAW.banners) S.banners = LC(RAW.banners);
  if (RAW.site) S.site = LC(RAW.site);
  if (RAW.frows) S.frows = LC(RAW.frows);
  if (RAW.colls) S.colls = LC(RAW.colls);
  if (RAW.live) S.live = LC(RAW.live);
}
async function setLang(l){
  const changed = window.RVI18N ? RVI18N.set(l) : false;
  if (S.session && S.sb) await S.sb.auth.updateUser({ data: { lang: l } }).catch(() => {});
  if (changed) location.reload();
}
function loadCache(){
  try {
    const c = JSON.parse(localStorage.getItem(CACHE_KEY) || 'null');
    if (!c) return;
    RAW.titles = c.titles || []; RAW.banners = c.banners || []; RAW.site = c.site || {}; RAW.frows = c.frows || []; RAW.colls = c.colls || []; relocalize(); S.siteLoaded = true;
    S.loaded.t = true; S.loaded.b = true;
  } catch {}
}
let cacheT;
function saveCache(){
  clearTimeout(cacheT);
  cacheT = setTimeout(() => { try { localStorage.setItem(CACHE_KEY, JSON.stringify({ titles:RAW.titles || S.titles, banners:RAW.banners || S.banners, site:RAW.site || S.site, frows:RAW.frows || S.frows, colls:RAW.colls || S.colls, at:Date.now() })); } catch {} }, 300);
}
loadCache();
S.route = routeFromPath();
render();
mqMobile.addEventListener('change', () => { if (S.route !== 'admin') render(); });

/* ---------- data layer (Supabase) ---------- */
function makeDb(sb){
  const listeners = { titles:new Set(), banners:new Set(), site:new Set() };
  const snapDoc = (id, data) => ({ id, exists: data != null, data: () => data == null ? undefined : data, metadata:{} });
  async function rows(table){ const { data, error } = await sb.from(table).select('id,data'); if (error) throw error; return data || []; }
  const timers = {};
  function refresh(table){
    clearTimeout(timers[table]);
    timers[table] = setTimeout(async () => { try { const r = await rows(table); listeners[table].forEach(fn => fn(r)); } catch(err){ console.error(err); } }, 60);
  }
  sb.channel('rv-changes')
    .on('postgres_changes', { event:'*', schema:'public', table:'titles' }, () => refresh('titles'))
    .on('postgres_changes', { event:'*', schema:'public', table:'banners' }, () => refresh('banners'))
    .on('postgres_changes', { event:'*', schema:'public', table:'site' }, () => refresh('site'))
    .subscribe();
  const fail = error => { const e = new Error(error.message || 'Error de base de datos'); e.code = error.code; throw e; };
  function doc(path){
    const [table, id] = path.split('/');
    return {
      id,
      async get(){ const { data, error } = await sb.from(table).select('data').eq('id', id).maybeSingle(); if (error) fail(error); return snapDoc(id, data ? data.data : null); },
      async set(body){ const { error } = await sb.from(table).upsert({ id, data: body, updated_at: new Date().toISOString() }); if (error) fail(error); refresh(table); },
      async update(patch){
        const cur = await this.get(); if (!cur.exists) throw new Error('No existe');
        const { error } = await sb.from(table).upsert({ id, data: { ...cur.data(), ...patch }, updated_at: new Date().toISOString() }); if (error) fail(error); refresh(table);
      },
      async delete(){ const { error } = await sb.from(table).delete().eq('id', id); if (error) fail(error); refresh(table); },
      onSnapshot(next, onErr){
        const fn = r => { const row = r.find(x => x.id === id); next(snapDoc(id, row ? row.data : null)); };
        listeners[table].add(fn); rows(table).then(fn).catch(err => onErr && onErr(err));
        return () => listeners[table].delete(fn);
      }
    };
  }
  function collection(table){
    return {
      doc: id => doc(table + '/' + id),
      onSnapshot(next, onErr){
        const fn = r => next({ docs: r.map(x => snapDoc(x.id, x.data)), size: r.length, empty: !r.length });
        listeners[table].add(fn); rows(table).then(fn).catch(err => onErr && onErr(err));
        return () => listeners[table].delete(fn);
      }
    };
  }
  return { doc, collection };
}
async function checkOwner(){
  const { data:{ session } } = await S.sb.auth.getSession();
  S.session = session;
  // idioma elegido en la cuenta (vale en la web, la tele y el celular)
  // (cuentas de antes, sin idioma guardado: en español, como siempre)
  const lg = session ? (session.user?.user_metadata?.lang === 'en' ? 'en' : 'es') : null;
  if (lg && window.RVI18N && RVI18N.set(lg)){ location.reload(); return; }
  if (!session){ S.owner = false; relocalize(); return; }
  const { data, error } = await S.sb.rpc('is_admin');
  S.owner = !error && data === true;
  // usuario del equipo: entra al panel, pero solo al catálogo (los límites los hace cumplir la base)
  S.editor = false;
  if (!S.owner){ const r = await S.sb.rpc('is_editor'); S.editor = !r.error && r.data === true; if (S.editor){ S.owner = true; S.adminTab = 'catalogo'; } }
  document.body.classList.toggle('rv-editor', S.editor);
  relocalize();
}
(async () => {
  const cfg = window.RV_CONFIG || {};
  if (!window.supabase || !cfg.supabaseUrl || !cfg.supabaseAnonKey || /TU_|xxxx/i.test(cfg.supabaseUrl + cfg.supabaseAnonKey)){ S.noDb = true; render(); return; }
  S.sb = window.supabase.createClient(cfg.supabaseUrl, cfg.supabaseAnonKey);
  const db = makeDb(S.sb);
  // Watch Party: el botón aparece solo si la base ya tiene las funciones (supabase/11-watch-party.sql)
  S.sb.rpc('wp_now').then(({ error }) => { S.wpOn = !error; if (S.wpOn && S.route === 'title') render(); }, () => {});
  loadTop10(); setInterval(loadTop10, 60000);
  const authReady = (async () => { await checkOwner(); pfRestore(); await loadMyList(); await loadProgress(); S.authReady = true; render(); appPopSoon(); avLoad(); })();
  // Supabase pide no llamar a otras funciones suyas dentro de este aviso: se difiere con setTimeout.
  S.sb.auth.onAuthStateChange((evt) => {
    if (evt === 'TOKEN_REFRESHED' || evt === 'INITIAL_SESSION') return;
    setTimeout(async () => {
      const had = !!S.session, was = S.owner; await checkOwner();
      if (had !== !!S.session){ pfRestore(); await loadMyList(); await loadProgress(); render(); appPopSoon(); S.pr = null; S._prAsk = false; avLoad(); }
      else if (was !== S.owner || S.route === 'admin') render();
    }, 0);
  });
  S.db = db;
  db.collection('titles').onSnapshot(snap => {
    RAW.titles = snap.docs.map(d => ({ ...d.data(), id:d.id })); S.titles = LC(RAW.titles);
    S.loaded.t = true; saveCache();
    if (S.route==='admin' && S.owner){ if (!S.editing) rerenderPanel(); else { const side = document.querySelector('.side'); if (side) side.querySelector('[data-tab="catalogo"] span').textContent = S.titles.length; } }
    else { const y = window.scrollY; render(); if (S.route==='title') window.scrollTo(0,y); }
  }, err => { console.error(err); S.loaded.t = true; render(); });
  db.doc('site/rows').onSnapshot(snap => {
    const rows = snap.exists ? (snap.data().rows || []) : [];
    if (S.route === 'admin' && S.adminTab === 'filas' && document.activeElement?.closest?.('.frow-ed')) return; // don't clobber typing
    RAW.frows = rows; S.frows = LC(rows); saveCache();
    if (S.route === 'admin'){ if (S.owner && S.adminTab === 'filas') rerenderPanel(); }
    else if (S.route === 'home' && S.loaded.t){ const y = window.scrollY; render(); window.scrollTo(0, y); }
  }, () => {});
  db.doc('site/live').onSnapshot(snap => {
    const first = !RAW.live; RAW.live = snap.exists ? snap.data() : { ads: [], channels: [] }; S.live = LC(RAW.live);
    // los banners de canales aparecen cuando llegan los canales
    if (S.route === 'en-vivo' && !liveRoot) lvxRefresh();
    if (first && S.route === 'home' && S.loaded.t && lvWebChannels().length){ const y = window.scrollY; render(); window.scrollTo(0, y); }
    if (S.route === 'admin' && S.owner && S.adminTab === 'banners' && first) rerenderPanel();
    // con un canal abierto en el editor no se toca nada (se trabaja sobre el borrador hasta "Guardar")
    if (S.route === 'admin' && S.owner && S.adminTab === 'canales' && !S.lvEd) rerenderPanel();
  }, () => {});
  db.doc('site/collections').onSnapshot(snap => {
    const list = snap.exists ? (snap.data().list || []) : [];
    if (S.route === 'admin' && S.adminTab === 'colecciones' && (document.activeElement?.closest?.('.coll-ed') || document.body.classList.contains('sorting'))) return;
    RAW.colls = list; S.colls = LC(list); saveCache();
    if (S.route === 'admin'){ if (S.owner && S.adminTab === 'colecciones') rerenderPanel(); }
    else if ((S.route === 'home' || S.route === 'coleccion') && S.loaded.t){ const y = window.scrollY; render(); window.scrollTo(0, y); }
  }, () => {});
  db.doc('site/config').onSnapshot(snap => {
    const wasShut = !!S.site.closed;
    RAW.site = snap.exists ? { ...snap.data() } : {}; S.site = LC(RAW.site); S.siteLoaded = true;
    saveCache(); renderBrand();
    if (wasShut !== !!S.site.closed && S.route !== 'admin'){ render(); return; }
    const f = app.querySelector('footer'); if (f){ f.outerHTML = renderFooter(); const nf = app.querySelector('footer'); if (nf) hydrate(nf); }
    if (S.route==='admin' && S.owner && S.adminTab==='sitio') rerenderPanel();
    if (S.route==='home' && S.loaded.t && JSON.stringify(S.site.homeOrder || null) !== S._ho){ S._ho = JSON.stringify(S.site.homeOrder || null); const y = scrollY; render(); scrollTo(0, y); }
  }, () => {});
  db.collection('banners').onSnapshot(snap => {
    RAW.banners = snap.docs.map(d => ({ ...d.data(), id:d.id })); S.banners = LC(RAW.banners);
    S.loaded.b = true; saveCache();
    if (S.route==='admin' && S.owner){ if (S.adminTab==='banners') rerenderPanel(); }
    else if (S.loaded.t) render();
  }, () => {});
  render();
})();

/* ---------- usuarios del equipo (Admin → Sitio) ---------- */
async function equipoCargar(){
  const panel = document.getElementById('panel'); if (!panel || !S.owner || S.editor || S.adminTab !== 'sitio') return;
  let box = document.getElementById('equipo');
  if (!box){
    box = document.createElement('div'); box.id = 'equipo'; box.style.cssText = 'margin-top:40px;max-width:520px';
    box.innerHTML = `<h3>Usuarios del equipo</h3><p>Pueden crear y editar contenido. No pueden borrar ni cambiar banners o el diseño.</p>
      <label class="field">Mail <input class="input" type="email" id="eq-mail" autocomplete="off"></label>
      <label class="field">Contraseña <input class="input" type="password" id="eq-pass" autocomplete="new-password"></label>
      <button class="btn btn-primary" id="eq-add">Crear usuario</button><div id="eq-list" style="margin-top:20px"></div>`;
    panel.appendChild(box);
    box.querySelector('#eq-add').onclick = equipoCrear;
  }
  const { data, error } = await S.sb.rpc('rv_editor_lista');
  const list = box.querySelector('#eq-list');
  if (error){ list.textContent = 'Falta correr supabase/14-equipo.sql en Supabase.'; return; }
  list.innerHTML = (data || []).map(u => `<div style="display:flex;gap:12px;align-items:center;justify-content:space-between;padding:8px 0"><span>${esc(u.email)}</span><button class="btn btn-line btn-sm" data-eq="${esc(u.user_id)}">Quitar acceso</button></div>`).join('');
  list.querySelectorAll('[data-eq]').forEach(b => b.onclick = async () => {
    b.disabled = true; const { error } = await S.sb.rpc('rv_editor_quitar', { p_id: b.dataset.eq });
    if (error) toast('No se pudo quitar el acceso', true); equipoCargar();
  });
}
async function equipoCrear(){
  const email = document.getElementById('eq-mail').value.trim(), password = document.getElementById('eq-pass').value, btn = document.getElementById('eq-add');
  if (!email || password.length < 8){ toast('Poné un mail y una contraseña de 8 caracteres o más', true); return; }
  btn.disabled = true;
  // cliente aparte: crear la cuenta no tiene que cerrar tu sesión
  const cfg = window.RV_CONFIG, alta = window.supabase.createClient(cfg.supabaseUrl, cfg.supabaseAnonKey, { auth: { persistSession: false, autoRefreshToken: false, storageKey: 'rv-alta' } });
  const r = await alta.auth.signUp({ email, password });
  const existia = !!r.error && /already/i.test(r.error.message);
  const e = r.error && !existia ? r.error : (await S.sb.rpc('rv_editor_add', { p_email: email })).error;
  btn.disabled = false;
  if (e){ toast('No se pudo crear: ' + e.message, true); return; }
  document.getElementById('eq-mail').value = document.getElementById('eq-pass').value = '';
  toast(existia ? 'Ese mail ya tenía cuenta: le di acceso, con la contraseña que ya usaba' : 'Usuario creado');
  equipoCargar();
}


// Crear usuario del equipo
document.addEventListener('click', async e => {
  const b = e.target.closest('[data-eq-crear]');
  if (!b || !S.owner || S.editor) return;
  e.preventDefault();
  const emailEl = document.getElementById('eq-mail');
  const passEl = document.getElementById('eq-pass');
  if (!emailEl || !passEl) { toast('No se encontraron los campos', true); return; }
  const email = emailEl.value.trim();
  const password = passEl.value;
  if (!email || password.length < 8) { toast('Poné un mail y una contraseña de 8 caracteres o más', true); return; }
  b.disabled = true;
  b.textContent = 'Creando…';
  try {
    const cfg = window.RV_CONFIG;
    if (!cfg || !window.supabase) throw new Error('Falta la configuración de Supabase');
    const alta = window.supabase.createClient(cfg.supabaseUrl, cfg.supabaseAnonKey, { auth: { persistSession: false, autoRefreshToken: false, storageKey: 'rv-alta' } });
    const r = await alta.auth.signUp({ email, password });
    const existia = !!r.error && /already/i.test(r.error.message || '');
    let err = r.error && !existia ? r.error : null;
    if (!err) {
      const rpc = await S.sb.rpc('rv_editor_add', { p_email: email });
      err = rpc.error;
    }
    if (err) throw err;
    emailEl.value = passEl.value = '';
    toast(existia ? 'Ese mail ya tenía cuenta: le di acceso, con la contraseña que ya usaba' : 'Usuario creado');
    equipoCargar();
  } catch (err) {
    console.error(err);
    toast('No se pudo crear: ' + (err.message || String(err)), true);
  } finally {
    b.disabled = false;
    b.textContent = 'Crear usuario';
  }
});

})();