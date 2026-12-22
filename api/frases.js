// Busca una frase adentro de los subtítulos del catálogo publicado.
// GET /api/frases?q=walmart&lang=es  →  { n, scenes: [{ t, s, e, at, line }] }
// Lee el catálogo con la clave pública (igual que la página) y no devuelve ningún enlace a archivos.
const SB_URL = 'https://iyfcbxehgahfoncqlxbt.supabase.co';
const SB_KEY = 'eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6Iml5ZmNieGVoZ2FoZm9uY3FseGJ0Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTU3NTg1NzQsImV4cCI6MjExMTMzNDU3NH0.HtopbseHK6SoeZNg6d7_5wlek7AC6DTU7gCMIPU6jdw';
const CUES = new Map();            // enlace → [[segundo, texto, texto normalizado], …]
let CAT = { at: 0, list: [] };
const norm = s => String(s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^a-z0-9ñ\s]/g, ' ').replace(/\s+/g, ' ').trim();
const today = () => new Date().toLocaleDateString('en-CA', { timeZone: 'America/Argentina/Buenos_Aires' });

async function catalog(){
  if (Date.now() - CAT.at < 6e5) return CAT.list;
  const sel = 'id,type:data->>type,status:data->>status,availability:data->>availability,releaseAt:data->>releaseAt,url:data->>url,subs:data->>subs,subsEn:data->>subsEn,seasons:data->seasons';
  const r = await fetch(`${SB_URL}/rest/v1/titles?select=${encodeURIComponent(sel)}`, { headers: { apikey: SB_KEY, Authorization: 'Bearer ' + SB_KEY } });
  if (!r.ok) throw new Error('catálogo ' + r.status);
  const out = [];
  for (const t of await r.json()){
    if (t.status === 'borrador') continue;
    if (t.availability === 'proximamente' && !(t.releaseAt && t.releaseAt <= today())) continue;
    if (t.type !== 'serie'){ if (t.url && (t.subs || t.subsEn)) out.push({ t: t.id, s: null, e: null, es: t.subs, en: t.subsEn }); continue; }
    for (const s of t.seasons || []){
      if (s.availability === 'proximamente') continue;
      for (const e of s.episodes || []) if (e.url && e.availability !== 'proximamente' && (e.subs || e.subsEn)) out.push({ t: t.id, s: +s.number, e: +e.number, es: e.subs, en: e.subsEn });
    }
  }
  out.sort((a, b) => a.t < b.t ? -1 : a.t > b.t ? 1 : (a.s - b.s) || (a.e - b.e));
  CAT = { at: Date.now(), list: out };
  return out;
}
async function cues(url){
  if (CUES.has(url)) return CUES.get(url);
  const r = await fetch(url, { signal: AbortSignal.timeout(6000) });
  if (r.status === 404){ CUES.set(url, []); return []; }
  if (!r.ok) throw new Error('subtítulo ' + r.status);
  const buf = Buffer.from(await r.arrayBuffer());
  let txt = buf.length > 3e6 ? '' : buf.toString('utf8');
  if (txt.includes('\uFFFD')) txt = new TextDecoder('windows-1252').decode(buf);
  const out = [];
  for (const block of txt.replace(/\r\n?/g, '\n').split(/\n\s*\n/)){
    const m = /(?:(\d{1,3}):)?(\d{1,2}):(\d{2})[.,]\d{1,3}\s*-->[^\n]*\n([\s\S]+)/.exec(block); if (!m) continue;
    const line = m[4].replace(/<[^>]+>|\{\\[^}]*\}/g, '').replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/\s+/g, ' ').trim();
    if (line) out.push([(+(m[1] || 0)) * 3600 + +m[2] * 60 + +m[3], line, norm(line)]);
  }
  CUES.set(url, out);
  return out;
}
module.exports = async (req, res) => {
  try {
    const u = new URL(req.url, 'http://x'), q = norm(u.searchParams.get('q')).slice(0, 80), en = u.searchParams.get('lang') === 'en';
    if (q.replace(/ /g, '').length < 3) return res.status(200).json({ n: 0, scenes: [] });
    const tight = q.replace(/ /g, ''), loose = tight.length >= 6;
    const hit = n => (' ' + n).includes(' ' + q) || (loose && n.replace(/ /g, '').includes(tight));
    const list = (await catalog()).map(x => ({ ...x, url: (en ? x.en || x.es : x.es || x.en) || '' })).filter(x => /^https:\/\//.test(x.url));
    const found = new Array(list.length); let miss = 0, i = 0; const end = Date.now() + 8000;
    await Promise.all(Array.from({ length: 16 }, async () => {
      while (i < list.length){
        const k = i++, x = list[k];
        if (!CUES.has(x.url) && Date.now() > end){ miss++; continue; }
        let c; try { c = await cues(x.url); } catch (_) { miss++; continue; }
        const out = []; let last = -99;
        for (let j = 0; j < c.length; j++){
          let line = null;
          if (hit(c[j][2])) line = c[j][1];
          else if (c[j + 1] && !hit(c[j + 1][2]) && c[j + 1][0] - c[j][0] < 8 && q.includes(' ') && hit(c[j][2] + ' ' + c[j + 1][2])) line = c[j][1] + ' ' + c[j + 1][1];
          if (line == null) continue;
          if (c[j][0] - last > 20) out.push({ t: x.t, s: x.s, e: x.e, at: c[j][0], line });   // lo que se repite enseguida es la misma escena
          last = c[j][0];
        }
        found[k] = out;
      }
    }));
    const all = found.filter(Boolean).flat();
    res.setHeader('Cache-Control', miss ? 'no-store' : 'public, s-maxage=1800, stale-while-revalidate=86400');
    res.status(200).json({ n: all.length, scenes: all.slice(0, 40), ...(miss ? { partial: true } : {}) });
  } catch (err) { res.setHeader('Cache-Control', 'no-store'); res.status(500).json({ error: String(err.message || err) }); }
};
