package com.realityvault.mobile

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Vidrio líquido de verdad (como el de iOS): no es un fondo borroso con borde, es una lente.
 *  - Lo que pasa por detrás se ve a través del vidrio, apenas desenfocado, y en el borde se CURVA
 *    (refracción), como en el canto redondeado de un vidrio grueso, con una pizca de separación de
 *    colores (rojo/azul) justo en el filo.
 *  - El filo tiene un brillo que depende de hacia dónde mira (más fuerte arriba a la izquierda, un
 *    reflejo más suave en el lado opuesto).
 *  - La pestaña elegida es una segunda lente, más clara, que se desliza por encima.
 * Todo eso lo dibuja la placa de video con un shader (AGSL), así que necesita Android 13 o más nuevo;
 * en equipos más viejos la barra usa el vidrio esmerilado de antes.
 */
val GLASS_OK by lazy { Build.VERSION.SDK_INT >= 33 && (glassTest != null || runCatching { RuntimeShader(GLASS_SRC) }.isSuccess) }

/** La "foto en vivo" de lo que hay en pantalla, que el vidrio usa como fondo. */
class GlassBackdrop(val layer: GraphicsLayer) { var origin by mutableStateOf(Offset.Zero) }

@Composable
fun rememberGlassBackdrop(): GlassBackdrop { val l = rememberGraphicsLayer(); return remember(l) { GlassBackdrop(l) } }

/** Va en el contenido que tiene que verse a través del vidrio: lo graba (y lo dibuja normal). */
fun Modifier.glassSource(b: GlassBackdrop): Modifier = if (glassTest != null) this else this
    .onGloballyPositioned { b.origin = it.positionInRoot() }
    .drawWithContent {
        b.layer.record { this@drawWithContent.drawContent() }
        drawLayer(b.layer)
    }

/** Solo para dibujar el vidrio en las pruebas de la compu, que no tienen placa de video. */
internal var glassTest: ((android.graphics.Canvas, Map<String, FloatArray>, Offset, androidx.compose.ui.geometry.Size, Float) -> Unit)? = null
internal const val GLASS_SRC = """
uniform shader content;
uniform float4 bar;       // izquierda, arriba, derecha, abajo del vidrio (px)
uniform float radius;
uniform float4 thumb;     // la lente de la pestaña elegida
uniform float thumbRad;
uniform float thumbA;
uniform float press;      // 0 = quieta, 1 = apretada: la lente se infla y sobresale de la barra como una gota
uniform float dp;

float sdRR(float2 p, float4 r, float rad) {
    float2 c = (r.xy + r.zw) * 0.5; float2 h = (r.zw - r.xy) * 0.5;
    float2 q = abs(p - c) - h + rad;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rad;
}
// la barra y la lente se funden con un cuello suave, como dos gotas que se tocan
float forma(float2 p) {
    float a = sdRR(p, bar, radius);
    if (press <= 0.001) { return a; }
    float b = sdRR(p, thumb, thumbRad); float k = 16.0 * dp * press;
    float h = max(k - abs(a - b), 0.0) / k;
    return min(a, b) - h * h * k * 0.25;
}
float2 dir(float2 g) { return g / max(length(g), 0.0001); }
// perfil del canto redondeado: casi nada adentro, se dispara justo en el filo
float canto(float depth, float band) { float t = clamp(1.0 - depth / band, 0.0, 1.0); return 1.0 - sqrt(max(1.0 - t * t, 0.0)); }
float luz(float3 c) { return dot(c, float3(0.299, 0.587, 0.114)); }

half4 main(float2 xy) {
    float d = forma(xy);
    float aa = clamp(0.5 - d, 0.0, 1.0);
    // sombra: una pegada al vidrio y otra ancha y suave
    float ds = forma(xy - float2(0.0, 6.0 * dp));
    float sh = (0.20 * exp(-max(ds, 0.0) / (3.0 * dp)) + 0.20 * exp(-max(ds, 0.0) / (11.0 * dp))) * (1.0 - aa);
    if (aa <= 0.0) { return half4(0.0, 0.0, 0.0, half(sh)); }

    float2 n = dir(float2(forma(xy + float2(1.0, 0.0)) - forma(xy - float2(1.0, 0.0)), forma(xy + float2(0.0, 1.0)) - forma(xy - float2(0.0, 1.0))));
    float depth = max(-d, 0.0);
    float k = canto(depth, 19.0 * dp);
    float2 bc = (bar.xy + bar.zw) * 0.5;
    // el canto dobla lo de atrás hacia adentro (como el borde de un vaso); el centro lo deja pasar casi derecho
    float2 off = -n * k * 44.0 * dp + (bc - xy) * float2(0.012, 0.05);

    float dT = sdRR(xy, thumb, thumbRad);
    float inT = clamp(0.5 - dT, 0.0, 1.0) * thumbA;
    float2 nT = dir(float2(sdRR(xy + float2(1.0, 0.0), thumb, thumbRad) - sdRR(xy - float2(1.0, 0.0), thumb, thumbRad), sdRR(xy + float2(0.0, 1.0), thumb, thumbRad) - sdRR(xy - float2(0.0, 1.0), thumb, thumbRad)));
    float depthT = max(-dT, 0.0);
    float kT = canto(depthT, (11.0 + 5.0 * press) * dp);
    float2 tc = (thumb.xy + thumb.zw) * 0.5;
    off = mix(off, off * (1.0 - 0.6 * press) - nT * kT * (12.0 + 16.0 * press) * dp + (tc - xy) * (0.06 + 0.12 * press), inT);

    // el vidrio separa apenas los colores, y solo donde dobla la luz
    float cr = 0.04 + 0.09 * max(k, kT * inT);
    float3 col = float3(content.eval(xy + off * (1.0 + cr)).r, content.eval(xy + off).g, content.eval(xy + off * (1.0 - cr)).b);
    // cuánta luz hay detrás, promediada en una zona ancha: el tinte se adapta parejo y no por manchas
    float h = (bar.w - bar.y) * 0.32; float w = 26.0 * dp; float cy = bc.y;
    float L0 = (luz(float3(content.eval(float2(xy.x - w, cy - h)).rgb)) + luz(float3(content.eval(float2(xy.x, cy - h)).rgb)) + luz(float3(content.eval(float2(xy.x + w, cy - h)).rgb)) + luz(float3(content.eval(float2(xy.x, cy)).rgb))
              + luz(float3(content.eval(float2(xy.x - w, cy + h)).rgb)) + luz(float3(content.eval(float2(xy.x, cy + h)).rgb)) + luz(float3(content.eval(float2(xy.x + w, cy + h)).rgb))) / 7.0;
    float claro = smoothstep(0.22, 0.80, L0);

    float l = luz(col);
    col = mix(float3(l), col, 1.32);                                    // colores más vivos a través del vidrio
    col = mix(col, float3(0.05, 0.05, 0.065), 0.28 + 0.30 * claro);     // íconos blancos legibles sobre cualquier foto
    col += (1.0 - claro) * 0.040;                                       // sobre negro, el vidrio igual se nota
    col += 0.030 * smoothstep(bar.w, bar.y, xy.y);

    // la lente: un vidrio más claro; al apretarla se vuelve transparente y agranda
    col += inT * mix(0.135 - 0.03 * claro, 0.05, press);
    float ring = (1.0 - clamp(0.5 - dT, 0.0, 1.0)) * exp(-max(dT, 0.0) / (4.0 * dp)) * thumbA;
    col *= 1.0 - (0.13 + 0.12 * press) * ring;

    // filo: refleja la luz de arriba y también los colores que tiene enfrente
    float2 S = normalize(float2(-0.45, -0.89));
    float3 refl = float3(content.eval(xy - n * 40.0 * dp).rgb);
    float nl = dot(n, S);
    float rim = smoothstep(1.4 * dp, 0.0, depth);
    float sp = pow(max(nl, 0.0), 1.6) + pow(max(-nl, 0.0), 2.4) * 0.65 + 0.16;
    col += rim * sp * (0.42 + 0.75 * refl);
    float borde = smoothstep(5.5 * dp, 1.2 * dp, depth) * (1.0 - rim);
    col += borde * (0.10 * max(nl, 0.0) + 0.05 * refl);
    col *= 1.0 - 0.20 * borde * max(-nl, 0.0);

    float tl = dot(nT, S);
    float rimT = smoothstep(1.2 * dp, 0.0, depthT) * inT;
    float spT = pow(max(tl, 0.0), 1.6) * 0.75 + pow(max(-tl, 0.0), 2.4) * 0.55 + 0.10;
    col += rimT * spT * (0.42 + 0.40 * press) + inT * kT * 0.05 * (1.0 + 2.0 * press * max(tl, 0.0));
    col = clamp(col, 0.0, 1.0);
    return half4(half3(col * aa), half(clamp(aa + sh, 0.0, 1.0)));
}
"""

/**
 * El vidrio en sí (sin íconos: van encima, en otro Box). Ocupa todo el lugar que le den; el vidrio se
 * dibuja con [margin] de aire alrededor (para la sombra, la gota que sobresale y lo que se curva en el borde).
 * [thumb]: rectángulo de la lente de la pestaña elegida, en dp, relativo al vidrio.
 */
@RequiresApi(33)
@Composable
fun LiquidGlass(
    backdrop: GlassBackdrop, modifier: Modifier, margin: Dp, radius: Dp, thumb: () -> Rect, thumbRadius: () -> Dp, thumbAlpha: () -> Float, press: () -> Float, blur: Dp = 3.5.dp
) {
    val shader = remember { if (glassTest == null) RuntimeShader(GLASS_SRC) else null }
    val u = remember { if (glassTest == null) null else HashMap<String, FloatArray>() }
    var pos by remember { mutableStateOf(Offset.Zero) }
    fun uniforms(density: Float, size: androidx.compose.ui.geometry.Size) {
        fun put(n: String, vararg v: Float) { if (u != null) u[n] = v else shader!!.setFloatUniform(n, v) }
        val d = density; val m = margin.value * d; val t = thumb()
        put("bar", m, m, size.width - m, size.height - m)
        put("thumb", m + t.left * d, m + t.top * d, m + t.right * d, m + t.bottom * d)
        put("radius", radius.value * d); put("thumbRad", thumbRadius().value * d); put("thumbA", thumbAlpha()); put("press", press().coerceIn(0f, 1.2f)); put("dp", d)
    }
    glassTest?.let { f -> Box(modifier.onGloballyPositioned { pos = it.positionInRoot() }.drawBehind { uniforms(density, size); f(drawContext.canvas.nativeCanvas, u!!, pos, size, blur.toPx()) }); return }
    Box(
        modifier
            .onGloballyPositioned { pos = it.positionInRoot() }
            .graphicsLayer {
                uniforms(density, size)
                val blurPx = blur.toPx()
                renderEffect = RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(shader!!, "content"),
                    RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                ).asComposeRenderEffect()
            }
            .drawBehind { translate(backdrop.origin.x - pos.x, backdrop.origin.y - pos.y) { drawLayer(backdrop.layer) } }
    )
}
