(() => {
const S = { site:{}, db:null, user:null, owner:false, titles:[], banners:[], loaded:{t:false,b:false}, noDb:false,
  route:'home', q:'', genre:'', heroIdx:0, heroTimer:null,
  adminTab:'resumen', adminFilter:'', catalogFilter:'todo', catalogPicker:false, quick:false, qt:null, editing:null, editorTab:'info', dirty:false, openSeasons:new Set() };
const app = document.getElementById('app');
const overlayRoot = document.getElementById('overlayRoot');

/* ---------- utils ---------- */
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
/* ... the full file continues with the patched version that includes the equipo-section in renderSite ... */