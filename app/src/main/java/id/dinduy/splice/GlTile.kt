package id.dinduy.splice

import android.opengl.GLES20

/* =====================================================================================
 * GlTile.kt — "Motion tile" di RUANG LAYER / GROUP (gaya Alight Motion). Juga dipakai tanpa ubin (mode Clear, 1 ubin)
 * untuk layer / group ber-distorsi + motion blur, supaya urutannya distorsi dulu baru blur.
 *
 * Dulu ubin dipotong dari KANVAS setelah layer digerakkan, jadi begitu dock Motion / shake / swing menggeser layer,
 * tepinya ikut kosong (hitam). Sekarang: layer ditangkap dulu dalam pose diam (pas di kanvas), lalu shader ini
 * mengubinkannya menurut transform layer. Ubin ikut bergeser, berputar, dan membesar bersama layernya, dan tiap
 * sampel motion blur memakai transformnya sendiri (blur kecepatan posisi / skala / sudut tanpa tepi hitam).
 * ===================================================================================== */

/** tipe efek yang dikerjakan di ruang layer */
const val FX_TILE = "tile"

/** maksimum pose per frame: pose tengah + 24 sampel motion blur */
internal const val TILE_MAX_POSES = 25

internal const val TILE_FS = """#version 300 es
precision highp float;
precision highp int;
uniform sampler2D uTex;
uniform vec4 uBounds;     // kotak kanvas dalam UV tekstur
uniform vec4 uClamp;      // bagian kanvas yang terlihat
uniform vec2 uCanvas;     // ukuran kanvas (px kanvas)
uniform vec2 uSrcC;       // pusat ubin di tangkapan (px kanvas, pusat = 0, y ke bawah)
uniform vec2 uSrcS;       // ukuran ubin di tangkapan (px kanvas)
uniform vec4 uRect;       // ubin di ruang layer: pusat.xy, ukuran.zw
uniform vec4 uTile;       // jumlah ubin, sudut (rad), stagger, mode tepi
uniform vec2 uOff;
uniform vec2 uInset;      // setengah texel lebih, supaya sambungan ubin tidak bergaris gelap
uniform int uN;
uniform vec4 uInv[25];    // kebalikan matriks layer per pose (kolom)
uniform vec2 uPos[25];
uniform int uClipT;       // clip transisi bawaan: 1 lingkaran, 2 persegi
uniform vec4 uClipA;
in vec2 vUv;
out vec4 oColor;
vec4 src(vec2 u) {
    vec2 c = clamp(u, uInset, vec2(1.0) - uInset);
    vec2 s = uSrcC + (c - 0.5) * uSrcS;
    vec2 q = vec2(s.x / uCanvas.x + 0.5, 0.5 - s.y / uCanvas.y);
    return texture(uTex, clamp(uBounds.xy + q * (uBounds.zw - uBounds.xy), uClamp.xy, uClamp.zw));
}
vec4 tiled(vec2 u) {
    float m = uTile.w;
    if (m < 0.5) return src(abs(mod(u - 1.0, 2.0) - 1.0));
    if (m < 1.5) return src(u);
    if (m < 2.5) {   // Clear: tepi dihaluskan sendiri (dipakai juga untuk layer tanpa ubin)
        vec2 w = max(fwidth(u), vec2(1.0e-5));
        vec2 e = clamp(u / w + 0.5, 0.0, 1.0) * clamp((1.0 - u) / w + 0.5, 0.0, 1.0);
        return src(u) * (e.x * e.y);
    }
    return src(fract(u));
}
void main() {
    vec2 cv = (vUv - uBounds.xy) / (uBounds.zw - uBounds.xy);
    if (cv.x < 0.0 || cv.y < 0.0 || cv.x > 1.0 || cv.y > 1.0) { oColor = vec4(0.0); return; }
    vec2 pix = vec2((cv.x - 0.5) * uCanvas.x, (0.5 - cv.y) * uCanvas.y);
    float cs = cos(uTile.y), sn = sin(uTile.y);
    vec2 as = vec2(uRect.z / max(uRect.w, 0.001), 1.0);
    vec4 sum = vec4(0.0);
    for (int i = 0; i < uN; i++) {
        vec2 loc = mat2(uInv[i].xy, uInv[i].zw) * (pix - uPos[i]);
        float cov = 1.0;
        if (uClipT == 1) cov = clamp(0.5 - (length(loc) - uClipA.x), 0.0, 1.0);
        else if (uClipT == 2) {
            vec2 d = max(uClipA.xy - loc, loc - uClipA.zw);
            cov = clamp(0.5 - max(d.x, d.y), 0.0, 1.0);
        }
        vec2 d = (loc - uRect.xy) / uRect.zw;
        vec2 r = mat2(cs, sn, -sn, cs) * (d * as) / as;
        vec2 u = r * uTile.x + 0.5 + uOff;
        if (uTile.z > 0.0) u.x += step(1.0, mod(u.y, 2.0)) * uTile.z;
        sum += tiled(u) * cov;
    }
    oColor = sum / float(max(uN, 1));
}
"""

/** Satu permintaan gambar ubin. [inv] = 4 angka per pose, [pos] = 2 angka per pose. */
internal class TileJob {
    val inv = FloatArray(TILE_MAX_POSES * 4)
    val pos = FloatArray(TILE_MAX_POSES * 2)
    var n = 0
    var rectCx = 0f; var rectCy = 0f; var rectW = 1f; var rectH = 1f
    var srcCx = 0f; var srcCy = 0f; var srcW = 1f; var srcH = 1f
    var insetX = 0f; var insetY = 0f
    var tiles = 1f; var angle = 0f; var stagger = 0f; var edge = 0f
    var offX = 0f; var offY = 0f
    var clipT = 0
    val clipA = FloatArray(4)

    /** Tambah satu pose; transform yang gepeng (tak bisa dibalik) dilewati. */
    fun addPose(m: DoubleArray, x: Double, y: Double) {
        if (n >= TILE_MAX_POSES) return
        val i = linInv(m) ?: return
        for (k in 0 until 4) inv[n * 4 + k] = i[k].toFloat()
        pos[n * 2] = x.toFloat(); pos[n * 2 + 1] = y.toFloat()
        n++
    }
}

internal class GlTile(private val quad: GlQuad) {
    private val prog: Int
    private val uBounds: Int; private val uClamp: Int; private val uCanvas: Int; private val uSrcC: Int; private val uSrcS: Int
    private val uRect: Int; private val uTile: Int; private val uOff: Int; private val uInset: Int
    private val uN: Int; private val uInv: Int; private val uPos: Int; private val uClipT: Int; private val uClipA: Int

    init {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, FX_VS); val fs = glShader(GLES20.GL_FRAGMENT_SHADER, TILE_FS)
        val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs); GLES20.glLinkProgram(p)
        val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link tile: $log") }
        prog = p
        fun u(n: String) = GLES20.glGetUniformLocation(p, n)
        uBounds = u("uBounds"); uClamp = u("uClamp"); uCanvas = u("uCanvas"); uSrcC = u("uSrcC"); uSrcS = u("uSrcS")
        uRect = u("uRect"); uTile = u("uTile"); uOff = u("uOff"); uInset = u("uInset")
        uN = u("uN"); uInv = u("uInv"); uPos = u("uPos"); uClipT = u("uClipT"); uClipA = u("uClipA")
        GLES20.glUseProgram(p); GLES20.glUniform1i(u("uTex"), 0)
    }

    /** Gambar ke framebuffer yang sedang terikat (viewport / scissor / blend diatur pemanggil). Mengubah program dan unit tekstur 0. */
    fun draw(src: Int, job: TileJob, canvas: FloatArray, clamp: FloatArray, canvasW: Float, canvasH: Float) {
        GLES20.glUseProgram(prog)
        GLES20.glUniform4f(uBounds, canvas[0], canvas[1], canvas[2], canvas[3])
        GLES20.glUniform4f(uClamp, clamp[0], clamp[1], clamp[2], clamp[3])
        GLES20.glUniform2f(uCanvas, canvasW, canvasH)
        GLES20.glUniform2f(uSrcC, job.srcCx, job.srcCy)
        GLES20.glUniform2f(uSrcS, job.srcW, job.srcH)
        GLES20.glUniform4f(uRect, job.rectCx, job.rectCy, job.rectW, job.rectH)
        GLES20.glUniform4f(uTile, job.tiles, job.angle, job.stagger, job.edge)
        GLES20.glUniform2f(uOff, job.offX, job.offY)
        GLES20.glUniform2f(uInset, job.insetX, job.insetY)
        GLES20.glUniform1i(uN, job.n)
        GLES20.glUniform4fv(uInv, TILE_MAX_POSES, job.inv, 0)
        GLES20.glUniform2fv(uPos, TILE_MAX_POSES, job.pos, 0)
        GLES20.glUniform1i(uClipT, job.clipT)
        GLES20.glUniform4f(uClipA, job.clipA[0], job.clipA[1], job.clipA[2], job.clipA[3])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, src)
        quad.draw()
    }

    fun release() { GLES20.glDeleteProgram(prog) }
}
