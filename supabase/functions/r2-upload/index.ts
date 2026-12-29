// REALITY VAULT · Edge Function "r2-upload"
// Le da al panel (solo si es administrador) enlaces firmados y temporales para subir videos
// directo a Cloudflare R2, sin exponer las claves de R2 en la página.
//  - { ext, type }                          → un enlace para subir el archivo entero (archivos chicos)
//  - { action: "mpu-create", ext, type }     → arranca una subida por partes (archivos grandes)
//  - { action: "mpu-sign", key, uploadId, parts: [1,2,…] } → enlaces para subir esas partes
//  - { action: "mpu-complete", key, uploadId } → arma el archivo con las partes subidas
//  - { action: "mpu-abort", key, uploadId }  → cancela y borra las partes
// Secretos necesarios: R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY, R2_BUCKET, R2_PUBLIC_URL
import { createClient } from "jsr:@supabase/supabase-js@2";
import { AwsClient } from "npm:aws4fetch@1.0.20";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });
const xmlTag = (xml: string, tag: string) => [...xml.matchAll(new RegExp(`<${tag}>([\\s\\S]*?)</${tag}>`, "g"))].map((m) => m[1]);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  try {
    const sb = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_ANON_KEY")!, {
      global: { headers: { Authorization: req.headers.get("Authorization") ?? "" } },
      auth: { persistSession: false },
    });
    let { data: ok } = await sb.rpc("is_admin");
    if (ok !== true) ok = (await sb.rpc("is_editor")).data; // usuarios del equipo: también suben
    if (ok !== true) return json({ error: "solo el administrador puede subir" }, 403);

    const body = await req.json();
    const { action, ext, type } = body;
    const acc = Deno.env.get("R2_ACCOUNT_ID")!, bucket = Deno.env.get("R2_BUCKET")!;
    const pub = Deno.env.get("R2_PUBLIC_URL")!.replace(/\/+$/, "");
    const r2 = new AwsClient({
      accessKeyId: Deno.env.get("R2_ACCESS_KEY_ID")!,
      secretAccessKey: Deno.env.get("R2_SECRET_ACCESS_KEY")!,
      service: "s3", region: "auto",
    });
    const base = `https://${acc}.r2.cloudflarestorage.com/${bucket}/`;
    const newKey = () => {
      const e = String(ext || "mp4").toLowerCase().replace(/[^a-z0-9]/g, "").slice(0, 5) || "mp4";
      return `banners/${Date.now().toString(36)}${crypto.randomUUID().slice(0, 8)}.${e}`;
    };
    // solo se puede tocar lo que subió el panel
    const key = String(body.key || ""), uploadId = String(body.uploadId || "");
    const keyOk = /^banners\/[a-z0-9]+\.[a-z0-9]{1,5}$/.test(key) && uploadId.length > 0;

    if (!action) {
      const k = newKey();
      const u = new URL(base + k);
      u.searchParams.set("X-Amz-Expires", "3600");
      const signed = await r2.sign(new Request(u, { method: "PUT", headers: { "Content-Type": type || "video/mp4" } }), { aws: { signQuery: true } });
      return json({ uploadUrl: signed.url, publicUrl: `${pub}/${k}` });
    }

    if (action === "mpu-create") {
      const k = newKey();
      const r = await r2.fetch(base + k + "?uploads", { method: "POST", headers: { "Content-Type": type || "video/mp4" } });
      const txt = await r.text();
      const id = xmlTag(txt, "UploadId")[0];
      if (!r.ok || !id) return json({ error: "R2 no aceptó la subida por partes: " + txt.slice(0, 200) }, 502);
      return json({ key: k, uploadId: id, publicUrl: `${pub}/${k}` });
    }

    if (!keyOk) return json({ error: "subida inválida" }, 400);

    if (action === "mpu-sign") {
      const parts: number[] = (Array.isArray(body.parts) ? body.parts : []).map(Number).filter((n: number) => n >= 1 && n <= 10000).slice(0, 100);
      const urls: Record<number, string> = {};
      for (const n of parts) {
        const u = new URL(base + key);
        u.searchParams.set("partNumber", String(n));
        u.searchParams.set("uploadId", uploadId);
        u.searchParams.set("X-Amz-Expires", "21600");
        urls[n] = (await r2.sign(new Request(u, { method: "PUT" }), { aws: { signQuery: true } })).url;
      }
      return json({ urls });
    }

    if (action === "mpu-complete") {
      // las ETag se leen acá (así el navegador no necesita permisos extra de CORS)
      const parts: [number, string][] = [];
      let marker = "";
      for (let page = 0; page < 20; page++) {
        const r = await r2.fetch(`${base}${key}?uploadId=${encodeURIComponent(uploadId)}&max-parts=1000${marker ? "&part-number-marker=" + marker : ""}`);
        const txt = await r.text();
        if (!r.ok) return json({ error: "No se pudieron leer las partes: " + txt.slice(0, 200) }, 502);
        for (const p of xmlTag(txt, "Part")) parts.push([+xmlTag(p, "PartNumber")[0], xmlTag(p, "ETag")[0]]);
        if (xmlTag(txt, "IsTruncated")[0] !== "true") break;
        marker = xmlTag(txt, "NextPartNumberMarker")[0] || "";
      }
      parts.sort((a, b) => a[0] - b[0]);
      if (body.count && parts.length !== Number(body.count)) return json({ error: `Faltan partes (${parts.length} de ${body.count})` }, 409);
      const xml = `<CompleteMultipartUpload>${parts.map(([n, e]) => `<Part><PartNumber>${n}</PartNumber><ETag>${e}</ETag></Part>`).join("")}</CompleteMultipartUpload>`;
      const r = await r2.fetch(`${base}${key}?uploadId=${encodeURIComponent(uploadId)}`, { method: "POST", body: xml, headers: { "Content-Type": "application/xml" } });
      const txt = await r.text();
      if (!r.ok || /<Error>/.test(txt)) return json({ error: "No se pudo terminar la subida: " + txt.slice(0, 200) }, 502);
      return json({ publicUrl: `${pub}/${key}` });
    }

    if (action === "mpu-abort") {
      await r2.fetch(`${base}${key}?uploadId=${encodeURIComponent(uploadId)}`, { method: "DELETE" });
      return json({ ok: true });
    }
    return json({ error: "acción desconocida" }, 400);
  } catch (err) {
    return json({ error: String(err) }, 500);
  }
});
