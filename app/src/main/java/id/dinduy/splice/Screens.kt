@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package id.dinduy.splice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import kotlinx.coroutines.Job
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridItemScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.ui.graphics.TransformOrigin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* ================= app state (satu sumber untuk layar utama) ================= */

class AppState(val ctx: Context, val repo: Repo, val scope: CoroutineScope) {
    var projects by mutableStateOf<List<Project>>(emptyList())
    /**
     * Versi terbaru proyek yang baru ditutup editornya. Dipasang LANGSUNG ke daftar (urutan kartu di home final seketika), sementara Room menyusul di latar.
     * Dulu menutup editor menunggu simpan + emisi Room (sampai 600 ms layar diam sebelum animasi menutup mulai). Emisi Room yang lebih tua dari pin ditambal.
     */
    private var pin: Project? = null
    fun merge(list: List<Project>): List<Project> {
        val pn = pin ?: return list
        val cur = list.firstOrNull { it.id == pn.id }
        if (cur != null && cur.ts >= pn.ts) { pin = null; return list }
        return (list.filter { it.id != pn.id } + pn).sortedByDescending { it.ts }
    }
    fun noteEdited(p: Project) { pin = p; projects = merge(projects) }
    var assets by mutableStateOf<List<Asset>>(emptyList())
    var settings by mutableStateOf(Settings())
    var loaded by mutableStateOf(false)
    var importing by mutableIntStateOf(0)
    /** the first-launch reveal of the home screen has played: later scrolls must not replay it */
    var homeIntroDone by mutableStateOf(false)
    val homeSel = mutableStateListOf<String>()
    var homeList by mutableStateOf(false)
    var homeSearch by mutableStateOf(false); var homeQuery by mutableStateOf("")
    val preview = FrameStore(scope)       // editor
    val thumbs = ThumbStore(scope)        // kartu & tile
    val stageFrames = FallbackFrames(preview, thumbs) // stage editor DAN preview yang terbang: gambar identik
    fun allAssets() = assets + SAMPLES

    fun updateSettings(s: Settings) { settings = s; scope.launch { repo.setSettings(s) } }
    fun importUris(uris: List<Uri>) = uris.forEach { u ->
        importing++
        scope.launch {
            try { repo.saveAsset(importUri(ctx, u)) } catch (e: Throwable) { Toasts.show(if (e is java.io.IOException) friendly(e) else "Could not read that file") } finally { importing-- }
        }
    }
    /** Delete projects. Media that was imported only for them (not in the library, not used by another project) is removed with them. */
    fun delete(ids: List<String>) = scope.launch {
        pin?.let { if (it.id in ids) pin = null }
        val gone = projects.filter { it.id in ids }
        repo.delete(ids)
        withContext(Dispatchers.IO) { ids.forEach { MotionStore.remove(ctx, it) } }
        val keep = HashSet<String>()
        assets.forEach { a -> a.path?.let { keep.add(it) } }
        projects.filter { it.id !in ids }.forEach { p -> p.leafClips().forEach { c -> c.m?.path?.let { keep.add(it) } } }
        val root = ctx.filesDir.path
        val remaining = projects.filter { it.id !in ids }
        withContext(Dispatchers.IO) {
            // folder paket template ikut dibersihkan bila tidak dipakai proyek lain
            TemplatePackageManager.removeUnused(TemplatePackageManager.rootOf(ctx), gone, remaining)
            for (p in gone) for (c in p.leafClips()) {
                val m = c.m ?: continue; val path = m.path ?: continue
                if (path in keep || !path.startsWith(root)) continue
                ProxyStore.remove(ctx, path); runCatching { File(path).delete() }; m.thumb?.let { runCatching { File(it).delete(); File("$it.hd").delete() } }
            }
        }
    }
    /**
     * Hapus aset dari pustaka. File, proxy, dan thumbnail ikut dihapus HANYA bila tidak dipakai proyek mana pun;
     * kalau masih dipakai, entri pustaka saja yang hilang (proyek tidak kehilangan media).
     */
    fun deleteAssets(ids: List<String>) = scope.launch {
        val gone = assets.filter { it.id in ids }
        if (gone.isEmpty()) return@launch
        val used = HashSet<String>()
        projects.forEach { p -> p.leafClips().forEach { c -> c.m?.path?.let { used.add(it) }; c.m?.thumb?.let { used.add(it) } } }
        repo.deleteAssets(gone.map { it.id })
        var kept = 0
        withContext(Dispatchers.IO) {
            for (a in gone) {
                val path = a.path; val thumb = a.thumb
                if (path != null && path in used) kept++
                else if (path != null) { ProxyStore.remove(ctx, path); runCatching { File(path).delete() } }
                if (thumb != null && thumb !in used) runCatching { File(thumb).delete(); File("$thumb.hd").delete() }
            }
        }
        val n = gone.size
        Toasts.show(if (kept > 0) "Removed $n from library · $kept still used in projects" else if (n > 1) "$n items deleted" else "Item deleted")
    }
    fun duplicate(ids: List<String>) = scope.launch {
        projects.filter { it.id in ids }.forEach { p ->
            repo.save(p.withFreshIds().copy(id = uid("p"), name = p.name + " copy", ts = System.currentTimeMillis()))
        }
    }
}

/** Thumbnail media untuk kartu proyek dan timeline (file kecil, di-decode di IO). */
/**
 * Jembatan antara kartu / FAB dan halaman yang tumbuh dari mereka.
 * Satu penggerak [Rubber] dipakai bersama: wadah morph, kartu tetangga yang terdorong, dan FAB.
 */
object MorphHub {
    /** frame bergerak yang sedang tampil saat kartu diketuk: dilebur ke preview terbang supaya tidak loncat */
    var liveFrame: Bitmap? = null
    var rect: Rect? = null; fun take(): Rect? = rect.also { rect = null }
    var color: Color? = null; fun takeColor(): Color? = color.also { color = null }
    var radius: Float = 0f; fun takeRadius(): Float = radius.also { radius = 0f }
    var ghost: (@Composable () -> Unit)? = null; fun takeGhost(): (@Composable () -> Unit)? = ghost.also { ghost = null }
    var list: Boolean = false; fun takeList(): Boolean = list.also { list = false }
    var badge: (@Composable () -> Unit)? = null; fun takeBadge(): (@Composable () -> Unit)? = badge.also { badge = null }
    var badgeRect: Rect? = null; fun takeBadgeRect(): Rect? = badgeRect.also { badgeRect = null }
    val rubber = Rubber()
    /** progres utama (0 = di sumber, 1 = layar penuh); dipakai FAB & kartu tetangga */
    val openP get() = rubber.main
    var openId by mutableStateOf<String?>(null)
    /** wadah tutup sudah mendarat di kartunya: kartu asli ditampilkan LEBIH DULU di bawah wadah (gambarnya identik), baru halaman dilepas, jadi tidak ada frame kosong/kedip */
    var landed by mutableStateOf(false)
    /** FAB sedang jadi sumber morph: FAB asli disembunyikan, wadah morph yang menggambarnya (tidak ada lapisan ganda) */
    var fabOpen by mutableStateOf(false)
    var openRect: Rect? = null
    var winW = 0f; var winH = 0f
    val live = HashMap<String, Rect>()
    val cards = HashMap<String, CardInfo>()
    var pagesOpen by mutableIntStateOf(0)
    /** kartu sedang disiapkan untuk dibuka (auto-scroll ke zona aman): FAB jangan berubah ukuran di tengah proses ini */
    var busy = false
    /** Zona aman (koordinat root) tempat kartu harus berada penuh supaya morph buka/tutup tidak terpotong tepi layar / header / FAB. Diisi HomeTab. */
    var safeTop = 0f; var safeBottom = 0f
    /** batas bawah yang lebih ketat: bebas dari FAB (dipakai sebagai TUJUAN geser, supaya kartu tidak mepet / menempel di tepi bawah) */
    var safeBottomFab = 0f
    /** Dipasang HomeTab: gulirkan home sampai kartu [id] terlihat penuh di zona aman. animated=false = instan (tak terlihat, dipakai saat editor masih menutupi layar). */
    var reveal: (suspend (String, Boolean) -> Boolean)? = null
    /** editor sedang menutup: pre-warm beranda berhenti (urusan menutup yang memegang beranda) */
    var closing by mutableStateOf(false)
    /** tepi kiri FAB (koordinat root, tanpa skala); 0 = belum diketahui */
    var fabLeft = 0f
    /** batas bawah untuk kartu [b]: batas FAB hanya berlaku bagi kartu yang memang berada di bawah FAB (kolom kiri tidak ikut tergeser) */
    fun bottomFor(b: Rect?) = if (b != null && fabLeft > 0f && b.right <= fabLeft) safeBottom else safeBottomFab
    fun inSafe(b: Rect?, strict: Boolean = false): Boolean {
        val sb = if (strict) bottomFor(b) else safeBottom
        return b == null || sb <= safeTop || (if (b.height >= sb - safeTop) b.top >= safeTop - 1f && b.top <= safeTop + 1f else b.top >= safeTop - 1f && b.bottom <= sb + 1f)
    }
    suspend fun reset() { fabOpen = false; rubber.snap(0f) }
    /** serah-terima New project -> editor (null = tidak sedang berlangsung) */
    var nm by mutableStateOf<NewMorph?>(null)
    /** wadah stage editor: tersembunyi sampai wadah morph dari halaman New project tiba */
    fun stageBoxAlpha(): Float = nm?.stageShow() ?: 1f
    /** isi stage (GL / kanvas): saat dibuka dari kartu, baru muncul DI BAWAH preview yang terbang (preview memudar belakangan, tanpa crossfade yang bolong) */
    fun stageAlpha(): Float = if (nm != null || openId == null) 1f
        else if (thumbA >= .999f) sstep(.96f, .99f, rubber.main.value) else 1f   // preview baru opak -> stage boleh sembunyi; selama preview masih cross-fade (buka: memudar, tutup: muncul) stage tetap PENUH di bawahnya, jadi tidak ada lubang tembus
    /** opasitas preview terbang (gambar kartu): 1 = menutupi stage sepenuhnya. Stage baru disembunyikan SETELAH preview opak, dan baru terlihat saat preview memudar. */
    var thumbA by mutableFloatStateOf(1f)
    fun barsIn(): Float = nm?.eBars?.value ?: 1f
    fun dockAlpha(): Float = nm?.dockShow() ?: 1f
    fun surfaceAlpha(): Float = nm?.eFade?.value?.coerceIn(0f, 1f) ?: 1f
}

fun sstep(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

/** Info terkini sebuah kartu: dipakai halaman yang ditutup untuk morph kembali ke kartunya (mis. project yang baru dibuat). */
class CardInfo {
    var color: () -> Color = { Color.Unspecified }
    var radius: () -> Float = { 0f }
    var ghost: @Composable () -> Unit = {}
    /** ghost untuk menutup: sama persis, tapi thumbnail kartu ikut digambar, jadi kartu tidak pernah kosong selama wadah mendarat */
    var ghostT: @Composable () -> Unit = {}
    /** menutup: HANYA well kartu (latar abu + thumbnail), tanpa teks. Dilebur masuk paling akhir, saat preview terbang sudah hampir tiba, supaya tidak ada thumbnail kedua yang mengintip di tepi preview. */
    var ghostW: @Composable () -> Unit = {}
    var thumb: () -> Rect? = { null }
    /** rect well preview di kartu (tanpa skala tekan): asal & tujuan preview terbang. Radius & warna well ikut dipakai supaya preview terasa bagian dari kartu. */
    var well: () -> Rect? = { null }
    var wellR: () -> Float = { 0f }
    var wellColor: () -> Color = { Color.Unspecified }
    /** rect kartu SEKARANG (segar, dibaca dari koordinat layout), null kalau belum/tidak terpasang */
    var bounds: () -> Rect? = { null }
    var kind: CardKind = CardKind.Grid
    /** radius sudut gambar preview di kartu (px) yang SEBENARNYA terlihat: = radius well kalau gambar memenuhi well, 0 kalau di-letterbox (sudutnya siku). Preview terbang memakai ini supaya sudutnya tidak berkedip tumpul. */
    var thumbR: () -> Float = { 0f }
    /** kartu yang memotong gambarnya (cover, mis. Continue 4:3): rect yang TERLIHAT. Null = gambar utuh terlihat (clip = rect gambar). */
    var clip: () -> Rect? = { null }
    var list: Boolean = false
    var badge: (@Composable () -> Unit)? = null
    var badgeRect: () -> Rect? = { null }
}

/**
 * Penggerak morph "karet". Tiap sisi wadah (kiri, atas, kanan, bawah) punya pegas sendiri dengan massa & redaman
 * berbeda: sisi yang menempuh jarak lebih jauh lebih berat dan lembek, jadi bentuknya melar, tertinggal, lalu
 * menyentak balik, bukan sekadar persegi yang membesar serempak. Setiap sisi menyimpan kecepatannya sendiri,
 * jadi menutup di tengah animasi membuka tetap mulus (momentum tidak hilang).
 */
class Rubber {
    val main = Animatable(0f)
    val l = Animatable(0f); val t = Animatable(0f); val r = Animatable(0f); val b = Animatable(0f)

    suspend fun snap(v: Float) { main.snapTo(v); l.snapTo(v); t.snapTo(v); r.snapTo(v); b.snapTo(v) }

    /** Rect wadah saat ini: dari rect sumber [o] (0) ke layar penuh (1). Nilai di luar 0..1 = overshoot karet. */
    fun rect(o: Rect, W: Float, H: Float): Rect {
        val L = o.left * (1f - l.value); val T = o.top * (1f - t.value)
        val R = o.right + (W - o.right) * r.value; val B = o.bottom + (H - o.bottom) * b.value
        return Rect(L, T, max(R, L + 1f), max(B, T + 1f))
    }

    // visibilityThreshold kecil: pegas berhenti tanpa "loncat" terakhir (itu yang bikin animasi terasa terpotong)
    private fun sp(z: Float, k: Float) = androidx.compose.animation.core.spring<Float>(z, k, .002f)

    suspend fun run(to: Float, o: Rect, W: Float, H: Float, list: Boolean) {
        val open = to > .5f
        // seberapa "jauh" tiap sisi dari tepi layar dibanding sisi lawannya (0 = sama / dekat, 1 = jelas lebih jauh).
        // Dulu biner (left >= W - right): kartu yang tepat di TENGAH (carousel Continue) jatuh ke salah satu cabang cuma karena selisih pembulatan 1 px,
        // jadi satu sisi pakai pegas lambat & sisi lawannya pegas cepat -> wadah miring ke kiri / kanan dan sisi yang telat "menyentak" di akhir.
        // Sekarang kontinu: kartu di tengah = kedua sisi pegas identik (simetris); kartu jelas di satu sisi = sama seperti sebelumnya.
        fun far(d: Float, other: Float) = sstep(0f, .3f, ((d - other) / max(max(d, other), 1f)).coerceIn(0f, 1f))
        fun mix(a: Float, b: Float, f: Float) = a + (b - a) * f
        // sisi yang menempuh jarak jauh = berat & lembek: tertinggal, lalu tiba dengan kecepatan menurun halus (tidak menabrak tepi layar)
        // lebih kencang dari sebelumnya (~15% lebih cepat tiba) dengan redaman tetap tinggi: tegas, bukan goyang. Menutup paling kencang (gerak kecil, jangan terasa menyeret).
        fun x(f: Float) = if (open) sp(mix(if (list) .72f else .86f, .93f, f), mix(860f, if (list) 480f else 560f, f))
            else sp(mix(.93f, .92f, f), mix(820f, 640f, f))
        fun y(f: Float) = if (open) sp(mix(.88f, .93f, f), mix(900f, if (list) 460f else 540f, f))
            else sp(mix(.93f, .92f, f), mix(800f, 620f, f))
        val dL = o.left; val dR = W - o.right; val dT = o.top; val dB = H - o.bottom
        kotlinx.coroutines.coroutineScope {
            launch { main.animateTo(to, if (open) sp(.84f, 600f) else sp(.95f, 760f)) }
            launch { l.animateTo(to, x(far(dL, dR))) }; launch { r.animateTo(to, x(far(dR, dL))) }
            launch { t.animateTo(to, y(far(dT, dB))) }; launch { b.animateTo(to, y(far(dB, dT))) }
        }
    }
}

/** Isi sumber (kartu / FAB) menempel di pusat wadah yang tumbuh, lalu memudar sambil sedikit membesar. */
@Composable
fun MorphGhost(src: Rect, center: () -> Offset, p: () -> Float, content: @Composable () -> Unit, fade: (Float) -> Float = { q -> 1f - sstep(.02f, .4f, q) }) {
    val d = LocalDensity.current
    Box(Modifier.size(with(d) { src.width.toDp() }, with(d) { src.height.toDp() })
        .graphicsLayer {
            val c = center(); translationX = c.x - src.width / 2f; translationY = c.y - src.height / 2f
            val q = p(); alpha = fade(q); val k = 1f + .08f * q.coerceIn(0f, 1f); scaleX = k; scaleY = k
        }) { content() }
}

/** Editor: sebelum frame hasil decode siap, tampilkan thumbnail (gambar yang sama dengan kartu) supaya preview tidak kosong / loncat. */
class FallbackFrames(private val a: FrameProvider, private val b: FrameProvider) : FrameProvider {
    override fun frame(l: Layer): Bitmap? = a.frame(l) ?: if (a.missing(l)) null else b.frame(l)
    override fun missing(l: Layer) = a.missing(l)
}

class ThumbStore(private val scope: CoroutineScope) : FrameProvider {
    val version = mutableIntStateOf(0)
    private val cache = object : android.util.LruCache<String, Bitmap>(96 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    private val pending = HashSet<String>()
    override fun missing(l: Layer) = false
    override fun frame(l: Layer): Bitmap? {
        val m = l.c.m ?: return null; val path = m.thumb ?: return null
        cache.get(path)?.let { return it }
        if (pending.add(path)) scope.launch(Dispatchers.IO) {
            suspend fun publish(b: Bitmap) = withContext(Dispatchers.Main) { cache.put(path, b); version.intValue++ }
            val hd = File("$path.hd")
            val first = runCatching { BitmapFactory.decodeFile(if (hd.exists()) hd.path else path) }.getOrNull() ?: return@launch
            publish(first)
            // thumbnail lama (kecil): buat versi tajam sekali dari file aslinya
            if (!hd.exists() && max(first.width, first.height) < 600) runCatching { sharpThumb(m, hd) }.getOrNull()?.let { publish(it) }
            withContext(Dispatchers.Main) { pending.remove(path) }
        }
        return null
    }
}

/* ================= helpers UI ================= */

@Composable fun statusTop() = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
@Composable fun navBottom() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

@Composable
fun Fab(icon: ImageVector, label: String, visible: Boolean, minimized: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val m = LocalMotion.current; val c = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val sc by animateFloatAsState(if (visible) 1f else 0f, m.bounce(2), label = "fabs")
    val rad by animateDpAsState(if (minimized) 38.dp else 26.dp, m.bounce(2), label = "fabr")
    CompositionLocalProvider(LocalContentColor provides c.onPrimaryContainer) {
        MorphSurface({ hap.click(); onClick() }, modifier.onGloballyPositioned { MorphHub.fabLeft = it.positionInRoot().x }.graphicsLayer { val z = sc.coerceAtLeast(0f); scaleX = z; scaleY = z; translationY = (1f - z) * 28.dp.toPx() }.height(76.dp).defaultMinSize(minWidth = 76.dp),
            rest = rad, pressed = 38.dp, scale = .94f, color = c.primaryContainer, enabled = visible) {
            Row(Modifier.animateContentSize(m.spatial(2)).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(icon, transitionSpec = { scaleIn(m.bounce(2), .2f) togetherWith scaleOut(m.spatial(2), .2f) }, label = "fabi") { ic -> Ic(ic, size = 32.dp) }
                if (!minimized) AnimatedContent(label, transitionSpec = { slideInVertically(m.bounce(2)) { it } togetherWith slideOutVertically(m.spatial(2)) { -it } }, label = "fabl") { tx ->
                    Text(tx, Modifier.padding(start = 12.dp), fontWeight = FontWeight(700), fontSize = 19.sp, maxLines = 1)
                }
            }
        }
    }
}

/** Android photo picker (system UI). The picked files are copied into the new project by [PrepareScreen]; nothing is kept in a media library. */
@Composable
fun rememberNewPicker(onPicked: (List<Uri>) -> Unit): () -> Unit {
    val cb by rememberUpdatedState(onPicked)
    val l = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { if (it.isNotEmpty()) cb(it) }
    return { l.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
}

/* ================= main (satu layar: Proyek + panel samping) ================= */

@Composable
fun MainScreen(app: AppState, openEditor: (Project, Rect?) -> Unit, openNew: (List<Uri>) -> Unit, openSettings: () -> Unit) {
    val scope = rememberCoroutineScope(); val c = MaterialTheme.colorScheme
    val fabMin = remember { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed); val pickNew = rememberNewPicker(openNew)
    val pickTemplate = rememberTemplatePicker()
    val fabMenu = remember { mutableStateOf(false) }
    ModalNavigationDrawer(
        drawerContent = { HomeDrawer(onClose = { scope.launch { drawer.close() } }, onImport = pickNew, onSettings = openSettings) },
        modifier = Modifier.fillMaxSize(), drawerState = drawer, gesturesEnabled = app.homeSel.isEmpty() && !app.homeSearch && !fabMenu.value,
    ) {
        Box(Modifier.fillMaxSize().background(c.surface)) {
            HomeTab(app, openEditor, pickNew, { scope.launch { drawer.open() } }) { fabMin.value = it }
            HomeFab(app, fabMin, fabMenu, pickNew, pickTemplate)
        }
    }
}

/**
 * FAB beranda. Dipisah dari MainScreen supaya perubahan MorphHub.openId (kartu dibuka / halaman dilepas) hanya merekomposisi FAB ini,
 * bukan seluruh beranda. Kemunculan kembali FAB juga ditunda sebentar sampai halaman editor benar-benar lepas, jadi animasinya tidak
 * jatuh di frame yang sama dengan pelepasan editor (frame terberat) yang sebelumnya terlihat sebagai kedip layar.
 */
@Composable
private fun BoxScope.HomeFab(app: AppState, fabMin: State<Boolean>, menu: MutableState<Boolean>, onNew: () -> Unit, onImport: () -> Unit) {
    var settled by remember { mutableStateOf(true) }
    val open = MorphHub.openId != null
    LaunchedEffect(open) { if (open) settled = false else { delay(160); settled = true } }
    val visible = app.homeSel.isEmpty() && !app.homeSearch && !open && settled
    var expanded by menu
    val pagesOpen = MorphHub.pagesOpen
    LaunchedEffect(visible, pagesOpen) { if (!visible || pagesOpen > 0) expanded = false }
    BackHandler(expanded && pagesOpen == 0) { expanded = false }

    val c = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val p by animateFloatAsState(if (expanded) 1f else 0f, LocalMotion.current.bounce(2), label = "fabm")
    val shown = expanded || p > .01f
    val q = p.coerceAtLeast(0f)   // pegas bisa melewati nol; padding / lebar tidak boleh negatif
    val width = androidx.compose.ui.unit.lerp(76.dp, 232.dp, q)

    if (shown) Box(Modifier.fillMaxSize().drawBehind { drawRect(c.scrim, alpha = .56f * p.coerceIn(0f, 1f)) }
        .then(if (expanded) Modifier.pointerInput(Unit) { detectTapGestures { expanded = false } } else Modifier))

    Box(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 40.dp + navBottom()), contentAlignment = Alignment.BottomEnd) {
        // kapsul atas lahir dari balik FAB lalu naik; FAB sendiri melar jadi kapsul bawah
        if (shown) CompositionLocalProvider(LocalContentColor provides c.onSecondaryContainer) {
            MorphSurface({ hap.click(); expanded = false; onImport() },
                Modifier.padding(bottom = 88.dp * q).graphicsLayer { alpha = sstep(.05f, .45f, p) }.height(76.dp).widthIn(min = width),
                rest = 26.dp, pressed = 38.dp, scale = .94f, color = c.secondaryContainer, enabled = expanded) {
                Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(Sym.FileUpload, size = 32.dp)
                    Text("Import Template", Modifier.padding(start = 12.dp), fontWeight = FontWeight(700), fontSize = 19.sp, maxLines = 1)
                }
            }
        }
        Fab(Sym.Add, if (expanded) "New Project" else "Create", visible, fabMin.value && !expanded, Modifier.widthIn(min = width)) {
            if (expanded) { expanded = false; onNew() } else expanded = true
        }
    }
}

/* ---------- panel samping (hamburger) ---------- */

@Composable
private fun DrawerItem(icon: ImageVector, label: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    CompositionLocalProvider(LocalContentColor provides if (selected) c.onSecondaryContainer else c.onSurface) {
        MorphSurface({ hap.tick(); onClick() }, Modifier.fillMaxWidth().height(60.dp), rest = 30.dp, pressed = 18.dp, scale = .97f,
            color = if (selected) c.secondaryContainer else Color.Transparent, align = Alignment.CenterStart) {
            Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Ic(icon)
                Text(label, fontSize = 17.sp, fontWeight = FontWeight(if (selected) 750 else 550), maxLines = 1)
            }
        }
    }
}

@Composable
private fun DrawerLabel(text: String) =
    Text(text, Modifier.padding(start = 22.dp, top = 20.dp, bottom = 6.dp), fontSize = 14.sp, fontWeight = FontWeight(700), color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun DrawerDivider() =
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))

@Composable
private fun HomeDrawer(onClose: () -> Unit, onImport: () -> Unit, onSettings: () -> Unit) {
    val c = MaterialTheme.colorScheme
    // fitur belum ada: UI-nya saja dulu
    val soon = { name: String -> onClose(); Toasts.show("$name coming soon") }
    ModalDrawerSheet(drawerContainerColor = c.surfaceContainerLow, drawerShape = RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp)) {
        Column(Modifier.fillMaxHeight().padding(horizontal = 12.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text("Dinduy Splice", Modifier.padding(start = 22.dp, top = 28.dp, bottom = 24.dp), fontSize = 30.sp, fontWeight = FontWeight(800), letterSpacing = (-.5).sp, color = c.primary, maxLines = 1)
                DrawerItem(Sym.VideoLibrary, "Projects", selected = true) { onClose() }
                DrawerItem(Sym.Layers, "Templates") { soon("Templates") }
                DrawerItem(Sym.FolderShared, "Shared files") { soon("Shared files") }
                DrawerLabel("Folders")
                DrawerItem(Sym.Add, "New folder") { soon("Folders") }
                DrawerDivider()
                DrawerItem(Sym.FileUpload, "New from media") { onClose(); onImport() }
                DrawerItem(Sym.Archive, "Archive") { soon("Archive") }
                DrawerItem(Sym.Delete, "Trash") { soon("Trash") }
            }
            DrawerDivider()
            DrawerItem(Sym.Info, "Info") { onClose(); Toasts.show("Dinduy Splice 0.1 · open-source video editor") }
            DrawerItem(Sym.Settings, "Settings") { onClose(); onSettings() }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
fun TrackFab(st: LazyStaggeredGridState, onMin: (Boolean) -> Unit) {
    LaunchedEffect(st) {
        var last = 0
        snapshotFlow { st.firstVisibleItemIndex * 100000 + st.firstVisibleItemScrollOffset }.collectLatest { v ->
            // auto-scroll tak terlihat saat halaman (editor) masih terbuka / menutup: jangan ubah ukuran FAB di tengah morph (itu ikut memicu relayout & kedip)
            if (MorphHub.pagesOpen > 0 || MorphHub.busy) { last = v; return@collectLatest }
            if (v > last + 3 && v > 70) onMin(true) else if (v < last - 3 || v < 20) onMin(false); last = v
        }
    }
}

/* ---------- Home ---------- */

enum class CardKind { Hero, Grid, Row, Pager }
class CardTone(val bg: Color, val on: Color)

@Composable
fun HomeTab(app: AppState, openEditor: (Project, Rect?) -> Unit, onNew: () -> Unit, onMenu: () -> Unit, onFabMin: (Boolean) -> Unit) {
    val st = rememberLazyStaggeredGridState(); val list = app.homeList; val mo = LocalMotion.current
    val c = MaterialTheme.colorScheme; val dn = LocalDensity.current.density
    TrackFab(st, onFabMin)
    LaunchedEffect(Unit) { delay(1600); app.homeIntroDone = true }
    val all = app.projects; val q = app.homeQuery.trim(); val searching = app.homeSearch
    val found = if (q.isEmpty()) all else all.filter { it.name.contains(q, ignoreCase = true) }
    val allR = rememberUpdatedState(all); val foundR = rememberUpdatedState(found); val searchR = rememberUpdatedState(searching)
    // jumlah halaman dibaca dari state TERBARU; posisi carousel dijepit kalau proyek berkurang
    val car = remember { CarouselState() }
    val scope = rememberCoroutineScope()
    SideEffect { car.count = all.take(3).size; car.clamp() }
    DisposableEffect(st, car) {
        MorphHub.reveal = { id, animated ->
            // true = ada yang bergeser (urutan, pager, scroll): pemanggil perlu memberi layout waktu diam. false = semuanya sudah di tempatnya -> menutup bisa mulai SEKETIKA
            var moved = false
            // 0) saat menutup: urutan proyek baru (kartu yang diedit pindah ke depan) bisa terlambat sampai ke komposisi. Kalau reveal memakai daftar lama, pager Continue
            //    baru menyusun ulang kartu SAAT morph sudah jalan (kartu ke-3 loncat di akhir, kartu ke-2 menumpuk / nama telat muncul). Tunggu hanya kalau HomeTab memang belum memakai daftar terbaru.
            if (!animated && allR.value !== app.projects) {
                kotlinx.coroutines.withTimeoutOrNull(500) { snapshotFlow { allR.value === app.projects }.first { it } }
                androidx.compose.runtime.withFrameNanos { }
                moved = true
            }
            val a = app.projects; val pi = a.take(3).indexOfFirst { it.id == id }
            val inResume = !searchR.value && pi >= 0
            // indeks item di grid: resume(0), judul "Other"(1), lalu kartu lain (2+); mode cari: langsung daftar hasil
            val idx = if (searchR.value) foundR.value.indexOfFirst { it.id == id } else if (inResume) 0 else a.drop(3).indexOfFirst { it.id == id }.let { if (it < 0) -1 else 2 + it }
            if (idx >= 0) {
                // 1) item tujuan harus benar-benar ter-compose di grid (bukan sisa kartu lama yang masih menempel): cek lewat key
                val key: Any = if (inResume) "resume" else id
                var jumped = false
                if (st.layoutInfo.visibleItemsInfo.none { it.key == key }) { st.scrollToItem(idx); jumped = true; moved = true; androidx.compose.runtime.withFrameNanos { } }
                // 2) Continue: pager harus di halaman tujuan DAN kartunya tepat di tengah. Urutan pager baru bisa terlambat berlaku setelah urutan daftar berubah
                //    (kartu ke-3 pindah ke depan), jadi kalau belum pas: ulangi sampai posisinya benar. Kalau SUDAH pas, tidak ada satu frame pun yang dibuang.
                if (inResume) {
                    fun pagerOk(): Boolean {
                        val ci = MorphHub.cards[id]; val cb = if (ci?.kind == CardKind.Pager) ci.bounds() else null
                        return kotlin.math.abs(car.pos - pi) < .002f && cb != null && MorphHub.winW > 0f && kotlin.math.abs(cb.center.x - MorphHub.winW / 2f) < 3f
                    }
                    if (!pagerOk()) {
                        moved = true
                        var k = 0
                        while (k++ < 14) { car.jump(pi); androidx.compose.runtime.withFrameNanos { }; if (pagerOk()) break }
                    }
                } else {
                    var n = 0
                    while (n++ < 8 && MorphHub.cards[id]?.kind == CardKind.Pager) { moved = true; androidx.compose.runtime.withFrameNanos { } }   // sisa kartu Continue lama
                }
                fun bounds() = MorphHub.cards[id]?.bounds?.invoke()?.takeIf { it.width > 1f && it.height > 1f }
                var b = bounds()
                val sb = MorphHub.bottomFor(b)   // tujuan: bebas FAB. Saat membuka (terlihat) pemicunya lebih longgar supaya kartu yang sudah jelas terlihat tidak ikut tergeser.
                if (b != null && (b.bottom < MorphHub.safeTop || b.top > MorphHub.safeBottom)) jumped = true   // sepenuhnya di luar zona aman -> taruh di tengah
                if (b != null && sb > MorphHub.safeTop && (jumped || !MorphHub.inSafe(b, strict = true))) {
                    val zoneH = sb - MorphHub.safeTop
                    // loncat = taruh di tengah zona aman; hanya terpotong = geser sampai utuh (atas terpotong -> turun, bawah terpotong -> naik sampai lega dari FAB)
                    val dy = if (jumped) b.center.y - (MorphHub.safeTop + sb) / 2f
                        else if (b.height >= zoneH || b.top < MorphHub.safeTop) b.top - MorphHub.safeTop else b.bottom - sb
                    if (kotlin.math.abs(dy) > .5f) {
                        moved = true
                        if (animated) st.animateScrollBy(dy, tween(180, easing = androidx.compose.animation.core.FastOutSlowInEasing)) else st.scrollBy(dy)
                    }
                }
                // 3) tunggu layout BENAR-BENAR diam, tapi HANYA kalau tadi ada yang bergeser (posisi item + pager + kartu tujuan sama selama 2 frame berturut-turut)
                if (!animated) {
                    if (moved) {
                        var last: List<Any?>? = null; var same = 0; var t = 0
                        while (t++ < 24 && same < 2) {
                            androidx.compose.runtime.withFrameNanos { }
                            val sig: List<Any?> = st.layoutInfo.visibleItemsInfo.map { it.key to it.offset } + listOf(car.pos, MorphHub.cards[id]?.bounds?.invoke())
                            if (sig == last) same++ else same = 0
                            last = sig
                        }
                    }
                } else androidx.compose.runtime.withFrameNanos { }
            }
            moved
        }
        // PRE-WARM: selama editor terbuka dan urutan proyek berubah (autosave memindahkan proyek ke depan), beranda dirapikan DI BELAKANG editor sekarang juga
        // (pager ke kartu itu, scroll). Saat editor ditutup semuanya sudah di tempatnya, jadi animasi menutup mulai tanpa jeda.
        val warm = scope.launch {
            var base: List<String>? = null
            snapshotFlow { if (MorphHub.openId != null && !MorphHub.closing) app.projects.map { it.id } else null }.collectLatest { ids ->
                if (ids == null) { base = null; return@collectLatest }
                if (base == null) { base = ids; return@collectLatest }   // emisi pertama sesi ini = urutan saat editor dibuka
                if (ids == base) return@collectLatest
                base = ids
                val id = MorphHub.openId ?: return@collectLatest
                MorphHub.reveal?.invoke(id, false)
            }
        }
        onDispose { warm.cancel(); if (MorphHub.reveal != null) MorphHub.reveal = null }
    }
    val dnH = LocalDensity.current.density; val topInset = statusTop(); val botInset = navBottom()
    Box(Modifier.fillMaxSize().onGloballyPositioned {
        val bb = it.boundsInRoot()
        MorphHub.safeTop = bb.top + (topInset + 80.dp).value * dnH
        MorphHub.safeBottom = bb.bottom - (botInset + 16.dp).value * dnH
        MorphHub.safeBottomFab = bb.bottom - (botInset + 128.dp).value * dnH
    }) {
        // 2 kolom = staggered: tinggi kartu mengikuti rasio video, susunannya jadi dinamis / organik
        LazyVerticalStaggeredGrid(StaggeredGridCells.Fixed(if (list) 1 else 2), Modifier.fillMaxSize(), st,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop() + 80.dp, bottom = 184.dp + navBottom()),
            verticalItemSpacing = 12.dp, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!searching) {
                if (app.loaded && all.isEmpty()) item(key = "empty", span = StaggeredGridItemSpan.FullLine) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ShapeIcon("cookie", c.primaryContainer, Modifier.size(120.dp))
                        Text("No projects yet", fontWeight = FontWeight(750), fontSize = 22.sp, modifier = Modifier.padding(top = 10.dp))
                        Text("Tap New project to start cutting.", fontSize = 14.sp, color = c.onSurfaceVariant)
                    }
                }
                if (all.isNotEmpty()) item(key = "resume", span = StaggeredGridItemSpan.FullLine) { Reveal(0, play = !app.homeIntroDone) { ResumeSection(app, all.take(3), car, openEditor) } }
                // 3 proyek terbaru sudah ada di "Continue"; sisanya di bawah (satu proyek hanya punya satu kartu, supaya morph ke editor tidak bentrok)
                val rest = all.drop(3)
                if (rest.isNotEmpty()) {
                    item(key = "rest", span = StaggeredGridItemSpan.FullLine) {
                        Text("Other projects", Modifier.fillMaxWidth().padding(start = 4.dp, top = 28.dp, bottom = 8.dp), fontSize = 26.sp, fontWeight = FontWeight(800), letterSpacing = (-.6).sp, maxLines = 1)
                    }
                    items(rest, key = { it.id }) { p -> HomeCard(app, p, if (list) CardKind.Row else CardKind.Grid, listAnim(mo), openEditor) }
                }
            } else {
                if (found.isEmpty()) item(key = "none", span = StaggeredGridItemSpan.FullLine) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 72.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Ic(Sym.SearchOff, tint = c.onSurfaceVariant, size = 56.dp)
                        Text("No projects found", fontWeight = FontWeight(750), fontSize = 20.sp, modifier = Modifier.padding(top = 6.dp))
                        Text("Try another keyword.", fontSize = 14.sp, color = c.onSurfaceVariant)
                    }
                } else items(found, key = { it.id }) { p -> HomeCard(app, p, if (list) CardKind.Row else CardKind.Grid, listAnim(mo), openEditor) }
            }
        }
        Box(Modifier.align(Alignment.TopStart)) { HomeHeader(app, onMenu) }
    }
}

/**
 * Animasi susunan daftar "Other projects". Elemen animateItem HARUS tetap terpasang dengan bentuk yang sama sebelum, selama, dan sesudah editor:
 * dulu semua spec-nya di-null-kan selagi editor terbuka lalu dipasang lagi (dengan fade) tepat saat halaman dilepas. Tanpa fade masuk sama sekali,
 * dan fade keluar instan, kartu tidak pernah bisa jadi transparan sekejap. Hanya pegas pindah posisi yang dimatikan selagi ada halaman.
 */
@Composable
private fun LazyStaggeredGridItemScope.listAnim(mo: Motion): Modifier =
    Modifier.animateItem(fadeInSpec = null, placementSpec = if (MorphHub.pagesOpen > 0) null else mo.spatial(2), fadeOutSpec = androidx.compose.animation.core.snap())

@Composable
private fun HomeCard(app: AppState, p: Project, kind: CardKind, mod: Modifier, openEditor: (Project, Rect?) -> Unit) {
    val sel = app.homeSel; val hap = LocalHaptics.current
    ProjectCard(app, p, p.id in sel, kind, sel.isNotEmpty(), mod, onLong = { sel.add(p.id); hap.heavy() }) { r ->
        if (sel.isNotEmpty()) { if (p.id in sel) sel.remove(p.id) else sel.add(p.id) } else openEditor(p, r)
    }
}

/**
 * Posisi carousel Continue: satu angka kontinu `pos` (0 = kartu pertama di tengah). Jari menggeser `pos` 1:1, lepas jari = SATU
 * animasi kubik Hermite yang kecepatan awalnya sama dengan kecepatan jari dan kecepatan akhirnya 0 (tanpa pegas, tanpa overshoot,
 * tanpa sambungan "fling lalu snap" yang dulu terasa tersendat di antara dua kartu).
 */
class CarouselState {
    var pos by mutableFloatStateOf(0f)
    var count by mutableIntStateOf(0)
    var job: Job? = null
    private val hi get() = (count - 1).coerceAtLeast(0).toFloat()

    fun jump(page: Int) { job?.cancel(); pos = page.toFloat() }
    fun clamp() { if (pos > hi) pos = hi; if (pos < 0f) pos = 0f }
    /** d dalam satuan halaman; di luar ujung gerak melambat (karet) */
    fun drag(d: Float) {
        val out = (pos <= 0f && d < 0f) || (pos >= hi && d > 0f)
        pos = (pos + if (out) d * .35f else d).coerceIn(-.4f, hi + .4f)
    }
    /** v = kecepatan dalam halaman / detik; [to] = halaman tujuan pasti (ketuk), null = dihitung dari posisi + kecepatan */
    suspend fun settle(v: Float, to: Int? = null) {
        val x0 = pos
        val target = (to ?: (x0 + v * .16f).roundToInt()).coerceIn(0, hi.toInt()).toFloat()
        val d = target - x0
        if (abs(d) < .0005f) { pos = target; return }
        // kecepatan yang melawan arah tujuan dibuang (tidak mundur dulu); durasi dibatasi supaya kurva tetap monoton (tanpa overshoot)
        val v0 = if (v * d > 0f) v.coerceIn(-14f, 14f) else 0f
        var t = (.30f + .16f * abs(d)).coerceIn(.26f, .56f)
        if (abs(v0) > .01f) t = minOf(t, 3f * abs(d) / abs(v0)).coerceAtLeast(.18f)
        androidx.compose.animation.core.animate(0f, 1f, animationSpec = tween((t * 1000).toInt(), easing = androidx.compose.animation.core.LinearEasing)) { u, _ ->
            val u2 = u * u; val u3 = u2 * u
            pos = (2f * u3 - 3f * u2 + 1f) * x0 + (u3 - 2f * u2 + u) * t * v0 + (-2f * u3 + 3f * u2) * target
        }
        pos = target
    }
}

/** Lebar penuh sampai tepi layar: mengabaikan padding horizontal [h] dari induk (kartu carousel boleh keluar dari wadah). */
private fun Modifier.bleed(h: Dp): Modifier = layout { m, c ->
    val e = h.roundToPx(); val w = c.maxWidth + 2 * e
    val p = m.measure(c.copy(minWidth = w, maxWidth = w))
    layout(c.maxWidth, p.height) { p.place(-e, 0) }
}

/** Kotak yang selalu pas (contain) di ruang yang tersedia dengan rasio [ratio] (dibaca di fase layout: animasi rasio tidak merekomposisi). */
private fun Modifier.fitRatio(ratio: () -> Float): Modifier = layout { m, c ->
    val r = ratio().coerceAtLeast(.1f)
    var w = c.maxWidth; var h = (w / r).roundToInt()
    if (h > c.maxHeight) { h = c.maxHeight; w = (h * r).roundToInt() }
    w = w.coerceAtLeast(1); h = h.coerceAtLeast(1)
    val p = m.measure(Constraints.fixed(w, h)); layout(w, h) { p.place(0, 0) }
}

/**
 * "Continue": 3 proyek terbaru sebagai carousel fokus (Material 3 Expressive).
 * Wadah (bingkai) tetap membungkus, tetapi kartu TIDAK dikurung di dalamnya: kartu tetangga keluar dari wadah sampai tepi layar.
 * Kartu tengah penuh, tetangga mengecil dan meredup mengikuti jari. Ketuk tetangga = geser ke tengah, ketuk kartu tengah = buka.
 */
@Composable
private fun ResumeSection(app: AppState, ps: List<Project>, car: CarouselState, openEditor: (Project, Rect?) -> Unit) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val cfg = LocalConfiguration.current; val sel = app.homeSel; val dn = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val cardW = minOf(cfg.screenWidthDp * .72f, 320f).dp
    val maxH = minOf(cardW.value * 16f / 9f, cfg.screenHeightDp * .56f)
    // tinggi baris = kartu tertinggi dari ketiganya: tetap selama digeser (grid di bawahnya tidak ikut layout ulang)
    val rowH = (ps.maxOfOrNull { minOf(cardW.value / cardRatio(it, CardKind.Pager), maxH) } ?: maxH).dp
    val stepPx = (cardW.value * (1f + .86f) / 2f + 12f) * dn
    val last = (ps.size - 1).coerceAtLeast(0)
    val page by remember(ps.size) { derivedStateOf { car.pos.roundToInt().coerceIn(0, last) } }
    LaunchedEffect(car) { snapshotFlow { car.pos.roundToInt() }.drop(1).collect { hap.tick() } }
    Column(Modifier.fillMaxWidth()) {
        Text("Continue", Modifier.padding(start = 4.dp, bottom = 22.dp), fontSize = 34.sp, fontWeight = FontWeight(800), letterSpacing = (-1.1).sp, maxLines = 1)
        Box(Modifier.fillMaxWidth().height(rowH).bleed(16.dp)
            .draggable(rememberDraggableState { d -> car.drag(-d / stepPx) }, Orientation.Horizontal,
                onDragStarted = { car.job?.cancel() },
                onDragStopped = { v -> car.job?.cancel(); car.job = scope.launch { car.settle(-v / stepPx) } }),
            Alignment.Center) {
            ps.forEachIndexed { i, p ->
                key(p.id) {
                    val fan = Modifier.width(cardW).height(rowH).graphicsLayer {
                        // o: 0 = di tengah, > 0 = kartu di kanan, < 0 = di kiri (digeser lewat layer, tanpa layout ulang tiap frame)
                        val o = i - car.pos
                        val a = abs(o).coerceIn(0f, 1f); val s2 = 1f - .14f * a
                        translationX = o * stepPx; scaleX = s2; scaleY = s2; alpha = 1f - .4f * a
                    }
                    Box(fan, Alignment.Center) {
                        // kartu selalu 4:3 (video di-crop / cover di tengah), tanpa bingkai
                        val ratio = cardRatio(p, CardKind.Pager)
                        // KETIGA kartu bergerak bersamaan (bukan cuma yang di tengah); render frame sudah boleh jalan selama home terlihat
                        val warm = MorphHub.pagesOpen == 0
                        val play = warm && sel.isEmpty()
                        ProjectCard(app, p, p.id in sel, CardKind.Pager, sel.isNotEmpty() || i != page, Modifier.fitRatio { ratio }, play = play, warm = warm, onLong = { sel.add(p.id); hap.heavy() }) { r ->
                            if (sel.isNotEmpty()) { if (p.id in sel) sel.remove(p.id) else sel.add(p.id) }
                            else if (r == null) { hap.tick(); car.job?.cancel(); car.job = scope.launch { car.settle(0f, i) } }
                            else openEditor(p, r)
                        }
                    }
                }
            }
        }
        // judul di bawah video (tidak menimpa gambar), bergeser & melebur mengikuti jari
        Box(Modifier.fillMaxWidth().padding(top = 16.dp), Alignment.TopCenter) {
            ps.forEachIndexed { i, p ->
                key(p.id) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).graphicsLayer {
                        val o = i - car.pos
                        alpha = (1f - abs(o) * 2f).coerceIn(0f, 1f); translationX = o * 72.dp.toPx()
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(p.name, fontSize = 22.sp, fontWeight = FontWeight(780), letterSpacing = (-.4).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${rel(p.ts)} · ${fmtS(p.dur())}", Modifier.padding(top = 2.dp), color = c.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(550), maxLines = 1)
                    }
                }
            }
        }
        if (ps.size > 1) Canvas(Modifier.fillMaxWidth().padding(top = 14.dp).height(18.dp)
            .pointerInput(ps.size) {
                detectTapGestures { off ->
                    val slot = 24.dp.toPx(); val x0 = (size.width - slot * ps.size) / 2f
                    val i = ((off.x - x0) / slot).toInt().coerceIn(0, ps.size - 1)
                    hap.tick(); car.job?.cancel(); car.job = scope.launch { car.settle(0f, i) }
                }
            }) {
            // indikator kontinu: pil memanjang mengikuti posisi carousel (bukan lompat per halaman)
            val slot = 24.dp.toPx(); val x0 = (size.width - slot * ps.size) / 2f; val h = 8.dp.toPx(); val cy = size.height / 2f
            for (i in ps.indices) {
                val f = (1f - abs(car.pos - i)).coerceIn(0f, 1f); val w = 8.dp.toPx() + 16.dp.toPx() * f
                drawRoundRect(androidx.compose.ui.graphics.lerp(c.outline.copy(alpha = .55f), c.primary, f),
                    Offset(x0 + slot * i + (slot - w) / 2f, cy - h / 2f), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(h / 2f))
            }
        }
    }
}

/** First-launch reveal: fade + rise + scale with a spring, staggered by [index]. After the intro has played, content just appears (no replay while scrolling). */
@Composable
fun Reveal(index: Int, modifier: Modifier = Modifier, play: Boolean = true, content: @Composable () -> Unit) {
    val m = LocalMotion.current
    val a = remember { Animatable(if (play) 0f else 1f) }
    LaunchedEffect(Unit) { if (a.value < 1f) { delay(110L + 70L * index); a.animateTo(1f, m.bounce(3)) } }
    Box(modifier.graphicsLayer {
        val q = a.value
        alpha = (q * 1.8f).coerceIn(0f, 1f); translationY = (1f - q) * 36.dp.toPx()
        val k = .94f + .06f * q; scaleX = k; scaleY = k
    }) { content() }
}

/* ---------- header: hamburger + kapsul pencarian (morphing) ---------- */

@Composable
private fun HomeHeader(app: AppState, onMenu: () -> Unit) {
    val m = LocalMotion.current; val c = MaterialTheme.colorScheme; val sel = app.homeSel
    Box(Modifier.fillMaxWidth().background(c.surface).padding(top = statusTop()).height(72.dp)) {
        AnimatedContent(sel.isNotEmpty(), Modifier.fillMaxSize(), label = "hdr",
            transitionSpec = { (slideInVertically(m.spatial(2)) { if (targetState) it else -it } + fadeIn()) togetherWith (slideOutVertically(m.spatial(2)) { if (targetState) -it else it } + fadeOut()) }) { s ->
            if (!s) SearchCapsule(app, onMenu)
            else Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IBtn(Sym.Close, { sel.clear() })
                Text("${sel.size} selected", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight(750))
                IBtn(Sym.ContentCopy, { app.duplicate(sel.toList()); sel.clear(); })
                IBtn(Sym.Delete, { val n = sel.size; app.delete(sel.toList()); sel.clear(); Toasts.show("$n deleted") })
            }
        }
    }
}

/**
 * Kapsul pencarian. Diam: hamburger (tanpa latar) di kiri, kapsul di tengah, tombol grid/list di kanan.
 * Aktif: kapsul MELAR memenuhi lebar (hamburger & tombol kanan memudar keluar), ikon cari berputar jadi panah kembali, kolom ketik muncul.
 */
@Composable
private fun SearchCapsule(app: AppState, onMenu: () -> Unit) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val active = app.homeSearch; val list = app.homeList
    val pA = animateFloatAsState(if (active) 1f else 0f, m.spatial(3), label = "sp")
    val focus = remember { FocusRequester() }; val kb = LocalSoftwareKeyboardController.current
    LaunchedEffect(active) { if (active) { withFrameNanos { }; withFrameNanos { }; runCatching { focus.requestFocus() } } else kb?.hide() }
    fun close() { app.homeSearch = false; app.homeQuery = "" }
    BackHandler(active && MorphHub.pagesOpen == 0) { close() }
    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        val p = pA.value.coerceIn(0f, 1f); val side = (56f * (1f - p)).dp
        Row(Modifier.fillMaxSize().padding(vertical = 8.dp).padding(start = side, end = side).clip(CircleShape)
            .background(androidx.compose.ui.graphics.lerp(c.surfaceContainerHigh, c.surfaceContainerHighest, p))
            .then(if (!active) Modifier.clickable { hap.tick(); app.homeSearch = true } else Modifier), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(56.dp).fillMaxHeight().then(if (active) Modifier.clickable { close() } else Modifier), Alignment.Center) {
                Ic(Sym.Search, Modifier.graphicsLayer { alpha = 1f - p; rotationZ = -90f * p }, c.onSurfaceVariant)
                Ic(Sym.ArrowBack, Modifier.graphicsLayer { alpha = p; rotationZ = 90f * (1f - p) }, c.onSurface)
            }
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.CenterStart) {
                if (app.homeQuery.isEmpty()) Text("Search projects", color = c.onSurfaceVariant, fontSize = 16.sp, fontWeight = FontWeight(500), maxLines = 1)
                androidx.compose.foundation.text.BasicTextField(app.homeQuery, { app.homeQuery = it.take(60) }, Modifier.fillMaxWidth().focusRequester(focus), enabled = active, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontFamily = UiFont, color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight(500)),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { kb?.hide() }))
            }
            if (active && app.homeQuery.isNotEmpty()) IBtn(Sym.Close, { app.homeQuery = "" }) else Spacer(Modifier.width(12.dp))
        }
        IBtn(Sym.Menu, { hap.tick(); onMenu() }, Modifier.align(Alignment.CenterStart).graphicsLayer { alpha = 1f - p; translationX = -24.dp.toPx() * p }, enabled = !active)
        IBtn(if (list) Sym.GridView else Sym.ViewAgenda, { app.homeList = !list; hap.tick() },
            Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = 1f - p; translationX = 24.dp.toPx() * p }, enabled = !active)
    }
}

private fun thumbRect(lc: LayoutCoordinates?, p: Project, pad: Float, cover: Boolean = false): Rect? {
    val b = lc?.takeIf { it.isAttached }?.boundsInRoot() ?: return null
    val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
    val k = if (cover) max((b.width - pad * 2) / W, (b.height - pad * 2) / H) else min((b.width - pad * 2) / W, (b.height - pad * 2) / H)
    return if (k > 0f) Rect(b.center.x - W * k / 2, b.center.y - H * k / 2, b.center.x + W * k / 2, b.center.y + H * k / 2) else null
}

@Composable
fun ProjectCard(app: AppState, p: Project, selected: Boolean, kind: CardKind, selecting: Boolean, modifier: Modifier, play: Boolean = false, warm: Boolean = play, onLong: () -> Unit, onClick: (Rect?) -> Unit) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current; val dn = LocalDensity.current.density
    val holder = remember { arrayOfNulls<LayoutCoordinates>(1) }; val thumbH = remember { arrayOfNulls<LayoutCoordinates>(1) }; val badgeH = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState()
    val rest = when (kind) { CardKind.Hero -> 36f; CardKind.Pager -> 28f; else -> 22f }
    val motion = if (kind == CardKind.Pager) rememberMotion(p, play, warm) else null
    val cover = kind == CardKind.Pager
    val r by animateFloatAsState(if (selected) 22f else if (pr) 16f else rest, m.bounce(1), label = "r")
    val sc by animateFloatAsState(if (selected || pr) .97f else 1f, m.bounce(1), label = "sc")
    val chk by animateFloatAsState(if (selected) 1f else 0f, m.bounce(1), label = "chk")
    // tinggi well mengikuti rasio video; berubah mulus kalau rasio kanvas diganti di editor
    val ratioA = animateFloatAsState(cardRatio(p, kind), m.spatial(2), label = "ratio")
    // tanpa bingkai: kartu grid / list menyatu dengan latar halaman; kartu Continue = warna kanvasnya sendiri
    val tone0 = when (kind) {
        CardKind.Hero -> CardTone(c.primaryContainer, c.onPrimaryContainer)
        CardKind.Pager -> CardTone(Color(p.canvas.bg), c.onSurface)
        else -> CardTone(c.surface, c.onSurface)
    }
    val bg by androidx.compose.animation.animateColorAsState(if (selected) c.primary else tone0.bg, tween(300), label = "bg")
    val on by androidx.compose.animation.animateColorAsState(if (selected) c.onPrimary else tone0.on, tween(300), label = "on")
    val shape = RoundedCornerShape(r.coerceAtLeast(0f).dp)
    val myRect = remember { arrayOfNulls<Rect>(1) }
    val scope = rememberCoroutineScope()
    // koordinat kartu DI LUAR graphicsLayer sendiri: tidak ikut skala tekan (.97), tidak ikut terdorong morph -> rect asli yang stabil
    val outer = remember { arrayOfNulls<LayoutCoordinates>(1) }
    fun cardB(): Rect? = outer[0]?.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { it.width > 1f && it.height > 1f }
    /** rect anak (thumb / badge) dikembalikan ke ukuran tanpa skala tekan, di sekitar pusat kartu */
    fun unp(b: Rect?): Rect? {
        b ?: return null; val cb = cardB() ?: return b; val k = 1f / sc.coerceAtLeast(.5f); if (k < 1.001f) return b
        val cx = cb.center.x; val cy = cb.center.y
        return Rect(cx + (b.left - cx) * k, cy + (b.top - cy) * k, cx + (b.right - cx) * k, cy + (b.bottom - cy) * k)
    }
    val wellDp = when (kind) { CardKind.Hero -> 26f; CardKind.Pager -> 28f; CardKind.Row -> 24f; else -> 22f }
    val wellColor = c.surfaceContainerHigh
    // info terkini untuk morph balik (mis. project baru yang ditutup dari editor)
    val info = remember { CardInfo() }
    // wadah morph kartu carousel (cover) diisi warna PERMUKAAN halaman, bukan warna kanvas proyek (sering hitam): sisi wadah yang sekejap lebih lebar dari preview terbang
    // (tiap sisi punya pegas sendiri) dulu tampak sebagai garis / latar hitam di mode terang. Gambar cover memenuhi kartu, jadi warna ini tidak pernah terlihat di keadaan diam.
    val fillC = if (cover) c.surface else bg
    info.color = { fillC }; info.radius = { (if (selected) 22f else rest) * dn }; info.list = kind == CardKind.Row
    info.bounds = { cardB() }; info.kind = kind
    info.thumbR = {
        val w = unp(thumbH[0]?.takeIf { it.isAttached }?.boundsInRoot()); val t = unp(thumbRect(thumbH[0], p, 0f, cover))
        // cover: gambar selalu memenuhi kartu, sudutnya = sudut kartu
        if (cover) { if (w != null) wellDp * dn else 0f }
        else if (w != null && t != null && kotlin.math.abs(w.width - t.width) < 2f && kotlin.math.abs(w.height - t.height) < 2f) wellDp * dn else 0f
    }
    // badge durasi digambar di LAPISAN ATAS preview yang terbang (bukan di dalam ghost), supaya urutan lapisannya sama dengan saat diam
    val badgeC: @Composable () -> Unit = { ChipPill(fmtS(p.dur()), Modifier, c.inverseSurface.copy(alpha = .8f), c.inverseOnSurface) }
    info.badge = if (kind == CardKind.Row || kind == CardKind.Pager) null else badgeC
    info.well = { unp(thumbH[0]?.takeIf { it.isAttached }?.boundsInRoot()) }
    info.wellR = { wellDp * dn }; info.wellColor = { wellColor }
    info.badgeRect = { unp(badgeH[0]?.takeIf { it.isAttached }?.boundsInRoot()) }
    // ghost = hanya "chrome" kartu (teks, tombol): well & preview digambar oleh lapisan preview terbang, jadi tidak ada dua lapisan yang bertumpuk
    info.ghost = { CardBody(kind, p, CardTone(bg, on), 0f, { cardRatio(p, kind) }, Modifier, Modifier, false, ghost = true) {} }
    info.ghostT = { CardBody(kind, p, CardTone(bg, on), 0f, { cardRatio(p, kind) }, Modifier, Modifier, false) { ProjectThumb(app, p, Modifier.fillMaxSize(), cover) } }
    info.ghostW = { CardBody(kind, p, CardTone(bg, on), 0f, { cardRatio(p, kind) }, Modifier, Modifier, false, text = false) { ProjectThumb(app, p, Modifier.fillMaxSize(), cover) } }
    info.thumb = { unp(thumbRect(thumbH[0], p, 0f, cover)) }
    info.clip = { if (cover) unp(thumbH[0]?.takeIf { it.isAttached }?.boundsInRoot()) else null }
    androidx.compose.runtime.DisposableEffect(p.id) { MorphHub.cards[p.id] = info; onDispose { if (MorphHub.cards[p.id] === info) { MorphHub.cards.remove(p.id); MorphHub.live.remove(p.id) } } }
    Box(modifier.onGloballyPositioned {
            outer[0] = it
            // rect asli kartu (tanpa skala tekan / dorongan morph), selalu segar: kartu sumber morph terus melapor (bergeser setelah diedit / digulir) supaya wadah menutup ke tempat yang benar
            if (it.isAttached) { val b = it.boundsInRoot(); if (b.width > 1f && b.height > 1f) { myRect[0] = b; if (MorphHub.openId == null || MorphHub.openId == p.id) MorphHub.live[p.id] = b } }
        }.graphicsLayer {
        scaleX = sc; scaleY = sc
        // project lain membuka: kartu ini didorong oleh sisi wadah karet yang melebar (ikut melar & memantul), sedikit mengecil dan memudar
        val oid = MorphHub.openId
        if (oid == p.id) alpha = if (MorphHub.landed && MorphHub.cards[p.id] === info) 1f else 0f   // kartu ini sumber morph: wadah yang menggambarnya, jangan dobel (kecuali sudah mendarat: tampil di bawah wadah sebelum halaman dilepas)
        else if (oid != null) {
            val pp = MorphHub.openP.value.coerceIn(0f, 1f); val orc = MorphHub.openRect
            // posisi SEGAR dibaca tiap frame dari koordinat di luar layer ini (bukan salinan lama): daftar / carousel bisa saja bergeser atau berubah urutan selama editor menutupi layar
            val me = cardB() ?: myRect[0]
            if (me != null && orc != null && MorphHub.winW > 0f) {
                val cr = MorphHub.rubber.rect(orc, MorphHub.winW, MorphHub.winH); val gap = 10f * dn; val eps = 4f * dn
                // layer induk (kipas carousel) bisa mengecil: dorongan dalam px layar harus dibagi skalanya supaya kartu benar-benar keluar
                val ow = outer[0]?.size?.width?.toFloat() ?: 0f; val ps0 = if (ow > 1f) (me.width / ow).coerceIn(.3f, 1.5f) else 1f
                val above = me.bottom <= orc.top + eps; val below = me.top >= orc.bottom - eps
                if (!above && !below) translationX = (if (me.center.x < orc.center.x) min(0f, cr.left - gap - me.right) else max(0f, cr.right + gap - me.left)) / ps0
                else translationY = (if (above) min(0f, cr.top - gap - me.bottom) else max(0f, cr.bottom + gap - me.top)) / ps0
                val k = 1f - .05f * pp; scaleX = sc * k; scaleY = sc * k; alpha = 1f - .55f * pp
            }
        }
    }.clip(shape).background(bg).onGloballyPositioned {
            holder[0] = it
        }
        .combinedClickable(src, null, onLongClick = onLong, onClick = {
            if (selecting) onClick(null) else {
                fun go() {
                    // semua rect diambil dalam keadaan TANPA skala tekan: wadah mulai persis dari ukuran kartu diam, bukan kartu yang mengecil 3%
                    MorphHub.rect = info.well() ?: unp(thumbRect(thumbH[0], p, 0f, cover))
                    MorphHub.color = fillC; MorphHub.radius = rest * dn; MorphHub.ghost = info.ghost; MorphHub.list = kind == CardKind.Row
                    MorphHub.badge = info.badge; MorphHub.badgeRect = info.badgeRect()
                    MorphHub.liveFrame = motion?.frame?.value?.let { runCatching { it.copy(it.config ?: Bitmap.Config.RGB_565, false) }.getOrNull() }   // salinan: bitmap pemutar dipakai ulang (inBitmap)
                    onClick(cardB())
                }
                // kartu terpotong tepi atas / bawah / header: geser cepat dulu sampai penuh terlihat, baru buka (morph mulai dari kartu utuh)
                if (MorphHub.inSafe(cardB(), strict = true)) go() else scope.launch { MorphHub.busy = true; try { MorphHub.reveal?.invoke(p.id, true) } finally { MorphHub.busy = false }; go() }
            }
        })) {
        CardBody(kind, p, CardTone(bg, on), chk, { ratioA.value }, Modifier.onGloballyPositioned { thumbH[0] = it }, Modifier.onGloballyPositioned { badgeH[0] = it }, true) {
            ProjectThumb(app, p, Modifier.fillMaxSize(), cover)
            if (motion != null) Canvas(Modifier.fillMaxSize()) {
                val b = motion.frame.value ?: return@Canvas
                val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { alpha = (motion.alpha.floatValue * 255).toInt() }
                // cover: frame (rasio asli) memenuhi kartu 4:3, kelebihannya terpotong rata tengah; sama persis dengan gambar diam & preview terbang
                val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
                val k = if (cover) max(size.width / W, size.height / H) else min(size.width / W, size.height / H)
                val dw = W * k; val dh = H * k; val l = (size.width - dw) / 2f; val t = (size.height - dh) / 2f
                drawIntoCanvas { it.nativeCanvas.drawBitmap(b, null, android.graphics.RectF(l, t, l + dw, t + dh), paint) }
            }
        }
    }
}

@Composable
private fun ChipPill(text: String, modifier: Modifier, bg: Color, fg: Color) =
    Text(text, modifier.clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 9.dp, vertical = 3.dp), color = fg, fontSize = 11.5.sp, fontWeight = FontWeight(700), maxLines = 1)

/** Isi kartu. Dipakai kartu asli dan "ghost" morph (tata letak identik, thumbnail diganti kosong). */
@Composable
fun CardBody(kind: CardKind, p: Project, tone: CardTone, chk: Float, ratio: () -> Float, wellMod: Modifier, badgeMod: Modifier, showBadge: Boolean, ghost: Boolean = false, text: Boolean = true, thumb: @Composable BoxScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    val subC = tone.on.copy(alpha = .72f)
    val wellC = c.surfaceContainerHigh
    @Composable fun Well(mod: Modifier, rad: Dp, badge: Dp, chips: Boolean, overlay: @Composable BoxScope.() -> Unit = {}) {
        // ghost: ruangnya tetap ada (tata letak identik) tetapi tidak digambar sama sekali
        if (ghost) { Box(mod.then(wellMod)); return }
        Box(mod.then(wellMod).clip(RoundedCornerShape(rad)).background(wellC)) {
            thumb()
            overlay()
            if (chips && showBadge) {
                ChipPill(fmtS(p.dur()), Modifier.align(Alignment.BottomEnd).padding(8.dp).then(badgeMod), c.inverseSurface.copy(alpha = .8f), c.inverseOnSurface)
            }
            Box(Modifier.padding(10.dp).size(badge).graphicsLayer { scaleX = chk; scaleY = chk }.clip(CircleShape).background(c.primary), Alignment.Center) { Ic(Sym.Check, tint = c.onPrimary, size = 20.dp) }
        }
    }
    when (kind) {
        CardKind.Hero -> Column(Modifier.padding(10.dp)) {
            Well(Modifier.fillMaxWidth().wellRatio(ratio), 26.dp, 36.dp, true)
            Row(Modifier.padding(start = 10.dp, end = 2.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("CONTINUE EDITING", color = subC, fontSize = 11.sp, fontWeight = FontWeight(750), letterSpacing = .8.sp)
                    Text(p.name, Modifier.padding(top = 2.dp), color = tone.on, fontSize = 24.sp, fontWeight = FontWeight(800), letterSpacing = (-.5).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(rel(p.ts), color = subC, fontSize = 13.sp, fontWeight = FontWeight(550))
                }
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(tone.on), Alignment.Center) { Ic(Sym.ArrowForward, tint = tone.bg, size = 26.dp) }
            }
        }
        CardKind.Pager -> Well(Modifier.fillMaxSize(), 0.dp, 32.dp, false)
        CardKind.Grid -> Column {
            Well(Modifier.fillMaxWidth().wellRatio(ratio), 22.dp, 30.dp, true)
            if (text) Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp)) {
                Text(p.name, color = tone.on, fontWeight = FontWeight(700), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(rel(p.ts), Modifier.padding(top = 1.dp), color = subC, fontSize = 12.5.sp, fontWeight = FontWeight(500), maxLines = 1)
            }
        }
        CardKind.Row -> Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Well(Modifier.size(96.dp), 24.dp, 28.dp, false)
            if (text) Column(Modifier.weight(1f)) {
                Text(p.name, color = tone.on, fontWeight = FontWeight(750), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChipPill(fmtS(p.dur()), Modifier, tone.on.copy(alpha = .12f), tone.on)
                }
                Text(rel(p.ts), color = subC, fontSize = 13.sp, fontWeight = FontWeight(550), maxLines = 1)
            }
        }
    }
}

/** Rasio kanvas project untuk well kartu. Grid (2 kolom): bebas mengikuti video; hero (lebar penuh): dibatasi supaya tidak raksasa. */
fun cardRatio(p: Project, kind: CardKind): Float {
    if (kind == CardKind.Pager) return 4f / 3f   // carousel "Continue": selalu 4:3 apa pun rasio videonya (gambar di-crop / cover di tengah)
    val r = p.canvas.w.toFloat() / p.canvas.h.coerceAtLeast(1).toFloat()
    return if (kind == CardKind.Hero) r.coerceIn(1.25f, 1.9f) else r.coerceIn(.45f, 2.2f)
}

/** Tinggi well = (lebar - 2*pad) / rasio + 2*pad, jadi thumbnail (yang dipasang dengan pad yang sama) persis memenuhi well. Dibaca di fase layout: animasi rasio tidak merekomposisi. */
private fun Modifier.wellRatio(ratio: () -> Float): Modifier = layout { m, c ->
    val w = c.maxWidth; val pad = 0
    val h = (((w - pad) / ratio().coerceAtLeast(.1f)) + pad).roundToInt().coerceAtLeast(1)
    val pl = m.measure(Constraints.fixed(w, h)); layout(w, h) { pl.place(0, 0) }
}

@Composable
fun ProjectThumb(app: AppState, p: Project, modifier: Modifier, cover: Boolean = false) {
    val painter = remember { Painter() }
    Canvas(modifier) {
        app.thumbs.version.intValue // subscribe
        val pad = 0f; val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
        val k = if (cover) max((size.width - pad * 2) / W, (size.height - pad * 2) / H) else min((size.width - pad * 2) / W, (size.height - pad * 2) / H); if (k <= 0f) return@Canvas
        drawIntoCanvas { cv ->
            val n = cv.nativeCanvas; n.save(); if (cover) n.clipRect(0f, 0f, size.width, size.height); n.translate(size.width / 2 - W * k / 2, size.height / 2 - H * k / 2); n.scale(k, k)
            ThumbRender.draw(n, painter, p, app.thumbs); n.restore()
        }
    }
}

/* ---------- Media ---------- */

@Composable
fun SampleArt(hue: Int, modifier: Modifier) {
    val cookie = remember { android.graphics.Path().also { SHAPES["cookie"]!!.build(it) }.asComposePath() }
    Canvas(modifier) {
        val h = hue.toDouble(); drawRect(Color(oklch(.78, .1, h)))
        val k = size.minDimension / 100f
        translate(size.width / 2, size.height / 2) {
            scale(k, k, Offset.Zero) {
                scale(.95f, .95f, Offset.Zero) { drawPath(cookie, Color(oklch(.9, .08, h + 35))) }
                drawCircle(Color(oklch(.5, .16, h - 25)), 9f, Offset(12f, -10f))
            }
        }
    }
}

fun LazyGridScope.assetItems(app: AppState, sel: MutableList<String>, onToggle: () -> Unit, launcher: () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { Text("Your media", Modifier.padding(top = 4.dp, bottom = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    item(key = "import") {
        val c = MaterialTheme.colorScheme
        CompositionLocalProvider(LocalContentColor provides c.onSecondaryContainer) {
            MorphSurface(launcher, Modifier.aspectRatio(1f), rest = 26.dp, pressed = 14.dp, scale = .95f, color = c.secondaryContainer) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) { Ic(Sym.AddPhotoAlternate, size = 32.dp); Text("Import", fontWeight = FontWeight(700), fontSize = 13.sp) }
            }
        }
    }
    items(app.importing, key = { "ld$it" }) { Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) { Loader(Modifier.size(44.dp)) } }
    items(app.assets, key = { it.id }) { a -> AssetTile(a, a.id in sel, Modifier.animateItem(), order = sel.indexOf(a.id) + 1) { if (a.id in sel) sel.remove(a.id) else sel.add(a.id); onToggle() } }
    item(span = { GridItemSpan(maxLineSpan) }) { Text("Samples", Modifier.padding(top = 22.dp, bottom = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    items(SAMPLES, key = { it.id }) { a -> AssetTile(a, a.id in sel, Modifier, order = sel.indexOf(a.id) + 1) { if (a.id in sel) sel.remove(a.id) else sel.add(a.id); onToggle() } }
}

@Composable
fun AssetTile(a: Asset, selected: Boolean, modifier: Modifier, order: Int = 0, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val r by animateFloatAsState(if (selected) 50f else 26f, m.bounce(2), label = "r"); val sc by animateFloatAsState(if (selected) .9f else 1f, m.bounce(2), label = "sc")
    Box(modifier.aspectRatio(1f).graphicsLayer { scaleX = sc; scaleY = sc }.clip(RoundedCornerShape(r.toInt().coerceIn(0, 50))).background(c.surfaceContainerHigh).combinedClickable(onClick = { hap.tick(); onClick() })) {
        if (a.kind == "sample") SampleArt(a.hue, Modifier.fillMaxSize()) else if (a.kind == "audio") AudioArt(a, Modifier.fillMaxSize()) else if (a.thumb != null) AsyncImage(File(a.thumb), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Box(Modifier.fillMaxSize(), Alignment.Center) { Ic(Sym.Movie, tint = c.onSurfaceVariant, size = 32.dp) }
        Row(Modifier.align(Alignment.BottomEnd).padding(8.dp).graphicsLayer { translationX = if (selected) -14.dp.toPx() else 0f; translationY = if (selected) -10.dp.toPx() else 0f }.height(22.dp).clip(RoundedCornerShape(11.dp)).background(c.inverseSurface).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Ic(if (a.kind == "image") Sym.Image else if (a.kind == "audio") AIcons.Music else Sym.Videocam, tint = c.inverseOnSurface, size = 12.dp)
            Text(if (a.kind == "image") "Photo" else fmtS(a.dur), color = c.inverseOnSurface, fontSize = 11.sp, fontWeight = FontWeight(700))
        }
        Text(a.name, Modifier.align(Alignment.BottomStart).padding(8.dp).widthIn(max = 80.dp).clip(RoundedCornerShape(11.dp)).background(c.surface).padding(horizontal = 8.dp, vertical = 2.dp)
            .graphicsLayer { translationX = if (selected) 14.dp.toPx() else 0f; translationY = if (selected) -10.dp.toPx() else 0f }, fontSize = 11.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val chk by animateFloatAsState(if (selected) 1f else 0f, m.bounce(1), label = "chk")
        Box(Modifier.align(Alignment.Center).size(32.dp).graphicsLayer { scaleX = chk; scaleY = chk }.clip(CircleShape).background(c.primary), Alignment.Center) {
            // nomor = urutan pilih (media nomor 1 menentukan rasio proyek baru)
            if (order > 0) Text(order.toString(), color = c.onPrimary, fontSize = 15.sp, fontWeight = FontWeight(800)) else Ic(Sym.Check, tint = c.onPrimary, size = 20.dp)
        }
    }
}

@Composable
fun rememberPicker(app: AppState): () -> Unit {
    val l = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { app.importUris(it) }
    return { l.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
}

/* ---------- Pengaturan (halaman, dibuka dari panel samping; tanpa hue: Material You murni) ---------- */

@Composable
fun SettingsBody(app: AppState, onDiag: () -> Unit) {
    val s = app.settings
    val sub = @Composable { t: String -> Text(t, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp, top = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val grp = Modifier.padding(bottom = 20.dp)
    Reveal(0) { Column {
        sub("Appearance")
        Column(grp, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Li(Sym.Contrast, "Theme", "Follows your system by default", 0, below = {
                // ikon saja: otomatis, matahari, bulan garis (dark), bulan pekat (AMOLED)
                Seg(listOf(
                    SegOpt("system", "", Sym.BrightnessAuto, "System"), SegOpt("light", "", Sym.LightMode, "Light"),
                    SegOpt("dim", "", Sym.DarkMode, "Dark"), SegOpt("amoled", "", Sym.DarkMode.fillIf(true), "AMOLED"),
                ), s.theme, { app.updateSettings(s.copy(theme = it)) })
            })
            Li(Sym.Palette, "Dynamic color", "Colors follow your wallpaper", 2)
        }
    } }
    Reveal(1) { Column {
        sub("Editor")
        Column(grp, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Li(Sym.Straighten, "Snapping", "Clips, playhead and canvas center", 0, trail = { DSwitch(s.snap) { app.updateSettings(s.copy(snap = it)) } })
            Li(Sym.GridOn, "Canvas guides", "Show alignment lines while moving layers", 1, trail = { DSwitch(s.guides) { app.updateSettings(s.copy(guides = it)) } })
            Li(Sym.Vibration, "Haptics", "Subtle taps on snap and select", 1, trail = { DSwitch(s.haptics) { app.updateSettings(s.copy(haptics = it)) } })
            Li(Sym.Repeat, "Loop playback", null, 1, trail = { DSwitch(s.loop) { app.updateSettings(s.copy(loop = it)) } })
            Li(Sym.Speed, "Default frame rate", "Used for new projects", 2, below = {
                Seg(listOf(SegOpt(24, "24"), SegOpt(30, "30"), SegOpt(60, "60")), s.fps, { app.updateSettings(s.copy(fps = it)) })
            })
        }
    } }
    Reveal(2) { Column {
        sub("Performance")
        Column(grp, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Li(Sym.Speed, "Diagnostics", "Playback, proxies and export report", 3, onTap = onDiag, trail = { Ic(Sym.ChevronRight) })
        }
    } }
    Reveal(3) { Column {
        sub("About")
        Column(grp, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Li(Sym.Info, "Dinduy Splice", "Version 0.1 prototype. Open source video editor", 0)
            Li(Sym.Code, "Source code", "Contribute and read the license", 1, onTap = { Toasts.show("Repository link goes here") }, trail = { Ic(Sym.OpenInNew) })
            Li(Sym.DeleteSweep, "Reset demo data", "Restore sample projects", 2, onTap = { app.scope.launch { app.repo.resetDemo() }; Toasts.show("Samples restored") }, trail = { Ic(Sym.ChevronRight) })
        }
    } }
}

@Composable
fun SettingsPage(app: AppState, onClose: () -> Unit, onDiag: () -> Unit) = PageScaffold("Settings", onClose) { SettingsBody(app, onDiag) }

/* ================= ratio picker / new project / media picker ================= */

data class RatioSel(val rid: String, val rw: Int, val rh: Int)

@Composable
fun RatioPicker(init: RatioSel, onChange: (RatioSel) -> Unit, showStage: Boolean = true, stageMod: Modifier = Modifier, ratioMod: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    var cur by remember { mutableStateOf(init) }
    fun set(r: RatioSel) { cur = r; onChange(if (r.rid == "custom") r.copy(rid = "${r.rw}:${r.rh}") else r) }
    val isCustom = cur.rid == "custom" || RATIOS.none { it.id == cur.rid }
    Column {
        if (showStage) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(250.dp).then(stageMod).clip(RoundedCornerShape(32.dp)).background(c.surfaceContainer), Alignment.Center) {
                val k = min((maxWidth.value - 44) / cur.rw, (maxHeight.value - 44) / cur.rh)
                val w by animateDpAsState((cur.rw * k).dp, tween(480), label = "w"); val h by animateDpAsState((cur.rh * k).dp, tween(480), label = "h")
                val d = pxDims(cur.rw, cur.rh)
                Box(Modifier.size(w, h).then(ratioMod).clip(RoundedCornerShape(min(44f, max(20f, min(w.value, h.value) / 4)).dp)).background(c.primaryContainer), Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (isCustom) "${cur.rw}:${cur.rh}" else cur.rid, fontSize = 34.sp, fontWeight = FontWeight(800), color = c.onPrimaryContainer, maxLines = 1)
                        Text("${d.first} × ${d.second}", fontSize = 12.sp, fontWeight = FontWeight(650), color = c.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        val tiles = RATIOS.map { Triple(it.id, it.n, it) } + Triple("custom", "Any ratio", null)
        tiles.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (id, sub, r) ->
                    val on = if (id == "custom") isCustom else cur.rid == id
                    val shape = if (on) RoundedCornerShape(34.dp, 34.dp, 12.dp, 12.dp) else RoundedCornerShape(22.dp)
                    CompositionLocalProvider(LocalContentColor provides if (on) c.onPrimary else c.onSurface) {
                        Column(Modifier.weight(1f).clip(shape).background(if (on) c.primary else c.surfaceContainer).combinedClickable(onClick = { hap.click(); if (r != null) set(RatioSel(r.id, r.w, r.h)) else set(RatioSel("custom", cur.rw, cur.rh)) }).padding(top = 12.dp, bottom = 10.dp, start = 8.dp, end = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(40.dp), Alignment.Center) {
                                if (r != null) { val k = 32f / max(r.w, r.h); Box(Modifier.size((r.w * k).dp, (r.h * k).dp).border(2.5.dp, LocalContentColor.current, RoundedCornerShape(if (on) 12.dp else 6.dp))) } else Ic(Sym.Tune)
                            }
                            Text(if (id == "custom") "Custom" else id, fontWeight = FontWeight(700), fontSize = 14.sp)
                            Text(sub, fontSize = 11.sp, fontWeight = FontWeight(600), color = if (on) c.onPrimary else c.onSurfaceVariant, modifier = Modifier.offset(y = (-4).dp))
                        }
                    }
                }
            }
        }
        AnimatedVisibility(isCustom, enter = expandVertically(m.spatial(2)) + fadeIn(), exit = shrinkVertically(m.spatial(2)) + fadeOut()) {
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Stepper(cur.rw, Modifier.weight(1f)) { set(RatioSel("custom", it, cur.rh)) }; Ic(Sym.Close); Stepper(cur.rh, Modifier.weight(1f)) { set(RatioSel("custom", cur.rw, it)) }
            }
        }
    }
}

@Composable
fun Stepper(v: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(modifier.clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IBtn(Sym.Remove, { onChange((v - 1).coerceIn(1, 99)) }, size = 44.dp)
        var txt by remember(v) { mutableStateOf(v.toString()) }
        androidx.compose.foundation.text.BasicTextField(txt, { txt = it.filter(Char::isDigit).take(2); txt.toIntOrNull()?.let { n -> onChange(n.coerceIn(1, 99)) } }, Modifier.weight(1f),
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = UiFont, color = c.onSurface, fontSize = 20.sp, fontWeight = FontWeight(750), textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number), cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary))
        IBtn(Sym.Add, { onChange((v + 1).coerceIn(1, 99)) }, size = 44.dp)
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit) {
    val c = MaterialTheme.colorScheme; var focus by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp, 20.dp, 8.dp, 8.dp)).background(c.surfaceContainer).drawBehind2(if (focus) c.primary else c.outline).padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 8.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight(700), color = c.onSurfaceVariant)
        androidx.compose.foundation.text.BasicTextField(value, { onChange(it.take(40)) }, Modifier.fillMaxWidth().padding(vertical = 4.dp).onFocusChanged2 { focus = it },
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = UiFont, color = c.onSurface, fontSize = 18.sp, fontWeight = FontWeight(650)), singleLine = true, cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary))
    }
}
private fun Modifier.drawBehind2(col: Color) = this.drawBehind { drawRect(col, Offset(0f, size.height - 2.dp.toPx()), androidx.compose.ui.geometry.Size(size.width, 2.dp.toPx())) }
private fun Modifier.onFocusChanged2(f: (Boolean) -> Unit) = this.onFocusChanged { f(it.isFocused) }

@Composable
fun PageScaffold(title: String, onClose: () -> Unit, bottom: @Composable BoxScope.() -> Unit = {}, body: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(start = 8.dp, end = 8.dp, top = statusTop() + 8.dp, bottom = 4.dp).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IBtn(Sym.ArrowBack, onClose, tonal = true); Text(title, Modifier.padding(start = 8.dp), fontSize = 26.sp, fontWeight = FontWeight(800), letterSpacing = (-.6).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 140.dp), content = body)
        }
        bottom()
    }
}

private fun gcd(a: Int, b: Int): Int { var x = a; var y = b; while (y != 0) { val t = x % y; x = y; y = t }; return x }

/** Rasio asli sebuah media: pakai preset bila nyaris sama, kalau tidak rasio w:h yang disederhanakan (maks 99, supaya cocok dengan input rasio kustom di editor). */
fun originalRatio(w: Int, h: Int): RatioSel {
    val r = w.toDouble() / h
    RATIOS.firstOrNull { abs(it.w.toDouble() / it.h - r) / r < .012 }?.let { return RatioSel(it.id, it.w, it.h) }
    val g = gcd(w, h).coerceAtLeast(1); var rw = w / g; var rh = h / g
    if (max(rw, rh) > 99) { val k = 99.0 / max(w, h); rw = (w * k).roundToInt().coerceAtLeast(1); rh = (h * k).roundToInt().coerceAtLeast(1) }
    return RatioSel("$rw:$rh", rw, rh)
}

/** Rasio proyek baru = rasio media PERTAMA yang dipilih (yang punya ukuran; audio dan sample dilewati). Tanpa itu: 9:16. */
fun ratioOfPick(assets: List<Asset>): RatioSel {
    val ref = assets.firstOrNull { it.w > 0 && it.h > 0 && it.kind != "audio" }
    return if (ref != null) originalRatio(ref.w, ref.h) else RATIOS[0].let { RatioSel(it.id, it.w, it.h) }
}

fun newProjectFrom(app: AppState, assets: List<Asset>): Project {
    val r = ratioOfPick(assets)
    var p = mkProj("Project ${app.projects.size + 1}", r.rid, r.rw, r.rh, 0, app.settings.fps)
    if (assets.isNotEmpty()) { var cur = 0.0; val cl = assets.map { a -> cMedia(a, cur).also { cur += it.dur } }; p = p.copy(tracks = listOf(Track(uid("t"), cl))) }
    return p
}

@Composable
fun MediaPickerPage(
    app: AppState, onClose: () -> Unit, title: String = "Add media", subtitle: String? = null,
    cta: (Int) -> String = { "Add $it clip${if (it > 1) "s" else ""}" }, ctaIcon: ImageVector = Sym.Add,
    hint: (List<Asset>) -> String? = { null }, onAdd: (List<Asset>) -> Unit,
) {
    val sel = remember { mutableStateListOf<String>() }; val pick = rememberPicker(app); val m = LocalMotion.current; val c = MaterialTheme.colorScheme
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(sel.size) { confirming = false }
    Box(Modifier.fillMaxSize().background(c.surface)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(start = 8.dp, end = 8.dp, top = statusTop() + 8.dp, bottom = 4.dp).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IBtn(Sym.Close, onClose)
                Column(Modifier.padding(start = 6.dp)) {
                    Text(title, fontSize = 24.sp, fontWeight = FontWeight(750), letterSpacing = (-.5).sp, maxLines = 1)
                    if (subtitle != null) Text(subtitle, fontSize = 13.sp, fontWeight = FontWeight(550), color = c.onSurfaceVariant, maxLines = 2)
                }
            }
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 190.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { assetItems(app, sel, {}, pick) }
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp + navBottom())) {
            AnimatedVisibility(sel.isNotEmpty(), enter = scaleIn(m.bounce(2)) + fadeIn(), exit = scaleOut() + fadeOut()) {
                val chosen = app.allAssets().filter { it.id in sel }.sortedBy { sel.indexOf(it.id) }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val own = chosen.filter { it.kind != "sample" }
                    val note = if (confirming) "Delete ${own.size} from your media? Clips already in projects keep their media." else hint(chosen)
                    note?.let { Text(it, Modifier.clip(RoundedCornerShape(16.dp)).background(c.inverseSurface.copy(alpha = .88f)).padding(horizontal = 14.dp, vertical = 7.dp), color = c.inverseOnSurface, fontSize = 13.sp, fontWeight = FontWeight(650)) }
                    if (confirming && own.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("Cancel", { confirming = false }, kind = BK.Tonal)
                        Btn("Delete ${own.size}", { val ids = own.map { it.id }; confirming = false; sel.removeAll(ids); app.deleteAssets(ids) }, icon = Sym.Delete, kind = BK.Danger)
                    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Btn(cta(sel.size), { onAdd(chosen) }, icon = ctaIcon)
                        if (own.isNotEmpty()) IBtn(Sym.Delete, { confirming = true }, tonal = true, size = 56.dp, tint = c.error)
                    }
                }
            }
        }
    }
}
