// Lee una serie o una película de Apple TV (tv.apple.com). De una serie devuelve sus temporadas con la
// miniatura, el nombre y la descripción de cada capítulo; de una película, su título y su descripción.
// Se usa desde el admin: GET /api/appletv?url=<enlace>[&lang=en]  (lang=en: los textos en inglés, de la tienda de EE.UU.)
// También busca y trae fichas completas para el importador del admin:
//   GET /api/appletv?q=<nombre>&type=show|movie   → resultados (tiendas de EE.UU. y Argentina, en español)
//   GET /api/appletv?id=<umc.cmc…>&type=show|movie → ficha: textos en español e inglés, reparto, imágenes y temporadas
// Solo habla con tv.apple.com (no sigue otros dominios).
const UA = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15';
const FALLBACK = { utscf: 'OjAAAAEAAAAAAAMAEAAAACMAKwAtADgA', caller: 'web', v: '101', pfm: 'web' };
const SF = { us:143441, ar:143505, mx:143468, es:143454, br:143503, cl:143483, co:143501, pe:143507, uy:143514, gb:143444, ca:143455, de:143443, fr:143442, it:143450 };
const ID = /umc\.cmc\.[a-z0-9]+/i;

function showIdFrom(raw){
  let u; try { u = new URL(raw); } catch(_){ return null; }
  if (u.hostname !== 'tv.apple.com') return null;
  const q = u.searchParams.get('showId');
  if (q && ID.test(q)) return { id: q.match(ID)[0], store: (u.pathname.split('/')[1] || 'us').toLowerCase() };
  const parts = u.pathname.split('/').filter(Boolean);           // [us, show, nombre, umc.cmc.xxx]
  if (parts[1] === 'show' && ID.test(parts[parts.length - 1])) return { id: parts[parts.length - 1].match(ID)[0], store: parts[0].toLowerCase() };
  if (parts[1] === 'movie' && ID.test(parts[parts.length - 1])) return { id: parts[parts.length - 1].match(ID)[0], store: parts[0].toLowerCase(), movie: true };
  return null;
}
const art = e => {
  const i = e.images || {};
  const raw = i.posterArt?.url || (i.contentImage?.url || '').replace(/KF\.[A-Za-z0-9]+\./, '.');
  return raw ? raw.replace('{w}', '1280').replace('{h}', '720').replace('{f}', 'jpg').replace(/\?.*$/, '') : '';
};
/* ---------- buscador y ficha completa ---------- */
// Con pfm=appletv responde como a la app de la tele: todo el catálogo (con pfm=web solo salen las producciones de Apple).
const US = ['143441', 'es-MX'], AR = ['143505', 'es-MX'], EN = ['143441', 'en-US'];
let conf = null, confAt = 0;
async function config(){
  if (conf && Date.now() - confAt < 36e5) return conf;
  const r = await fetch('https://tv.apple.com/us', { headers: { 'User-Agent': UA } });
  const c = ((r.ok ? await r.text() : '').match(/"Default":\{"utscf":"[^}]*\}/) || [''])[0], g = k => (c.match(new RegExp('"' + k + '":"([^"]*)"')) || [])[1];
  if (!g('utscf')) throw new Error('Apple TV cambió algo y no se pudo conectar.');
  confAt = Date.now(); return conf = { utscf: g('utscf'), utsk: g('utsk') || '', v: g('v') || FALLBACK.v };
}
async function uts(path, [sf, locale], extra){
  const r = await fetch(`https://tv.apple.com/api/uts/v3/${path}?` + new URLSearchParams({ sf, locale, caller: 'web', pfm: 'appletv', ...await config(), ...extra }), { headers: { 'User-Agent': UA, Referer: 'https://tv.apple.com/' } });
  if (r.status === 404) return null;
  if (!r.ok){ conf = null; throw new Error('Apple TV no respondió (' + r.status + '). Probá de nuevo en un rato.'); }
  return (await r.json()).data || null;
}
const clean = t => String(t || '').replace(/[\u200e\u200f]/g, '').trim();
const yearOf = c => c && c.releaseDate ? String(new Date(c.releaseDate).getUTCFullYear()) : '';
// enlace de la imagen a la medida pedida, sin agrandarla
const pic = (im, w, f) => { if (!im || !im.url) return ''; const k = Math.min(w, im.width || w); return im.url.replace('{w}', k).replace('{h}', Math.round(k * (im.height || w) / (im.width || w))).replace('{f}', f || 'jpg'); };
const found = (d, type) => ((d && d.canvas && d.canvas.shelves) || []).flatMap(s => s.items || []).filter(i => i.type === type && ID.test(i.id || ''));
async function search(q, type){
  const T = type === 'movie' ? 'Movie' : 'Show', [us, ar] = await Promise.all([US, AR].map(s => uts('search', s, { searchTerm: q }).catch(e => e)));
  if (us instanceof Error && ar instanceof Error) throw us;
  const m = new Map(); for (const d of [us, ar]) if (!(d instanceof Error)) for (const i of found(d, T)) if (!m.has(i.id)) m.set(i.id, { id: i.id, title: clean(i.title), year: yearOf(i), poster: pic((i.images || {}).shelfItemImage, 400) });
  return [...m.values()].slice(0, 24);
}
async function episodes(id, store){
  const out = []; for (let n = 0; n < 6; n++){ const d = await uts(`shows/${id}/episodes`, store, { nextToken: `${out.length}:300` }), e = (d && d.episodes) || []; out.push(...e); if (e.length < 300) break; }
  return out;
}
async function detail(id, type){
  const movie = type === 'movie', base = (movie ? 'movies/' : 'shows/') + id;
  const all = await Promise.all([AR, US, EN].map(s => uts(base, s).catch(e => e)));
  if (all.every(d => d instanceof Error)) throw all[0];
  const [ar, us, en] = all.map(d => d instanceof Error || !d || !d.content ? null : d), main = ar || us || en;
  if (!main) return null;
  const c = main.content, e = (en || main).content, of = k => [ar, us, en].map(d => d && d.content[k]).find(x => Array.isArray(x) ? x.length : x);
  // el fondo limpio en 16:9 solo viene en los resultados de búsqueda
  const hits = await Promise.all([US, AR].map(s => uts('search', s, { searchTerm: clean((s === US ? e : c).title) }).then(d => found(d, c.type).find(i => i.id === id)).catch(() => null)));
  const uniq = (list, w, f) => { const seen = new Set(); return list.filter(i => i && i.url && !seen.has(i.url) && seen.add(i.url)).map(i => ({ url: pic(i, w, f), mini: pic(i, 360, f) })); };
  const img = k => [ar, us, en].map(d => d && (d.content.images || {})[k]);
  const shelf = d => ((d && d.canvas && d.canvas.shelves) || []).flatMap(s => s.items || []).filter(i => i.type === 'Person');
  const people = [ar, us, en].map(shelf).find(x => x.length) || [], isDir = p => /direc|creador|creator/i.test(p.roleTitle || '');
  const cast = people.filter(p => p.characterName || !/direc|produc|gui[oó]n|writ|escrit|m[uú]sic|composi|creador|creator|cinemat|fotograf|edit/i.test(p.roleTitle || '')).filter((p, i, l) => l.findIndex(o => clean(o.title) === clean(p.title)) === i).slice(0, 20).map(p => ({ name: clean(p.title), role: clean(p.characterName).replace(/^(self|(él|ella) mism[oa]|rol propio)$/i, ''), photo: pic((p.images || {}).shelfItemImage, 400) }));
  const roles = of('rolesSummary') || {}; if (!cast.length) cast.push(...(roles.cast || []).map(n => ({ name: clean(n), role: '', photo: '' })));
  const hero = t => { t = clean(t); return t.length <= 110 ? t : ''; };
  const out = { id, type: movie ? 'movie' : 'show', title: clean(c.title), title_en: clean(e.title), description: clean(of('description')).replace(/^\((subtitulad[ao]|doblad[ao])\)\s*/i, ''), description_en: en ? clean(e.description) : '',
    tagline: hero(c.heroDescription), tagline_en: en ? hero(e.heroDescription) : '', year: yearOf(c) || yearOf(e), rating: clean((of('rating') || {}).displayName).replace(/^SAM\s*/i, ''),
    genres: (of('genres') || []).map(g => g.name), duration: movie && c.duration ? Math.round(c.duration / 60) : 0,
    director: (roles.directors || people.filter(isDir).map(p => clean(p.title))).join(', '), cast,
    images: { poster: uniq(img('posterArt'), 1200), logo: uniq(img('contentLogo'), 1400, 'png'), backdrop: uniq([...hits.map(h => h && (h.images || {}).shelfImageBackground), ...img('contentImage')], 2560), wide: uniq(img('contentImage16X9'), 1280) }, seasons: [] };
  if (!movie){
    const [es, eng] = await Promise.all([episodes(id, ar ? AR : us ? US : EN).then(async l => l.length || !ar || !us ? l : episodes(id, US)), en ? episodes(id, EN).catch(() => []) : []]);
    const key = x => (x.seasonNumber ?? 1) + ':' + x.episodeNumber, byEn = new Map(eng.map(x => [key(x), x])), by = new Map(), have = new Set();
    for (const x of [...es, ...eng]){                      // si una tienda tiene menos capítulos, se completa con la de EE.UU.
      if (have.has(key(x)) || x.episodeNumber == null) continue; have.add(key(x));
      const n = x.seasonNumber ?? 1, y = byEn.get(key(x)) || {}; if (!by.has(n)) by.set(n, []);
      by.get(n).push({ number: x.episodeNumber, title: clean(x.title), description: clean(x.description), title_en: clean(y.title), description_en: clean(y.description), duration: x.duration ? Math.round(x.duration / 60) + ' min' : '', thumb: art(x) || art(y) });
    }
    out.seasons = [...by.entries()].sort((a, b) => a[0] - b[0]).map(([number, l]) => ({ number, episodes: l.sort((a, b) => a.number - b.number) }));
  }
  return out;
}
module.exports = async (req, res) => {
  res.setHeader('Cache-Control', 's-maxage=600, stale-while-revalidate=3600');
  try {
    const qp = k => String((req.query && req.query[k]) || new URL(req.url, 'http://x').searchParams.get(k) || '').trim();
    const type = qp('type') === 'movie' ? 'movie' : 'show';
    if (qp('q')) return res.status(200).json({ results: await search(qp('q').slice(0, 120), type) });
    if (qp('id')){
      if (!/^umc\.cmc\.[a-z0-9]+$/i.test(qp('id'))) return res.status(400).json({ error: 'Ese enlace no es de una serie ni de una película de Apple TV.' });
      const d = await detail(qp('id'), type);
      return d ? res.status(200).json(d) : res.status(404).json({ error: 'Ese título no está en Apple TV.' });
    }
    const raw = String((req.query && req.query.url) || new URL(req.url, 'http://x').searchParams.get('url') || '').trim();
    const s = showIdFrom(raw);
    if (!s) return res.status(400).json({ error: 'Pegá el enlace de la serie o la película en Apple TV (tv.apple.com/…/show/… o …/movie/…).' });
    const en = String((req.query && req.query.lang) || new URL(req.url, 'http://x').searchParams.get('lang') || '') === 'en';
    if (en) s.store = 'us';
    // La página trae los parámetros vigentes de la API (cambian cada tanto) y la descripción general.
    const page = await fetch(`https://tv.apple.com/${s.store}/${s.movie ? 'movie' : 'show'}/x/${s.id}`, { headers: { 'User-Agent': UA, 'Accept-Language': en ? 'en-US,en;q=0.9' : 'es-AR,es;q=0.9,en;q=0.8' } });
    const html = page.ok ? await page.text() : '';
    const meta = k => { const m = html.match(new RegExp('<meta[^>]+(?:name|property)="' + k + '"[^>]+content="([^"]*)"', 'i')) || html.match(new RegExp('<meta[^>]+content="([^"]*)"[^>]+(?:name|property)="' + k + '"', 'i')); return m ? m[1].replace(/&quot;/g, '"').replace(/&#39;|&apos;/g, "'").replace(/&amp;/g, '&').trim() : ''; };
    const cleanTitle = t => t.replace(/[\u200e\u200f]/g, '').replace(/^(Watch|Ver)\s+/i, '').replace(/\s+(on Apple TV|en Apple TV).*$/i, '').replace(/\s*[-–—]\s*(Apple TV|Show|Serie|Series|Movie|Película).*$/i, '').trim();
    const pageTitle = cleanTitle(meta('og:title') || (html.match(/<title>([^<]*)<\/title>/) || [])[1] || '');
    const pageDesc = meta('og:description') || meta('description');
    if (s.movie){
      if (!pageTitle && !pageDesc) return res.status(502).json({ error: 'No pude leer la película en Apple TV. Probá de nuevo en un rato.' });
      return res.status(200).json({ movie: s.id, title: pageTitle, description: pageDesc, seasons: [] });
    }
    const cfg = (html.match(/"Default":\{"utscf":"[^}]*\}/) || [''])[0];
    const g = k => (cfg.match(new RegExp('"' + k + '":"([^"]*)"')) || [])[1];
    const p = new URLSearchParams({ sf: g('sf') || String(SF[s.store] || 143441), locale: g('locale') || 'en-US', caller: g('caller') || FALLBACK.caller,
      utscf: g('utscf') || FALLBACK.utscf, v: g('v') || FALLBACK.v, pfm: g('pfm') || FALLBACK.pfm, nextToken: '0:300' });
    if (g('utsk')) p.set('utsk', g('utsk'));
    const r = await fetch(`https://tv.apple.com/api/uts/v3/shows/${s.id}/episodes?${p}`, { headers: { 'User-Agent': UA, Referer: 'https://tv.apple.com/' } });
    if (!r.ok) return res.status(502).json({ error: 'Apple TV no respondió (' + r.status + '). Probá de nuevo en un rato.' });
    const d = (await r.json()).data || {};
    const eps = d.episodes || [];
    if (!eps.length) return res.status(404).json({ error: 'No encontré capítulos en esa serie.' });
    const by = new Map();
    for (const e of eps){
      const n = e.seasonNumber ?? 1;
      if (!by.has(n)) by.set(n, []);
      by.get(n).push({ number: e.episodeNumber, title: e.title || '', description: e.description || '', duration: e.duration ? Math.round(e.duration / 60) + ' min' : '', thumb: art(e) });
    }
    const seasons = [...by.entries()].sort((a, b) => a[0] - b[0]).map(([number, episodes]) => ({ number, episodes: episodes.sort((a, b) => a.number - b.number) }));
    res.status(200).json({ show: s.id, title: pageTitle, description: pageDesc, seasons });
  } catch (err) { res.status(500).json({ error: 'No se pudo leer Apple TV: ' + (err.message || err) }); }
};
