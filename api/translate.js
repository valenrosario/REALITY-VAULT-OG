// Traduce textos del español al inglés para el panel (botón "Traducir al inglés").
// POST /api/translate  { texts: ["…", "…"] }  con la sesión del admin  →  { texts: ["…", "…"] }
// Solo lo usa la cuenta administradora (se comprueba con la función is_admin de Supabase).
const SB_URL = 'https://iyfcbxehgahfoncqlxbt.supabase.co';
const SB_KEY = 'eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6Iml5ZmNieGVoZ2FoZm9uY3FseGJ0Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTU3NTg1NzQsImV4cCI6MjExMTMzNDU3NH0.HtopbseHK6SoeZNg6d7_5wlek7AC6DTU7gCMIPU6jdw';
async function isAdmin(auth){
  if (!/^Bearer\s+\S+/.test(auth || '')) return false;
  const r = await fetch(SB_URL + '/rest/v1/rpc/is_admin', { method: 'POST', headers: { apikey: SB_KEY, Authorization: auth, 'Content-Type': 'application/json' }, body: '{}' });
  if (r.ok && (await r.text()).trim() === 'true') return true;
  // usuarios del equipo: también traducen lo que cargan
  const e = await fetch(SB_URL + '/rest/v1/rpc/is_editor', { method: 'POST', headers: { apikey: SB_KEY, Authorization: auth, 'Content-Type': 'application/json' }, body: '{}' });
  return e.ok && (await e.text()).trim() === 'true';
}
async function gtx(lines){
  const body = new URLSearchParams({ q: lines.join('\n') });
  const r = await fetch('https://translate.googleapis.com/translate_a/single?client=gtx&sl=es&tl=en&dt=t', { method: 'POST', body, headers: { 'User-Agent': 'Mozilla/5.0', 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' } });
  if (!r.ok) throw new Error('El traductor respondió ' + r.status);
  const j = await r.json();
  return (j[0] || []).map(x => x[0] || '').join('').split('\n');
}
module.exports = async (req, res) => {
  try {
    if (req.method !== 'POST') return res.status(405).json({ error: 'Usá POST.' });
    if (!(await isAdmin(req.headers.authorization))) return res.status(401).json({ error: 'Solo la cuenta administradora puede traducir.' });
    const body = typeof req.body === 'string' ? JSON.parse(req.body || '{}') : (req.body || {});
    const texts = Array.isArray(body.texts) ? body.texts.slice(0, 400).map(t => String(t || '')) : [];
    const out = new Array(texts.length).fill('');
    // de a tandas: cada texto en su línea (los saltos de línea internos se marcan y se recuperan)
    let batch = [], idx = [], size = 0;
    const flush = async () => {
      if (!batch.length) return;
      let got = await gtx(batch.map(t => t.replace(/\n/g, ' ⏎ ')));
      if (got.length !== batch.length) got = await Promise.all(batch.map(async t => (await gtx([t.replace(/\n/g, ' ⏎ ')])).join(' ')));
      got.forEach((t, i) => { out[idx[i]] = t.trim().replace(/\s*⏎\s*/g, '\n'); });
      batch = []; idx = []; size = 0;
    };
    for (let i = 0; i < texts.length; i++){
      const t = texts[i].trim(); if (!t) continue;
      if (size + t.length > 3500) await flush();
      batch.push(t); idx.push(i); size += t.length + 1;
    }
    await flush();
    res.status(200).json({ texts: out });
  } catch (err) { res.status(500).json({ error: 'No se pudo traducir: ' + (err.message || err) }); }
};
