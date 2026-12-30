package id.dinduy.splice

/* =====================================================================================
 * FxCatalog.kt — daftar efek shader (PURE, tanpa Android). Shader ada di assets/fx/<shader>.glsl,
 * dibedakan lewat #define VARIANT. Tiap parameter jadi `uP[i]` (nama P_<key>) sesuai urutan di sini.
 *
 * Format spec: "Grup=key:Label:min:max:default:fmt;...|Grup2=..."
 *   fmt: p = persen, d = derajat, x = kali, i = bulat, f = desimal, c=A,B,C = pilihan.
 * "amt" (kekuatan) selalu param pertama: netral 0, nilai awal [amtInit]. Macro slider template mengalikan
 * param terhadap nilai netralnya, jadi macro 0 = efek mati.
 * Menambah efek = satu baris di sini + cabang VARIANT di shader.
 * ===================================================================================== */

class FxInfo(val type: String, val name: String, val cat: String, val shader: String, val variant: Int, val params: List<EfxParam>)

const val EFX_MOBLUR = "mblur"

private fun parseParams(amtInit: Double, spec: String): List<EfxParam> {
    val out = ArrayList<EfxParam>()
    spec.split('|').forEachIndexed { gi, g ->
        val eq = g.indexOf('=')
        val group = g.substring(0, eq)
        if (gi == 0 && amtInit >= 0) out += EfxParam("amt", "Amount", 0.0, 1.0, .01, 0.0, amtInit, "p", group)
        for (item in g.substring(eq + 1).split(';')) {
            if (item.isBlank()) continue
            val f = item.split(':')
            val fmt = f[5]
            val step = when (fmt.first()) { 'd', 'i', 'c' -> 1.0; 'x' -> .05; else -> .01 }
            val def = f[4].toDouble()
            out += EfxParam(f[0], f[1], f[2].toDouble(), f[3].toDouble(), step, def, def, fmt, group)
        }
    }
    return out
}

private fun fx(type: String, name: String, cat: String, shader: String, variant: Int, amtInit: Double, spec: String) =
    FxInfo(type, name, cat, shader, variant, parseParams(amtInit, spec))

private const val MB = "Motion blur=blur:Motion blur:0:1:0.4:p;edge:Edges:0:3:0:c=Mirror,Stretch,Clear,Repeat"
private fun particle(type: String, name: String, variant: Int, density: Double, size: Double, speed: Double, wind: Double, fall: Double, sway: Double, drift: Double, fill: Double, add: Int) =
    fx(type, name, "Particles", "particles", variant, 1.0,
        "Look=density:Density:2:30:$density:f;size:Size:0.2:8:$size:x;fill:Amount of particles:0:1:$fill:p;hue:Tint (0 = natural):0:360:0:d|" +
            "Movement=speed:Speed:0:4:$speed:x;wind:Wind:-3:3:$wind:f;fall:Fall / rise:-3:3:$fall:f;sway:Sway:0:3:$sway:f;drift:Wander:0:1:$drift:p|" +
            "Mix=add:Blend:0:1:$add:c=Normal,Glow;seed:Seed:0:100:1:i")

val FX_CATALOG: List<FxInfo> = listOf(
    /* ---------------- motion ---------------- */
    FxInfo(EFX_MOBLUR, "Motion blur", "Motion", "", 0, listOf(
        EfxParam("shutter", "Shutter angle", 0.0, 720.0, 1.0, 0.0, 360.0, "d", "Main"),
        EfxParam("samples", "Quality", 4.0, 24.0, 1.0, 10.0, 18.0, "i", "Main"),
        EfxParam("tune", "Tune", 0.0, 4.0, .05, 1.0, 1.0, "x", "Main"),
        EfxParam("pos", "Position", 0.0, 1.0, 1.0, 1.0, 1.0, "c=Off,On", "Apply to"),
        EfxParam("scl", "Scale", 0.0, 1.0, 1.0, 1.0, 1.0, "c=Off,On", "Apply to"),
        EfxParam("ang", "Angle", 0.0, 1.0, 1.0, 1.0, 1.0, "c=Off,On", "Apply to"),
    )),
    // gerak prosedural tanpa shader: bagian dari transform (lihat ProcMotion.kt). def = nilai netral, init = nilai saat ditambahkan.
    FxInfo(EFX_OSC, "Oscillate", "Motion", "", 0, listOf(
        EfxParam("mag", "Magnitude px", 0.0, 500.0, 1.0, 0.0, 60.0, "i", "Main"),
        EfxParam("freq", "Frequency Hz", 0.0, 20.0, .05, 2.0, 2.0, "f", "Main"),
        EfxParam("angle", "Angle", -180.0, 180.0, 1.0, 0.0, 0.0, "d", "Main"),
    )),
    FxInfo(EFX_PSWING, "Swing", "Motion", "", 0, listOf(
        EfxParam("freq", "Frequency Hz", 0.0, 12.0, .05, 1.5, 1.5, "f", "Main"),
        EfxParam("a1", "Angle 1", -180.0, 180.0, 1.0, 0.0, -20.0, "d", "Main"),
        EfxParam("a2", "Angle 2", -180.0, 180.0, 1.0, 0.0, 20.0, "d", "Main"),
        EfxParam("phase", "Phase", -360.0, 360.0, 1.0, 0.0, 0.0, "d", "Main"),
    )),
    FxInfo(EFX_RSHAKE, "Random displacement", "Motion", "", 0, listOf(
        EfxParam("mag", "Magnitude px", 0.0, 300.0, 1.0, 0.0, 40.0, "i", "Main"),
        EfxParam("evo", "Evolution", 0.0, 1000.0, .01, 0.0, 0.0, "f", "Main"),
        EfxParam("smooth", "Smooth rate (0 = jitter)", 0.0, 12.0, .5, 0.0, 0.0, "f", "Main"),
        EfxParam("seed", "Seed", 0.0, 100.0, 1.0, 1.0, 1.0, "i", "Main"),
    )),
    FxInfo(EFX_BLINK, "Blink", "Motion", "", 0, listOf(
        EfxParam("freq", "Frequency Hz", 0.0, 30.0, .5, 0.0, 8.0, "f", "Main"),
    )),
    fx("shake", "Camera shake", "Motion", "motion", 1, .6, "Shake=speed:Speed:0:3:1:x;rot:Rotation:0:1:0.3:p;zoom:Zoom in:0:1:0.5:p;seed:Seed:0:100:3:i|$MB"),
    fx("wiggle", "Wiggle", "Motion", "motion", 2, .6, "Wiggle=speed:Speed:0:4:1:x;rot:Rotation:0:1:0.3:p|$MB"),
    fx("swing", "Swing", "Motion", "motion", 3, .4, "Swing=speed:Speed:0:4:0.8:x;pivx:Pivot X:0:1:0.5:p;pivy:Pivot Y:-0.5:1.5:0:p|$MB"),
    fx("oscillate", "Oscillate", "Motion", "motion", 4, .5, "Oscillate=speed:Speed:0:5:1:x;angle:Direction:-180:180:0:d;zoom:Zoom:0:1:0:p|$MB"),
    fx("zoompulse", "Zoom pulse", "Motion", "motion", 5, .6, "Pulse=speed:Beats / s:0:6:2:f;sharp:Sharpness:0.5:8:3:f|$MB"),
    fx("bounce", "Bounce", "Motion", "motion", 6, .6, "Bounce=speed:Speed:0:5:1.5:x;squash:Squash:0:1:0.5:p|$MB"),
    fx("spinloop", "Spin", "Motion", "motion", 7, 1.0, "Spin=speed:Turns / s:-3:3:0.25:f;zoom:Shrink:0:2:0:f|$MB"),
    fx("heartbeat", "Heartbeat", "Motion", "motion", 8, .7, "Beat=speed:Beats / s:0:4:1.2:f|$MB"),
    fx("flip3d", "3D flip", "Motion", "motion", 9, .6, "Flip=speed:Speed:0:3:0.6:x;persp:Perspective:0:1:0.6:p;axis:Axis:0:1:0:c=Vertical,Horizontal|$MB"),
    fx("kenburns", "Ken Burns", "Motion", "motion", 10, 1.0, "Drift=speed:Progress / s:0:1:0.25:f;angle:Direction:-180:180:0:d;zoom:Zoom:-0.1:1:0.25:p|$MB"),

    /* ---------------- blur ---------------- */
    fx("dirblur", "Directional blur", "Blur", "blur", 1, .5, "Blur=len:Length px:0:300:90:i;angle:Angle:-180:180:0:d"),
    fx("zoomblur", "Zoom blur", "Blur", "blur", 2, .5, "Blur=cx:Center X:0:1:0.5:p;cy:Center Y:0:1:0.5:p"),
    fx("spinblur", "Spin blur", "Blur", "blur", 3, .35, "Blur=cx:Center X:0:1:0.5:p;cy:Center Y:0:1:0.5:p"),
    fx("tiltshift", "Tilt shift", "Blur", "blur", 4, 1.0, "Focus=radius:Blur px:0:60:22:i;pos:Position:0:1:0.5:p;width:Focus size:0:0.6:0.14:p;angle:Angle:-90:90:0:d"),
    fx("lensblur", "Lens bokeh", "Blur", "blur", 5, 1.0, "Lens=radius:Blur px:0:80:24:i;boost:Highlights:0:1:0.5:p"),
    fx("frosted", "Frosted glass", "Blur", "blur", 6, 1.0, "Glass=size:Grain px:1:40:10:i"),
    fx("glow", "Glow / bloom", "Blur", "blur", 7, .6, "Glow=radius:Radius px:2:100:36:i;thresh:Threshold:0:0.95:0.55:p;hue:Tint (0 = natural):0:360:0:d"),
    fx("sharpen", "Sharpen", "Blur", "blur", 8, .4, "Sharpen=radius:Radius px:0.5:6:1.5:f"),

    /* ---------------- glitch ---------------- */
    fx("glitch", "Digital glitch", "Glitch", "glitch", 1, .7, "Glitch=speed:Speed:0:3:1:x;blocks:Rows:4:60:18:i;rgb:Color split:0:3:1:x;seed:Seed:0:100:1:i"),
    fx("slices", "Slice shift", "Glitch", "glitch", 2, .5, "Slices=speed:Speed:0:3:0.8:x;count:Count:2:60:12:i;density:Density:0:1:0.6:p;vert:Direction:0:1:0:c=Horizontal,Vertical|More=seed:Seed:0:100:1:i;edge:Edges:0:3:3:c=Mirror,Stretch,Clear,Repeat"),
    fx("blockfx", "Block corrupt", "Glitch", "glitch", 3, .6, "Blocks=speed:Speed:0:3:1:x;size:Block px:8:160:48:i;seed:Seed:0:100:1:i"),
    fx("jitter", "Line jitter", "Glitch", "glitch", 4, .5, "Jitter=speed:Speed:0:3:1:x;thick:Line px:1:20:3:i;wave:Wave:0:3:0.5:f;rgb:Color split:0:3:1:x"),
    fx("rgbsplit", "RGB split", "Glitch", "glitch", 5, .4, "Split=angle:Angle:-180:180:0:d;spin:Rotate / s:-8:8:0:f;pulse:Pulse:0:1:0:p;speed:Pulse speed:0:6:2:f"),
    fx("pixelsort", "Pixel sort", "Glitch", "glitch", 6, .8, "Sort=speed:Speed:0:3:0.5:x;len:Length px:0:400:160:i;thresh:Threshold:0:1:0.45:p;angle:Angle:-180:180:90:d"),
    fx("datamosh", "Datamosh", "Glitch", "glitch", 7, .6, "Mosh=speed:Speed:0:3:1:x;size:Block px:8:120:32:i;rgb:Color split:0:3:1:x"),
    fx("signal", "Signal loss", "Glitch", "glitch", 8, .8, "Signal=speed:Speed:0:3:1:x;width:Band size:0.01:0.5:0.14:p;noise:Noise:0:1:0.5:p"),

    /* ---------------- retro ---------------- */
    fx("crt", "CRT monitor", "Retro", "crt", 0, 1.0, "Screen=curve:Curvature:0:1:0.4:p;pixel:Pixel size:1:12:4:f;scan:Scanlines:0:1:0.5:p;bright:Brightness:0.5:2:1.2:x|Mask=type:Mask type:0:2:1:c=None,Grille,Shadow;mask:Mask depth:0:1:0.6:p;vig:Vignette:0:1:0.6:p"),
    fx("scanlines", "Scanlines", "Retro", "retro", 1, .45, "Lines=thick:Thickness px:1:16:3:f;speed:Scroll:-3:3:0:f"),
    fx("vhs", "VHS tape", "Retro", "retro", 2, 1.0, "Tape=wobble:Wobble:0:3:1:x;track:Tracking:0:2:0.8:x;noise:Noise:0:1:0.35:p;speed:Speed:0:3:1:x|Color=bleed:Color bleed:0:3:1:x;sat:Saturation:0:2:1.1:p"),
    fx("grain", "Film grain", "Retro", "retro", 3, .4, "Grain=size:Size px:0.5:8:1.8:f;speed:Speed:0:2:1:x;color:Colored:0:1:0.2:p;shadow:Protect highlights:0:1:0.5:p"),
    fx("oldfilm", "Old film", "Retro", "retro", 4, 1.0, "Film=sepia:Sepia:0:1:0.85:p;flicker:Flicker:0:1:0.5:p;jitter:Frame jitter:0:3:1:x;speed:Speed:0:2:1:x|Damage=scratch:Scratches:0:1:0.45:p;dust:Dust:0:1:0.5:p"),
    fx("tvstatic", "TV static", "Retro", "retro", 5, .35, "Static=size:Grain px:1:12:3:i;speed:Speed:0:2:1:x"),
    fx("dither", "8-bit dither", "Retro", "retro", 6, 1.0, "Pixel=pixel:Pixel px:1:24:6:i;levels:Color levels:2:16:5:i"),
    fx("gameboy", "Handheld LCD", "Retro", "retro", 7, 1.0, "LCD=pixel:Pixel px:2:24:7:i;contrast:Contrast:0.5:2.5:1.2:x;grid:Grid:0:1:0.6:p"),
    fx("camcorder", "Camcorder", "Retro", "retro", 8, 1.0, "Cam=noise:Noise:0:1:0.3:p;frame:Viewfinder:0:1:1:c=Off,On"),
    fx("noise", "Noise", "Retro", "noise", 1, .5, "Noise=type:Type:0:3:0:c=Perlin,Simplex,Cellular,Value;scale:Scale:1:200:40:f;speed:Speed:0:20:4:f;contrast:Contrast:0.2:4:1.4:x|More=detail:Detail:1:5:2:i;hue:Tint (0 = gray):0:360:0:d;seed:Seed:0:100:1:i"),

    /* ---------------- color ---------------- */
    fx("vignette", "Vignette", "Color", "color", 1, .85, "Shape=size:Size:0:1.2:0.55:p;soft:Softness:0:1:0.45:p;round:Roundness:0:1:1:p|Color=hue:Hue:0:360:0:d;sat:Saturation:0:1:0:p;light:Lightness:0:1:0:p"),
    fx("sepia", "Sepia", "Color", "color", 2, 1.0, "Tone="),
    fx("duotone", "Duotone", "Color", "color", 3, 1.0, "Tone=hueA:Shadow hue:0:360:255:d;hueB:Light hue:0:360:35:d;contrast:Contrast:0.5:3:1.1:x"),
    fx("splittone", "Split tone", "Color", "color", 4, 1.0, "Tone=hueS:Shadow hue:0:360:200:d;hueH:Light hue:0:360:35:d;balance:Balance:0:1:0.5:p"),
    fx("posterize", "Posterize", "Color", "color", 5, 1.0, "Poster=levels:Levels:2:16:5:i"),
    fx("invert", "Invert", "Color", "color", 6, 1.0, "Tone="),
    fx("threshold", "Threshold", "Color", "color", 7, 1.0, "Cut=level:Level:0:1:0.5:p;soft:Softness:0:0.5:0.04:p"),
    fx("exposure", "Exposure / gamma", "Color", "color", 8, 1.0, "Levels=exposure:Exposure:-3:3:0.3:f;gamma:Gamma:0.2:3:1:f;offset:Offset:-0.5:0.5:0:f"),
    fx("faded", "Faded film", "Color", "color", 9, 1.0, "Fade=lift:Lift blacks:0:0.4:0.12:p;dim:Dim whites:0:0.4:0.05:p;sat:Saturation:0:2:0.8:p"),
    fx("channels", "Channel mixer", "Color", "color", 10, 1.0, "Channels=r:Red:0:2:1.15:p;g:Green:0:2:1:p;b:Blue:0:2:0.9:p"),
    fx("thermal", "Thermal", "Color", "color", 11, 1.0, "Heat=contrast:Contrast:0.5:3:1.3:x"),
    fx("nightvision", "Night vision", "Color", "color", 12, 1.0, "Night=gain:Gain:0.5:4:1.6:x;noise:Noise:0:1:0.3:p;vignette:Vignette:0:1:0.8:p"),
    fx("huecycle", "Hue cycle", "Color", "color", 13, 1.0, "Hue=hue:Offset:-180:180:0:d;speed:Cycles / s:-3:3:0.25:f"),
    fx("tealorange", "Teal & orange", "Color", "color", 14, .9, "Grade=contrast:Contrast:0.5:2:1.08:x"),
    fx("bleach", "Bleach bypass", "Color", "color", 15, .8, "Grade=contrast:Contrast:0.5:2:1.05:x"),
    fx("crossproc", "Cross process", "Color", "color", 16, .85, "Tone="),
    fx("solarize", "Solarize", "Color", "color", 17, 1.0, "Solarize=level:Level:0:1:0.5:p"),
    fx("colorpop", "Color pop", "Color", "color", 18, 1.0, "Keep=hue:Keep hue:0:360:0:d;range:Range:0:180:28:d"),

    /* ---------------- distort ---------------- */
    fx("tile", "Motion tile", "Distort", "distort", 1, 1.0, "Tile=tiles:Tiles:0.2:8:2:x;angle:Angle:-180:180:0:d;stagger:Stagger:0:1:0:p;edge:Edges:0:3:0:c=Mirror,Stretch,Clear,Repeat|Position=offx:Offset X:-2:2:0:f;offy:Offset Y:-2:2:0:f;scrollx:Scroll X / s:-3:3:0:f;scrolly:Scroll Y / s:-3:3:0:f"),
    fx("offset", "Offset / scroll", "Distort", "distort", 11, 1.0, "Offset=offx:Offset X:-1:1:0:f;offy:Offset Y:-1:1:0:f;scrollx:Scroll X / s:-3:3:0.25:f;scrolly:Scroll Y / s:-3:3:0:f;edge:Edges:0:3:3:c=Mirror,Stretch,Clear,Repeat"),
    fx("wave", "Wave warp", "Distort", "distort", 2, .5, "Wave=freq:Waves:0.5:20:4:f;speed:Speed:-3:3:0.6:f;angle:Angle:-180:180:90:d;edge:Edges:0:3:0:c=Mirror,Stretch,Clear,Repeat;phase:Phase:-360:360:0:d;pin:Pin edges:0:1:0:c=Off,On"),
    fx("ripple", "Ripple", "Distort", "distort", 3, .6, "Ripple=freq:Rings:1:30:9:f;speed:Speed:-4:4:1:f;decay:Fade out:0:8:2:f|Center=cx:Center X:0:1:0.5:p;cy:Center Y:0:1:0.5:p;edge:Edges:0:3:0:c=Mirror,Stretch,Clear,Repeat;radius:Radius:0.05:3:3:f"),
    fx("turbulence", "Turbulent displace", "Distort", "distort", 9, .5, "Flow=scale:Scale:0.5:20:3:f;speed:Speed:0:5:0.6:f;seed:Seed:0:100:1:i;edge:Edges:0:3:0:c=Mirror,Stretch,Clear,Repeat;evo:Evolution:0:100:0:f;oct:Octaves:1:5:3:i|Offset=offx:Offset X:-2:2:0:f;offy:Offset Y:-2:2:0:f"),
    fx("heathaze", "Heat haze", "Distort", "distort", 14, .6, "Haze=scale:Scale:2:60:18:f;speed:Speed:0:3:1:x;from:Start height:-0.2:1:-0.2:p"),
    fx("randomdisp", "Random blocks", "Distort", "distort", 10, .5, "Blocks=size:Block px:2:120:24:i;speed:Speed:0:3:1:x;edge:Edges:0:3:0:c=Mirror,Stretch,Clear,Repeat"),
    fx("fisheye", "Fisheye", "Distort", "distort", 4, .7, "Lens=dir:Direction:-1:1:1:f;edge:Edges:0:3:0:c=Mirror,Stretch,Clear,Repeat"),
    fx("bulge", "Bulge / pinch", "Distort", "distort", 5, .7, "Bulge=dir:Bulge or pinch:-1:1:1:f;radius:Radius:0.05:1.5:0.4:p;cx:Center X:0:1:0.5:p;cy:Center Y:0:1:0.5:p"),
    fx("swirl", "Swirl", "Distort", "distort", 6, .5, "Swirl=radius:Radius:0.05:1.5:0.5:p;speed:Spin / s:-8:8:0:f;cx:Center X:0:1:0.5:p;cy:Center Y:0:1:0.5:p;dir:Direction:-1:1:1:f"),
    fx("mirror", "Mirror", "Distort", "distort", 7, 1.0, "Mirror=mode:Side:0:4:0:c=Left,Right,Top,Bottom,Quad;pos:Position:0:1:0.5:p"),
    fx("kaleido", "Kaleidoscope", "Distort", "distort", 8, 1.0, "Shape=segments:Segments:2:24:6:i;zoom:Zoom:0.2:4:1:x;angle:Angle:-180:180:0:d;speed:Spin:-3:3:0.2:f|Center=cx:Center X:0:1:0.5:p;cy:Center Y:0:1:0.5:p"),
    fx("cylinder", "Cylinder roll", "Distort", "distort", 12, .9, "Roll=speed:Spin / s:-2:2:0:f;depth:Depth:0:1:0.6:p;shade:Shading:0:1:0.7:p;edge:Edges:0:3:2:c=Mirror,Stretch,Clear,Repeat"),
    fx("tinyplanet", "Tiny planet", "Distort", "distort", 13, 1.0, "Planet=zoom:Zoom:0.3:3:1:x;angle:Angle:-180:180:0:d;speed:Spin:-1:1:0.03:f"),

    /* ---------------- stylize ---------------- */
    fx("pixelate", "Pixelate", "Stylize", "stylize", 1, 1.0, "Pixel=size:Block px:1:120:18:i"),
    fx("hexmosaic", "Hex mosaic", "Stylize", "stylize", 2, 1.0, "Pixel=size:Cell px:2:120:24:i"),
    fx("halftone", "Halftone", "Stylize", "stylize", 3, 1.0, "Dots=size:Dot px:3:48:11:i;angle:Angle:-90:90:25:d;color:Color:0:1:0:p"),
    fx("sketch", "Pencil sketch", "Stylize", "stylize", 4, 1.0, "Ink=thick:Line px:0.5:6:1.5:f;strength:Strength:0.2:5:1.8:x;color:Keep color:0:1:0:p"),
    fx("toon", "Cartoon", "Stylize", "stylize", 8, 1.0, "Toon=levels:Color levels:2:12:5:i;thick:Line px:0.5:6:1.5:f;strength:Line strength:0:3:1:x"),
    fx("neon", "Neon edges", "Stylize", "stylize", 5, 1.0, "Neon=hue:Hue:0:360:185:d;thick:Line px:0.5:8:2:f;strength:Glow:0.2:5:2:x|Motion=speed:Hue cycle:-2:2:0:f;rainbow:Rainbow:0:2:0:f;dark:Darken photo:0:1:0.85:p"),
    fx("emboss", "Emboss", "Stylize", "stylize", 6, 1.0, "Relief=angle:Angle:-180:180:45:d;depth:Depth px:0.5:12:3:f;color:Keep color:0:1:0:p"),
    fx("oil", "Oil paint", "Stylize", "stylize", 7, 1.0, "Paint=radius:Brush px:2:30:12:i"),
    fx("crosshatch", "Crosshatch", "Stylize", "stylize", 9, 1.0, "Hatch=size:Spacing px:4:40:10:i;color:Colored ink:0:1:0:p"),
    fx("chroma", "Chromatic aberration", "Stylize", "stylize", 10, .6, "Lens=falloff:Edge focus:0:4:1.5:f"),
    fx("outline", "Sticker outline", "Stylize", "stylize", 11, 1.0, "Line=width:Width px:1:60:14:i;hue:Hue:0:360:0:d;sat:Saturation:0:1:0:p;light:Lightness:0:1:1:p"),
    fx("dropshadow", "Drop shadow", "Stylize", "stylize", 12, .6, "Shadow=dist:Distance px:0:120:24:i;soft:Softness px:0:100:24:i;angle:Angle:-180:180:60:d|Color=hue:Hue:0:360:0:d;sat:Saturation:0:1:0:p;light:Lightness:0:1:0:p"),

    /* ---------------- light ---------------- */
    fx("lightleak", "Light leak", "Light", "light", 1, .7, "Leak=hue:Hue:0:360:18:d;speed:Speed:0:3:0.6:x;seed:Seed:0:100:2:i"),
    fx("lensflare", "Lens flare", "Light", "light", 2, .8, "Flare=x:Position X:-0.2:1.2:0.25:p;y:Position Y:-0.2:1.2:0.25:p;size:Size:0.3:3:1:x|More=hue:Hue:0:360:30:d;speed:Drift:0:3:0.6:x"),
    fx("godrays", "God rays", "Light", "light", 3, .7, "Rays=x:Source X:-0.3:1.3:0.5:p;y:Source Y:-0.3:1.3:0.2:p;length:Length:0:1:0.6:p;thresh:Threshold:0:0.95:0.5:p;hue:Tint (0 = natural):0:360:0:d"),
    fx("streak", "Anamorphic streak", "Light", "light", 5, .6, "Streak=length:Length:0:1:0.6:p;thresh:Threshold:0:0.95:0.6:p;hue:Hue:0:360:212:d"),
    fx("flash", "Flash / strobe", "Light", "light", 4, .8, "Strobe=speed:Flashes / s:0.2:15:2:f;mode:Shape:0:2:0:c=Flash,Strobe,Pulse|Color=hue:Hue:0:360:0:d;sat:Saturation:0:1:0:p;light:Lightness:0:1:1:p"),
    fx("spotlight", "Spotlight", "Light", "light", 6, .85, "Spot=x:Position X:0:1:0.5:p;y:Position Y:0:1:0.45:p;radius:Radius:0:1.2:0.25:p;soft:Softness:0.01:0.8:0.2:p|Move=move:Wander:0:1:0:p;speed:Speed:0:3:1:x"),
    fx("filmburn", "Film burn", "Light", "light", 7, .9, "Burn=speed:Speed:0:3:1:x;seed:Seed:0:100:4:i"),
    fx("fog", "Fog / clouds", "Light", "noise", 2, .7, "Fog=type:Type:0:3:0:c=Perlin,Simplex,Cellular,Value;scale:Scale:0.5:20:2.5:f;speed:Speed:0:3:0.25:f;cover:Coverage:0:1:0.6:p|More=ground:Ground fog:0:1:0.4:p;contrast:Contrast:0.2:4:1.6:x;detail:Detail:1:5:4:i;hue:Tint (0 = white):0:360:0:d;seed:Seed:0:100:1:i"),
    fx("speedlines", "Speed lines", "Light", "speed", 0, .8, "Lines=count:Lines:20:400:140:i;inner:Clear center:0:0.8:0.22:p;speed:Speed:0:3:1:x;light:Black to white:0:1:1:p|Center=cx:Center X:0:1:0.5:p;cy:Center Y:0:1:0.5:p"),

    /* ---------------- particles ---------------- */
    particle("p_snow", "Snow", 1, 9.0, 1.0, 1.0, 0.2, 1.0, 1.0, 0.3, 0.8, 0),
    particle("p_rain", "Rain", 2, 14.0, 1.4, 3.0, 0.3, 2.0, 0.0, 0.0, 0.7, 0),
    particle("p_sparkle", "Sparkles", 3, 6.0, 3.8, 0.3, 0.0, -0.3, 0.0, 0.5, 0.45, 1),
    particle("p_bokeh", "Bokeh", 4, 5.0, 4.5, 0.4, 0.3, -0.4, 0.5, 0.8, 0.5, 1),
    particle("p_embers", "Fire embers", 5, 10.0, 1.1, 1.5, 0.3, -1.4, 1.5, 0.5, 0.55, 1),
    particle("p_confetti", "Confetti", 6, 8.0, 1.6, 1.3, 0.1, 1.2, 1.5, 0.4, 0.75, 0),
    particle("p_dust", "Dust", 7, 14.0, 1.3, 0.2, 0.3, -0.2, 0.3, 1.0, 0.7, 1),
    particle("p_stars", "Stars", 8, 16.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.5, 1),
    particle("p_bubbles", "Bubbles", 9, 5.0, 3.2, 0.8, 0.0, -1.0, 1.5, 0.4, 0.6, 0),
    particle("p_hearts", "Hearts", 10, 5.0, 2.4, 0.9, 0.0, -1.0, 1.0, 0.3, 0.6, 0),
    particle("p_fireflies", "Fireflies", 11, 6.0, 2.0, 0.3, 0.2, -0.2, 0.5, 1.0, 0.55, 1),
    particle("p_petals", "Petals", 12, 7.0, 2.0, 1.0, 0.8, 0.8, 2.0, 0.5, 0.6, 0),
)

private val FX_BY_TYPE: Map<String, FxInfo> = FX_CATALOG.associateBy { it.type }
/** Versi shader lama (tidak menyatu dengan transform): tetap dirender di proyek lama, tidak ditawarkan lagi di pemilih efek. */
val FX_LEGACY: Set<String> = setOf("oscillate", "swing")
/** Efek tanpa shader meminjam thumbnail efek shader yang mirip. */
val FX_THUMB_ALIAS: Map<String, String> = mapOf(EFX_MOBLUR to "dirblur", EFX_OSC to "oscillate", EFX_PSWING to "swing", EFX_RSHAKE to "shake", EFX_BLINK to "flash")
fun fxInfo(type: String): FxInfo? = FX_BY_TYPE[type]

/** Kategori untuk pemilih efek. Efek bawaan (blur, warna, LUT) ikut kategorinya. */
val FX_CATEGORIES: List<String> = listOf("Motion", "Blur", "Glitch", "Retro", "Color", "Distort", "Stylize", "Light", "Particles")
fun efxCategory(type: String): String = fxInfo(type)?.cat ?: if (type == EFX_BLUR) "Blur" else "Color"
