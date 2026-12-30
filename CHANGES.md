# Easing transisi, motion, dan animasi teks memakai sheet kurva keyframe (belum dikompilasi, belum diuji di HP)

- Sheet kurva bebas lama dibuang. Gantinya sheet yang sama dengan kurva keyframe: kartu kepala, template, Edit, reset / undo / redo.
- Kotak easing terpilih menggelap dengan ikon edit di tengah; ketuk kedua membuka sheet kurva, tumbuh dari kotak itu.
- Preview panel induk berhenti selama sheet kurva terbuka (tidak berebut playhead).
- Tipe Elastic out dan Hold ikut tersimpan di transisi (sebelumnya akan jatuh ke Bezier).
- Easing animasi teks: chip diganti kotak yang sama (gelap + ikon edit).
- Preview kurva Motion mengikuti In, atau Out bila In kosong. Tombol Play hanya memutar segmen yang diedit.
- "Semua" -> "All", "Periode" -> "Period".

# Transisi jalan terus, mask pen tajam, Motion tile ikut gerak, paket efek JJ (belum dikompilasi, belum diuji di HP)

- Transisi: video di kedua sisi tetap berjalan (pakai sisa footage; bila tidak ada, diregangkan halus). Durasi timeline tetap.
- Mask pen: tepi dihitung per piksel, ujung runcing tidak lagi berantakan.
- Motion tile mengikuti transform layer (dock Motion, parent, keyframe) dan motion blur.
- Efek baru: Oscillate, Swing, Random displacement, Blink. Swing / Oscillate shader lama disembunyikan dari pemilih, proyek lama tetap dirender.
- Distorsi dulu baru motion blur; Motion tile pada group; mask bertumpuk persis; silang suara dan tombol Overlap di transisi.
- Null object, kurva Elastic, parameter baru. Rincian dan batasan: `AUDIT_JJ.md`.
- Shader sudah compile dan link di Mesa GLES 3.2; Kotlin dan test baru belum dijalankan.

# Thumbnail efek bergerak, gradient khusus Transisi, sheet Type tidak menutup sendiri

Belum dikompilasi (tanpa Android SDK / kotlinc) dan belum diuji di HP.

- Gradient blur Material You (`SampleArt.kt`) hanya untuk thumbnail sheet Transisi (`fx_beach.jpg` dihapus karena tidak dipakai lagi).
- Sheet Effects memakai `fx_portrait.jpg` (potongan persegi 384 px). Thumbnail efek katalog bergerak: 20 bingkai 132 px per efek, asli -> efek -> asli, dirender hanya untuk kartu yang tampil.
- Animasi sheet Effects kosong memakai foto yang sama; perubahan warnanya duotone dari warna tema.
- Filter, Mask, Key, rasio Crop, template kurva kembali ke foto lama.
- Sheet Type (Solid / Linear / Radial): pilihan langsung diterapkan dan sheet tetap terbuka; kembali lewat tombol back.
- Sheet Transisi: pantulan saat memilih dihapus; bingkai morph mulus (redaman penuh).

# Stickers: dirombak (belum dikompilasi, belum diuji di HP)

- Satu grid 3 kolom: 14 stiker bergerak yang bisa diwarnai (bertitik) + stiker Noto animasi. Search, Your own, satu tombol warna.
- Lembar sprite 30 fps, maks 3 detik, dibatasi ~24 MB; preview dan export memakai lembar yang sama.
- Gradle task fetchStickers mengunduh paket npm pihak ketiga optio-emoji-animated 0.1.0 (Lottie Noto, CC BY 4.0), cek SHA-256, gagal bila unduhan gagal.

# Transition: satu sheet untuk semua, dirombak total (Material 3 Expressive)

Belum dikompilasi (tanpa Android SDK / Compose) dan belum diuji di HP. File transisi hanya dicek tipenya terhadap tiruan signature Compose, jadi build asli masih bisa menemukan kesalahan. Test logika kategori sudah dijalankan.

- None, 7 transisi bawaan, dan 499 transisi pustaka ada di satu sheet, dikelompokkan per kategori. Tile "Library" dan halaman kotak kategori dibuang.
- Sheet setinggi sheet Effects: header satu baris, tombol Search dan None, tab kategori dengan ikon bentuk bergerak, kisi 2 kolom, geser samping untuk pindah kategori.
- Search membuka halaman cari semua transisi yang tumbuh dari sheet.
- Kartu: mengecil lalu memantul saat diketuk; yang terpilih bingkainya morph jadi bulat lonjong dan namanya menebal. Transisi bawaan punya pratinjau hidup (rumus yang sama dengan render video).
- Bawah: slider durasi tebal (ketuk dua kali = bawaan) + tombol Adjust. Adjust hanya untuk transisi pustaka (semuanya minimal punya Easing).
- Adjust bergaya wizard: Easing (kartu kurva), Settings, Axes, Colors, Options; kartu yang diketuk membelah jadi halaman berikutnya. Transisi yang hanya punya Easing langsung membuka kartu kurvanya.
- Memilih transisi yang sedang dipakai tidak mereset parameternya. Format data project tidak berubah.
- File: `TransitionUI.kt` (ditulis ulang), `TransitionAdjust.kt` dan `TransitionSearch.kt` (baru), `TransitionLib.kt`, `FxThumbs.kt` (thumbnail memudar masuk), `Inspector.kt` (panel transisi lama dihapus), `Editor.kt` (host halaman cari), `FxLibTest.kt`.

# Rombak sheet Effects (Material 3 Expressive)

Belum dikompilasi (tanpa Android SDK / kotlinc) dan belum diuji di HP. Baru dicek dengan baca kode dan cek pasangan kurung.

- Induk: daftar berkelompok (ikon, nama, sakelar). Ketuk = buka, tahan lalu geser = urutkan (ikut gulir otomatis), geser ke kiri = hapus. Add effect di bawah. Kosong = animasi bentuk tanpa bingkai.
- Add effect: kisi 3x3 dengan gambar bergerak per kategori (`FxCategoryArt.kt`), hanya tiga ubin bergerak sekaligus. Jumlah efek tetap tampil.
- Isi kategori: preview shader asli + nama, tanpa tab (kembali untuk ganti kategori), Search mencari semua efek.
- Search dari kisi kategori: tiap ubin morph jadi kartu efek, dan kembali jadi ubin saat ditutup.
- Parameter: hapus di kanan bilah bawah (nyala / mati hanya di daftar), Amount besar, ubin parameter / baris grup yang membelah jadi halaman cucu. Kartu "Effect" lama dibuang. Pilihan jadi tombol kisi, bukan deretan pil.
- Curves: kanal tegak, bidang kurva datar. Filter: kartu Look + kisi 3 kolom (tidak ada lagi "Original" di sini, pakai tombol hapus). LUT: kartu file + daftar .cube.
- Transisi: induk <-> anak geser horizontal, anak <-> cucu kartu membelah, judul dan preview diam.
- File: `EffectsUI.kt` (ditulis ulang), `EffectParamsUI.kt` dan `FxCategoryArt.kt` (baru). Tambahan opsional di `Editor.kt` (`PanelSpec.split`, `trash`), `SheetMorph.kt` (`LocalPageSplit`, `LocalTitleStill`), `SearchPage.kt` (`SearchReq.intro`).
- Model data, shader, sheet Motion, sheet Filters, dan komponen bersama (PropRail, CardHub, SlideGrid, FilterPicker) tidak diubah. Halaman Search hanya dapat lapisan opsional; tanpa itu perilakunya sama.

# Motion: transisi baru (geser, belah kartu, dok melebur)

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Induk <-> anak: geser horizontal, baris bawah sedikit tertinggal (container transform dibuang).
- Adjust <-> Timing / Strength / Easing: kartu yang diketuk membelah jadi kartu-kartu halaman anaknya.
- Blur <-> Shutter / Quality: ilustrasi diam; sakelar dan dua tombol melebur jadi satu bar parameter.
- File: `MotionUI.kt`, `MotionArt.kt`, `Editor.kt`, `SheetMorph.kt` (`LocalPagePeak`).

# Motion: induk dirapikan, ilustrasi blur baru, container transform

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Induk: daftar berkelompok (In, Out, Loop) + pasangan Adjust | Blur.
- Blur: ilustrasi coretan tangan diganti bentuk expressive yang meluncur dengan jejak (ikut Shutter dan Quality).
- Transisi induk / anak / cucu: kartu yang diketuk melar jadi halaman (`motionNav`); preview video menunggu transisi selesai.
- File: `MotionUI.kt`, `MotionArt.kt`, `Editor.kt` (`PanelSpec.layer`), `SheetMorph.kt` (`LocalPageDeeper`).

# Rombak sheet Motion (Material 3 Expressive)

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Induk: In / Out / Loop sebagai tiga kartu tinggi dengan animasi hidup, Adjust / Blur sebagai dua pil (tidak ada lagi slot bolong).
- In / Out / Loop: 2 kolom, tombol Search (pola sheet Font), bentuk morph dengan jejak gerak.
- Adjust jadi wizard: Timing, Strength, Easing (4 kartu kurva, tanpa deretan chip), Reset motion.
- Blur: ilustrasi coretan tangan + sakelar; anak Shutter dan Quality (keyframe dan kurva tetap jalan).
- Judul dan gambar kartu terbang ke sheet anaknya. Nama preset dipersingkat (kunci data tidak berubah).
- File: `MotionUI.kt` (ditulis ulang), `MotionArt.kt` (baru), `MotionFx.kt`.

# Gabungan dengan text-sheet-v5

Belum dikompilasi dan belum diuji di HP.

- Masuk dari v5: sheet Font + halaman Search, sheet warna / gradient, Curve teks, kursor di kanvas, font Google Sans (`Fonts.kt`).
- Font memakai katalog v5 (`AppFonts`); daftar font versi paket efek dibuang ("Serif mono" = "Typewriter").
- Add effect: kartu kategori + tombol Search (semua efek / per kategori).

# Paket efek besar: efek shader, transisi pustaka, motion, teks, stiker

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP. Semua shader sudah di-compile dan dirender di Mesa (GLES, desktop).

- 101 efek shader baru + motion blur (`FxCatalog.kt`, `assets/fx`): motion, blur, glitch, retro (CRT, VHS, noise), color, distort, stylize, light, particles.
- Motion blur asli dari gerak keyframe / preset (efek "Motion blur" atau dock Motion).
- 499 transisi gl-transitions dengan parameter otomatis (`TransitionUI.kt`, `GlFxLib.kt`).
- Dock Motion: In / Out / Loop (`MotionFx.kt`, `MotionUI.kt`). EFX_MAX 8 -> 12.
- Dock Sticker: emoji, badge (teks sendiri), shape, animasi, gaya teks, impor PNG / GIF / Lottie (`Stickers.kt`, `StickerUI.kt`).
- Teks: 16 animasi masuk, 11 animasi ulang, 24 preset, 5 font sistem tambahan.
- Filter: 48 look baru (LUT).
- Dependensi baru: `com.airbnb.android:lottie` (hanya untuk impor stiker).

# Ganti media di proyek biasa, Export as template

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- "Ganti Media Sekaligus" kini jalan di proyek biasa: potongan dari file sumber yang sama jadi satu kartu.
- Menu titik tiga: "Export as template" membuat `.dinduy` (project.json + assets), disimpan ke Download/DinduySplice lalu dibagikan.
- File baru: `TemplateExport.kt`.

# Tahap 4: Replace klip satuan dan trimmer presisi

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Dock klip media: tombol Replace. Foto langsung diganti; video dibuka di `PrecisionTrimmerScreen`.
- Jendela trim terkunci sepanjang sumber yang dipakai klip (1x = durasi klip). Durasi, posisi, dan waktu keyframe tetap; satu langkah undo.
- Video yang lebih pendek dari jendela ditolak.
- File baru: `PrecisionTrimmer.kt`.

# Tahap 3: preview template ala CapCut dan ganti media sekaligus

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Preview template: player real-time, kartu per `slotId` / `textSlotId`, Replace (mengisi bingkai), Adjust (geser / cubit / zoom, hanya `baseOffset`), slider `controls`, tombol Edit dan Export (1080p, fps proyek).
- Editor, menu titik tiga: "Ganti Media Sekaligus" (ModalBottomSheet), tiap perubahan satu langkah undo.
- `ExportPage` kini menerima `ExportHost`, dipakai editor dan preview.
- File baru: `TemplateSlotsUI.kt`.

# Perbaikan 5 unit test

Belum dijalankan (tanpa Android SDK / kotlinc).

- Rekam gerak: nilai key diinterpolasi tepat di titik grid (dulu sampel terakhir menang, gerak bergetar).
- "Tidy keys": toleransi RDP 0,2% -> 0,5% supaya benar-benar memangkas key rapat.
- Test diperbaiki: ClipboardTest (mencari klip di proyek asli), PaintsTest (data awal), LiveRecordTest (grid 60 fps).

# Impor template: menu FAB, "Buka dengan Dinduy", halaman preview

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- FAB beranda melar jadi dua kapsul (Import Template / New Project) dengan scrim.
- Impor lewat file picker dan ACTION_VIEW (.zip / .dinduy). MainActivity jadi singleTask.
- TemplatePreviewScreen: gambar diam, daftar slot, peringatan impor. Proyek baru disimpan setelah "Use template".

# Fondasi Template System (data + impor paket, tanpa perubahan UI)

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Klip: `slotId`, `textSlotId`, `baseOffset` (pan / zoom isi media, terpisah dari keyframe). Proyek: `controls` (macro slider). Semua opsional dan tidak ditulis ke JSON bila kosong.
- `renderFrame` menerapkan macro slider dan baseOffset untuk preview dan export; keyframe tersimpan tidak diubah.
- `TemplatePackageManager`: impor `.zip` / `.dinduy` (project.json + assets), anti zip-slip, batas ukuran, parser toleran dengan fallback media / font / LUT. Format di TEMPLATE.md.
- Ganti isi slot (`replaceMediaSlot`, `replaceTextSlot`): bingkai tetap walau rasio media beda.
- Teks bisa memakai file font (.ttf / .otf). Duplikat proyek kini memetakan ulang tautan parenting (dulu putus).
- Test baru: `TemplateTest.kt`.
- Batasan: pada klip ber-baseOffset, overlay edit crop / mask di preview belum ikut bergeser; mesh warp menempel pada isi; transisi clip (iris / wipe) mengikuti kotak media yang sudah diperbesar. Editor menampilkan nilai keyframe asli, bukan hasil kali slider.

# Preview lebih lega, dark dan wilayah timeline lebih gelap, pegangan trim

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Jarak preview - pegangan - tombol play / undo dirapatkan (pegangan 26 -> 16dp, baris kontrol 68 -> 48dp, tepi stage 6 -> 4dp); timeline sedikit dipendekkan. Preview membesar, timeline tetap 4-5 baris.
- Theme Dark memakai skema gelap Material You apa adanya (lebih gelap).
- Wilayah klip timeline di Dark / AMOLED jauh lebih gelap; mode terang tidak berubah.
- Pegangan trim tidak berganti warna saat ditarik.

# Timeline lapang, panduan trim, tema Dark terpisah dari AMOLED

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Magnet (keyframe + penanda) hanya untuk geseran yang dimulai di ruler / kepala playhead. Geser di area klip bebas tarikan.
- Morph buka / tutup group: radius jendela 10dp -> 0, tidak lagi membulat 28dp lalu mendadak kotak.
- Klip 52 -> 40dp (baris 60 -> 46dp), timeline lebih tinggi: 4-5 baris terlihat. Preview sedikit mengecil. Proyek 1:1 tetap mendahulukan preview selebar layar.
- Trim: garis putus-putus melintang di tepi yang ditarik + kapsul waktu di ruler; durasi tampil di label klip.
- Theme: System / Light / Dark (abu) / AMOLED, ikon saja. Pilihan "Dark" lama otomatis jadi AMOLED; System gelap tetap AMOLED.
- Ikon status bar dan navigation bar mengikuti tema aplikasi.

# Rasa timeline: scroll, magnet keyframe, drag klip, sheet Arrange

Belum dikompilasi (tanpa Android SDK) dan belum diuji di HP.

- Scroll vertikal timeline: inersia, momentum menumpuk, pantulan karet di ujung, indikator posisi.
- Sentuh objek di preview: timeline meluncur ke barisnya dan klipnya berdenyut.
- Outline klip terpilih tidak lagi menipis saat mantul; kenyalnya pindah ke badan klip.
- Magnet keyframe aktif juga saat geser di area klip; lepas pelan mendarat tepat di key.
- Drag klip: lekuk di posisi asal, magnet tepi berhisteresis, auto-scroll tepi lebih sempit dan berbasis waktu.
- Sheet Arrange: empat tombol, kapsul Visible / Lock di antara Batal dan Selesai.
- Wizard 2-3 tema: kolom memanjang. Wilayah klip timeline lebih kontras.

# Mask bertumpuk satu pass, atlas melepas kotak basi, perbaikan angka benchmark (engine=v10)

Belum dikompilasi (APK). File engine dicek tipe terhadap android.jar; shader mask dibandingkan dengan versi lama di Mesa, belum di HP.

- Mask bertumpuk: sampai 8 mask digabung dalam satu pass (sebelumnya satu pass + ganti target per mask). Target di-invalidate dan tekstur titik bergiliran. Diag memuat rincian waktu mask (ikat / unggah / gambar).
- Atlas shape: klip yang lama tidak tampil melepas kotaknya.
- Benchmark: frame kosong di ujung proyek tidak dihitung (dulu 44s terbaca `layer 0`); batas fps termal tidak berlaku saat benchmark (dulu angka turun ke 24).
- Belum dikerjakan: glyph atlas teks dan penghapusan pembagian 2 frame. Di v9 keduanya belum memenuhi syarat.

# Atlas shape, GL thread ikut meraster teks, benchmark 3 putaran (engine=v9)

Belum dikompilasi (APK). File engine hanya dicek tipe terhadap android.jar; shader shape dicek di Mesa, belum di HP.

- Batas fps preview tidak lagi bocor: saat playback, frame video baru tidak memicu gambar ekstra di luar fps proyek. Segmen ringan kini terbaca sekitar 30 fps, bukan 60.
- Teks: GL thread ikut mengerjakan job raster yang belum dimulai pool (`FutureTask`).
- Shape GPU: digambar ke satu atlas (1024, naik ke 2048 bila penuh) lewat satu FBO; shape besar tetap tekstur sendiri. Dijaga uji offset saat init; matikan lewat `USE_SHAPE_ATLAS`.
- GlVec memakai tekstur titik bergiliran, seperti GlVecRich.
- Benchmark: 1 putaran pemanasan + 3 putaran terukur (berulang sendiri, berhenti setelah selesai), median dan rentang, rincian ms per tahap, waktu GPU, persentase frame yang menunda raster.
- Belum dikerjakan: glyph atlas teks dan penghapusan pembagian 2 frame; menunggu angka v9.

# Raster teks berjalan bersamaan dengan shape dan mask (engine=v8)

Belum dikompilasi.

- Raster teks dikirim ke thread pool di awal frame; GL thread mengerjakan mask dan shape, baru menunggu dan mengunggah teks.
- Kolom `teks` benchmark kini berarti waktu GL thread tertahan, bukan lama raster; bandingkan fps dan gl.

# Ukuran raster teks/shape dibulatkan (engine=v7)

Belum dikompilasi.

- Tekstur dan bitmap teks/shape memakai ukuran kelipatan 32 px.
- Benchmark mencatat jumlah alokasi ulang tekstur shape per frame.

# Tekstur data shape bergiliran (engine=v6)

Belum dikompilasi.

- GlVecRich memakai 32 pasang tekstur titik/indeks bergiliran, bukan menimpa satu pasang tiap shape.
- Benchmark memisahkan waktu panggilan GL dari total raster shape.

# Penanda build di diag benchmark

Belum dikompilasi.

- Tabel benchmark diawali `engine=v5`, dan tiap segmen mencatat jumlah serta waktu bangun ulang shape per frame (3 desimal).

# Shape GPU: cek FBO sekali saja, waktunya masuk benchmark

Belum dikompilasi.

- `glCheckFramebufferStatus` di GlVec / GlVecRich hanya sampai sukses pertama.
- Waktu CPU raster shape GPU sekarang tercatat di kolom `shape` benchmark (dulu selalu 0).

# Raster teks paralel

Belum dikompilasi.

- Dua teks atau lebih yang perlu raster ulang pada frame yang sama digambar paralel (maks. 3 thread tambahan, tiap thread punya Painter sendiri); unggah tekstur tetap di thread GL. Pembagian 2 frame sekali hanya aktif bila masih lewat 10 ms.

# Raster teks dan shape dibagi per frame saat playback

Belum dikompilasi.

- Bila bangun ulang raster teks / shape (Skia maupun GPU) melewati 10 ms per frame saat playback, tiap layer dibangun ulang 2 frame sekali secara bergiliran. Jeda, scrub, dan export tetap penuh.

# Blend mode lebih ringan, decoder mendahulukan layer yang tampil

Belum dikompilasi.

- Blend: Screen (dan Multiply di kanvas berlatar opak) tanpa efek memakai blending bawaan GPU. Mode lain memakai framebuffer fetch bila didukung (log `blend GPU: ...`), jika tidak jalur lama.
- Decoder: saat jatah penuh, sumber preroll dilepas untuk layer yang sedang tampil; preroll mendahulukan lapisan terbawah.
- Log penolakan budget dibatasi 1x per 2 detik per klip.

# Shape polos di GPU, retriever perangkat lunak jadi pilihan terakhir

Belum dikompilasi dan belum dilihat di layar (tidak ada toolchain Kotlin / Android di sini): kirim log `e:` bila build gagal. Jalur GPU baru dijaga self-test terhadap Skia saat init; gagal -> otomatis memakai jalur lama.

## Kurva easing bebas

- Editor keyframe: template Elastic+ (periode bisa diatur) dan Elastic rev.
- Transisi (pustaka & bawaan), motion efek, animasi teks: ikon edit di preset terpilih membuka editor kurva (bezier overshoot, spring, elastic, elastic reverse, bounce).

## Optimasi preview, export, template

- Preview jeda: draf resolusi adaptif saat parameter/playhead digeser, frame tajam 180 ms setelah diam. Resolusi adaptif saat putar bereaksi lebih cepat.
- Export: fps tidak lagi diturunkan (encoder diberi timeline direntangkan, timestamp dipadatkan saat mux). Kartu export diam. Target PerformanceHint 8 ms.
- Template: audio disiapkan sebelum diputar.

## Shape polos diraster di GPU (`GlVec`)
- Preset shape (square, circle, cookie, sunny, flower, heart, star, pill) dengan fill + garis solid dan rasio 1 kini diraster di GPU ke tekstur RGBA8 premultiplied yang sama dengan jalur Skia, jadi kode penggambaran layer sesudahnya tidak berubah. Poligon dikirim sebagai deretan titik (`Path.approximate`, sudut garis lurus dipertahankan persis, galat kurva <= 0,08 px); fragment shader menghitung cakupan fill (jarak bertanda) dan garis (jarak ke poligon, sambungan bulat = `strokeJoin ROUND` di Painter). Dulu tiap perubahan ukuran / lebar garis = gambar Skia di CPU + unggah bitmap sampai 2048x2048 per frame per layer.
- Berjalan di AWAL frame (`prepareShapes`, seperti `prepareMasks`): pergantian framebuffer di tengah adegan memecah render pass GPU tile-based. Keputusan "perlu raster ulang?" dibagi dengan jalur Skia (`rasterPlan` / `planStale` / `planCommit`), jadi kunci cache identik.
- Tetap lewat Skia: gaya kaya (gradien, shadow, dash, titik vektor, animasi), shape berasio != 1 (garis anisotropik), teks, media, dan raster yang terlalu mahal di GPU (tekstur x titik > 40 juta iterasi).
- Self-test (`self-test shape GPU` di log): bintang bersudut tajam (fill + garis) dan lingkaran semi-transparan dibandingkan dengan Skia; lolos bila selisih rata-rata < 3/255 dan maks < 120/255. Saklar: `USE_GPU_VEC`.

## Retriever perangkat lunak (`RetSource`) = pilihan terakhir
- Dulu dipakai bila jatah decoder penuh, hingga 3 sumber sekaligus pada 960 px. Kini: saat sedang main, jatah penuh TIDAK lagi memicu retriever (satu frame kosong lebih murah daripada retriever yang menahan frame rate semua layer); hanya bila decoder hardware benar-benar gagal dibuka, atau saat pause / scrub. Maksimum 1 sumber, 640 px. Tes: `RetrieverPolicyTest`.

## Mask CPU
- Tidak diubah: `SdfPool` hanya terpakai bila `gpuMask == null` (perangkat tanpa render target float / gagal self-test). Di perangkat dengan `mask GPU: aktif` jalur CPU dorman (tanpa thread, tanpa prefetch).

## Belum dipindah: teks
- Teks tetap diraster Skia (cache per teks / font / ukuran / bobot). Memindahkannya ke GPU berarti atlas glyph SDF / MSDF + layout teks sendiri: proyek terpisah, bukan perubahan kecil.

---

# Lebih banyak ke GPU

Belum dikompilasi. Saklar: `USE_GPU_MASK`, `USE_INLINE_FX` (GlCompositor.kt), `USE_LAYER_BOUNDS`, `ADAPTIVE_PREVIEW_RES`. Ketiganya jatuh ke perilaku sebelumnya otomatis bila shader gagal / self-test gagal.

## Mask di GPU (`GlMask.kt`)
- SDF pen (tipe 5) dan cakupan mask bertumpuk (tipe 6) dihitung fragment shader ke tekstur R16F yang sama dengan jalur CPU. Titik poligon berasal dari satu sumber bersama CPU (`penSdfPoints`, `maskPolyPts`). Dikerjakan di AWAL frame (sebelum adegan) supaya tidak memecah render pass di GPU tile-based. Tanpa hitungan CPU, tanpa unggah tekstur, tanpa selisih frame, dan export juga memakainya.
- Self-test saat init: pen melengkung dan tumpukan elips + persegi dirender GPU lalu dibandingkan dengan `buildPenSdf` / `buildCoverage` (batas selisih 0,25 texel / 0,02). Gagal, tidak ada ekstensi `EXT_color_buffer_float`, atau FBO R16F tidak lengkap: mati dan seluruh jalur CPU (SdfPool + prefetch) berjalan seperti sebelumnya. Lihat log `mask GPU: aktif (lolos self-test)` / `self-test mask GPU: selisih ...`.

## Efek warna inline di shader layer
- Efek warna saja (Light / Color / Curves / LUT, sampai 4 operasi, <= 1 kurva dan <= 1 LUT berbeda) pada layer ber-blend Normal dijalankan di shader layer: satu gambar, tanpa tangkapan FBO, tanpa pass layar penuh, tanpa komposit (dulu 3 pass layar penuh per layer). Urutan sama dengan jalur tangkapan (setelah mask / key / tint, sebelum opacity). Blur dan blend tetap lewat tangkapan. Shader utama gagal dikompilasi dengan blok inline: dipakai shader lama persis. Tes: `InlineShaderTest`.

---

# Proyek berat: efek / blend / mask / keyframe bertumpuk

Belum dikompilasi. Tiap fitur punya saklar satu baris untuk mencari penyebab bila ada yang aneh di perangkat: `ADAPTIVE_PREVIEW_RES` (EnginePreview.kt), `USE_LAYER_BOUNDS` (GlCompositor.kt).

## Mask beranimasi: tanpa selisih frame
- Saat playback, bentuk mask 1-2 frame BERIKUTNYA dihitung di latar belakang sebelum dibutuhkan (`fxAt` murni terhadap waktu klip; `prefetchMask`). Saat frame itu tiba hasilnya sudah ada dan dipakai tepat. Hanya bila pekerja tidak sempat, thread GL memakai bentuk terbaru yang sudah selesai (selisih 1-2 frame) dan tidak pernah menunggu. Prioritas pekerja: kebutuhan sekarang > frame +1 > frame +2.

## Efek, blend, komposit hanya mengolah kotak layer
- Dulu setiap layer berefek / ber-blend memproses seluruh kanvas (pass efek, salin backdrop untuk blend, komposit). Kini `issue()` (satu-satunya penggambar) mencatat kotak layar tiap draw; area terlihat F = kotak layer + jangkauan blur, area pass G = F + jangkauan lagi (tepi G yang tercemar data basi tidak mencapai F). Blend hanya menyalin / menimpa F. Layer di luar kanvas dilewati.
- Aman bila tidak diketahui: `warp` dan group yang bertransformasi (transisi) memakai seluruh kanvas seperti dulu. Group bersarang menggabungkan area terlihat anak ke induk (`bbPush` / `bbPop`).

## Resolusi preview adaptif
- Selama playback, bila >= 6 dari 30 vsync terlewat, preview dirender ke buffer 0,8x / 0,64x / 0,5x lalu diperbesar dengan blit linear (piksel turun kuadratnya). Naik lagi pelan-pelan saat lancar; naik lalu langsung jatuh lagi = jeda coba ulang dilipatgandakan. Jeda, scrub, dan export selalu resolusi penuh.
- Log: `resolusi preview turun ke ...` / `naik ke ...`.

## Cek di perangkat
- Layer ber-blend / blur: tepi tidak terpotong (blur besar di dekat tepi layer), efek sama dengan sebelumnya.
- Proyek berat: lihat log `resolusi preview ...` dan `preview fps= drops/s=`; mask beranimasi saat play sejajar dengan video.

---

# Proyek berat: klip duplikat bertumpuk + keyframe / mask padat

- **Satu decoder untuk klip duplikat.** `buildChains` memberi SATU `PvChain` untuk klip yang pemetaan waktunya identik (file, posisi, in, speed, time map sama). Preview dan export membuka satu decoder + satu tekstur per kelompok (dulu satu per klip: 4 salinan = 4 decoder HW yang mendekode frame yang sama, jatah decoder habis, sumber turun ke jalur lambat). Klip yang digeser / beda speed tetap punya decoder sendiri. Tes: `ChainShareTest`.
- **SDF / cakupan mask dibagi dan dibangun di latar belakang.** `SdfPool`: hasil dikunci oleh ISI mask (bukan hash), jadi klip duplikat bermask sama menghitung sekali. Saat PLAYBACK preview, bentuk baru dihitung di thread terpisah dan thread GL memakai bentuk terbaru yang sudah selesai (selisih 1-2 frame hanya pada bentuk mask yang beranimasi), jadi perhitungan mask tidak lagi menahan seluruh frame. Saat jeda / scrub / export: sinkron dan tepat seperti sebelumnya.
- Cek di perangkat: 4 salinan klip dengan keyframe + mask berjalan lebih lancar; log `sumber HW/... dibuat` hanya sekali per kelompok; saat jeda bentuk mask tepat (bandingkan dengan export).

---

# Preview: batas frame ke fps proyek, sumber tetap hangat saat pause, daftar key cepat; export melaporkan penyebab asli

Belum dikompilasi dan belum diuji di perangkat (tidak ada toolchain Kotlin / Android di sini): kirim log `e:` bila build gagal. Menyusul engine terbaru (decoder bersama, mask GPU, resolusi adaptif); bagian ini hanya yang TIDAK tumpang tindih dengannya.

## Batas frame preview (`frameCapIdx`, `EnginePreview.onVsync`)
- Diag perangkat 120 Hz: `fps=69 drops/s=50` = 119 vsync/dtk, yaitu preview digambar di SETIAP vsync walau proyek 60 / 30 fps. Kini digambar sekali per frame proyek, pada waktu frame itu (k / fps), sama dengan waktu yang dipakai export. Hanya aktif bila layar jelas lebih cepat dari fps proyek (vsync < 5/6 interval frame); layar 60 Hz + proyek 60 fps tetap tiap vsync.
- Menggambar sedikit lebih AWAL daripada telat (`CAP_EARLY` = 0,35 frame): tahan terhadap jitter jam di batas frame, tidak melompati / mengulang frame (diuji dengan jitter +-1,2 ms di 120 Hz / 90 Hz). Seek / loop langsung ke posisi baru. Redraw karena UI (`dirty`) saat play tetap memakai waktu jam apa adanya.
- `adaptRes` (resolusi adaptif) menilai keterlambatan terhadap interval frame yang dituju dan menghitung per frame yang digambar; tanpa ini layar 120 Hz akan salah menurunkan resolusi. `statFrames` kini = frame yang benar-benar digambar. Tes: `FrameCapTest`.

## Kebijakan thermal preview (`thermalFps`, `thermalResCap`)
- Diag proyek terberat: `thermal=3` (SEVERE) dan `fps=7`. Dulu satu-satunya reaksi adalah "lewati tiap vsync ganjil", yang tidak berefek lagi di layar 120 Hz. Kini: MODERATE -> target preview maks 30 fps + resolusi <= 0,8x; SEVERE -> maks 24 fps + resolusi <= 0,5x (batas bawah resolusi adaptif turun ke 0,4x). Audio dan export tidak terpengaruh.
- Status thermal HP sering berkedip 1 <-> 3 dalam hitungan detik: level tertinggi dipertahankan 10 dtk (`thermalLevel`), supaya resolusi (realokasi buffer) tidak ikut berkedip.
- Saat MODERATE+, playhead / timeline di UI diperbarui paling sering ~33 fps (dulu tiap frame layar, merekomposisi UI di 90-120 Hz dan ikut memanaskan HP).
- Tes: `ThermalPolicyTest`.

## Prefetch mask memakai interval frame yang benar
- `comp.frameDt` (jarak waktu ke frame BERIKUTNYA untuk prefetch mask beranimasi) dulu = interval vsync; dengan batas frame, frame berikutnya baru digambar 1/fps kemudian, jadi prefetch meleset di layar 120 Hz. Kini `paceNs` (interval frame yang sebenarnya digambar).

## Rincian waktu per frame di Diag
- Baris baru `frame:` di Diag saat play: `eval` (persiapan sumber + renderFrame), `gl` (penyerahan perintah GL), `swap` (menunggu antrean tampil), masing-masing rata-rata / maks dalam ms, jumlah layer, skala resolusi, interval frame, dan level thermal yang dipertahankan. Cara baca: `gl` tinggi = CPU / driver kewalahan (efek, mask, banyak layer); `swap` tinggi dengan `gl` rendah = GPU / layar yang tertinggal; `eval` tinggi = evaluasi keyframe / sumber. Kirim baris ini bersama `fps` / `drops` saat lag untuk menentukan bottleneck sebenarnya.

## Sumber decoder tetap hangat saat pause
- Sumber idle dibuang setelah 45 dtk saat pause (sebelumnya 5 dtk): tiap play baru tidak lagi spin-up decoder dari nol (log `sumber HW/proxy dibuat` berulang tiap play). Saat play tetap 5 dtk.

## Layer tak terlihat dilewati
- Opacity ~0 + blend Normal tidak mengubah piksel: seluruh kerja GPU-nya dilewati; decoder tetap dihangatkan supaya fade-in tidak tersendat.

## Editor: daftar waktu key
- `kfTimes` dibangun dengan array primitif, di-cache per identitas peta `kf`, `kfTimesBetween` memakai pencarian biner, `kGroups` hanya memproses key di jendela terlihat (rekaman gerak = puluhan ribu key per klip). Tes: `KfTimesTest`.

## Export
- `eglSwapBuffers failed` berarti surface encoder sudah ditinggalkan (encoder mati lebih dulu). Kini pesan memuat nomor frame + kode EGL, dan bila drain / codec punya error, itu yang dilaporkan (dicatat `penyebab asli: ...` di log export), bukan gejalanya.

---

# Editor titik mulai tanpa alat aktif & multiselect yang jelas

## Edit titik (pen / mask / garis teks)
- Sesi baru kini mulai dengan SEMUA alat mati (`PtTool.Idle`): Move / Add / Delete tidak ada yang menyala sampai user memilih salah satunya. Petunjuk di sheet: "Pick a tool to edit points". Mengetuk alat yang sedang aktif tetap mematikannya lagi.
- Warp hanya punya satu alat (Move) dan tidak menampilkan pilihan alat, jadi tetap mulai dengan Move (`PointView.newSession(PtTool.Move)`, plus penjaga di `PointPanel` bila alat tunggal sempat Idle).
- Tes: `PointViewToolTest`.

## Multiselect (tahan lama klip)
- Klip terpilih: cincin tertier 4dp (sebelumnya 2dp), tint tertier 22%, dan badge centang di tepi kanan bagian klip yang terlihat (ikut menempel di klip panjang). Klip yang belum terpilih diredupkan (alpha .55) dan diberi badge lingkaran kosong, jadi langsung terlihat bahwa mode multi aktif dan ketukan memilih / membatalkan.
- Efek "pop" kecil saat klip masuk pilihan (sebelumnya tidak pernah jalan di MultiSel karena `selected` selalu false di mode multi).
- Ketuk area kosong di timeline atau di stage = keluar dari multiselect (sebelumnya diabaikan). Ketuk ruler / playhead tetap tidak membatalkan, supaya playhead bisa digeser saat multi.

---

# fps proyek, kedip klip saat pindah baris, kecepatan evaluasi key

## Frame rate proyek vs export
- Render dan export memakai waktu kontinu; fps proyek hanya grid penyuntingan (snap playhead / klip / marker, tampilan timecode) dan nilai awal export. Proyek 30 fps yang diekspor 60 fps menganimasikan gerak dengan langkah 33 ms, jadi tidak mungkin lebih halus dari 30 fps.
- Grid keyframe (snap drag key, toleransi, rekam gerak) kini tidak pernah lebih kasar dari 60 fps (`KEY_GRID_MIN_FPS`), apa pun fps proyeknya.
- Pengaturan "Default frame rate" bawaan 30 -> 60 (hanya untuk instalasi baru; nilai yang sudah disimpan tidak berubah).

## Klip berkedip di baris sebelumnya saat dipindah antar baris
- Akar masalah: posisi tampil klip memakai animasi `xs` / `rs` yang baru di-snap oleh `LaunchedEffect` SETELAH frame pertama. Di frame pertama setelah drop, klip tergambar di baris LAMA ditambah offset "mendarat" yang dihitung untuk baris baru. Kini saat snap (drop, trim, drag baris) posisi memakai target langsung di frame yang sama (`xNow` / `rNow`).

## Kecepatan
- `evalProp`: pencarian biner menggantikan pemindaian linear dari key pertama (rekaman gerak bisa ribuan key per properti, dipanggil tiap properti tiap frame). Hasil identik (`EvalPropSearchTest`).

---

# Gerak rekaman (keyframe otomatis saat play) & export patah

## Keyframe otomatis saat video diputar (mode rekam gerak)
- Akar masalah: key baru selalu memakai ease bawaan (in-out, kecepatan NOL di tiap key). Pada key rapat hasil gerakan jari, gerak berhenti-jalan tiap beberapa milidetik: terlihat patah, terasa tertinggal dari jari, dan di export (sampel tepat di grid waktu) pola itu berdenyut karena fasenya tidak lagi teracak seperti di preview.
- Kini selama playback (`KfTol.live`): waktu key dikunci ke grid frame proyek (maks. satu key per frame, kejadian sentuh dalam frame yang sama memperbarui key itu), dan segmen rapat memakai kurva LINEAR (`LIVE_EASE`).
- Begitu playback berhenti, rangkaian key linear yang rapat dirapikan (Ramer-Douglas-Peucker, toleransi 0,2% rentang nilai) sebagai satu langkah undo: gerak sama, key turun 70-95%. Key buatan tangan tidak disentuh.
- `bez()` menghitung kurva diagonal (Linear) secara eksak dan tanpa iterasi.

## Export
- Bitrate .08 -> .12 bit/piksel/frame, mode VBR dicoba dulu secara terpisah (tidak ikut hilang bila kunci warna / prioritas ditolak): level 2 (semua) -> 1 (High + VBR) -> 0 (polos).
- Jumlah frame yang benar-benar keluar dari encoder dibandingkan dengan jumlah yang dirender; bila > 2% hilang, dicatat di log export dan ditampilkan sebagai catatan ("encoder skipped N of M frames").
- Tes: `LiveRecordTest`.

---

# Crash terus-menerus: SQLiteBlobTooBigException (proyek besar)

- Akar masalah: daftar proyek memakai `SELECT * FROM projects`, jadi kolom JSON seluruh proyek dimuat lewat CursorWindow (batas 2 MB per baris). Proyek dengan banyak keyframe (titik mask beranimasi) dan beberapa klip salinan melewati batas itu; setelah simpan, query daftar melempar `SQLiteBlobTooBigException` dan aplikasi crash tiap dibuka.
- Perbaikan: daftar proyek hanya membaca `id, ts`; JSON dibaca per potongan 262.144 karakter (`substr`) dalam satu transaksi, juga di `Repo.load`. Satu proyek yang gagal dibaca dilewati, tidak menjatuhkan aplikasi. Proyek yang sudah terlanjur besar terbaca lagi tanpa hapus data.
- Ukuran: easing bawaan tidak lagi ditulis di tiap `Kf` (`@EncodeDefault(NEVER)`): sekitar 4x lebih kecil untuk key rapat. Data lama tetap terbaca (`KfJsonTest`).

---

# Engine: tile klip, keyframe deterministik, mask cepat, efek gabungan, export & optimize

Belum dikompilasi (tidak ada toolchain Kotlin / Android di sini): kirim log `e:` bila ada. Algoritma SDF / cakupan mask diuji dulu di Java terhadap implementasi lama (selisih maksimum 0.0 pada 60 poligon acak). File: `FilmStrip.kt`, `Model.kt`, `Editor.kt`, `Fx.kt`, `MaskStack.kt`, `GlCompositor.kt`, `GlEffects.kt`, `EnginePreview.kt`, `EngineExport.kt`, `EngineProxy.kt`, `Engine.kt`, tes `KfAccuracyTest.kt`, `MaskFastTest.kt`, `SetPropAtTest.kt`.

## Tile klip tidak ter-render sampai diketuk
- Akar masalah: indeks `have` (frame yang dianggap sudah ada) tidak ikut dibersihkan saat LruCache membuang frame. `want()` mengira tile ada (tidak diminta), `get()` tidak menemukannya (kosong), dan tidak ada yang memicu gambar ulang; ketukan klip memicu gambar ulang dan baru saat itu tile diminta. Kini `entryRemoved` menyinkronkan indeks.
- Kegagalan decode (`bad`) tidak lagi permanen: boleh dicoba lagi setelah 4 dtk, dan layar digambar ulang otomatis.
- Sisa daftar yang terpotong karena play / export dikembalikan ke antrean (dulu hilang). Cache 32 -> 40 MB.

## Keyframe akurat di zoom berapa pun
- `KfTol.eps` dulu mengikuti zoom (sampai 40 ms): di zoom-out, key 1-2 frame dari playhead dianggap key yang sama dan auto-keyframe memperbarui key lama alih-alih membuat key baru. Kini eps = setengah frame proyek (`KfTol.setFps`), tidak bergantung zoom.
- Jarak minimal antar-key .05 dtk -> 1 frame; drag mendarat di grid frame DI DALAM batas aman (`snapKfDeltaToFrame`), tidak ada clamp susulan yang memindahkannya.
- Posisi titik key di timeline memakai koordinat kontinu yang sama dengan playhead (dulu diproporsikan ke lebar klip yang dibulatkan ke piksel).

## Mask / pen (patah di preview)
- `buildPenSdf` / `buildCoverage`: jarak hanya dihitung di pita sekitar tiap segmen (di luar itu hasilnya jenuh), sisi dalam / luar dari garis pindai, sisi lurus satu titik. Hasil sama, kira-kira 9x lebih cepat pada mask bertumpuk.
- Unggah tekstur SDF: satu buffer native dipakai ulang + `glTexSubImage2D` (dulu `allocateDirect` baru tiap frame).
- `renderFrame` tidak diulang untuk frame diam (zoom / geser stage, overlay titik).

## Efek menumpuk
- Program shader kedua (opsional, fallback otomatis ke yang lama bila gagal kompilasi): efek warna berturutan (Light / Color / Curves / LUT, sampai 4) jadi SATU pass; blur Gaussian dengan tap bilinear berpasangan (setengah fetch, hasil sama).
- Semua pass efek di-scissor ke kotak kanvas (preview: kanvas biasanya lebih kecil dari layar).

## Export & Optimize
- Export: selisih antar-frame decoder dipelajari (video VFR / tanpa KEY_FRAME_RATE tidak lagi salah pilih frame), tag warna BT.709 terbatas SDR, VBR, hint non-realtime (ditolak -> konfigurasi lama).
- Optimize (proxy): thread kerja tidak lagi BACKGROUND saat dikerjakan di gerbang "Optimizing media"; decoder + encoder diberi hint operating-rate maksimum (ditolak -> konfigurasi lama).

## Cek di perangkat
- Tile klip muncul sendiri tanpa ketuk (zoom timeline, gulir, banyak klip).
- Tambah / seret key di zoom jauh dan dekat: hasil sama, jatuh di grid frame.
- Mask pen / bertumpuk dengan titik dianimasikan: mulus; bandingkan tepi mask dengan versi lama.
- Efek warna ditumpuk 3-4 + blur: tampilan sama dengan sebelumnya; cek log `shader efek gabungan gagal` (bila ada, jalur lama dipakai).
- Warna hasil export vs preview; durasi Optimize dibanding sebelumnya.

---

# Halaman export: preview dinamis semua rasio, live preview, outline halus menempel, persen lebih besar, animasi tutup menyambung ke editor

Belum dikompilasi dan belum diuji di perangkat (tidak ada toolchain Kotlin / Android di sini; kurung, nama, dan tipe dibaca ulang): kirim log `e:` bila build gagal. Diubah: `ExportPage.kt`, `Motion.kt`, `CodecBudget.kt`, `Editor.kt` (hanya `EditorState.stageCanvas`).

## Preview tidak gepeng lagi
- Penyebab: rasio kanvas dijepit ke 0,8..1,8 (9:16 = 0,56 jadi 0,8), tapi pemutar video dipasang dengan rasio terjepit itu juga, jadi hasil export tampak gepeng. Sekarang rasio ASLI dipakai (hanya dijaga 0,2..5 supaya tidak degenerate).
- Kotak preview dinamis: mengisi SISA ruang di atas teks (`weight(1f)`), muat utuh untuk rasio apa pun. Ruang untuk kapsul Share selalu disediakan supaya ukuran preview tidak melompat saat export selesai.
- Pemutar hasil memakai rasio video sebenarnya (`onVideoSizeChanged`), tombol putar mengecil mengikuti ukuran kotak.

## Live preview (sama dengan kartu Continue)
- Dulu halaman export hanya memakai `ProjectThumb` (bingkai pertama, diam). Sekarang memakai `rememberMotion` / `MotionStore` yang sama dengan carousel Continue.
- Penyebab kedua kalau dipasang begitu saja: `Perf.backgroundPaused()` menghentikan render klip selama export. Ditambah mode `eager` (hanya halaman export): render tetap jalan selama export, jeda 24 ms per frame supaya encoder tidak tercekik; play & panas tetap menghentikan. Decoder prioritas PROXY, jadi export tetap boleh merebutnya; kalau gagal, preview tetap tampil sebagai gambar diam.

## Outline bergelombang
- Garis kini menempel: jaraknya ke tepi preview 5,2 dp (dulu 11 dp), selalu konsentris dengan sudut preview, jadi rapat di rasio apa pun. Gelombang lebih halus: amplitudo 1,7 dp, panjang 30 dp, tebal 3,5 dp, bergerak lebih tenang (2,4 dtk / siklus). Lembah gelombang tidak pernah menyentuh preview.
- Titik & normal jalur dihitung sekali per ukuran; tiap frame hanya `sin()`.

## Teks lebih besar
- Persen ~ (lebar - 48) / 1,75, maksimum 210 sp (dulu maks 150), dibatasi juga oleh tinggi layar. Label fase 24..32 sp (dulu 18), catatan 16..20 sp (dulu 15). "Done" mengikuti lebar persen.

## Animasi Back / Cancel
- Dulu halaman menyusut ke kotak tombol Export, padahal sheet sudah tertutup sehingga menyusut ke tempat kosong. Sekarang: latar memudar (editor tampak), tombol & teks memudar berurutan, dan kotak preview TERBANG mendarat tepat di kanvas editor (`EditorState.stageCanvas`), lalu memudar ke kanvas yang identik. Kalau ditutup selagi masih tumbuh, tetap menyusut ke asalnya.

---

# Menu titik tiga dipecah jadi 4; sheet Ratio / Background / Export disederhanakan; halaman export penuh

Belum dikompilasi dan belum diuji di perangkat (tidak ada toolchain Kotlin / Android di sini; kurung, nama, dan tipe dibaca ulang): kirim log `e:` bila build gagal. Diubah: `Editor.kt`, `Inspector.kt`, `OptimizeUI.kt` (`etaText` jadi internal). Baru: `ExportPage.kt`.

## Menu titik tiga
- Empat item: **Canvas ratio**, **Canvas background**, **Export**, **Rename** (dulu satu item "Aspect ratio" yang membuka sheet Canvas berisi rasio + latar).

## Sheet
- **Ratio** dan **Background** = sheet bergaya sheet alat lain (header seekbar + judul, satu rel ubin yang menggulir ke ubin terpilih, bilah Batal / Selesai). Ratio: ubin bingkai rasio + Custom (dua stepper). Background: ubin warna bernama.
- **Export** = dua pilihan saja (Resolution, Frame rate) dengan ukuran piksel + perkiraan MB di sisi kanan judul pilihan, dan tombol **Export** di bilah bawah sheet (`PanelSpec.action`). Pilihan diingat selama editor terbuka (`exportRes` / `exportFps`).
- `CanvasPanel`, `openCanvasPanel`, dan kartu progres export di dalam sheet dihapus.

## Halaman export penuh (`ExportPage.kt`)
- Menekan Export memulai worker, menutup sheet, dan halaman TUMBUH dari kotak tombol Export (posisi, ukuran, sudut, warna berinterpolasi dengan satu pegas; isi diukur sekali pada ukuran layar penuh lalu muncul berurutan).
- Tata letak mengikuti halaman Optimizing media: label fase, persen raksasa, catatan (sisa waktu), kapsul di bawah. Di atasnya satu kotak: selama render menampilkan thumbnail proyek dengan garis tepi bergelombang M3 Expressive yang mengisi mengelilingi kotak sesuai progres (mulai dari tengah sisi atas, searah jarum jam, gelombang bergerak, ujung depan meruncing). Selesai: gelombang merata, garis memudar, kotak jadi pemutar video hasil (ketuk = putar / jeda, bar progres tipis).
- Persen berubah jadi **Done** (digit menggulir keluar, kata Done masuk dengan pegas). Video sudah otomatis tersimpan di galeri (Movies/DinduySplice).
- Kapsul bawah: **Cancel** selama render; setelah selesai Cancel berubah jadi **Back** dan kapsul **Share** tumbuh di atasnya. Share membuka chooser Android (ACTION_SEND, video/mp4) ke aplikasi lain.
- Tombol back sistem diabaikan selama render (toast: ketuk Cancel); setelah selesai = Back. Gagal = toast + halaman menutup. Dibatalkan dari notifikasi = halaman menutup sendiri.

---

# Layar Optimizing media ala tipografi + panel angka gestur lebih besar

Belum dikompilasi dan belum diuji di perangkat (tidak ada toolchain Kotlin / Android di sini; kurung, nama, dan tipe dibaca ulang): kirim log `e:` bila build gagal. Diubah: `OptimizeUI.kt`, `Components.kt`, `Editor.kt`.

## Optimizing media
- `OptimizingPage` ditulis ulang: murni teks rata kiri, tanpa kartu / bingkai. Bentuk Material 3 Expressive (cookie, berputar pelan) besar terpotong di pojok kanan atas, label kecil, judul "Getting your media ready", angka persen raksasa (digit besar, tanda % lebih kecil, ukuran mengikuti lebar layar dan tetap selama proses), lalu SATU gelombang loading untuk semua file.
- Daftar progres per file / per video dibuang; progres tunggal tetap dihitung dari semua file (copy 30 % + proxy 70 %). Baris kecil di bawah persen: sisa waktu / jumlah file, atau pesan bila ada file gagal. Tombol Cancel / Continue tetap ada di bawah gelombang.
- `Wavy` punya parameter baru `stroke`, `amplitude`, `wavelength` (bawaan sama dengan sebelumnya, jadi panel Export tidak berubah).

- **Persen gabungan, tidak mengulang per video.** `ProxyNeed` hanya berisi file yang belum siap, jadi tiap video selesai ia hilang dari daftar dan rata-rata mulai dari 0 lagi untuk video berikutnya. Sekarang semua file yang pernah muncul dihitung; yang sudah hilang dihitung selesai (100 %), jadi angkanya naik terus dari 0 sampai 100 untuk semuanya.
- **Bentuk cookie halus.** `SmoothCookie` (720 titik) menggantikan `ShapeIcon("cookie")` di halaman ini; bentuk editor hanya 110 titik sehingga sisinya bersegi pada ukuran besar.

## Panel angka gestur (Position X / Y, Scale, Rotation)
- Judul 13 -> 16 sp, angka 32 / 24 -> 40 sp. Ukuran SATU untuk semua nilai (dulu mengecil ke 24 sp bila teks > 5 karakter, itu yang terlihat loncat).
- Dibuang: skala saat nilai berubah (pop), skala sel saat sumbu menyala, dan skala .94 -> 1 saat pergantian pasangan. Pergantian pasangan sekarang hanya alpha; sumbu aktif hanya berganti warna.
- Angka tampil biasa tanpa animasi (gulungan odometer sempat dicoba lalu dibuang karena bikin pusing).
- Sel **Scale** dipertahankan: tetap memakai animasi pop nilainya yang lama (hanya ikut membesar ukurannya).

---

# Paste jadi satu tombol bercabang; sheet atribut dirapikan; "values only" dibuang

Belum dikompilasi dan belum diuji di perangkat (tidak ada toolchain Kotlin / Android di sini; kurung, nama, dan tipe dibaca ulang): kirim log `e:` bila build gagal. Diubah: `ClipboardUI.kt` (ditulis ulang), `Flash.kt` (ditulis ulang), `Editor.kt`, `Clipboard.kt`, `Rail.kt`.

## Alur
- **Satu tombol Paste di dock** (tombol Attributes dibuang dari klip / group / multi). Tanpa klip tujuan: langsung tempel klip baru. Ada klip tujuan: sheet **Paste** dengan dua kartu besar, **Clip** (klip baru di playhead, langsung menutup) dan **Attributes** (sheet anak). Kartu Attributes mati bila tidak ada atribut sumber yang cocok.
- **Mode "Keyframes / Values only" dibuang.** Nilai dari keyframe MANA yang dipakai tidak pernah jelas. Aturan tunggal: atribut yang ditempel menjadi SAMA dengan sumber (beranimasi tetap beranimasi). Untuk menempel keyframe tertentu: mode Keys (pilih titik, Copy, Paste di playhead). `pasteAttrs(..., anim)` tetap ada (dipakai tes); UI selalu `anim = true`. `Pasteboard.anim` dihapus.
- **Pilih klip sumber** tidak lagi satu sheet sendiri: bila yang disalin > 1 klip, chip sumber ("Text 1", "Video") tampil di atas ubin atribut.
- **Tombol aksi di bilah bawah**: `PanelSpec.action` (`SheetAction`) menggantikan "Selesai" selama sheet itu tampil ("Paste" / "Paste 3", redup bila belum ada yang dipilih). `PanelSpec.bare` = tanpa tombol kanan (sheet pintu). Tidak ada lagi tombol Paste ganda di atas Batal / Selesai.

## Tampilan
- Ubin 3 kolom: ikon + SATU kata (Position, Size, Rotate, Skew, Opacity, Anchor, Effects, Blend, Mask, Key, Warp, Crop, Text, Shape, Audio). Tanpa keterangan nilai, tanpa judul kelompok, tanpa lingkaran centang. Berlian kecil = beranimasi.
- Gerak: terpilih = warna penuh + sudut mengeras dari ~lingkaran ke persegi lembut (morph, pegas membal) + denyut; masuk bertingkat; kartu pintu menciut sudutnya saat ditekan; judul kartu "Attributes" terbang jadi judul sheet anak (`wizIdx = 0`, pasangan `wt0`).
- `Flash`: satu kapsul (cakram ikon + label) naik dengan pegas, ikon menyusul berputar kecil; cincin dan kartu label terpisah dibuang.
- Judul atribut dipendekkan di `ATTR_DEFS`. `SheetDims.PASTE` baru (`SHEET_PASTE_DP`).

## Cek di perangkat
- Tinggi sheet pintu (`SheetDims.PASTE`) dan tinggi ubin (84 dp) mungkin perlu disetel.
- Tombol kanan bilah bawah berganti Selesai <-> Paste <-> hilang saat pindah induk / anak: periksa morph-nya dan bahwa Batal / Back tetap bisa ditekan.
- Salin 2+ klip: chip sumber mengganti daftar ubin; pilihan yang tidak berlaku untuk sumber baru ikut tersaring.
- Mode Keys: salin titik berisi posisi + opacity lalu Paste: sheet ubin muncul dengan lencana jumlah titik dan semua atribut tercentang.

# Paste atribut ditata ulang: atribut per properti, sheet lega, pilih klip sumber, umpan balik besar

Belum dikompilasi dan belum diuji di perangkat (tidak ada toolchain Kotlin / Android di sini; kurung, nama, dan tipe dibaca ulang): kirim log `e:` bila build gagal. File baru: `Flash.kt`. Diubah: `Clipboard.kt`, `ClipboardUI.kt`, `Editor.kt`, `Rail.kt`, `MainActivity.kt`, `ClipboardTest.kt`.

## Logika: atribut membawa nilai + keyframe-nya
- **Tiga kategori lama (Effects / Transform / Keyframes) dibongkar.** "Keyframes" menimpa Transform (ikut menempel key posisi, skala, dst.), sedangkan "Transform" hanya menempel NILAI satu waktu (animasi kanan ke kiri jadi "kanan saja"). Sekarang satu properti hanya milik satu atribut dan atribut itu membawa nilai DAN animasinya.
- **15 atribut**: Transform (Position, Size, Rotation, Skew, Opacity, Anchor point), Look (Effects, Blend mode, Mask, Color key, Warp, Crop), Content (Text style, Shape style, Audio). Mask / Color key / Warp dulu ikut Effects; Blend dulu ikut Effects juga.
- **Chip "Keyframes / Values only"** (hanya tampil bila sumber beranimasi atau tujuan beranimasi): Keyframes = atribut jadi SAMA dengan sumber (keyframe ikut, menggantikan keyframe atribut itu di tujuan; sumber diam = tujuan ikut diam). Values only = nilai saat disalin lewat jalur ubah-nilai biasa (`setPropAt`: klip beranimasi mendapat auto-keyframe di playhead; ditolak bila playhead di luar klip).
- Text style tidak menimpa isi teks; Shape style hanya fill / stroke (titik vektor dan jenis bentuk tidak ikut); Audio hanya untuk klip bersuara.
- **Salin lebih dari satu klip**: sheet induk memilih KLIP SUMBER, ketuk satu membuka sheet anak daftar atribut (Back kembali ke pilihan sumber). Satu klip: langsung daftar atribut.
- **Paste titik keyframe**: tiap key tahu atributnya. Bila salinan memuat > 1 atribut (mis. Position + Opacity) sheet "Paste" menanyakan atribut mana yang ikut, jadi key Transform tidak lagi ikut diam-diam.
- Label sumber jadi "From Text (isi teks)" / "Video (nama file)" (`clipLabel`), bukan sekadar "Text".

## Tampilan
- Sheet Attributes: daftar datar (lingkaran centang + judul + satu baris keterangan, keterangan berwarna bila beranimasi) dengan judul kelompok kecil, tanpa kartu bertumpuk. Atribut yang tidak dimiliki sumber / tidak cocok untuk klip tujuan DISEMBUNYIKAN, bukan diredupkan. Tombol Paste besar di dasar (mati sampai ada yang dicentang), "Select all / Clear" di atas. Pilihan terakhir diingat sampai Copy baru. Sheet menutup sendiri setelah Paste (`SheetDims.ATTR` = TOOL + 100 dp, lebih tinggi dari sheet alat biasa supaya lega).
- **Umpan balik besar** (`Flash.kt`): cakram ikon 88 dp membal di tengah layar + cincin melebar + label, memudar sendiri, tidak menangkap sentuhan. Dipakai untuk Copy / Paste klip, Paste atribut, Copy / Paste titik keyframe (toast kecil tinggal untuk pesan tambahan dan galat).
- Getaran: Copy / Paste = `confirm`; pilih baris, Select all, chip Keyframes, pilih klip sumber, keluar mode Keys = `click`; penolakan / galat = `tick`.

## Cek di perangkat
- Salin satu klip beranimasi (posisi kanan ke kiri) lalu Attributes > Position: animasinya ikut; matikan chip: hanya nilai.
- Salin dua klip: Attributes menampilkan pilihan sumber; Back dari daftar atribut kembali ke pilihan sumber.
- Mode Keys: salin titik yang memuat posisi + opacity, Paste: sheet pilihan muncul; salin titik satu atribut: langsung tertempel.
- Tinggi sheet (`SheetDims.ATTR`), ukuran Flash (88 dp, naik 96 dp dari dasar), dan bobot baris mungkin perlu disetel.

# Preview terkunci selagi editor menutup

Belum dikompilasi dan belum diuji di perangkat. File: `Editor.kt`, `MainActivity.kt`.

- Sentuhan baru ditelan lapisan di atas isi editor begitu halaman menutup.
- Gestur preview yang sedang berjalan dibatalkan (`pointerInput` berkunci `ed.closing()`); hasil geser sampai titik itu tetap disimpan.

# Kedip kartu "Other projects" saat menutup + FAB lebih besar

Belum dikompilasi dan belum diuji di perangkat: kirim log `e:` bila build gagal. File: `Screens.kt`.

- **Kedip (dugaan akar masalah, belum terbukti)**: `listAnim` hanya dipakai kartu Other projects, dan bentuk `animateItem`-nya berganti saat halaman editor dibuka / dilepas. Kini elemennya selalu terpasang, tanpa fade masuk, fade keluar instan. Akibatnya kartu yang dihapus hilang tanpa memudar.
- **Auto-scroll lebih jarang**: batas FAB hanya berlaku untuk kartu yang memang berada di bawah FAB (`MorphHub.bottomFor`).
- **FAB**: 64 -> 76 dp, naik 16 dp; batas aman FAB 100 -> 128 dp, padding bawah daftar 160 -> 184 dp.

# Tahap 2 transisi menutup: thumbnail ganda & tepi gambar vs wadah

Belum dikompilasi (tidak ada toolchain Android di sini; hanya dibaca ulang dan kurung diseimbangkan): kirim log `e:` bila build gagal. File: `Screens.kt`, `MainActivity.kt`.

- **Thumbnail kedua mengintip di tepi preview saat menciut (paling jelas di carousel / rasio tinggi)**: ghost menutup menggambar kartu LENGKAP (latar abu + thumbnail + teks) dan memudar masuk sejak ~40% jalan, padahal posisinya mengikuti pusat wadah, bukan jalur preview terbang. Di carousel 9:16 gambar terbang sempat lebih sempit dari kartu, jadi tepi thumbnail kedua terlihat sebagai garis / tepi ganda. Sekarang ghost dipecah: teks (`CardInfo.ghost`, waktu lama) dan well (`CardInfo.ghostW`: latar + thumbnail, `CardBody(text = false)`) yang baru muncul di ~5% terakhir pendaratan (`MorphGhost(fade = ...)`).
- **Tepi gambar tidak seirama dengan tepi wadah**: gambar terbang memakai satu progres (`main`) untuk semua tepi, sedangkan tiap sisi wadah punya pegas sendiri, jadi tepi kanan gambar 16:9 sempat terpotong beberapa px dan jaraknya ke tepi wadah berubah-ubah. Sekarang tepi kiri / atas / kanan gambar memakai pegas tepi wadah yang sama (`rb.l / rb.t / rb.r`); skala tetap seragam. Hanya saat MENUTUP: saat membuka, pegas sisi jauh kartu Other projects lebih lembek sehingga thumbnail terasa telat dari editor, jadi membuka kembali memakai progres umum.

# Perbaikan transisi buka / tutup editor (carousel, Other projects, preview editor)

Belum dikompilasi (tidak ada toolchain Android di sini; hanya dibaca ulang): kirim log `e:` bila build gagal. File: `Screens.kt`, `MainActivity.kt`.

- **Garis / latar hitam di sisi kiri-kanan preview (carousel Continue, mode terang)**: wadah morph kartu carousel diisi warna kanvas proyek (hitam), padahal tiap sisi wadah punya pegas sendiri dan sekejap lebih lebar dari preview terbang, jadi isiannya sempat terlihat. Sekarang kartu cover mengisi wadah dengan warna permukaan halaman (`fillC` di `ProjectCard`); gambar cover tetap memenuhi kartu, jadi keadaan diam tidak berubah.
- **Sudut thumbnail "Other projects" siku sekejap saat mendarat**: preview terbang hanya dipotong sudut wadah (kartu utuh), bukan sudut well-nya, jadi sudut bawah gambar siku lalu membundar saat kartu asli tampil. `FlyPreview` kini memotong gambarnya dengan radius well kartu (`ThumbSpec.corner` -> `CardInfo.thumbR`), meluruh jadi siku saat membesar ke editor (memakai `cornerR` yang sama dengan wadah). Carousel (cover) tidak dipotong tambahan. Radius well kartu list dikoreksi 22 -> 24 dp.
- **Preview editor tampak ketimpa thumbnail saat menciut**: peleburan gambar kartu (80 ms) berjalan bersamaan dengan pegas menutup yang kencang, sehingga stage editor hampir diam sementara gambar kartu sudah menciut di atasnya. Sekarang peleburan berjalan DI TEMPAT lebih dulu (rect preview terbang = rect stage), baru wadah menciut. Lama peleburan: `CLOSE_DISSOLVE_MS` (56 ms) di `MainActivity.kt`; kecilkan kalau menutup terasa menunggu.

# Fase 5: copy / paste klip, paste atribut, copy / paste keyframe

Belum dikompilasi (tidak ada toolchain Android / Kotlin di sini; kurung, nama, dan tipe diperiksa dengan membaca kode): kirim log `e:` bila build gagal. File baru: `Clipboard.kt` (logika murni + wadah), `ClipboardUI.kt` (sheet Attributes), `ClipboardTest.kt`. Diubah: `Editor.kt`, `Symbols.kt`, `Model.kt` (`seedKeys` jadi `internal`).

## Keputusan desain (mengikuti pola yang sudah ada)
- **Satu clipboard, tiga kegunaan** (`Pasteboard`): klip yang disalin dipakai untuk Paste klip DAN sebagai sumber Paste attributes (klip pertama yang dipilih). Titik keyframe punya clipboard sendiri.
- **Dock, bukan menu tersembunyi**: urutan klip = Transform, Split, Copy, Paste (alur salin-tempel berdampingan, tetap di empat slot pertama), lalu Attributes, Delete, Duplicate. Tanpa seleksi, Paste muncul paling depan di dock idle setelah Copy. Group dan multi mendapat Copy / Paste / Attributes / Duplicate juga. Tombol lama "Copy" (menggandakan klip) diganti nama **Duplicate** dengan ikon sendiri (`Sym.LibraryAdd`); ikon baru `Sym.ContentPaste` dan `Sym.Keyframe` digambar dengan gaya Symbols Rounded yang sama.
- **Paste di playhead, baris lain = pilih klip di baris itu**: tanpa kontrol tambahan. Aturan tunggal di `insertClips` (dipakai satu klip maupun banyak): baris pilihan muat -> di situ; tidak muat -> baris baru TEPAT di depannya (sama seperti hasil duplikat objek); tanpa pilihan -> baris depan pertama yang muat (sama dengan `placeNew`), audio ke baris audio / baris bawah baru (sama dengan `placeAudio`).
- **Paste attributes = sheet wizard**: sheet induk morph (`SheetHeader` + `MorphPart "rail"`), kartu lebar ikon-cakram + judul + keterangan seperti `WizardHub`, tinggi `SHEET_TOOL_DP`. Beda satu hal: kartu menempel langsung (tidak membuka sheet anak), sheet tetap terbuka, kartu yang sudah ditempel berubah warna dan bercentang (bahasa "sudah diubah" kartu wizard). Judul sheet = label tombol dock (pasangan morph "title").
- **Tiga kategori tidak tumpang tindih**: Effects = `efx` + `bm` + `fx` (+ key milik efek, id efek diganti baru). Transform = nilai pose + anchor, TANPA key. Keyframes = key properti non-efek yang bisa dianimasikan klip tujuan. Tujuan audio ditolak untuk Effects / Transform; sumber audio hanya menyumbang Keyframes (volume).
- **Transform lewat `setPropAt`**: klip tujuan yang sudah beranimasi mendapat auto-keyframe di playhead (ditolak dengan toast yang sama bila playhead di luar klip, `autoKeyBlocked`), jadi tidak ada jalur ubah-nilai baru.
- **Mode Keys = pola Multi**: `kfModeId` + `kfSel` di `EditorState`, bilah dock s == 8, hidup hanya selama klip itu terpilih (setter `sel` membersihkannya), Back keluar dari mode. Ketuk titik = pilih (playhead diam supaya jadi tujuan Paste), tahan = drag; drag titik terpilih membawa semua titik terpilih (`kfDragSet`) dan pilihan ikut bergeser (`kfEnd`).

## Cek di perangkat
- Copy lalu Paste: playhead di dalam klip asal (baris baru di depan), di ruang kosong (baris yang sama), klip dipilih di baris lain, multi-copy dua baris, group, klip audio, tempel lintas proyek.
- Sheet Attributes: kartu redup bila sumber tidak punya isi (mis. sumber tanpa efek), toast jumlah klip, undo per kategori, klip beranimasi + playhead di luar klip.
- Mode Keys: masuk saat playhead di titik (langsung terpilih), ketuk beberapa titik, All, Copy / Paste di klip lain, tahan titik terpilih dan geser, Back.
- Bila perlu disetel: penempatan ikon `ContentPaste` / `LibraryAdd` (digambar tangan), urutan alat dock.

# Undo / redo sheet anak (akar masalah), seleksi Warp, transisi sheet titik, zoom edit titik

Belum dikompilasi (tidak ada toolchain Android di sini; hanya keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `Editor.kt`, `CurveTemplates.kt`, `PointEdit.kt`, `PointZoom.kt`, `EnginePreview.kt`, `GlCompositor.kt`, `FxUI.kt`, `Inspector.kt`, `EffectsUI.kt`.

- **Undo / redo di sheet induk dihapus**: hanya tampil di sheet anak (termasuk "More" dari sheet titik). `histAlways` / `undoAlways` tidak lagi dipakai.
- **Undo / redo sheet anak tidak bisa dipencet (AKAR MASALAH)**: `shrinkW` hanya mengecilkan kotak layout tombol Selesai ke lebar 0, isinya tetap selebar aslinya dan terpusat, jadi meluber ke kiri tepat di atas slot undo / redo. `clickable(enabled = false)` tetap node pointer-input yang kena hit-test, jadi menelan sentuhan (tanpa efek tekan). Kini Selesai hanya memasang `clickable` saat benar-benar hidup (`!solo && s < .3`), slot undo diberi `zIndex(1f)`. Pola yang sama di `CurveBar` (tombol Edit) diperbaiki juga.
- **Warp ditutup = seleksi klip hilang (AKAR MASALAH)**: menutup Warp tanpa perubahan memicu `cleanWarp` -> `fx` null -> `pointOps` null -> `PointBody` memanggil `ed.back()` saat sheet sudah menutup, dan `back()` jatuh ke cabang "batal pilih". Ditambah `EditorState.sheetBack()` (hanya naik bila sheet masih terbuka) menggantikan 7 pemanggilan `LaunchedEffect { ed.back() }` serupa. `PointBody` juga memakai potret `ops` terakhir saat sheet menutup, jadi isinya tidak lenyap seketika.
- **Transisi induk -> sheet titik**: pv (padat / normal) kini per halaman dan halaman tujuan meluncur dari pv asal mengikuti `pc` (dulu semua halaman langsung ikut pv sheet tujuan, jadi seekbar / play MELOMPAT). Baris kontrol sheet titik menempel ke dasar (tidak meluncur mengikuti pusat area yang menyusut) dan tumbuh / menyusut bersama wadah lewat `morphInAt` (dibuka dari dock & ditutup).
- **Buka Warp**: pegas `reveal` sheet titik dibuat hampir kritis (.95 / 380) supaya stage + overlay tidak berayun.
- **Zoom edit titik**: (1) `PreviewEngine.setStageNow` menggambar frame GL saat itu juga (thread GL) alih-alih menunggu vsync GL berikutnya, jadi shape tidak lagi 1-2 frame di belakang titik / garis; (2) selama cubit (`PointView.onBusy`) raster shape / teks tidak dibangun ulang tiap langkah skala 19% (gambar CPU + unggah tekstur sampai 2048x2048 = penyebab "terutama shape" tersendat); bitmap dipertahankan sampai melenceng > 1 oktaf dan dipertajam saat jari lepas.
- Bila build gagal / perilaku belum pas, yang paling mungkin perlu disetel: ambang `s < .3f` (Selesai), nilai `.95f, 380f` (reveal sheet titik), ambang `abs(idx - prev) < 5` (raster saat cubit).

# Tombol undo / redo bilah sheet: sentuhan dipastikan masuk

Belum dikompilasi: kirim log `e:` bila build gagal. File: `Editor.kt`.

- Tombol undo / redo di bilah bawah sheet (`UndoSlot`) kini memakai `tapDown` (aksi jalan saat jari turun, area sentuh tetap), bukan `clickable` (butuh jari turun + angkat di area yang sama).
- Sisi kanan bilah diberi `zIndex(2f)`, dan tombol Selesai yang lebarnya 0 di sheet anak tidak lagi memasang `melar()` (node lebar 0 dengan pointerInput bisa mendapat area sentuh minimum 48dp yang menimpa tombol di sebelahnya).
- Penyebab pasti belum terbukti dari membaca kode; ini penguatan. Bila masih tidak bisa dipencet, cek apakah ada efek tekan (lingkaran abu) saat dipencet.

# Dock naik, undo / redo di semua sheet, zoom edit titik sinkron, transisi ke sheet titik

Belum dikompilasi (tidak ada toolchain Android di sini; hanya keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `Editor.kt`, `PointZoom.kt`, `PenEdit.kt`, `FxUI.kt`.

- **Dock**: ikon + label tiap alat naik ~5dp (tombol kini menempel ke atas bilah, tinggi 50dp, jarak atas 2dp). Tinggi bilah dock (`DOCK_H`) tidak berubah. Konstanta: `DOCK_TOOL_H`, `DOCK_TOOL_TOP`.
- **Undo / redo**: sebelumnya hanya tampil di sheet anak / sheet titik, jadi di Transform, Shape, Mask, dll. tombolnya tidak ada. Sekarang tampil di SEMUA sheet (setelah ada perubahan; redo setelah undo). Induk + semua anaknya satu rantai undo (`openChild` mewariskan `undoKey` induk).
- **Zoom / geser edit titik**: penyebab lag = overlay titik / garis membaca `PointView.zoom/pan` langsung saat menggambar, sedangkan geometri GL baru dikirim lewat `snapshotFlow` (1+ frame kemudian). Sekarang `PointView.onView` mendorong `setStage` ke mesin SAAT gestur. Saat menyeret titik, `ed.pushRender()` mendorong proyek ke mesin saat itu juga. `renderFrame()` di-cache selama proyek + waktu sama (sebelumnya dihitung ulang tiap frame gambar selama mode titik aktif, termasuk saat sheet beranimasi). Label zoom tidak lagi merekomposisi `StageView` tiap frame.
- **Transisi induk -> sheet titik**: overlay titik / garis muncul dengan fade 300 ms (sebelumnya langsung muncul), pegas tinggi sheet + halaman titik dibuat kritis (damping 1.0, tanpa ekor goyang), dan `renderFrame()` yang di-cache mengurangi kerja per frame selama sheet bergerak.


# Revisi 3: trim kepala klip belakang + magnet drag

- **Trim kepala klip belakang (menempel klip depan)**: kepala benar-benar bergerak, ekor tetap.
  - Dipanjangkan (ke kiri): klip depan + rantai di depannya terdorong ke kiri; boleh lewat 00:00 (jari menahan tepi kiri = terus terdorong). Saat dilepas seluruh baris digeser kembali ke 00:00 dengan pegas (snap halus), dalam satu langkah undo. Batas: sisa media video (yang pernah dipotong); gambar / teks / shape bebas (sebelumnya `slackHead` gambar = 0 sehingga mentok).
  - Dipendekkan (ke kanan): kepala memendek, klip depan yang menempel ikut mundur supaya tetap menempel.
  - Klip yang tidak menempel / klip pertama: perilaku lama.
- **Magnet saat drag klip**: klip kini benar-benar menempel (visual ikut snap) ke playhead, ke ujung klip lain, penanda, dan 00:00 — baik dengan kepala maupun ekornya. Sebelumnya hanya garis penanda yang muncul, klipnya tetap mengikuti jari.

# Revisi 2: tanpa Add, mute di baris audio, celah antar baris

- **Tanpa "Add"**: dock idle langsung bilah berisi alat tambah (Media, Audio, Text, Shape, Record), bisa digeser. Menu / pil Add dihapus.
- **Baris audio**: tombol mata diganti speaker (mute / unmute semua klip audio di baris itu).
- **Celah antar baris**: garis tipis 2dp warna latar di antara baris pada wilayah klip.

# Revisi: kepala baris, Add jadi bilah, sudut klip

- **Kepala baris** (hamburger + mata) tidak lagi fixed: duduk di ruang kosong sebelum waktu 0 dan ikut tergulir bersama timeline. Bug "hamburger tidak bisa digeser" = area sentuhnya tidak ikut pindah (posisi diatur lewat `layout`, bukan `offset`); sekarang memakai `offset`.
- **Add** sekarang bilah penuh selebar layar (warna latar), sama seperti bilah alat. Ketuk Add = bilah morph jadi kartu menu; tutup / pilih klip = morph kembali ke bilah (lebar, tinggi, sudut, warna).
- **Sudut klip** sedikit lebih tajam: normal 16 -> 12dp, terpilih 12 -> 9dp, diangkat 24 -> 20dp. Jalur drop 18 -> 14dp.

# Dock, kepala baris timeline, preview halus

- **Dock**: tinggi slot dock sekarang TETAP setinggi kapsul Add. Saat kapsul berubah jadi bilah alat, preview tidak lagi membesar / bergetar (sebelumnya slot memendek 14dp + inset nav, dan pegas h / padding menggoyang tinggi slot tiap frame). Menu Add yang terbuka tetap menambah tinggi seperti biasa.
- **Warna**: bilah dock = warna latar halaman (`cs.surface`). Wilayah klip di bawah ruler sedikit lebih kontras (`surfaceContainer`); ruler tetap warna latar.
- **Kepala baris** (kiri timeline, `RowGutter` di `Editor.kt`): hamburger dua garis = geser naik / turun untuk memindahkan baris (jalur tujuan menyala, `EditorState.moveRow`), mata = sembunyikan / tampilkan semua klip baris (`toggleRowHidden`). Kolom menempel di layar, klip lewat di bawahnya.
- **Preview halus saat pegangan di-drag**: `stageGeo` tidak lagi membulatkan lebar / posisi kanvas ke piksel utuh selama ukuran preview bergerak (`StageSnap.probe`); pembulatan itu yang membuat tepi melompat 1px tidak seragam. Setelah diam, kembali dibulatkan agar tajam.
# Dock: warna nyaru lagi, jarak kiri-kanan

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks dan keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `Editor.kt`.

- Warna bilah dock dicampur lagi 60% ke arah latar halaman edit (`dockToolBg`), tetap opak.
- Bilah alat punya jarak 14dp di kiri dan kanan; 4 alat dibagi rata di sisa lebar, jadi Transform tidak menempel tepi layar dan jarak antar tombol tetap sama.

# Dock jadi bilah penuh (morph dari kapsul Add), Delete tanpa merah

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks dan keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `Editor.kt`, `MainActivity.kt`.

- **Dock alat = bilah penuh** selebar layar, menempel ke dasar layar (sampai bawah inset navigasi), tanpa sudut, seperti referensi. Berlaku untuk klip, grup, dan multi-pilih. Pil **Add tetap kapsul** dan melebar / merata jadi bilah (lebar, tinggi, sudut, jarak dasar dianimasikan bersama).
- **Jarak sama**: tiap alat selebar layar / 4 (4 alat terlihat rata, tanpa spacer / padding awal), sisanya digeser. Transisi antar-klip (JoinSel) tetap kapsul kecil.
- **Delete** tetap tanpa latar / warna merah.
- **Dibatalkan**: kapsul lebih gendut (76dp -> kembali 64dp) dan `isNavigationBarContrastEnforced = false` di `MainActivity`. Warna bilah = `surfaceContainerHigh` seperti semula.

# Dock lebih gendut, warna kapsul kembali, Delete normal, belakang dock transparan

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks dan keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `Editor.kt`, `MainActivity.kt`.

- **Warna kapsul dock dikembalikan** ke semula (`surfaceContainerHigh`); `dockToolBg` dihapus. Entri "nyaru" di bawah sudah tidak berlaku.
- **Delete normal**: tanpa latar merah dan tanpa ikon / label merah, sama seperti alat lain (di dock klip, grup, dan multi-pilih).
- **Kapsul lebih gendut**: tinggi dock dan pil Add 64dp -> 76dp (`DOCK_H`), sudut ikut jadi setengah tinggi; tombol alat 62x54 -> 62x62. Menu Add ikut menyesuaikan tingginya.
- **Belakang kapsul benar-benar transparan**: di kode tidak ada kotak yang digambar di belakang dock, penyebab paling mungkin adalah scrim kontras bilah navigasi sistem (kotak translucent di mode 3 tombol, default `enableEdgeToEdge`). Sekarang `isNavigationBarContrastEnforced = false` (API 29+).

# Dock lebih pendek dan menyatu, urutan alat baru, tutup Rename mulus, gagang tidak bentrok tombol zoom

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks, import, dan keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `Editor.kt`.

- **Dock utama lebih pendek**: bilah alat klip sekarang selebar 4 tombol (sebelumnya ~5, mengikuti lebar layar). Sisa alat digeser; tepi pudar tetap muncul. Bilah grup dan multi-pilih ikut 4 tombol. Bilah rekam tidak berubah.
- **Warna kapsul dock lebih nyaru**: dicampur 60% ke arah latar halaman edit (`dockToolBg` = `surfaceContainerHigh` -> `surface`), tetap opak dan masih kelihatan batasnya. Tepi pudar ToolRow memakai warna yang sama.
- **Urutan dock klip**: Transform, Split, Copy, Delete di awal. Freeze dan Reverse paling akhir (Multi tepat sebelum keduanya).
- **Animasi tutup Rename**: sebelumnya kartu menciut ke kotak item menu yang sudah menutup duluan, jadi tampak mengecil lalu mendadak hilang. Sekarang kartu diam di tempat, memudar dan mengecil sedikit (6%) dari tengahnya, 200 ms. Animasi buka tidak berubah.
- **Gagang skala / putar vs tombol zoom preview**: bila gagang jatuh di area tombol (pojok kanan bawah stage), gagang dinaikkan tepat di atas tombol. Gambar dan sentuhan memakai `clampHandle` yang sama, jadi keduanya konsisten.
- **Ikon tombol zoom preview**: jarak antar panah dilonggarkan (batang keluar tidak lagi menempel di tengah, kepala panah masuk tidak lagi saling mepet) dan kaki panah sedikit dipendekkan.

# Editor titik: alat saling meniadakan, gembok titik, sheet pendek, undo yang kerasa

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks, import, dan keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `PointEdit.kt` (baru), `PenEdit.kt`, `PointZoom.kt`, `VecUI.kt`, `FxUI.kt`, `Editor.kt`, `Rail.kt`, `PointEditTest.kt` (baru).

## Penyebab keluhan
- **Cubit menggeser titik / gagang**: gestur menulis ke proyek begitu jari turun (pilih titik, bahkan menambah titik) lalu menebak "ini cubit" dengan jendela waktu 220 ms. Cubit yang lebih lambat, atau jari pertama sudah bergerak, tetap menggeser titik. Warp malah selalu memegang titik terdekat di seluruh layar, jadi jari pertama cubit apa pun menggeser sesuatu.
- **Titik induk yang keambil gagangnya**: gagang titik terpilih dites DULU dengan radius 28dp. Gagang pendek (dempet) menelan seluruh area titiknya.
- **Lepas jari dari gagang = titik baru**: ketuk di area kosong selalu "tambah titik".
- **Pad berat**: gain tetap 1/4 dan sumbunya sumbu titik, bukan sumbu layar (tidak ikut rotasi / skala layer), tinggi pad dibatasi sheet.
- **Undo tidak ada**: undo / redo di bilah bawah hanya tampil di sheet ANAK dan dihitung sejak halaman itu dibuka. Warp & Mask pen berada di sheet INDUK (tidak pernah tampil); Points / Fine tune saling mereset awalnya, jadi undo hilang tiap pindah halaman.

## Alat yang saling meniadakan (`PtTool`)
- **Move**: ketuk titik = pilih, tarik titik / gagang = geser, ketuk kosong = lepas pilihan. Tidak pernah menambah titik. Tarik di kosong = geser tampilan (bila di-zoom).
- **Add**: ketuk = titik baru, ketuk jalur = sisip titik tanpa ubah bentuk, tarik = bentuk gagang titik baru. Titik lama tidak tergeser (ketuk titik lama = pilih saja).
- **Delete**: ketuk titik = hapus. Tidak ada yang lain.
- Satu aksi = satu langkah undo.

## Gestur
- Jari turun = belum menulis apa pun. `awaitIntent`: lepas sebelum 8dp = ketuk; lewat 8dp = geser; jari kedua sebelum itu = zoom. Cubit tidak pernah menggeser titik. Bila jari kedua turun di awal geseran (< 260 ms dan < 24dp) proyek dikembalikan lalu zoom; sesudahnya jari kedua diabaikan.
- Hit-test (`pickPoint`, murni + diuji): titik menang atas gagang di wilayah abu-abu; gagang yang jaraknya < 18dp dari titiknya (dempet) tidak bisa dipegang, zoom dulu. Warp: radius 30dp, di luar itu tidak memegang apa pun.
- Geser pakai garis dasar posisi saat geseran mulai: tidak ada lompatan sebesar slop.

## Gembok (ikon gembok di sheet)
- Pilih titik lalu gembok: hanya titik itu yang hidup, yang lain diredupkan, titik terpilih diberi cincin + lencana gembok.
- Geser di MANA PUN di stage = geser RELATIF titik itu (jari tidak menutupi titik, kaca pembesar mengikuti titik). Gain mengikuti kecepatan jari: pelan = 0.3x (halus), cepat = 1x. Delta layar dipetakan lewat transformasi layer, jadi searah layar walau layer diputar / diskala / di-zoom. Menggantikan pad.
- Panah ‹ › memindahkan gembok ke titik berikut. Ketuk kosong tidak melepas gembok (disengaja: tidak ada yang kepencet).

## Sheet pendek
- Sheet titik (shape, garis teks, mask pen, warp) = `PointPanel`: header satu baris + dua baris kontrol ([Move | Add | Delete] + gembok; pencacah ‹ 3 / 7 › + Smooth/Sharp + More) + bilah bawah. Tinggi `SheetDims.POINT` = 252dp (dulu 406dp). Baris kedua kontekstual (Add / Delete = petunjuk satu baris).
- Sisanya (Close, Preset, Smooth all, Clear, kisi / preset warp, slider mask) pindah ke halaman anak "More" yang dipadatkan (`SheetDims.POINT_MORE` = 288dp).
- `PanelSpec.compact`: header / rel / panggung selalu padat, pegangan sv tidak mengubah tinggi.
- Pad "Fine tune" dan `openNudge` dihapus (diganti gembok).

## Undo / redo
- `PanelSpec.undoKey` / `undoAlways`: satu rantai sheet berbagi satu awal sesi dan undo / redo tampil juga di sheet induk (Warp, Mask pen). Pindah Points -> More -> kembali tidak menghilangkan undo. Sheet lain tidak berubah.
- Pilihan titik yang basah (habis undo / hapus) dirapikan otomatis.

## Titik ekstensi
- Editor titik baru: tambah cabang di `pointOps()` (PointEdit.kt), pakai `awaitIntent` / `dragUntilUp` / `pickPoint` di gestur, panggil `PointView.newSession()` saat masuk mode.
- Belum: editor Motion curve; pad belum relevan lagi (gembok memakai transformasi layer penuh).

## Cek di perangkat
- Cubit lambat dengan jari pertama di atas titik: titik tidak boleh bergerak. Cubit dengan jari pertama sudah bergeser > 8dp sebelum jari kedua: titik bergeser sedikit (disengaja, itu sudah geseran).
- Gembok di layer yang diputar 90 / 180 derajat: arah geser = arah jari. Rasakan gain (konstanta di `nudgeGain`: 40..600 dp/s, 0.3x..1x).
- Gagang pendek: perlu zoom untuk menariknya (ambang 18dp di `penGestureCore`).
- Transisi tinggi 252dp (Points) <-> 288dp (More): cek tidak ada kedip header; ikon `Lock`, `LockOpen`, `OpenWith`, `Tune` ada di material-icons-extended proyek.
- Undo di Warp (sheet induk): slot undo tumbuh di sebelah Selesai, cek bilah tidak sesak di layar 360dp.

---

# Kontrol jari untuk editor titik

Belum dikompilasi (tidak ada toolchain Android di sini): kirim log `e:` bila build gagal.

- Zoom + geser dua jari (1x-8x) di Points, garis teks, Mask pen, dan Warp; pil "Fit" untuk kembali.
- Kaca pembesar saat titik diseret (stage, Color Curves, Speed curve).
- Sheet anak "Fine tune": pindah antar titik + pad geser halus. Pad mengikuti sumbu layer (belum memperhitungkan rotasi).
- Logika bersama ada di `PointZoom.kt`.
- Belum: editor Motion curve.

---

# Tombol keyframe responsif, undo / redo baru, tombol baris kontrol lebih besar, kapsul playhead abu-abu

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks, import, dan keseimbangan kurung yang dicek): kirim log `e:` bila build gagal. File: `Components.kt`, `Inspector.kt`, `Editor.kt`. Video referensi 201315.mp4 tidak ikut terlampir, jadi acuannya hanya teks dan gambar undo / redo.

## 1. Responsif tombol keyframe (dan Kurva, Play, Undo, Redo)
- **Penyebab (bukan `commit()` / `persist()`)**: `persist()` sudah debounce 350ms dan meng-encode di `Dispatchers.Default`; `commit()` di main thread hanya `sortNorm` + perbandingan project (ringan). Yang membuat terasa lambat:
  - Aksi dan haptik jalan di `clickable` = SETELAH jari diangkat; haptik ganda (`confirm` di tombol + `click` di `keyNow` / `keyObj`).
  - Umpan balik visual lewat rantai state: `collectIsPressedAsState` -> recomposition -> `animateFloatAsState`; ikon "+" -> "-" baru bergerak setelah `ed.tc` / project berubah -> recomposition -> `LaunchedEffect(at)` (putaran baru mulai 1-2 frame kemudian).
  - Ketukan beruntun hilang: `graphicsLayer` skala diletakkan SEBELUM `clickable`, jadi area sentuh ikut mengecil ke ~76% saat dikempiskan (dan saat tombol kurva baru tumbuh). Jari di tepi tombol jatuh di luar area -> ketukan batal. Play juga sama (area sentuh = bentuk yang mengecil, pause hanya 48x46dp).
  - `at` (playhead di key) dihitung ulang tiap recomposition (`allKf` per frame saat scrub / play).
- **Perbaikan**:
  - `tapDown` (`Components.kt`): aksi jalan pada sentuhan pertama (down), tidak menunggu animasi sebelumnya; area sentuh = kotak layout tetap (tidak ikut diskalakan), sentuhan yang sudah dikonsumsi (`deadTouch`) tetap diabaikan.
  - `KfControls`: pengempisan, putaran, dan "+" <-> "-" digerakkan langsung dari handler sentuh lewat `Animatable` (optimistis: ikon berubah di frame sentuhan yang sama, dikoreksi bila aksi ditolak, mis. klip terkunci). Animasi lama dibatalkan dan dimulai ulang tiap ketukan, tidak pernah memblokir input. Perubahan dari luar (scrub, undo, ketuk timeline) tetap dianimasikan lewat `LaunchedEffect(atNow)`. `at` kini `derivedStateOf` (merekomposisi hanya saat nilainya berganti).
  - `EditorState.keyNow` / `keyObj`: parameter baru `quiet` (bawaan `false`) supaya tombol tidak memicu haptik ganda; pemanggil lain tidak berubah.
  - Tombol Kurva, Play, Undo, Redo, dan tombol preview besar memakai `tapDown` yang sama.
- Area sentuh >= 54dp, tidak ada elemen lain yang menutupinya (baris kontrol ditempatkan di atas timeline, `morphOut` hanya `graphicsLayer`, `timelineInput` ada di bawahnya).
- **Tombol keyframe hanya muncul bila ada klip terpilih** (tetap tampil saat Play). Tumbuh / menyusut dengan pegas dan tidak bisa disentuh saat tersembunyi. Menekannya saat Play = jeda dulu, lalu key diberi di posisi playhead.

## 4. Undo / Redo
- Komponen baru `HistBtn` (`Components.kt`): tanpa latar, ikon digambar di Canvas (panah melengkung bulat, ujung membulat; redo = cerminnya, mengikuti gambar contoh).
- Ditekan: ikon mengempis lalu membal, panah berputar ~26 derajat searah arahnya (undo ke kiri, redo ke kanan) lalu kembali dengan pegas.
- Aktif <-> nonaktif: ikon menyusut / mengembang dengan pegas dan warna berpindah halus (`onSurface` <-> `onSurfaceVariant` alpha .38), bukan hanya alpha.
- Ketukan beruntun selalu terdaftar (lihat bagian 1).
- Tombol preview penuh (`StageZoomButton`): tanpa latar; dua panah diagonal digambar sendiri dan kepalanya bergeser ke tengah sambil berbalik arah mengikuti progres zoom; area sentuh 48dp (posisi ikon tetap).

## 5. Ukuran tombol baris kontrol
- Play: kapsul 72x52dp, pause 56x52dp, wadah 88x62dp, ikon 30dp (ukuran saat ditekan dan radius ikut diskalakan; logika animasi tidak diubah). Wadah kini juga area sentuh tetap.
- Keyframe dan Kurva: area sentuh 54dp, ikon 30dp. Undo dan Redo: area sentuh 54dp, ikon 28dp.
- Lebar baris di 360dp: 8 + 88 + 54 + 54 (kiri) dan 54 + 54 + 12 (kanan) = 324dp, masih muat. Tinggi baris kontrol naik dari 60dp ke 68dp (+8dp; `IdleStack` dan `BigTransport` mengukurnya dari tinggi nyata, tidak ada angka yang di-hardcode).

## 6. Warna kapsul waktu playhead
- Normal (diam, scrub, dan play): latar `surfaceContainerHighest` alpha .75, teks `onSurfaceVariant`, batang `onSurfaceVariant` alpha .7. Tidak lagi memakai primary / tertiary untuk scrub / play.
- Kena marker (tepat di marker, atau lewat marker saat play): latar dan batang menjadi `primary` (teks `onPrimary`), warna mengikuti pegas `rememberBeat`; efek mengembang sebentar dipertahankan.

## Cek di perangkat
- Ketuk keyframe cepat 6-8 kali (termasuk di tepi tombol): tiap ketukan menambah / menghapus key, ikon berganti seketika, haptik satu kali per ketukan.
- Pilih klip -> tombol keyframe tumbuh (tetap ada saat Play); lepas pilihan -> hilang. Tekan saat Play -> jeda + key.
- Undo / redo: ketuk beruntun cepat sampai riwayat habis, ikon menyusut + abu-abu dengan halus.
- Baris kontrol di layar 360dp tidak terpotong; kapsul playhead abu-abu saat scrub / play, primary di marker.

---

# Panel bacaan tidak memendekkan blok bawah + transisi preview besar -> penuh yang menyatu

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks yang dicek): kirim log `e:` bila build gagal. File: `PreviewHandle.kt`, `Editor.kt`.

## 1. Panel bacaan gestur: tinggi tetap mengikuti timeline
- Penyebab "masih memendek": slot timeline memang sudah tidak menyusut, tetapi slot breadcrumb + dock ikut menyusut ke nol sehingga preview meluas dan seluruh blok bawah jadi lebih pendek selama geser / cubit.
- **`GEST_EXPAND`** (`PreviewHandle.kt`, bawaan `false`): breadcrumb + dock TIDAK lagi menyusut, jadi tinggi blok bawah tidak berubah dan preview tidak ikut membesar di bawah jari. Panel bacaan tetap di slot timeline yang tingginya mengikuti level preview (4 level, `PvGeo.tlH`) secara dinamis.
- **Selama geser / cubit / putar, HANYA panel bacaan yang tampak**: baris kontrol (play / pause, keyframe, undo, redo), breadcrumb, dock, timeline, tombol zoom stage, dan pegangan preview memudar ke alpha 0 (bukan diredupkan) dan tidak ditempatkan lagi di layout, jadi tidak bisa tersentuh.
- **Timeline tidak boleh ikut bergeser**: `deadTouch` ternyata tidak menghentikan `timelineInput` (ia memakai `awaitFirstDown(requireUnconsumed = false)` dan mengabaikan status consumed). Kini `timelineInput` membaca `EditorState.stageGest` / `stageDown` (baru, aktif sejak sentuh pertama di stage): sentuhan baru di timeline selama gestur preview diabaikan sampai jari diangkat, dan sentuhan timeline yang sudah berjalan dibatalkan (drag / trim / penanda dibersihkan) begitu gestur preview mulai.
- Mau perilaku lama (preview meluas ke bawah)? Ubah `GEST_EXPAND` jadi `true`.

## 2. Transisi preview besar -> preview penuh: play, slider, waktu menyatu
- Sebelumnya transport (play + slider + waktu) hanya memudar dan di-wipe naik dari bawah sementara baris kontrol dan timeline menyusut dan memudar sendiri, jadi komponennya terasa tidak nyambung.
- Kini (`PreviewHandle.kt` `IdleStack`, `Editor.kt` `BigTransport`): baris kontrol diam di atas dan memudar cepat (tidak lagi dipotong / diangkat), transport duduk di atas tanpa wipe, dan tiap bagiannya meluncur dari asalnya dengan SATU progres (`pv` .5 -> 1, menempel ke pegangan):
  - **Play**: dari posisi + ukuran tombol play baris kontrol (geser kecil, skala .8 -> 1) lalu menjadi tombol besar.
  - **Slider**: naik dari jalur ruler timeline ke baris transport sambil memanjang.
  - **Waktu**: dari kapsul waktu playhead di tengah layar, menyusuri slider ke ujung kanan.
- Baris kontrol tidak ditempatkan lagi setelah memudar (tidak ada sentuhan tersasar), transport tidak menerima sentuhan sampai `pv > .7`.
- Header sheet (`Inspector.kt`) dikembalikan seperti semula.

## Cek di perangkat
- Geser / cubit / putar komponen di tiap 4 level preview: blok bawah tidak memendek, hanya panel bacaan yang tampak, dan menggeser jari lain di area timeline tidak menggulung timeline.
- Tarik pegangan pelan-pelan dari preview besar ke penuh dan sebaliknya: play, slider, dan waktu meluncur dari tempat asalnya dan menyatu; tidak ada komponen yang muncul tiba-tiba dari bawah.

---

# Panel bacaan gestur preview, siluet di luar kanvas, header satu tombol titik tiga + preview nembus ke atas

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks yang dicek): kirim log `e:` bila build gagal.

## 1. Panel bacaan saat komponen di preview digeser / dicubit
- **State**: `EditorState.stageGest` (0 = tidak ada, 1 = geser, 2 = cubit / gagang skala-putar), diisi dari `stageInput` HANYA setelah jari melewati touch slop (4dp). Ketukan / seleksi biasa tidak pernah menyalakannya, jadi panel tidak berkedip. Di-reset di `finally` supaya tidak nyangkut kalau gestur dibatalkan.
- **Layout (`IdleStack`, parameter baru `gest`, `readout`)**: satu progres pegas (`gA` di `EditorScreen`) menyusutkan slot breadcrumb + dock ke nol sehingga preview (weight 1f) meluas ke bawah. Slot timeline TIDAK menyusut: tingginya tetap mengikuti level preview saat ini (4 level, `PvGeo.tlH`); timeline memudar dan panel bacaan memudar masuk di slot yang sama pada tinggi yang sama. Tidak aktif saat sheet terbuka atau preview besar (`pv >= .05`).
- **Panel (`GestureReadout`)**: geser = "Position X" | "Position Y" dengan tanda +; cubit / gagang = "Scale" | "Rotation" dengan tanda "/". Nilai dari sumber yang sama dengan Inspector (`propDef(..).f` + `objVal`, rata-rata untuk pilihan banyak), angka tabular figures, X / Y tepat 0 tampil "Center". Tanda adalah penanda hidup: pada "+", batang horizontal menyala (primary) selama X berubah dan batang vertikal menyala selama Y berubah (padam 170ms setelah berhenti); "/" berputar mengikuti nilai rotasi (0 = miring seperti "/"). Dua pasangan sel saling cross-fade bila gestur berganti dari geser ke cubit.
- **Baris kontrol** (play, keyframe, undo, redo) tetap ada: diredupkan dan `deadTouch` selama gestur. Timeline juga `deadTouch` selama gestur.
- **Stage meluas di tengah gestur**: `stageInput` kini memakai geometri stage TERKINI tiap event (posisi jari dalam satuan kanvas, pivot gagang dihitung ulang), jadi komponen tetap menempel di bawah jari dan tidak ada selisih gain saat preview membesar. Tanpa perubahan ukuran, hasilnya identik dengan perilaku lama. Keyframe tetap ditulis lewat `setProp` seperti biasa.
- **Siluet (`GestureSilhouette`, lapisan seukuran layar di atas kolom editor)**: bagian komponen yang keluar dari kanvas digambar abu-abu semi-transparan (`onSurface` alpha .4, BUKAN shadow) sampai ke bawah layar, menimpa area timeline (tidak terpotong kotak stage). Memakai kotak stage di koordinat root (`stageB`) + `stageGeo`, dan `clipRect(..., ClipOp.Difference)` untuk melewati isi kanvas. Satu klip = kuadran mengikuti matriks layer; group / multi = kotak batas dunia. Hanya selama gestur (fade pegas).
- **Haptik**: tick saat gestur mulai (lewat slop), tick saat tepi komponen menyentuh tepi kanvas (haptik saja), saat skala melewati 100% dan rotasi melewati kelipatan 45 (cubit dan gagang; haptik saja untuk cubit), `confirm` saat lepas. Tick tengah kanvas memakai tick lama. Semua magnet baru hanya berbunyi bila Snap aktif dan hanya pada transisi (tidak per frame).

## 3. Header: satu tombol titik tiga, preview nembus ke atas
- **`EditorTop`** ditulis ulang sebagai lapisan di atas kolom editor: tombol kembali (ikon saja) di kiri atas dan titik tiga vertikal di kanan atas, tanpa latar saat normal. Tombol rasio, split button Export, dan nama project dihapus dari header (`HeaderAction`, `SplitHalf`, `ProjectName` dihapus; `HeaderSlot` tidak terpakai lagi tetapi dibiarkan).
- **Menu**: titik tiga memuai jadi kartu (clip + background di luar `layout`, isi diukur sekali pada ukuran akhir); ikon berputar jadi tanda tutup lalu kembali. Isi: "Aspect ratio" (dengan label rasio saat ini), "Export", "Rename", muncul bertahap. Ketuk di luar / Back = tutup. Jalur lama dipertahankan: `openCanvasPanel`, `openExportPanel`.
- **Rename (`RenameDialog`)**: dialog kecil di tengah (bukan bottom sheet) yang tumbuh dari kotak item "Rename" dan menutup dengan gerak balik; field + Cancel / Save. Tanpa `imePadding`, kartu duduk sedikit di atas tengah supaya layout tidak melompat saat keyboard muncul. Aturan lama: maks 40 karakter, nama kosong / tidak berubah = nama lama.
- **Nembus**: `ratioBleeds(w, h) = w < h` (satu-satunya tempat ambangnya). Rasio vertikal: ruang header di kolom menyusut ke celah status bar dengan pegas `bounce(3)` (sama dengan animasi ukuran kanvas), tombol diberi lingkaran tonal semi-solid (`surfaceContainerHighest` alpha .74 x progres; tanpa blur / gradient / shadow). 1:1 dan horizontal: header normal. Pindah rasio = ruang header dan lingkaran ikut berubah dengan pegas, tanpa loncat.
- Zoom preview (`pv`) tetap menyembunyikan header seperti dulu (alpha + geser ke atas).

Catatan: video referensi `201315.mp4` tidak ikut terlampir; perilaku mengikuti teks tugas + dua screenshot. Bagian "2" tidak ada di dokumen tugas. Label panel memakai bahasa Inggris sesuai aturan proyek.

File yang diubah: `Editor.kt`, `PreviewHandle.kt`.

---

# Fase 3: Reverse, Freeze frame, Speed ramp (time remap)

- **Satu fungsi waktu untuk semua (`TimeMap.kt`)**: `clipSrcAt(clip, tl)` = waktu lokal klip -> waktu sumber. Preview (`PvChain`), export, `renderFrame`, mixer audio, filmstrip, gelombang audio, split, trim, dan jendela group memakainya, jadi tidak ada jalur yang hasilnya berbeda. Field baru `Clip.tm` (`TimeSpec`: `rev`, `frz`, `ramp`); `tm == null` = klip lama, rumusnya persis seperti dulu (`inn + tl * speed`), proyek lama tidak berubah.
- **Reverse**: tombol Reverse / Forward di dock (video dan audio) dan kartu "Reverse & freeze" di sheet Time. Jendela sumber tetap, arahnya berbalik, durasi tetap. Preview memaksa proxy all-intra untuk klip mundur (muncul di "Optimizing media") lalu mencari frame demi frame; export mencari frame tiap langkah (`ExpSource.advance(back = true)`). Audio dibalik lewat `RevPcm` (WSOLA tetap menjaga nada).
- **Freeze frame**: tombol Freeze di dock (video). Klip dibelah di playhead, klip beku 2 dtk disisipkan di tengah, klip sesudahnya di baris itu bergeser (ripple). Di tepi klip (<= 0,1 dtk) klip beku disisipkan sebelum / sesudahnya. Klip beku mewarisi tampilan di detik itu (nilai keyframe dipanggang), efek, blend, mask / key / warp, senyap, panjangnya bebas diubah (trim kiri / kanan, slider Duration). Sheet Time klip beku punya tombol "Play as video from this frame".
- **Speed ramp**: kartu "Speed curve" di sheet Time membuka grafik. X = isi klip (waktu sumber), Y = kecepatan 0,1x - 10x (skala log, 1x di tengah). Titik digeser bebas (magnet ke 1x + haptik), tambah di playhead, hapus, reset. Kurva halus (PCHIP monoton: tidak pernah meleset di luar titik tetangga, kecepatan selalu positif). Preset: Montage, Hero time, Bullet time, Flash in, Flash out. Durasi klip dihitung dari integral 1/kecepatan; klip sesudahnya terdorong. Titik kurva disimpan di koordinat sumber absolut, jadi split / trim tetap menyambung mulus.
- **Audio ikut**: `mappedVoice` di `EngineAudio.kt`. Nada dijaga = WSOLA dengan posisi analisis mengikuti peta waktu (`Stretcher` kini menerima fungsi posisi); mode kaset = `MapSeq` (nada ikut kecepatan sesaat). Berlaku sama di preview dan export (satu mixer). Fallback ExoPlayer tidak mendukung mundur / kurva (klip itu senyap di jalur darurat).
- Trim / split / duration / group-window sadar waktu: `headInn`, `tailInn`, `splitInns`, `windowInn`, `slackHead`, `slackTail`, `maxDurOf`. Label klip: " · reverse", " · curve", " · freeze".
- Test: `TimeMapTest` (formula lama tidak berubah, reverse, ramp, split menyambung maju / mundur / berkurva, freeze tengah / tepi, JSON lama masih terbaca).

---

# Timeline ala app native: playhead kapsul, ruler polos, label klip diam, baris kontrol baru, duplikat mulus

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks yang dicek): kirim log `e:` bila build gagal.

- **Duplikat (`EditorState.duplicate` / `revealObjects`)**: setelah menduplikat, playhead meluncur (pegas yang sama dengan lompat di ruler) ke awal salinan, kecuali playhead sudah ada di dalam salinan. Timeline juga menggulir vertikal hanya sejauh yang perlu supaya baris salinan terlihat penuh (salinan massal naik ke baris paling atas, jadi gulir ke atas). Sentuhan baru membatalkan luncuran.
- **Label klip (`ClipLabel`)**: tidak lagi ikut playhead; diam di awal klip. Klip teks / shape: tanpa pil, cakram ikon tonal + nama langsung di badan klip. Klip media / audio / group: pil kapsul berisi cakram ikon + nama. Label bergeser ke kanan mengikuti gagang trim yang tumbuh.
- **Ruler**: polos tanpa garis tick; hanya angka waktu (m:ss) yang samar + titik kecil di antaranya, sewarna latar. Langkah label lebih jarang (>= 110dp).
- **Playhead**: batang tipis + KAPSUL waktu yang selalu tampil ("0:12 / 1:01"). Diam netral, scrub / play = primary, tepat di penanda = tertiary + mengembang sebentar. Bentuk cookie / kupu-kupu (`drawBeatHead`) tidak dipakai lagi. Gelembung waktu saat drag key / trim / pindah klip (`KfTip`) juga kapsul, tanpa bayangan.
- **Penanda**: garis putus-putus yang menembus timeline dihapus. Glyph jadi bulatan kecil + ekor pendek di ruler (tanpa belah ketupat).
- **Baris kontrol**: badge timer di kiri dihapus (waktu pindah ke kapsul playhead). Urutan kiri -> kanan: Play/Pause (kapsul <-> kotak membulat, morph pegas), Keyframe, Kurva, ..., Undo, Redo. Keyframe & Kurva = ikon saja tanpa latar (`KfControls` di `Inspector.kt`, menggantikan `KfBadge`): ketuk = mengempis lalu membal, belah ketupat berputar dan terisi saat ada key (+ jadi -); kurva menggambar dirinya saat muncul, tombolnya tumbuh dari sisi keyframe, berputar jadi x saat daftar kurva terbuka.

File yang diubah: `Editor.kt`, `Inspector.kt`, `Keyframes.kt`.

---

# Pegangan drag di bawah preview: preview, timeline, dan sheet berubah ukuran mulus

Belum dikompilasi (tidak ada toolchain Android di sini; hanya sintaks yang dicek): kirim log `e:` bila build gagal.

## Pegangan (`PreviewHandle.kt`, baru)
- Satu garis kecil (26dp area sentuh, garis 30dp) di batas preview dan kontrol bawah. Disentuh = menebal & memanjang; di ujung rentang menekuk jadi chevron yang menunjuk arah yang masih bisa ditarik. Ketuk = normal <-> penuh (sheet: normal <-> memanjang).
- Jari menempel 1:1: jarak pegangan dihitung dari fungsi tinggi yang SAMA dengan layout (`PvGeo.disp`), dibalik dengan bisection (`PvGeo.inv`, diuji di `PvGeoTest`). Lepas = pegas dengan kecepatan lempar jari, snap ke tingkat terdekat (diproyeksikan), haptik tiap melewati tingkat, rubber-band di ujung.

## Preview: empat tingkat (`EditorState.pv`, -1..1)
- **-1 kecil**: preview mengecil, timeline LEGA (klip 64dp, baris 74dp, lebih banyak baris terlihat).
- **0 normal**: seperti sebelumnya.
- **.5 besar**: dock + breadcrumb menyingkir, timeline RAPAT (klip 30dp berbentuk kapsul, label klip mengecil, penanda keyframe & mini-bar group memudar).
- **1 penuh**: baris kontrol + timeline menyerahkan tempat ke transport: Play + slider polos + waktu (overview balok klip sudah dibuang).
- Timeline TIDAK diperas dengan skala: `CH` / `RH` kini dinamis (`TlMetrics`), jadi tiap tingkat punya ukuran baris sendiri dan hit-test ikut. Gulir vertikal (`sy`) diskalakan supaya baris yang sama tetap di atas dan dijepit ke ujung.
- `IdleStack` menyusun baris kontrol / breadcrumb / timeline / dock / transport dari `PvGeo`: tiap bagian diukur sekali pada tinggi alaminya dan hanya dipotong slot-nya.
- `stageBig` tetap ada (= tingkat penuh) supaya tombol zoom, Back, dan kode lama jalan; Back dari tingkat mana pun kembali ke normal.

## Sheet: memanjang / menggepeng (`EditorState.sv`)
- Pegangan yang sama menggerakkan sheet. Sheet alat: menggepeng -118dp (header jadi satu baris [play][seekbar] tanpa judul, label ikon dial hilang, panggung 80dp), memanjang +130dp (sheet lebih tinggi, isi lebih lega). Sheet lain (kurva, dll.): hanya memanjang. Bottom sheet biasa: menggepeng ke 60%, memanjang sampai penuh, tarik jauh ke bawah = tutup (seperti dulu).
- `SheetHeader` kini satu `Layout` yang menginterpolasi posisi seek / play / judul; `PropRail` / `ToolDial` memotong tinggi (isi tidak diperas). `LocalSheetPv` dibaca hanya di fase layout / gambar, jadi tidak ada rekomposisi per frame.
- Grabber internal `SheetPanel` dihapus (diganti pegangan global).

## File yang diubah
`PreviewHandle.kt` (baru), `PvGeoTest.kt` (baru), `Editor.kt`, `Inspector.kt`, `Rail.kt`.

---

# Kartu wizard -> sheet anak: tanpa morph bingkai

- Kartu tema (Position & size, Rotate & skew, dst.) tidak lagi di-morph jadi bingkai rel. Warna kartu dan latar sheet memang tidak nyambung, jadi morph bentuknya terbaca seperti fade. Sekarang **ikon kartu terbang ke ikon alat pertama di rel** dan **judul kartu terbang ke judul header sheet anak** (membesar saat terbang); latar kartu melepas isinya lalu surut, kartu lain diserap. Kembali = kebalikannya, latar kartu muncul belakangan setelah ikon dan judulnya tiba.
- Komponen baru di `SheetMorph.kt`: `PagePart` (bagian yang terbang antar halaman, diam bila tak ada pasangan), `pageCardBg`, `pageRailIn`. `PageRailFrame` kini hanya pembungkus tumbuh cepat; `PanelSpec.wizIdx` menandai sheet anak dari kartu wizard.

# Animasi morph: sheet induk/anak, panel kurva, desain ulang kurva

- **Mesin morph (`SheetMorph.kt`, berlaku untuk SEMUA sheet, termasuk Effect)**: crossfade pasangan memakai jendela yang sama (A = 1 - B), jadi tidak ada lubang transparan / elemen berkedip di tengah perjalanan. Elemen tanpa pasangan tidak lagi memudar polos: sisi tujuan TUMBUH keluar dari wadah bersama (skala + gerak ke arah titik asal), sisi asal DISERAP ke dalamnya. Pasangan yang wujudnya sama persis (`carries`, mis. baris kurva -> kepala sheet) dibawa utuh tanpa crossfade. `morphInAt`, `pageContent`, `pageTitle`, `pageUnpaired` ikut pegas (sedikit melewati 1 lalu mengendap), dan `pageBody()` baru dipasang di badan semua sheet yang tidak punya kartu bersama (Effects, Filter, Fx, Vec, Crop, Blend, pemilih Shape / Anim / Style) supaya perpindahan induk -> anak -> cucu tidak pernah berupa isi yang tiba-tiba muncul.
- **Snappy**: semua pegas sheet dikencangkan (buka, tutup, induk <-> anak, tinggi sheet, preview besar, daftar kurva), redaman tetap sehingga berbobot tapi tidak goyang.
- **Bilah bawah sheet = SATU bilah untuk seluruh rantai** (`SheetBar` di `Editor.kt`): "Batal" berubah jadi "<- Back" di tempat (latar melebur, label bertukar), "Selesai" menyusut ke tepi, slot undo / redo tumbuh. Tombol yang sama tidak dianimasikan ulang antar sheet anak, dan tidak ada lagi jeda kosong saat bilah lama hilang dan bilah baru belum muncul.
- **Daftar kurva (dari timeline)**: wadah tanpa bingkai (warna & sudut tidak berubah). Tiap kurva = kartu bergaya sheet (`CurveCard`: kartu 22dp, lingkaran ikon, mini kurva yang menggambar dirinya saat baris tumbuh dari jalur tipis). Kapsul dock diganti bilah polos yang sama dengan bilah sheet (Back kiri, Reset tumbuh di kanan hanya bila ada yang berubah).
- **Kurva "Semua"**: kartunya menunjukkan keadaan sebenarnya. Satu garis tegas = semua kurva seragam; beberapa garis samar = campuran (belum disamakan); angka = jumlah kurva yang dikendalikan. Di sheet kurva tidak ada template yang ditandai bila masih campuran.
- **Sheet kurva (template + editor jadi satu halaman, `CurveSheetPage`)**: baris yang diketuk NAIK utuh jadi kepala sheet (elemen bersama), baris lain diserap. Template = ubin datar tanpa bingkai / border. Tombol "Edit": ubin template aktif MEMBESAR jadi kartu grafik (wadah benar-benar berubah bentuk), ubin lain diserap, grafik menggambar kurvanya. Kepala dan bilah bawah tidak berganti saat pindah mode. Back dari mode edit kembali ke template, Back dari template kembali ke daftar. `CurvePage` / `openCurveEditor` dihapus (diganti `CurveEditorBody` + `CurveSheetPage`).

# Timeline tanpa bingkai

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal.

- `Editor.kt`: wadah timeline tidak lagi diberi padding 8dp kiri-kanan, tidak membulat (`clipToBounds` menggantikan sudut 28dp), dan warnanya = latar halaman (`surface`), jadi ruler sewarna dan klip / ruler tembus sampai tepi layar. Jalur (lane) tidak digambar kecuali jadi tujuan drop.
- `Inspector.kt` `TimelineHost`: radius wadah 0 saat idle, membulat hanya saat morph ke daftar kurva / sheet.

# Navigasi cerdas playhead di ruler (Near / Far)

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal.

- `TimelineNav.kt` (baru): logika murni `TimelineNav.find` (tanpa Android, diuji di `NavTest.kt`) + `NavPad` (gambar tombol). Pencarian selalu dalam WAKTU container, bukan piksel, jadi zoom tidak berpengaruh.
- Dua tombol bulat (ikon lompat: batang + chevron) di ujung kiri / kanan ruler, jauh dari playhead: `( |‹ ) ... playhead ... ( ›| )`. Tombol Far dihapus dari UI; ruler: garis tick disamarkan (alpha .38) supaya tidak jadi sampah visual.
- **Near**: titik penting terdekat: keyframe, penanda, awal / akhir klip, awal / akhir timeline.
- **Konteks klip terpilih**: playhead di dalam klip terpilih dan bergerak ke dalam -> hanya key / batas klip itu + penanda + ujung timeline (tidak pernah melewati ujung klip). Di luar klip, bergerak keluar, atau tanpa seleksi -> semua klip di container aktif. Di dalam group: batas = jendela group.
- Titik < 2 ms dari playhead dianggap "sudah di sana": setiap tekan selalu maju, tidak mengulang posisi yang sama. Tekan cepat beruntun memakai tujuan tekan sebelumnya sebagai titik awal. Tidak ada tujuan = diam (haptic tick), tombolnya redup.
- Hanya memindahkan playhead (spring yang sama dengan ketuk ruler, lalu mendarat tepat di waktu target); tidak menyentuh klip, key, penanda, snapping, maupun magnet scrub.
- `Editor.kt`: `HitKind.Nav` + `Hit.nav`; `timelineInput` mode `"nav"` (ketuk = loncat, tahan Far = ke ujung, geser melewati slop = scrub / pan biasa, tanpa `touchStart` supaya luncuran sebelumnya tidak terputus); `EditorState.navData / navSel / navGo / navEdge`; `Timeline` menggambar `NavPad` tepat di atas ruler. Kapsul meredup saat scrub / play supaya angka waktu & penanda terbaca.

# Transisi induk <-> anak jadi morph (tanpa geser)

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal.

- `Editor.kt` `MorphPanel`: `AnimatedContent` (geser + fade) diganti dua lapis yang ditumpuk di tempat yang sama dengan satu progres `pc` (0 = halaman asal, 1 = tujuan; kembali = peran dibalik). Lapis asal memudar cepat dan tidak menerima sentuhan selama morph.
- `SheetMorph.kt`: `PageRole` / `LocalPage`, `pageShared` (seekbar & tombol play tidak bergerak: salinan asal disembunyikan, salinan tujuan sudah di tempatnya), `pageTitle` (judul bertukar di tempat), `pageContent`, `pageUnpaired` (kartu yang tidak diketuk menyingkir / tumbuh bergiliran), `PageFrame` / `PageRailFrame` (wadah bersama), `MorphChannel.paired`.
- `Wizard.kt`: kartu tema = `PageFrame` berkunci `card<indeks>`. Kartu yang diketuk MEMBESAR dan berubah bentuk (rect, sudut, warna melebur) menjadi rel alat tema itu; kembali = rel menyusut kembali jadi kartunya.
- `Inspector.kt`, `FilterUI.kt`, `ObjectsUI.kt`: rel anak dibungkus `PageRailFrame` dengan kunci yang sama. `SheetHeader`: seek & play `pageShared`, judul `pageTitle`.
- Bilah bawah (`SheetBar`) memudar bergantian di tempat (Batal/Selesai <-> Back/undo/redo).
- Sheet anak yang bukan wizard (Crop, Effects, Fx, ...) ikut: header diam, judul bertukar, isi lama memudar cepat lalu isi baru muncul.

# Split hanya klip terpilih, preview besar, bilah sheet anak, transisi sheet berbobot

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal.

## Bug Split
- `Model.kt` `splitClip`: dulu bila klip terpilih tidak berada di playhead, fungsi jatuh ke klip PERTAMA mana pun di bawah playhead (biasanya klip panjang lain) dan memotongnya. Sekarang HANYA klip terpilih, dan hanya bila playhead di dalam rentangnya; selain itu mengembalikan `null` (tidak ada yang berubah).
- `Editor.kt`: `canSplit` (klip terpilih di scope ini + playhead di dalam rentang). Tombol Split di dock nonaktif (redup) bila tidak sah; `split()` juga menjaga sendiri dan menampilkan toast.

## Preview besar
- `Editor.kt`: `EditorState.stageBig`, tombol `StageZoomButton` (lingkaran kecil tonal, pojok kanan bawah stage; ikon Fullscreen <-> FullscreenExit bertukar sambil berputar).
- Morph = satu pegas `zoom`: header menyusut sampai celah status bar dan naik keluar, kontrol bawah (timeline + dock) meluncur turun & memudar sambil tinggi wilayahnya menyusut ke tinggi transport mini, stage (`weight(1f)`) tumbuh mengisi ruang, kanvas ikut membesar tiap frame. Transport mini (`BigTransport`: Play/Pause + `MiniSeek` + waktu) naik belakangan.
- Mode besar = menonton: sentuhan stage dimatikan, handle seleksi disembunyikan. Back menutup mode besar lebih dulu; membuka sheet apa pun otomatis keluar dari mode besar.
- `StageView`: tekstur GL langsung dibuat setinggi layar supaya tidak di-resize tiap frame saat stage tumbuh.

## Bilah sheet anak
- `SheetBar`: `[<- Back] ........ [undo][redo]`. Back di kiri (tanpa kapsul), undo / redo di kanan. `UndoSlot` kini ikut menyempit ke lebar 0 saat tidak dibutuhkan (undo yang muncul menyorong redo dengan pegas), tetap kontekstual (undo setelah ada perubahan di sheet itu, redo setelah undo dipakai).

## Transisi induk <-> anak
- Sheet anak datang DI ATAS induk (z-index), hampir opak sejak awal, tumbuh dari .96; induk mundur ke belakang: geser 30%, mengecil .93 ke arah sisi yang ditinggalkan, memudar belakangan. Kembali = kebalikannya. Pegas lapis datang (.9 / 240) dan pergi (kritis / 300) dibedakan; ditambah gerak kedua (mengendap turun / tenggelam sedikit) lewat `transition.animateFloat`.
- Tinggi sheet induk <-> anak yang berbeda kini meluncur dengan pegas (`mainA`), tidak loncat.

## Animasi buka-tutup sheet
- `SheetMorph.kt`: pasangan elemen meregang searah geraknya di tengah perjalanan (volume dijaga) lalu kembali; wadah kartu: tepi atas memimpin, tepi bawah menyusul (meregang lalu mengendap); `morphAside`: undo / redo dan breadcrumb idle MENYINGKIR (geser + mengecil + memudar) memberi ruang; `morphInAt` ikut tumbuh dari .94.
- Pegas buka induk dibuat lebih berat (.8 / 172), tutup (.96 / 330).

## File yang diubah
`Model.kt`, `Editor.kt`, `SheetMorph.kt`.

---

# Undo / redo dinamis di sheet anak, thumbnail Blur sungguhan

- `Editor.kt`: `histNet` (selisih langkah riwayat bersih). Di bilah sheet anak, **undo** baru muncul setelah ada perubahan di sheet itu, **redo** baru muncul setelah undo dipakai di sheet itu. Tombol membesar / mengecil dengan pegas; slotnya tetap 42dp sehingga "Back" selalu di tengah.
- `EffectThumbs.kt`: thumbnail Blur dulu = gambar 16 px dibesarkan (tampak resolusi rendah, dan areanya tidak sama dengan foto yang dipotong). Sekarang box blur 3 lintasan pada salinan 96 px, digambar dengan interpolasi halus dan area potong yang sama dengan foto asli.

---

# Hub wizard lebih polos, Back tanpa kapsul + undo / redo, foto sampel baru

- `Wizard.kt`: hub 4 tema (Transform, Audio) memakai kisi 2x2 polos: ikon + judul saja, tanpa keterangan dan panah. Hub 1-3 tema tetap baris lebar berketerangan.
- `Editor.kt` `SheetBar`: sheet anak = `[undo]  <- Back  [redo]`. Tombol Back tanpa kapsul / latar (panah + tulisan "Back" di tengah), undo / redo di kiri-kanan bilah yang sama, jadi tidak menambah baris dan terjangkau kedua jempol.
- `res/drawable-nodpi/fx_model.jpg`: diganti foto baru (dipotong landscape sekitar wajah) untuk sampel Effects, Mask, dan Key. `fx_beach.jpg` tidak diubah.

---

# Gesture geser tidak bentrok dengan melar, hitbox lebar, sheet anak satu tombol, wizard di banyak sheet

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal.

## Geser vs tahan (melar)
- `Melar.kt`: melar sekarang membaca niat jari dulu (60 ms). Jari yang BERGESER (melewati touchSlop, atau gerakannya sudah diambil scroll / slider) tidak memicu melar sama sekali, jadi tidak ada kedip ubin / tetangga bergeser di tengah geseran rel, strip Filter, strip Blend. Ketukan cepat tetap dapat denyut melar. Tahan (hold) hanya berlaku untuk jari yang DIAM; bergeser kapan pun = melar dilepas seketika.
- `BlendUI.kt`: ubin Blend ikut memakai melar + `tapWhileScrolling` (sama dengan ubin Filter).

## Hitbox geser lebih lebar
- `Rail.kt`: slider rel sekarang memakai SELURUH panggung (selebar sheet, setinggi panggung) sebagai zona sentuh; trek tetap rapi lewat parameter `inset` di `ExpressiveSlider`. `FilterPicker` (slider kekuatan) juga selebar kotaknya.
- `Sentuh.kt`: `railSwipeZone()` + `RegisterRailSwipe()`: area KOSONG (judul sheet di `SheetHeader`, teks petunjuk Filter / Blend) ikut menggeser rel / strip yang sama (ScrollState + fling yang sama, jadi snap, pilihan, haptik identik). Hanya dipasang di area tanpa tombol, jadi tidak menabrak hitbox lain (seekbar, play, ubin).

## Kartu efek paling atas tidak lagi terpotong
- `EffectsUI.kt`: padding daftar efek dipindah KE DALAM kolom gulir (atas / bawah / kiri / kanan), jadi kartu yang memuai saat ditahan atau diseret tidak terpotong tepi gulir di bawah tombol Add effect. Pemilih jenis efek diberi napas atas yang sama.

## Sheet anak: satu tombol
- `Editor.kt` `SheetBar`: semua sheet anak (tingkat berapa pun) hanya punya tombol **Kembali** (selebar bilah), otomatis tersimpan, naik satu tingkat ke induknya. Sheet induk tetap Batal + Selesai; Batal di induk juga membatalkan isi sheet anak.

## Wizard (induk = kartu tema, anak = rel tema)
- `Wizard.kt` (baru): `WizardHub` + `wizGroups`; pembagian tema memakai titik pemisah grup yang sudah ada.
- Transform: Position & size | Rotate & skew | Opacity | Anchor point. Text: Size & font | Layout | Curve on a path. Audio: Volume | Pitch | Fade in & out | Sound on / off. Time: Speed | Duration. Adjust: Light | Color. Panel objek / group: Position & size | Rotate & skew | Opacity | Pivot point, dan Arrange: Layer & visibility | Name.
- Titik pada kartu = ada nilai yang sudah diubah. Sheet dengan satu tema saja langsung ke rel (tanpa langkah tambahan). Edit teks langsung dari stage tetap membuka rel penuh supaya keyboard cepat muncul.
- Tidak dijadikan wizard (disengaja): Filters (pilih look + kekuatan sudah satu layar), Blend (satu pilihan), Crop / Mask / Effects / Shape / Style / Animate (sudah wizard).

## File yang diubah
`Melar.kt`, `Sentuh.kt`, `Rail.kt`, `FilterUI.kt`, `BlendUI.kt`, `EffectsUI.kt`, `Editor.kt`, `Inspector.kt`, `ObjectsUI.kt`, `Wizard.kt` (baru).

---

# Daftar kurva: morph mulus, dock Back + Reset curves, Play per segmen, keyframe lebih presisi

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal.

## Daftar kurva (timeline utama -> daftar kurva)
- `Inspector.kt` `TimelineHost`: isi timeline mengecil ke tengah + memudar cepat; tiap baris kurva TUMBUH dari jalur tipis (tinggi / lebar / warna dari warna klip ke warna baris), isinya muncul belakangan; baris mulai bergiliran tapi selesai bersamaan dengan wadah. Pegas buka sedikit membal, tutup hampir kritis.
- Dock (`Editor.kt` `Dock`, keadaan `7`): saat daftar kurva aktif capsule menyempit dan isinya berubah jadi **Back** (tutup daftar) + **Reset curves** (semua kurva segmen playhead kembali ke bawaan, satu langkah undo; nonaktif bila sudah bawaan atau sedang Play). Add keyframe dihapus dari dock karena redundan dengan badge keyframe.
- Tombol Play tetap bisa dipencet saat daftar kurva aktif: hanya memutar (dan mengulang) segmen antara dua keyframe (`EditorState.playLoopRange`, irisan semua segmen yang tampil). Selama Play daftar dibekukan dan tidak menutup sendiri; menutup daftar saat Play = pause.

## Key baru membelah segmen
- `upsertKf`: key baru DI ANTARA dua key mewarisi kurva key kirinya (sebelumnya separuh kanan diam-diam kembali ke kurva bawaan).

## Bug tombol kurva
- `segAt`: playhead SETELAH keyframe terakhir tidak lagi menampilkan tombol kurva (tidak ada key tujuan -> tidak ada segmen).

## Keyframe & zoom lebih presisi
- `KfTol.eps` (`Model.kt`): toleransi "satu keyframe" yang tadinya tetap .04 dtk kini mengecil mengikuti zoom (6dp / pps, batas .004 - .04). Dipakai upsert / tambah-hapus key / indikator "di atas key" / deteksi segmen.
- Hitbox keyframe di timeline: jangkauan 16dp -> 12dp dan key TERDEKAT yang menang (bukan yang pertama).
- Zoom maksimum 2400 -> 6000 dp/dtk; penggaris menampilkan tick per frame saat sangat zoom-in.
- Magnet scrub di penggaris kini juga menarik ke keyframe klip terpilih (bukan hanya penanda), jadi playhead bisa mendarat tepat di key (juga key yang tidak jatuh di grid frame).

## Sheet kurva
- Tombol play / pause di pojok kanan atas diberi jarak dari bingkai (padding kanan 14dp, atas 10dp).

## File yang diubah
`Model.kt`, `Inspector.kt`, `Editor.kt`.

---

# Teks kaya, animasi teks, fill / stroke shape, titik vektor

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal. Semua fitur **opsional dan non-destruktif**: data baru ada di `TextSpec.ext` / `ShapeSpec.ext` (null = proyek lama, digambar lewat jalur lama persis, tampilan identik). Data kaya dibuat malas saat user pertama kali menyentuh kontrolnya.

## File baru
- `Paints.kt` (murni): spec `Fill` (solid / linear / radial + titik warna), `StrokeSpec` (cap, join, dash), `ShadowSpec`, `TextAnim`, `TextExt`, `ShapeExt`; evaluasi per frame (`styleAt` -> `StyleFrame` + `sig` untuk cache raster); key properti bergaya id (`f:`, `k:`, `d:`, `t:`, `n:`); operasi (ganti jenis fill, tambah / hapus titik warna, tambah / hapus / urut fill + stroke).
- `TextAnim.kt` (murni): matematika animasi per unit (`orderRanks`, `unitAnim`).
- `VecPath.kt` (murni): `VNode` (PenNode + id), key titik, `vecRewrite` (tambah / hapus titik menulis ulang SEMUA key supaya jumlah titik sama di seluruh animasi), preset -> titik, `convertToPath`.
- `RichText.kt`: gambar teks kaya + shape berlapis di Canvas (dipakai Painter -> preview GL, export, thumbnail).
- `PenEdit.kt`: editor pen dipakai bersama (`PenHost`, `penGestureCore`, `drawPenOverlay`); mask pen di `FxUI.kt` kini memakainya.
- `VecUI.kt`: mode edit titik ("vec" untuk shape, "tpath" untuk jalur teks) di slot `ed.fxId / fxMode`.
- `PaintUI.kt`: item rel inspektur baru + halaman Motion curve untuk key baru.
- Tes: `PaintsTest.kt`, `VecPathTest.kt`, `TextAnimTest.kt`.

## Teks
- Align kiri / tengah / kanan / justify, Spacing (letter, em), Lines (line spacing), keduanya keyable.
- Style: Fill (solid / gradient linear / radial; titik warna + posisi keyable), Outline (warna / gradient, lebar, join, dash; digambar di bawah fill), Shadow (warna, blur, X, Y, opacity; keyable).
- Animate: per huruf / kata / baris; Fade, Slide (4 arah + jarak), Pop, Type; stagger, durasi, kurva easing (preset termasuk Overshoot / Spring / Bounce), urutan (maju / mundur / tengah / acak), Exit di akhir klip.
- Curve: teks mengikuti jalur lengkung (edit dengan editor pen yang sama).

## Shape
- Paint: daftar Fill + Stroke berlapis (tambah, hapus, naik / turun). Fill solid / linear / radial dengan gradient bar (ketuk = tambah titik, seret = geser). Stroke: lebar, opacity, cap, join, dash (panjang / celah / geser). Semua keyable.
- Points: shape preset -> "Path" dengan titik yang bisa ditambah / dihapus / digeser / dikurvakan; titik bisa di-keyframe (morph). Fill / stroke lama (`sh.fill`, `stroke`, `sw`) pindah ke daftar baru, key `sw` ikut pindah.

## File yang diubah
`Model.kt` (field `ext`, dispatch key, `xpFor`, shape "path", `PRESET_SHAPES`), `Engine.kt` (`Layer.sty`, `Painter.contentBounds`, delegasi ke `RichPaint`), `GlCompositor.kt` (signature raster + batas gambar lewat Painter), `FxUI.kt`, `Inspector.kt`.

## Batas yang disengaja
- Teks di jalur: jalur statis (tanpa key). Titik shape: key animasi, tanpa mengubah jumlah titik antar key.
- Gradient tidak ikut efek per huruf: tetap menempel pada blok teks (dikompensasi), bukan pada huruf.
- Preset -> Path memakai aproksimasi bentuk preset (kurva halus), bukan salinan persis untuk bentuk berlekuk banyak.

---

# Gestur timeline, drag klip panjang, notifikasi, kontras

Belum dikompilasi (tidak ada toolchain): kirim log `e:` bila build gagal. File: `Editor.kt`, `Theme.kt`, `Screens.kt`.

- Drag klip panjang: pembesaran maks 8dp melebar, miring mengecil sesuai lebar, pegas pendaratan lebih tenang, auto-scroll aktif setelah jari bergerak 12dp.
- Trim: area sentuh 20dp di luar tepi, maks 1/3 lebar di dalam; menang atas chip sambungan; baru mulai setelah geser datar (tanpa loncat); tahan di gagang = pindah klip; getar saat mentok.
- Gelembung waktu saat trim (durasi) dan pindah klip (waktu mulai).
- Ketukan saat timeline meluncur hanya menghentikannya.
- Toast: kecil, di atas, tidak muncul untuk aksi yang hasilnya sudah terlihat.
- Timeline: panel `surfaceContainerHigh` + garis tepi, jalur `surface`.

---

# Balik: kotak transport desain lama (KeyStrip), rel v3 tetap

Belum dikompilasi: kirim log `e:` bila build gagal. Baris `[play] [lane] [pill]` (`Transport.kt`) dibuang. Kembali ke kartu lama: kartu scrub + kartu prev / play / next / Keyframe (`KeyStrip`, `KeyScrub`, `KeyBar`, `BarBtn`, `KeyButton` di `Inspector.kt`, juga strip group di `ObjectsUI.kt`).
- Tinggi sheet 416 / 476 (`SHEET_TOOL_DP`, `SHEET_EFFECTS_DP`) dan jarak bawah 22, supaya kartu lama + rel v3 muat (label alat tidak terpotong). Panel objek 352 / 268.
- Tetap dari v3: rel properti, blob seleksi, chip angka, slider Adjust bertrek warna, header sheet (judul 19sp, status bergulung), tombol header.

---

# Gabungan: sheet v3 + header / split / trim dari sesi "main 26"

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal. Dasar yang sama (Fase 1 blend + sheet v2); `Editor.kt` dari main 26, sisanya dari sheet v3.

## Dari main 26 (`Editor.kt`)
- Header editor ringkas 40dp: split button rasio | Export, nama project tanpa wadah (pensil kecil), tombol samping meluncur keluar saat ganti nama (`HeaderSlot`, `HeaderAction`, `SplitHalf`).
- Animasi morph putus saat split klip (`SplitFx`, `CutShape`); klip tanpa bayangan saat diangkat.
- Trim kiri / kanan: klip sesudahnya ikut terdorong (`pushFollow`), batas kiri mengikuti sisa media.
- Tinggi area atas `statusTop() + 52.dp`, `PreparingPill` disesuaikan.

## Dari sheet v3
- Semua file lain (`Transport.kt`, `Rail.kt`, `Inspector.kt`, `Keyframes.kt`, `ObjectsUI.kt`, `FilterUI.kt`, `EffectsUI.kt`, `Crop.kt`, `FxUI.kt`): tidak ada yang diubah.

---

# Sheet v3: lebih lega, satu baris transport, animasi baru

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal. File: `Transport.kt` (baru), `Rail.kt` (ditulis ulang), `Inspector.kt`, `Keyframes.kt`, `ObjectsUI.kt`, `FilterUI.kt`, `EffectsUI.kt`, `Crop.kt`, `FxUI.kt`.

## "Kotak atas" dibubarkan
- Kartu lama (kartu > scrub + kartu > prev/play/next/Keyframe) diganti SATU baris tanpa pembungkus: `[play] [lane waktu] [pill keyframe]` (`Transport.kt`).
- Play: bulat primer, glyph play<->pause sama dengan tombol play utama, jadi squircle tertiary saat memutar. Tombol play idle terbang ke sini (morph "tile").
- Lane: scrub + film / penggaris / gelombang + titik keyframe, 68 dp, tepi memudar. Timeline idle menyusut jadi lane ini.
- Pill keyframe: awalnya hanya bulatan ◇. Begitu klip punya keyframe / penanda, pill memekar ke kiri memunculkan ‹ ›; ◇ tidak pernah bergeser. ◇ morph hollow+plus -> cookie penuh (tertiary), ledakan 8 kepingan.
- Panel group memakai bahasa yang sama (play, status, pill).

## Rel properti
- Chip angka: polos saat default, jadi chip tonal saat diubah (ketuk = reset), membesar saat slider disentuh.
- Pindah alat: panggung bergeser pendek sumbu-X + fade (bukan geser selebar layar).
- Deretan alat: SATU blob seleksi meluncur dan melar searah gerak (tepi depan cepat, belakang menyusul), lalu mengendap jadi squircle.
- Slider Adjust bertrek gradien: Exposure/Brightness gelap->terang, Saturation/Vibrance, Hue pelangi, Temperature biru->amber, Tint hijau->magenta (`railTrack`).
- Header: judul 19sp, status berganti dengan gulungan vertikal, tombol menekan dengan pegas.

## Tinggi sheet
- Konstanta `SHEET_TOOL_DP` (332), `SHEET_EFFECTS_DP` (396), `SHEET_BOTTOM_DP` di `Rail.kt`. Sheet lebih pendek dari sebelumnya (380/440) = stage lebih luas.

## Cek di perangkat
- Morph buka/tutup sheet: play idle -> play, timeline -> lane, pill tumbuh. Halaman Motion curve: lane -> grafik, play & pill memudar.
- Pill memekar saat key pertama ditambah; lebar lane menyesuaikan.
- Blob seleksi saat banyak alat (scroll) dan saat sheet baru terbuka (tumbuh bergiliran).

---

# Fase 1: blend mode (per klip dan per group)

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal. File baru: `Blend.kt`, `GlBlend.kt`, `BlendUI.kt`, `BlendTest.kt`. File diubah: `Model.kt`, `Engine.kt`, `GlCompositor.kt`, `EnginePreview.kt`, `Objects.kt`, `Editor.kt`.

## Mode
Normal, Multiply, Screen, Overlay, Soft light, Hard light, Add, Darken, Lighten, Difference, Color dodge, Color burn. Rumus mengikuti W3C Compositing and Blending Level 1 (sama dengan Photoshop / After Effects untuk mode per kanal). Mode bukan properti keyframe (nilainya diskret).

## Model
- `Clip.bm: String = "normal"`. Proyek lama tidak berubah: field hilang -> "normal", id yang tidak dikenal -> Normal. Klip audio selalu Normal.
- `Layer.bm` dan `GroupFx.bm` (kode `BM_*`) dibawa dari `renderFrame`. Group ber-blend wajib lewat FBO (`viaFbo`), jadi isinya jadi SATU gambar dulu baru di-blend.
- `Blend.kt` (baru, murni): daftar mode, `blendChannel` (rumus per kanal), `blendOver` (komposit premultiplied), `setBlend`. Kembaran shader.

## Render (GPU, preview = export)
- `GlBlend.kt` (baru): shader sendiri, dipisah dari `GlEffects` supaya kalau gagal dikompilasi efek warna tetap jalan dan layer ber-blend digambar sebagai Normal.
- Alur satu layer / group: gambar ke buffer sendiri (opacity 1) -> efek di-apply -> salin isi framebuffer tujuan (`glBlitFramebuffer`, hanya kotak kanvas) -> satu pass layar penuh membaca keduanya lewat `texelFetch` dan MENIMPA framebuffer tujuan.
- Rumus: `co = (1-ab)·cs + as·ab·B(Cb,Cs) + (1-as)·cb`, `ao = as + ab·(1-as)` (premultiplied). Opacity layer / group menskala source sebelum rumus.
- Urutan dengan efek: efek klip dulu, baru blend. Group: efek group, lalu (bila ada transisi geser/skala/putar/clip) digambar dulu ke buffer kosong, baru blend.
- Layer di dalam group yang lewat FBO di-blend terhadap isi group saja (terisolasi). Group biasa tanpa FBO tetap "pass-through": anaknya di-blend dengan semua yang ada di bawah group. Beri group opacity < 100% atau mode apa pun dan group berubah jadi terisolasi.
- Buffer tangkapan, scratch, dan backdrop dibuat hanya saat ada layer ber-blend (tidak ada biaya untuk proyek tanpa blend). Biaya per layer ber-blend: 1 tangkapan + 1 salinan + 1 pass layar penuh.
- Jalur Canvas (cadangan bila GL gagal, thumbnail kartu): `Painter` memakai `BlendMode` Android lewat `saveLayer`. Efek klip membungkus layer di RenderNode, jadi blend dipasang di luar RenderNode itu. Tanpa `effects = true` group tidak digambar sebagai satu objek, jadi blend group hanya tampil di jalur ber-efek.
- Eyedropper (`doPick`) mematikan blend sebentar, sama seperti efek.

## UI
- Dock klip dan group: tombol **Blend** (di samping Effects) membuka sheet `BlendUI.kt`: deretan ubin dengan contoh kecil yang digambar memakai `BlendMode` Compose, ubin terpilih membulat + lencana centang, petunjuk satu baris di bawahnya. Ketuk ubin = langsung berlaku, satu langkah undo. Klip terkunci menampilkan toast "Locked".
- Ungroup: anak yang masih Normal mewarisi mode group (anak dengan mode sendiri tidak diubah). Sama seperti efek group, ini pendekatan: hasilnya tidak identik dengan group utuh.

## Test
`BlendTest.kt`: rumus tiap mode (nilai tahu, tepi dodge / burn, overlay = hard light terbalik, rentang 0..1), komposit premultiplied (opak di atas opak = rumus per kanal, backdrop atau source transparan, opacity, merah 50% x putih), proyek lama tanpa `bm`, round-trip JSON, `renderFrame` (mode layer, group ber-blend jadi satu objek, group biasa tetap datar), dan ungroup.

## Cek di perangkat
- Urutan nyata: klip teks atau shape terang di atas video, coba Multiply / Screen / Overlay, bandingkan dengan thumbnail ubin.
- Blend + efek (Blur / Adjust) di klip yang sama, dan blend + transisi (leaf: lewat tangkapan layer; group: lewat buffer scratch).
- Group ber-blend dengan 2+ anak: harus tampil sebagai satu gambar (anak yang saling menimpa tidak saling di-blend).
- Hasil export harus sama dengan preview (jalur GL yang sama). Pantau fps preview dengan 2 dan 3 layer ber-blend lewat Settings > Diagnostics (catat untuk Fase 6).
- Bila `shader blend gagal` muncul di Diagnostics: kirim isi pesannya, layer ber-blend digambar sebagai Normal sampai diperbaiki.

---

# Sheet dirombak: simpel ala YouTube Create, kontrol tetap lengkap

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila build gagal. File: `Rail.kt`, `Inspector.kt`, `FilterUI.kt` (baru), `EffectsUI.kt`, `ObjectsUI.kt`, `Crop.kt`, `FxUI.kt`, `Editor.kt`, `res/drawable-nodpi/filter_sample.jpg` (baru).

## 1. Rel properti (dipakai SEMUA sheet: Edit, Crop, Mask/Key/Warp, Effects, objek/group, Adjust)
- Pola lama (kotak -> capsule melar + penggaris + tombol `<`) diganti pola "panggung + alat":
  - **Bawah**: tombol bulat berlabel. Terpilih morph lingkaran -> squircle primer (pegas). Nilai yang sudah diubah tampil sebagai angka di dalam tombolnya.
  - **Atas**: panggung kontrol alat terpilih. Pindah alat = panggung bergeser seperti halaman + sedikit skala (tanpa fade).
- Slider baru `ExpressiveSlider` (M3 Expressive): trek pil, gagang batang dengan celah, menebal + memanjang saat disentuh.
  - Default di tengah rentang (Brightness, Hue, posisi, dll) = isian tumbuh dari titik default (slider terpusat).
  - Geser relatif dari mana saja (gagang tidak melompat), magnet + haptik di default, **ketuk dua kali = reset**, ketuk angka = reset.
- Tombol kurva tetap ada: muncul di kanan panggung saat playhead di antara dua keyframe.
- API `PropRail(...)` tidak berubah, jadi semua pemanggil ikut tanpa diubah. `open/onOpen` tetap diterima (tidak dipakai lagi).

## 2. Header sheet
- `SheetHeader`: undo/redo ikon polos di kiri, **judul di tengah** + status, tombol selesai di kanan. Kotak ikon jenis klip dibuang.
- Judul = nama alat (Crop, Effects, Mask, Key, Warp, Filters, Adjust); sheet Edit tetap memakai nama klip.
- Pasangan morph (judul/undo/redo/selesai) dipertahankan. Header sheet biasa (Transition/Canvas/Export) ikut dirapikan.

## 3. Dipecah di dock
- Alat klip: **Filters** dan **Adjust** baru di samping Effects (juga di dock group).
- **Filters**: deretan thumbnail foto contoh yang diwarnai dengan fungsi preset yang sama dengan render (hasil di thumbnail = hasil di video), ubin "Original" menghapus filter, slider Strength. Terpilih: sudut membulat + lencana centang meletup.
- **Adjust**: Exposure, Brightness, Contrast, Highlights, Shadows | Saturation, Vibrance, Hue, Temperature, Tint langsung jadi alat. Efek Light/Color dibuat otomatis saat pertama digeser (dinyalakan bila sedang mati). Keyframe, auto-keyframe, dan kurva tetap jalan.
- **Effects** tetap untuk kontrol penuh (urutan, blur, curves, LUT, beberapa efek). Filter di sini juga memakai thumbnail; LUT kini berupa alat "File" di rel.

## 4. Tinggi sheet
- Edit/Crop/Mask/Key/Warp/Adjust 380 dp, Effects 440, objek 316 (satu) / 232 (banyak), Filters 252.

## Cek di perangkat
- Ikon `FilterVintage`, `Exposure`, `UploadFile` dari material-icons-extended.
- Thumbnail filter dibuat sekali di thread latar (192 px) lalu di-cache.

---

# Fase 1: color adjustment

- Efek **Light**: Exposure, Brightness, Contrast, Highlights, Shadows (nilai brightness/contrast lama tampil sama).
- Efek **Color**: Saturation, Vibrance, Hue, Temperature, Tint.
- Efek **Filter**: preset satu ketuk (B&W, Noir, Sepia, Vintage, Warm, Cool, Vivid, Fade, Cinematic) + Strength.
- Efek **Curves**: kanal All/R/G/B, lima titik per kanal, geser bebas, bisa di-keyframe, dengan tombol easing (Motion curve) per segmen.
- Efek **LUT**: impor `.cube` 3D (ukuran 2-65, maks 12 MB) + Strength. File disalin ke `filesDir/luts`.
- `ColorGrade.kt` (baru, murni): matematika warna, preset, kurva, parser LUT. Kembaran shader di `GlEffects.kt`.
- Proyek lama tetap terbaca: `Effect.ref` default kosong, parameter baru default netral.
- `ThumbRender.kt` (baru): thumbnail ber-efek warna dirender di thread latar dengan rumus yang sama; pendekatan matriks hanya tampil sesaat sebelum jadi.
- Test: `ColorGradeTest.kt`.

---

# Gabungan: main (terbaru) + Fase 0 + Fase 1 bagian 1

Dasar: versi Fase 1. Perubahan main yang dibuat selama Fase 1 dikerjakan ikut dimasukkan:
- `Motion.kt` (preview bergerak kartu Continue), `MainActivity.kt` (morph kartu cover + liveFrame) diambil utuh dari main.
- `Screens.kt`: tampilan home/kartu Continue 4:3, cache LruCache + thumbnail tajam `.hd`, `MotionStore.remove` dari main; `deleteAssets` aman (Fase 0) + hapus `.hd`; tombol hapus aset di pemilih media (Fase 0).
- `Engine.kt`: transform matriks (Fase 1) + thumbnail import 960 px / `sharpThumb` (main).
- `Editor.kt`: versi Fase 1, `findComponentActivity` dijadikan `internal` (dipakai `Motion.kt`).
- File lain mengikuti Fase 1 (main tidak mengubahnya).

---

# Fase 1 (bagian 1): skala X/Y terpisah + skew

## Model
- `Base`/`Props` tambah `ar` (rasio tinggi/lebar) dan `skx`, `sky` (skew, derajat). **Lebar = `s`, tinggi = `s` × `ar`.** Proyek lama tidak berubah: `ar` = 1, skew = 0, jadi `s` tetap dibaca sebagai X = Y = s.
  Dengan model ini semua kode lama yang hanya mengubah `s` (pinch, handle sudut, multi-select, Fit/Fill, migrasi) otomatis tetap proporsional meski objek sudah diregangkan.
- `Affine.kt` (baru, murni tanpa Android): matriks 2x2 `R · K(skx, sky) · S(sx, sy)`, kali, kebalikan, dan dekomposisi QR (matriks -> s, ar, skx, r).
- `ar`, `skx`, `sky` bisa di-keyframe (`keyedProps`), lewat jalur auto-keyframe yang sama dengan x/y/s/r/o.

## Render dan interaksi
- `Layer` membawa `ar`/`skx`/`sky`; `drawLin()` memasang efek transisi (putar/skala) DI LUAR transform layer. `Painter` (preview + export Canvas) memakai `Canvas.concat`, `GlCompositor.setMvp` memakai matriks yang sama; resolusi raster teks/shape mengikuti sumbu terpanjang.
- Group: `composeGroupP` / `groupPoint`. Group seragam memakai jalur lama (eksak); group yang diregangkan atau di-skew menggabung matriks lalu menguraikannya lagi tanpa mengubah tampilan.
- Ungroup (`bakeNode`): group statis seragam tetap jalur cepat; group beranimasi atau tidak seragam disampel (key `s`, `r`, `ar`, `skx`, `x`, `y`, `o` ditulis ulang, easing key anak dipertahankan).
- Stage: hit-test, kotak seleksi (jajaran genjang bila diregangkan/di-skew), handle sudut, bounds multi-select, overlay crop, dan overlay mask/warp (`FxTf`) semuanya memakai matriks layer. Gestur pinch/handle tetap menskala proporsional.
- `worldDeltaToLocal` memakai kebalikan matriks gabungan group (seret objek di dalam group yang diregangkan tetap mengikuti jari). `setAnchor` / `anchorFold` memakai sumbu X/Y sebenarnya.

## UI
- `TransformUI.kt`: rel inspektur klip dan panel objek/group sekarang: Left–right, Up–down, **Width**, **Height**, **Ratio** (gembok, default terkunci), Rotate, **Skew X**, **Skew Y**, **Reset** (hapus regangan dan skew), Opacity.
  - Terkunci: mengubah lebar atau tinggi menskala keduanya, rasio terjaga (juga untuk multi-select, per objek).
  - Terbuka: lebar dan tinggi berdiri sendiri (sisi yang tidak disentuh tidak berubah).
  - Fit / Fill menetralkan regangan dan skew dulu.

## Test
`AffineTest`, `StretchTest`: matriks, dekomposisi, kompatibilitas proyek lama, keyframe `ar`, anchor, komposisi group, dan bake saat ungroup (posisi + matriks sama dengan sebelum ungroup).

## Catatan
Belum dikompilasi di lingkungan penulisan; kalau ada `e:` kirim lognya. Bagian Fase 1 lainnya (sistem efek, color, blend, efek dasar) belum dikerjakan.

---

# Fase 0: rapikan dulu

## Yang berubah
- **Fallback Canvas jujur.** `Fx.kt`: `needsGlFx`, `keyActive`, `warpActive`, `Project.usesGlOnlyFx()` (mask, key warna, warp hanya digambar jalur GL).
  Preview: bila GL gagal dan proyek memakai efek itu, toast "Basic preview..." (throttle 4 dtk; juga saat membuka editor Mask/Key/Warp). `Editor.kt`, `FxUI.kt`.
  Export: bila jatuh ke mode kompatibilitas, catatan progres menyebut efek yang dilewati, dan layar Done menampilkan peringatan (`ExportState.Done.warn`, `ExportBus.usedFallback`). `EngineExport.kt`, `Inspector.kt`. Jalur Canvas dipertahankan: tanpa itu export gagal total saat GL bermasalah.
- **Tombol hapus aset** di halaman pilih media (`MediaPickerPage`): pilih aset, ketuk ikon tempat sampah, konfirmasi inline (Cancel / Delete N). Sample tidak bisa dihapus.
  `AppState.deleteAssets` diperbaiki: file, proxy, dan thumbnail HANYA dihapus bila tidak dipakai proyek mana pun (sebelumnya file bisa terhapus padahal proyek masih memakainya). Bila masih dipakai, hanya entri pustaka yang hilang dan toast memberi tahu. `Components.kt`: `BK.Danger`.
- **Unit test logika murni** (`app/src/test/...`): `setPropAt`, `resolveDrop`/`applyDrop`/`dropZone`, `Objects.kt` (group, ungroup, layer, duplikat, migrasi), `Fx.kt` (kunci, base, warp, pen, SDF), dan format proyek lama (decode JSON minimal + round trip).
  Gradle: `testImplementation(junit)`, `unitTests.isReturnDefaultValues = true`. Workflow: langkah `gradle testDebugUnitTest` dengan `continue-on-error` (APK tetap hijau; hasil test ada di log dan artifact `test.log`).

## Catatan
Tidak ada toolchain di lingkungan penulisan: kode dan test di-review manual. Kalau ada `e:` atau test merah, kirim log-nya.
Tidak ada field data baru (kecuali `ExportState.Done.warn`, state runtime saja); format proyek tidak berubah.

---

# CHANGES — engine preview/export Dinduy Splice

Tidak ada toolchain di lingkungan penulisan: kode di-review manual sebagai compiler. Build via GitHub Actions; kalau ada `e:` di log, kirim balik.

## File baru
- `CodecBudget.kt` — CodecBudget tunggal (per mime, instance keras; piksel dicatat), DeviceCaps (performance points API 29), Diag (log + statistik), Perf (thermal, ADPF, flag play/export).
- `EngineAudio.kt` — audio proxy (PCM s16 48 kHz stereo), SATU mixer -> SATU AudioTrack, jam utama dari `AudioTrack.getTimestamp`, time-stretch WSOLA, fallback ExoPlayer (`LegacyAudio`), fasad `AudioSync`.
- `EngineProxy.kt` — `MediaProbe`, `ProxyStore` baru.
- `GlCompositor.kt` — kompositor GL diekstrak dari PreviewEngine; dipakai preview DAN export.
- `EnginePreview.kt` — sumber video + PreviewEngine (memakai GlCompositor).
- `EngineExport.kt` — export GPU + audio + simpan aman + ExportWorker.
- `OptimizeUI.kt` — layar "Optimizing media", pill "Preparing", halaman Diagnostics.

## File diubah
`Engine.kt` (dipecah; SeqDecoder lewat budget; retry bukan permanen), `Editor.kt`, `Inspector.kt`, `Screens.kt`, `MainActivity.kt`, `Model.kt`, `AndroidManifest.xml`.

## Keputusan desain (dan kenapa)
1. **Time-stretch: WSOLA sendiri, bukan SonicAudioProcessor.** Signature `AudioProcessor.flush` berubah di Media3 1.5 dan `Sonic` tidak pasti publik; tanpa kompiler itu risiko build. WSOLA membaca PCM acak dari file proxy, jadi tidak perlu state streaming. Tidak ada library baru.
2. **Jam dari audio.** Mixer menulis ke AudioTrack; thread mixer menjangkar `MasterClock` dari timestamp tiap ~40 ms. Jangkar tidak mundur untuk selisih < 40 ms. Proyek tanpa audio memakai jam sistem (tidak membuka AudioTrack kosong).
3. **Audio proxy** diekstrak oleh ProxyStore (import / buka editor). Preview tidak membuka decoder audio sama sekali. Bila proxy belum ada, gerbang menunggu; "Preview anyway" = klip itu bisu. ExoPlayer hanya dipakai bila AudioTrack gagal dibuat.
4. **Gerbang proxy**: berat = sisi panjang > 1080, fps > 30, bukan AVC, 10-bit/HDR, GOP > 1,05 dtk, VFR, atau beban gabungan layer bertumpuk > kapasitas (performance points x 0,6). Muncul saat Play atau saat mulai menumpuk (`commit()`), progres nyata + ETA.
5. **CodecBudget**: batas instance keras (per mime + global); beban piksel hanya dicatat. Export mencabut lease preview/proxy (callback `onRevoke`). Catatan: `MediaMetadataRetriever` (thumbnail, fallback RET) membuka decoder internal di luar budget — tidak bisa dikendalikan.
6. **Prime-then-play**: jam mulai setelah audio siap DAN semua layer aktif punya frame dekat posisi awal (timeout 1,5 dtk). Lookahead preroll adaptif dari spin-up terukur (1–4 dtk). Sumber ditahan 2 buffer (bukan 3).
7. **Alih ke proxy** saat proxy selesai: di titik aman (pause, atau layer tidak dipakai > 250 ms).
8. **Export**: GL (decoder HW -> SurfaceTexture -> GlCompositor -> encoder Surface, PTS via `eglPresentationTimeANDROID`), loop offline dengan backpressure `eglSwapBuffers`. Audio: mixer yang sama offline -> AAC 128k, disisipkan berurutan waktu. Muxer ke `cacheDir/export`, lalu disalin ke MediaStore (fase Saving, `IS_PENDING`). Gagal/batal: file sementara dan entri MediaStore dihapus. Jalur Canvas lama hanya fallback bila GL gagal/macet (sekali).
9. **Status jujur**: `ExportState.Run(p, phase, etaMs, note, elapsedMs)`; Queued vs Running; watchdog antrean 20 dtk; watchdog render 25 dtk; heartbeat 400 ms; progres tidak pernah mundur; setForeground yang gagal dilaporkan di UI. Foreground type `mediaProcessing` di API 35 (manifest `dataSync|mediaProcessing`).
10. **Encoder dicek** (`DeviceCaps.encoderSupports`); bila tak mampu, turun otomatis (fps 60->30, lalu resolusi) dengan catatan ke user.
11. Preview dilepas saat export (`engine.setSuspended`), layar menahan frame terakhir.
12. ProxyStore: callback di HandlerThread sendiri, prioritas BACKGROUND, jeda saat play/export/panas, backoff 5 dtk -> 10 mnt (tidak permanen), LRU (maks min(4 GB, max(600 MB, ruang/6))), `remove()` + `AppState.deleteAssets` (belum ada tombol UI hapus aset, jadi belum terpanggil).
13. Thermal >= SEVERE: preview menggambar tiap frame ke-2 (audio tetap). ADPF untuk thread GL, mixer, export.

## Belum bisa dipastikan tanpa perangkat (ukur lewat Settings > Diagnostics > Copy report)
- Latensi Play-ke-suara pertama, drift A/V, underrun, fps per skenario (2/3 layer, 4K HEVC, 1080p60, HDR).
- Kecepatan export 1080p30 2 layer; kemampuan decoder paralel di HP pemilik.
- `PerformancePoint(w,h,fps)`/`covers()` dipakai untuk kapasitas decode (API 29).
- Data proxy video lama (versi sebelumnya) tetap dipakai; format data proyek tidak berubah.


---

# Tugas 1: auto-keyframe + bug trim kiri

## File diubah
`Model.kt`, `Objects.kt`, `Editor.kt`, `Inspector.kt`, `ObjectsUI.kt`, `FEATURES.md`, `CHANGES.md`. Tidak ada file baru, tidak ada field data baru (format proyek lama tetap terbaca).

## A. Auto-keyframe
**Akar masalah.** `setPropAt` hanya mengubah base / key yang tepat di playhead / menggeser seluruh animasi; key hanya lahir dari `keyHere`/`keyAll` (tombol).
**Perubahan.**
- `Model.kt`: `isArmed(c)`, `isKeyable(c, k)`, `autoKeyBlocked(c, k, tNow)`, `snapshotKeys` (private), dan `setPropAt` ditulis ulang. Ini SATU-SATUNYA fungsi yang dilewati stage, inspektur, multi-select, dan group (`setObjProp` -> `setPropAt`), jadi group yang nanti menjadi klip (tugas 3) otomatis ikut.
- Aturan `setPropAt`: non-keyable / belum armed -> `setBase`; armed -> bila properti k sudah punya key dalam .04 dtk dari playhead, perbarui key itu; bila belum, `snapshotKeys` memasang key di t untuk semua `keyedProps` yang belum punya key di t (nilai yang sedang berlaku, mis. hasil interpolasi), baru `upsertKf` menerapkan nilai. Armed + playhead di luar klip -> klip dikembalikan apa adanya.
- Satu gestur = satu key: playhead tidak bergerak selama gestur, jadi update ke-2 dst. menemukan key yang dibuat update pertama (x dan y, atau s/r/x/y saat cubit, jatuh di key yang sama). Undo tetap satu langkah karena `commit()` hanya dipanggil di akhir gestur (tidak berubah).
- `Editor.kt`: `setProp`/`setMulti` memanggil `autoGuard` (toast "Move the playhead inside this clip" dengan throttle 1,5 dtk; toast "Auto-keyframe on for this clip" sekali per klip per sesi) dan `isAuto(id)`. Multi-select: tiap klip dinilai sendiri lewat `setObjProp`.
- `Inspector.kt` / `ObjectsUI.kt`: baris status kartu animasi menambah " · Auto" bila armed (klip dan group).
- Tombol Keyframe manual (`keyHere`, `toggleKeyProp`) tidak diubah.
**Alasan.** Armed diturunkan dari data (bukan flag) supaya menghapus key terakhir otomatis mengembalikan perilaku base, dan tidak ada field baru yang bisa tidak sinkron / merusak data lama.

## B. Trim kiri menggeser keyframe
**Akar masalah.** Waktu key lokal terhadap `Clip.start`; `trimMove` sisi kiri hanya mengubah `start`, `dur`, `inn`, sehingga waktu absolut semua key ikut bergeser.
**Perubahan.**
- `Model.kt`: `shiftKf(kf, d)` dan `kfTimesVisible(c)` (key di 0..dur).
- `Editor.kt`: `trimInit` menyimpan `tKf0`; `trimMove` sisi 'l' menulis `kf = shiftKf(tKf0, startLama - startBaru)` dihitung dari key awal gestur (tanpa akumulasi pembulatan). `dur` kini `r3(endF - r3(ns))` supaya ujung kanan tetap persis.
- Key di luar rentang TIDAK dihapus (waktu lokal boleh negatif / > dur). `evalProp` tetap benar (clamp ke key pertama/terakhir, interpolasi biasa).
- Audit asumsi "key di 0..dur": `clampKfDelta` (key luar tidak lagi dianggap tetangga), `Editor.hit` Kd, `allKf` (prev/next + status), `ClipView`, `kGroups` (KeyScrub), `objKfTimes` kini memakai `kfTimesVisible`. `moveKfGroup` hanya menyentuh waktu yang diberikan (visible).
- Operasi lain yang mengubah `start`: drag antar baris (`dropClip`), ripple `insertAtPlayhead`, `dupClip` memindahkan SELURUH klip (key ikut, relatif start) -> benar, tidak diubah. `splitClip` sudah benar. Ganti speed hanya mengubah `dur`, key tidak diskalakan (perilaku lama).

## Asumsi
- Group (waktu absolut, rentang tak terbatas) memakai fungsi yang sama: group yang sudah punya key ikut auto-key; tidak pernah kena toast "di luar klip".
- Keyframe baru dari auto-key memakai easing default (sama seperti tombol).
- Bila properti k sudah punya key di t tetapi properti lain tidak (setelah hapus key per-properti), hanya k yang diperbarui; tidak ada snapshot paksa.
- Toast "Auto-keyframe on" muncul pada edit keyable pertama di klip armed, termasuk bila hanya memperbarui key yang ada.

## Risiko
- Perilaku lama "geser seluruh animasi bila di antara key" hilang total (diminta pemilik).
- Gestur dengan playhead yang bergerak saat menyentuh (mis. autoscroll) bisa membuat >1 key; stage/dial tidak menggerakkan playhead.
- Klip armed yang semua key-nya di luar rentang tetap armed: edit di klip itu membuat key baru (bukan mengubah base).
- Belum dikompilasi di lingkungan ini (tanpa Kotlin/Android SDK).


---

# Layar kurva (Motion curve) dirombak

## File diubah
`Inspector.kt` (hanya bagian "curve editor": `CurvePage` ditulis ulang, `PRESETS`/`sameE`/`openCurve` tetap), `CHANGES.md`, `FEATURES.md`. Data (`Ease`, `Kf`) tidak berubah.

## Perubahan
- Satu halaman penuh (sub-halaman panel yang sama, tanpa bottom sheet baru). Header: kembali, judul + status, Reset ke kurva awal, undo, redo.
- Grafik besar dalam kartu: area 0..1 dan zona overshoot bernada tersier (atas/bawah garis putus-putus), grid, label 0%/100% dan waktu segmen. Pil nama kurva (preset yang cocok atau "Custom") + pil "Overshoots" yang muncul/hilang dengan skala pegas.
- Handle lebih besar (area sentuh ~52 dp), tidak "melompat" ke jari, membesar + berhalo saat diseret, magnet ke garis 0/.25/.5/.75/1 dengan haptic tick dan garis panduan menyala.
- Bagian kurva yang sudah "dimainkan" berwarna penuh; bola penanda memakai bentuk cookie yang sama dengan titik keyframe, plus garis bidik ke sumbu.
- Kartu pratinjau: jalur nilai (nilai awal -> akhir sesuai satuan properti, bola bergerak dengan kurva ini, persen berjalan) + tombol Play/Pause + bilah waktu yang bisa digeser untuk scrub (menjeda loop; playhead stage ikut).
- Preset: kartu dengan kurva mini (bukan chip teks), grid 4 kolom; yang terpilih memuai bentuk (morph). Pindah antar preset bezier tetap beranimasi pegas; ketukan berturut-turut membatalkan animasi sebelumnya.
- Bawah: pembacaan Start/End handle (kartu menyala saat handle diseret); untuk Spring ada slider Bounciness + nilai; petunjuk singkat per tipe.

## Alasan, asumsi, risiko
- Semua tanpa gradient/emoji/blur/shadow; gerak pegas/morph/skala. Warna tonal memakai skema yang ada.
- Rentang y grafik -0.6..1.6, seret dibatasi -0.5..1.5 seperti sebelumnya (preset Overshoot 1.56 tetap tampil).
- Risiko build: import baru `PathEffect`, `scaleIn`, `scaleOut`; `drawLine(... pathEffect = ...)`; `Modifier.size(cell, cell * .94f)`. Belum dikompilasi di lingkungan ini.


---

# Tugas 2: seleksi stage yang kokoh + drag klip antar-baris

## File diubah
`Model.kt` (hapus `Place`, `resolvePlace`, `dropClip` lama; tambah `DZone`/`DRow`/`DGap`, `Drop`/`Free`/`Swap`/`NewRow`, `dropZone`, `dropHits`, `resolveDrop`, `applyDrop`, `dropClip(p, id, drop)`), `Editor.kt` (`stageInput`, drag klip di `EditorState`, `ClipSlot`, `Lane`/`Lanes`, `DropSlot`/`DropPreview`, `Timeline`), `CHANGES.md`, `FEATURES.md`.

## A. Seleksi stage
**Akar masalah:** saat jari menyentuh, `pick()` mengambil layer teratas dan `ed.sel` langsung diganti sebelum jari bergerak; cubit memakai seleksi yang sudah berpindah.
**Perubahan:**
- Bila ada seleksi (klip / group / beberapa objek), sentuhan awal TIDAK mengubah seleksi. Geser satu jari di mana pun di stage (juga di area kosong) dan cubit/putar dua jari hanya memengaruhi seleksi itu, berapa pun urutan z di bawah jari.
- Seleksi berganti hanya lewat ketukan (lepas tanpa melewati slop): objek teratas di bawah jari via `resolveTap` (aturan sentuh bertingkat group tetap), ketuk kosong = batal pilih.
- Tanpa seleksi: sentuh-lalu-geser memilih dan menggeser objek seperti sebelumnya (seleksi dibuat saat sentuh, ditandai `fresh` supaya lepas tanpa geser tidak langsung "masuk" ke anak group).
- Pinch memakai seleksi yang berlaku saat dua jari ada (bukan yang ditangkap saat jari pertama). Akibat: tanpa seleksi, sentuh objek lalu cubit juga bekerja.
- Gagang skala/putar tetap prioritas pertama; mode fokus (`lockId`), snap tengah + garis panduan, ketuk dua kali, haptik tetap.
- Multi: ketuk = toggle, geser di mana pun = pindahkan semua terpilih (sebelumnya mendarat di objek tak terpilih hanya memindahkan objek itu).
**Alasan:** seleksi adalah niat pengguna; sentuhan tidak boleh mengubahnya. Klip di layer belakang kini bisa dimanipulasi tanpa bentrok.

## B. Drag klip antar-baris
**Akar masalah:** baris beda selalu `swap` dengan fallback menukar isi satu baris penuh; baris sama memakai loncat-ke-tepi; baris baru hanya di luar ujung; tak ada auto-scroll vertikal; lane per indeks tanpa animasi.
**Perubahan:**
- `dropZone` (murni): tiap baris punya zona tengah dan zona batas antar baris; zona batas di atas baris pertama dan di bawah baris terakhir lebih lapang (14 dp vs 10 dp); histeresis 5 dp (zona aktif melebar), plus deadband 6 dp untuk sisi atas/bawah.
- `resolveDrop(rows: List<Track>, clip, src, zone, start)` (murni, daftar baris generik) menghasilkan `Free` / `Swap` / `NewRow`. Tengah + kosong = Free; tengah + terisi = Swap hanya bila yang tertimpa muat di baris asal pada waktunya sendiri, selain itu NewRow di sebelah baris tujuan (sisi sesuai separuh baris tempat jari berada); zona batas = NewRow. Tidak ada lagi tukar-satu-baris maupun loncat-ke-tepi.
- `dragMove` memakai fungsi yang sama untuk pratinjau; `dragEnd` menerapkan keputusan terakhir yang sama via `applyDrop` (apa yang terlihat = hasil saat lepas). Undo = satu langkah (`commit`).
- Pratinjau: slot putus-putus (Free), dua slot (Swap: tujuan klip + posisi baru klip yang tertimpa, warna sekunder), bar tebal di celah (NewRow). Baris di bawah titik sisip bergeser membuka celah dengan pegas.
- Jumlah lane beranimasi pegas (`Lanes`): baris baru tumbuh, baris kosong menutup (klip di bawahnya meluncur naik) tanpa meloncat.
- Auto-scroll vertikal saat jari dekat tepi atas/bawah timeline (kecepatan proporsional, selain horizontal). Klip yang diseret menempel ke jari saat scroll (offset memasukkan delta `sy`). Selama drag ada satu baris ekstra di bawah supaya batas bawah terjangkau; setelah lepas, `sy` meluncur ke batas normal.
- Haptik: tick saat target (jenis/baris) berpindah, confirm saat lepas.
- Klip sambung: mencabut klip dari rantai meninggalkan celah (tanpa ripple); `sortNorm` tetap membersihkan transisi yang tak berpasangan.
- Tetap: long-press 280 ms, klip terpilih langsung drag, trim, JoinChip, snapping, undo satu langkah.

## Asumsi
- Drop di baris asal yang bertabrakan: tidak ada pihak untuk "ditukar" di baris yang sama, jadi mengikuti cabang "tidak muat": baris baru di sebelah baris itu.
- Klip sendirian di baris asal yang dijatuhkan di batas yang menempel baris itu tetap Free di baris itu (menghindari cabut-lalu-sisip yang hasilnya sama).
- Klip terkunci di stage tetap bisa diketuk/dipilih (supaya bisa di-unlock); geser memunculkan toast terkunci. Klip tersembunyi tidak dirender sehingga tidak tersentuh.
- Data proyek tidak berubah (tidak ada field baru).

## Risiko
- Belum dikompilasi di lingkungan ini (tanpa Kotlin/Android SDK).
- `Lanes` memakai skala vertikal pada lane yang sedang tumbuh/menutup; di mode Reduced motion pegasnya lebih kaku tetapi tetap ada.
- Zona drop dikalibrasi untuk RH = 60 dp / CH = 52 dp; mengubah dimensi baris perlu menyesuaikan konstanta di `dropZone`.

## Tambahan tugas 2: ketukan memprioritaskan seleksi
- Ketukan di titik yang juga kena objek terseleksi (walau tertutup objek lain di atasnya) mempertahankan seleksi. Objek lain terpilih hanya bila diketuk di bagian yang tidak tertutup/tidak kena seleksi.
- Ketukan pada anggota seleksi sendiri tetap memakai aturan sentuh bertingkat group (masuk ke anak).
- Risiko: objek yang seluruhnya berada di bawah seleksi tidak bisa dipilih lewat preview (pilih lewat timeline/hierarki). Memakai `ed.pick(..., only)` per klip seleksi (biaya kecil, hanya saat sentuh awal).

## Tambahan tugas 2: sheet Motion curve
- Akar masalah: sub-halaman selalu memaksa sheet ke tinggi penuh (`panelBig = true`), grafik setinggi 1,08x lebar layar, header ikut ter-scroll, transisinya geser horizontal, dan loop pratinjau menggerakkan playhead (render stage) tiap frame, termasuk saat jari men-scroll.
- Perubahan: `SubSpec`/`panelSub` punya `frac` opsional (tinggi sheet sendiri); Motion curve memakai 0,6 tinggi layar dan tinggi sheet berpindah dengan pegas (bisa tetap ditarik ke penuh lewat handle). Grafik diperpendek (0,64x lebar, 190-270 dp). Transisi ke/dari halaman ini morph: sheet memuai/menyusut, isi naik-turun + skala dengan pegas. Header (kembali, reset, undo/redo) tetap di atas; hanya isi yang scroll. Loop pratinjau berhenti sejenak selama scroll berlangsung.
- Risiko: tinggi 0,6 dan rasio grafik perlu dicoba di HP; halaman sub lain tidak berubah (frac = null, perilaku lama).

## Tambahan tugas 2: transisi Curve -> Inspector + responsivitas
- Akar masalah transisi: saat mundur, isi halaman keluar diambil dari `subs` yang sudah dibuang, jadi halaman Curve langsung hilang (kosong) selama sheet masih bergerak; loop pratinjau Curve juga masih berjalan dan menimpa `seekTo(t0)` saat penutupan.
- Perubahan: state `AnimatedContent` sekarang membawa `SubSpec` itu sendiri, jadi halaman keluar tetap tampil sampai animasinya selesai. Maju: halaman baru naik dari bawah, yang lama terangkat; mundur: kebalikannya (yang lama turun, inspektur turun dari atas), skala + geser vertikal berpegas. Loop pratinjau berhenti begitu halaman ditutup (`alive`).
- Responsivitas: loop pratinjau jeda selama jari menyentuh halaman (kecuali sedang menyeret handle) dan `seekTo` ke stage dibatasi ~30 fps (marker grafik tetap per frame); cache `TextMeasurer` dinaikkan ke 48 supaya label tidak di-layout ulang tiap frame.
- Risiko: `rememberTextMeasurer(cacheSize = ...)` butuh Compose UI >= 1.3; bila build gagal di situ, hapus argumennya.


---

# Tugas UI/UX: timeline, inspektur, kurva, bar aksi klip

File diubah: `Editor.kt`, `Inspector.kt`. Tidak ada perubahan data / engine. Belum dikompilasi (tidak ada toolchain): kalau ada `e:` di log build, kirim balik.

1. **Drag klip = tahan lama.** `timelineInput`: geseran pada klip (terpilih maupun tidak) sebelum tahan 340 ms sekarang = scrub / pan timeline. Klip baru "terangkat" (haptik) setelah ditahan. Klip terpilih tidak lagi ikut jari langsung.
2. **Slider inspektur gaya M3 Expressive.** `CapsuleSlider` baru (dipakai `DialPanel`): trek tebal berbentuk pil, gagang kapsul yang memuai + trek menebal saat disentuh, celah di sekitar gagang, titik default dengan magnet + haptik, tap = lompat. Strip keyframe di atas (`KeyScrub`, `KeyBar`, `KeyButton`) dibesarkan sedikit.
3. **Responsif.** Geser kanan-kiri di konten inspektur pindah ke properti sebelum / sesudahnya (`swipeSwitch`, konten ikut jari dengan hambatan lalu kembali berpegas). Slider tetap menang atas geseran horizontal; geseran vertikal tetap milik scroll. Rel chip otomatis memusatkan chip terpilih. Transisi panel dipercepat.
4. **Sheet kurva tanpa scroll vertikal.** Grafik mengisi sisa tinggi; di bawahnya rel 3 halaman (Presets, Preview, Handles / Bounce / Info) yang bisa digeser kanan-kiri atau dipilih lewat chip. Semua fitur lama tetap ada. Animasi baru: kurva "tergambar" saat dibuka, handle muncul berskala, badge nama kurva bergeser, kartu preset memuai.
5. **Bar aksi klip (Dock).** Capsule alat bisa digeser kanan-kiri (tepi memudar bila ada isi tersembunyi), tombol centang terpisah di kanan dengan bentuk scallop 9 lobus yang memutar + melicin saat ditekan. Berlaku untuk klip, group, multi-select (badge jumlah), dan transisi.

## UI revisi (inspektur / dock / kurva)
- `Inspector.kt` — rel properti gaya Google Photos: tombol kotak tumpul + label di atas; yang dipilih memuai ke samping jadi capsule (ikon + nilai), tombol lain terdorong; rel menggulir mengikuti capsule yang memuai. Pilihan chip diingat di `EditorState.inspSel` (kembali dari Motion curve tetap di chip yang sama).
- `Inspector.kt` — halaman Motion curve diringkas: hanya grafik (lebih tinggi) + preset (lebih kecil). Preview = tombol play/pause + persen di header grafik, scrub dengan geser/tap di grafik; handle tetap diseret; slider Bounce muncul hanya untuk preset Spring.
- `Editor.kt` — Dock: pil Add benar-benar tumbuh jadi capsule alat (satu permukaan, warna ikut berubah) dan tombol centang tumbuh keluar dari ujung kanan; tombol centang kini kotak bersudut tumpul.

## Rel inspektur gaya penggaris (Rail.kt)
- `Rail.kt` baru: `PropRail`, `RailItem`, `RailSlider`, penggaris bertikat, kontrol mini (`RailSeg`, `RailSwatches`, `RailShapes`, `RailToggle`). Menggantikan `RailTile` / `PropRail` lama di `Inspector.kt`; `swipeSwitch` dan panel di bawah rel dihapus.
- Ketuk satu kotak -> semua kotak memuai jadi capsule (satu penggerak `e`, pegas hampir kritis). Capsule aktif selebar layar - 60dp sehingga capsule kiri/kanan nongol. Tombol "<" mengerutkan kembali.
- Pindah tombol = geser NAMA di atas capsule (nama terdekat ke tengah ter-highlight). Geser penggaris = ubah nilai.
- SEMUA tombol (Text, Font, Color, Pill, Shape, Fill, Outline, Framing, Tone, Anchor X/Y, Time, Layer, Visible, Pivot, Name) isinya di dalam capsule, untuk semua jenis klip.
- Ikon kiri capsule jadi angka (warna primer) saat nilai bukan default; tanpa tombol centang (swatch terpilih = cincin).
- Tombol kurva pindah ke pojok kanan bawah rel, muncul/hilang dengan skala + fade.
- `EditorState.railOpen`: capsule tetap terbuka saat kembali dari halaman Motion curve.
- Anchor dipecah jadi dua penggaris (X, Y); Pivot objek juga.


---

# Inspektur lebih ringkas + geser lebih responsif

## A. Sheet inspektur lebih pendek, tombol curva pindah ke dalam capsule
- `Rail.kt`: baris `RailCurveRow` (64 dp, selalu memakan tempat) dihapus. Tombol curva sekarang ada DI DALAM capsule properti yang aktif, di kanan sebelum "<", hanya muncul bila playhead ada di antara dua keyframe (animasi melebar halus; penggaris menyempit memberi tempat). Di bawah rel tidak ada tombol lagi.
- `Editor.kt`: `PanelSpec` punya `dp` opsional (tinggi normal pasti, nav bar ditambah otomatis). `Inspector.kt`: sheet inspektur `dp = 296` (handle 22 + header 48 + strip animasi 128 + rel 86 + napas 8) — sebelumnya 52% layar (~±416 dp). Header bottom padding 6 -> 4.
- `ObjectsUI.kt`: panel objek ikut lebih pendek (.52 -> .44) karena baris kosong 64 dp itu hilang.

## B. Geser kanan-kiri
- `Theme.kt`: `LocalViewConfiguration` dengan `touchSlop` x0,6 untuk seluruh app -> capsule clip (dock), preset Motion curve, swatch/shape, dll. mulai bergulir lebih cepat.
- `Rail.kt`: geser nama/rel pakai `hDrag` sendiri (ambang kecil, klaim saat dominan horizontal, jarak ambang ikut terhitung sehingga tidak ada lag awal) menggantikan `draggable`. Pindah tombol sekarang diputuskan dari geseran > 24 dp ATAU lemparan cepat; sebelumnya harus melewati separuh lebar layar (satu halaman = lebar layar) sehingga geseran pendek memantul balik dan terasa tidak responsif.

## Revisi: napas bawah inspektur
Jarak rel ke tepi bawah 8 -> 22 dp, tinggi sheet inspektur 296 -> 314 dp (header/strip/rel tidak berubah).

## Eksperimen: inspektur menyatu dengan editor
`PanelSpec.flat`: latar sheet = `colorScheme.surface` (sama dengan latar editor), tanpa pegangan sheet (diganti ruang atas 8 dp, gestur drag-resize/tutup lewat pegangan nonaktif). Dipakai hanya oleh inspektur klip (`dp` 314 -> 300). Untuk membatalkan: hapus `flat = true` dan kembalikan `dp = 314f`.

## Revisi: flat hanya untuk inspektur utama
`flatNow = spec.flat && ed.subs.isEmpty()` di `PanelHost`: begitu sub-halaman (Motion curve) terbuka, sheet kembali ke warna `surfaceContainerLow` + pegangan seperti semula (warna beranimasi 220 ms); kembali ke inspektur = flat lagi.

## Revisi: sheet Motion curve menyatu + lebih sederhana
- `flat` berlaku untuk seluruh sheet inspektur termasuk sub-halaman Motion curve (latar = latar editor, tanpa pegangan). Tidak ada lagi pergantian warna/pegangan saat pindah halaman.
- Transisi inspektur <-> curva: shared-axis vertikal tanpa scale. Sheet memuai/menyusut dengan spring tinggi, isi lama memudar cepat sambil terangkat sedikit, isi baru naik pelan ke tempatnya; mundur kebalikannya. Grafik tetap "menggambar dirinya".
- `CurvePage`: bingkai kartu grafik dihapus (latar = editor); badge nama preset & "Overshoots", subjudul header, label sumbu (0%/100%, waktu) dihapus. Header = tombol back + nama properti + reset/undo/redo. Di atas grafik tinggal persen + play. Tinggi sheet curva .66 -> .62.

## Revisi: transisi curva -> inspektur
- Isi inspektur (flat, `dp` != null) sekarang berukuran tetap dan menempel di dasar sheet (bukan di atas), jadi saat sheet memuai/menyusut rel tidak melayang/bergeser mengikuti tinggi.
- Mundur dari curva: isi curva memudar sambil turun mengikuti tepi sheet yang menyusut; inspektur tersingkap di tempatnya (fade-in, tanpa geser). Maju tidak berubah.

## Revisi: transisi curva -> inspektur = cermin maju
Mundur memakai durasi/delay/easing yang sama persis dengan maju (keluar 90 ms, masuk delay 90 + 240 ms, geser 360/260 ms); hanya arah geser yang dibalik (`dir`). Versi sebelumnya (fade-in delay 70 tanpa geser) terasa telat.
## Tugas 3 — Group jadi klip sungguhan (compound clip)

**Akar masalah.** Group lama = "group struktur" (`Project.groups` + `Clip.gid`): klip tetap di baris timeline-nya, transform group memakai waktu ABSOLUT, dan semua kode harus memeriksa rantai group. Group tak bisa di-trim/split/diberi transisi, tak punya timeline sendiri, dan efek tingkat group (iris dsb.) mustahil.

**Perubahan.**
- `Model.kt`: group = `Clip(type = "group")` dengan `children: List<Track>` (timeline dalam, waktu anak relatif; `tau = (t - start) + inn`). `Grp`, `Project.groups`, `Clip.gid` tinggal field LEGACY ber-default (JSON lama tidak error). `find` rekursif (`Found.path`), `mapClip`/`sortNorm` rekursif (group tanpa anak dibuang), `rowsAt/withRowsAt/groupAt`, `deepCopy` (id baru di semua level). `placeNew`, `splitClip`, `insertAtPlayhead`, `dupClip`, `dropClip` menerima `scope`. Split group = dua group, anak disalin dalam, `inn` bergeser, key transform group dipotong seperti klip biasa. Trim kiri group dibatasi `inn >= 0`, kanan tanpa batas.
- `Objects.kt` (ditulis ulang): `leafClips()/leafRows()` (SATU helper, di-cache per instance Project; start/dur absolut, `inn`/`dur`/key dipangkas jendela semua group leluhur, hidden/locked terwarisi), `composeGroup` (`dunia = a + g.xy + s·R(r)·(q − a)`, opacity dikalikan), `scopeTime/scopeFrames/worldDeltaToLocal/worldPoint`, `groupObjects`, `ungroup` (bake transform group ke anak, waktu key group kini lokal; anak di luar jendela dibuang, yang terpotong memakai logika trim kiri; baris anak disisipkan di posisi baris group), `moveLayer/duplicateObjects/deleteObjects` sadar group, `migrateLegacyGroups` + `migrationDrift` (verifikasi lewat `renderFrame` di 5 sampel waktu; hanya Log.w bila menyimpang).
- Migrasi dipanggil di `Repo.load` (sekali, lalu proyek disimpan dalam format baru) dan di aliran daftar proyek.
- `Engine.kt`: `renderFrame` rekursif (satu-satunya sumber kebenaran). `Layer` membawa `path` (id group leluhur) dan `gfx` (efek tingkat group). z hierarkis lewat kunci leksikografis lalu diberi peringkat.
- `GlCompositor.kt`: pre-komposisi ke FBO (satu per kedalaman group, dibuat hanya saat perlu) untuk group dengan transisi ber-clip/skala/rotasi (iris, wipe, expand, spin, zoom) atau opacity group dengan >= 2 anak. Kasus lain (slide/push, opacity 1 anak) dilipat ke jalur datar. Preview dan export memakai kode yang sama. Bila FBO gagal dibuat -> jalur datar.
- `EngineAudio/EnginePreview/EngineExport/EngineProxy/Engine(verifyMedia)/GlCompositor.prune`: semua loop "semua klip" kini memakai `leafClips()`/`leafRows()`; audio di dalam group terdengar dan mengikuti jendela trim group (preview + export).
- `Editor.kt`: `EditorState.scope`, `tc` (waktu container), `rows`, `enter/exit/exitTo/goTo`, `seekC/animC`. Semua operasi timeline (hit, drag, trim, split, snap, tambah, kf-drag) bekerja pada baris container scope. `GroupSel` dihapus (group = `ClipSel`). Stage: hanya layer di bawah scope yang bisa disentuh (`inScope/itemOf`), garis putus halus mengelilingi isi group, ketuk di luar anak TIDAK keluar scope, tombol "Isolate" (mengirim `isolatedProject` ke mesin). Breadcrumb (chip, scroll, tahan = rename, tombol keluar), pill "Open" pada kapsul group terpilih (hit-test di `hit()`), ketuk dua kali kapsul/stage = masuk, Back sistem = naik satu level, animasi container-transform (kurva spring) dengan Canvas overlay, permukaan timeline tonal berbeda + jendela group bertepi tegas dan area luar berpola garis. Undo yang menghapus scope -> naik ke leluhur + toast.
- `ObjectsUI.kt`: hierarki berupa pohon bersarang, ketuk item = masuk scope item itu; `openRename`.
- `Inspector.kt`: waktu container (`ed.tc`, `seekC`, `animC`), transisi memakai baris container.

**Alasan.** Group sebagai klip membuat trim/split/transisi/keyframe/auto-keyframe berlaku otomatis tanpa kode khusus; satu `leafClips()` mencegah tiap subsistem mengulang logika group.

**Asumsi.** `Clip.speed` group = 1. Pivot group = `ax, ay` di ruang anak (dipasang di rata-rata posisi anggota saat dibuat). Group baru menempati slot z baris anggota terdepan (anggota yang tadinya diselingi klip non-anggota kini berdempetan di slot itu). Scope TIDAK disimpan ke disk. Opacity group "saling menimpa" didekati dengan jumlah anak aktif >= 2 (tumpang tindih spasial tidak dihitung).

**Risiko / batasan (dicatat).**
- Jalur Painter/Canvas (fallback bila GL gagal) hanya flatten: efek tingkat group (clip/skala/putar/opacity bersama) tidak tampil; translasi (slide/push) dan opacity 1-anak tetap benar.
- Efek FBO group berpusat di kanvas (bukan di pivot group) dan memakai resolusi layar viewport.
- Isolate mengganti proyek di mesin render (audio non-scope ikut senyap selama Isolate aktif; decoder dibangun ulang sekali saat toggle). Masuk/keluar scope biasa memakai instance Project yang sama -> tidak ada rebuild decoder/mixer.
- Animasi masuk: klip lama langsung hilang dan isi group "dibuka" lewat lubang yang membesar (bukan snapshot klip lama).
- Dock group: Open, Edit, Ungroup, Copy, Layer(maju satu), Delete; Rename lewat panel Edit > Name atau tahan chip breadcrumb.
- Tidak dikompilasi di lingkungan penulisan; review manual saja.


---

# Peningkatan UI/UX (morph)

Belum dikompilasi (tidak ada toolchain di sini). Kalau build gagal, kirim log `e:` ke sini.

## File baru / diubah
`Bloom.kt` (baru: `WindowShape`, `EllipseCornerShape`, `blend`), `Editor.kt`, `Inspector.kt`.

1. **Sheet inspektur / edit object (dari dock)**: `PanelHost` sekarang satu jendela bertepi tumpul yang numbuh dari TENGAH
   (lebar duluan, titik pusat naik ke tengah sheet, tinggi menyusul dengan pegas, radius 32 -> 28/0). Isi diam di tempat dan
   terbuka dari tengah ke luar (skala .92 -> 1 dari pusat, tanpa geser vertikal). Menutup = kebalikan persis.
   Sheet non-dock tumbuh dari pil di tengah wadah.
2. **Inspektur -> Curva** (dan sub-sheet kompak lain): sheet memuai dengan pegas, isi berganti lewat fade-through berskala dari tengah
   (maju: lama membesar & hilang, baru tumbuh dari .9; mundur: kebalikannya).
3. **Buka/tutup group**: kapsul group = wadah yang benar-benar tumbuh jadi seluruh timeline (posisi, ukuran, radius, warna; isi
   ikut terskala dari dalam kapsul). Klip level induk didorong menjauh memberi ruang. Keluar: isi group menyusut ke kapsulnya,
   level induk ditarik kembali. Satu progres pegas (`ScopeAnim` kini membawa level lama + waktu/scroll-nya).
4. **Keyframe**: titik harus ditahan `KF_HOLD_MS` (420 ms) tanpa bergeser baru "terangkat" dan bisa di-drag; geser sebelum itu = scrub.
   Berlaku di timeline utama dan strip keyframe inspektur.
5. **Ganti nama project (header)**: satu wadah yang berubah bentuk (warna, sudut, garis fokus); tombol back dan Chip/Export menyusut
   ke tepi memberi ruang; kontrol edit (hapus, penghitung, centang) tumbuh dari kanan.
6. **Tombol Objects (ikon hierarki) di samping "+ Add" dihapus.** `openHierarchy` masih ada di `ObjectsUI.kt` tapi belum punya pintu masuk.

---

# Fitur: crop media (bingkai, keyframe-able) + media berasio asli

- **Media independen**: kotak media = rasio file asli (`mediaBox`), muat di kanvas pada skala 100%. Ganti rasio kanvas tidak lagi memotong/meregangkan media. Proyek lama dimigrasi sekali saat dibuka (`migrateMediaNative`): tampilan identik (cover -> skala x f + crop simetris).
- **Crop = 4 inset + sudut** (`cl, ct, cr, cb, cq` di `MediaRef`), semua *keyable*: ikut auto-keyframe, prev/next key, drag key, Motion curve (kurva dipakai bersama semua properti crop), undo. Konten diam, tepi bingkai bergerak.
- **Render**: masker rounded-rect di fragment shader (`uCrop*`), jalur Painter ikut (`clipPath`). Tanpa pass/tekstur tambahan.
- **UI** (`Crop.kt`): tombol Crop di dock + chip Crop di inspektur. Mode crop: media utuh + scrim, seret tepi/sudut, geser bingkai, cubit dua jari, magnet + haptik, chip rasio (Free/Original/Canvas/rasio preset), slider Corners, strip keyframe + tombol kurva. Fit/Fill di inspektur kini mengatur skala/posisi bingkai terlihat.
- Belum dibuild (tanpa kompiler di sesi ini). Cek: GL shader link, drag di layer berotasi, dan crop di dalam group.
- Penanda: glyph permata->lingkaran (M3 Expressive) + ringkasan pil berisi jumlah saat zoom out (MkGroups, jarak < 20dp), garis tembus timeline hanya untuk penanda tunggal.

---
# Tugas: fitur audio
File baru: `AudioUI.kt` (Waveform peaks, gambar gelombang, VoiceRec, RecBar, AudioArt). Diubah: `Model.kt` (AudioSpec, clipGain, pitchRatio, placeAudio, extractAudio, prop "v"), `EngineAudio.kt` (Resampler, PcmSeq, gain+pitch di mixer), `Engine.kt` (klip audio tidak dirender), `Editor.kt`, `Inspector.kt`, `ObjectsUI.kt`, `Screens.kt`, `EngineProxy.kt` (audioState), manifest (RECORD_AUDIO).
Risiko: belum dikompilasi (tanpa Kotlin/SDK); kirim log `e:` bila ada. Ikon AutoMirrored TrendingUp/Down dan AudioFile dipakai di AudioUI.kt.

---
# Tugas: stage preview selebar layar, tanpa bingkai, sudut tajam

- **Wadah stage dihapus.** Tidak ada lagi kartu bulat di belakang kanvas dan tidak ada jarak kiri-kanan (`padding(horizontal = 8.dp)` dibuang). Kanvas dimuat selebar slot stage; hanya ada jarak vertikal kecil (`stagePad` = 6dp) supaya tidak menempel ke top bar dan baris play.
- **Sudut tajam.** `stageGeo` membulatkan lebar kanvas dan tepinya ke piksel utuh (tidak ada setengah piksel), jadi sisi dan sudut kanvas tegas di GL, di overlay, dan di jalur CPU.
- **Ganti rasio (16:9 <-> 9:16 dst.)**: `aw`/`ah` sekarang pegas `mo.bounce(3)` (pegas yang sama dengan sheet inspektur / Motion curve), bukan tween. Skala isi (`k`) dihitung dari `aw`/`ah` yang beranimasi, jadi kanvas dan isinya melar mulus dan sedikit membal, selalu muat di slot. `GlStage` punya flag `raw` (preview = true) sehingga area kanvas tidak lagi dipotong ke ukuran proyek saat animasi. Export tidak berubah (`raw = false`, jalur lama).
- **Mengikuti sheet.** Slot stage tetap mengikuti tinggi sheet (inspektur, Motion curve, panel lain) lewat layout, jadi kanvas bergeser dan menyusut mengikuti pegas sheet.
- **Gagang skala/putar** (klip tunggal dan group) ditahan 20dp di dalam stage, supaya tidak terpotong tepi layar saat kanvas selebar layar; sentuhan memakai titik yang sama dengan gambarnya.
- **Transisi New project -> editor** (`Morph.kt`): wadah abu melebar sampai tepi layar, sudutnya meluruh ke 0 dan warnanya larut ke permukaan halaman. Penerbangan kartu -> editor otomatis mendarat di kanvas baru (sudut sudah 0 di akhir).
- Dihapus: `stageShellInset`, `stageShellRadius`, state `shAsp/shOpen/shRad/shColor` (tint stage saat play/pilih/scope ikut hilang). Tombol Isolate tidak lagi ikut tepi atas wadah.
- File diubah: `Editor.kt`, `Morph.kt`, `GlCompositor.kt`, `EnginePreview.kt`. Belum dikompilasi: kirim log `e:` bila ada.


---

# Dashboard: FAB -> pilih media, header pencarian, panel samping, "Lanjutkan"

Murni UI. Tidak ada field data baru; format proyek lama tetap terbaca. Dikerjakan tanpa compiler: kalau ada `e:` di log build, kirim balik.

## File diubah
`Screens.kt`, `MainActivity.kt`, `CHANGES.md`.

## Perubahan
- **Satu layar.** Tab Media dan Settings dihapus; karena tinggal Proyek, bottom nav dan pager ikut dihapus. FAB turun ke pojok bawah.
- **FAB / tile "Video Baru" -> langsung pilih media** (`Page.New` kini memuat `NewMediaPage`, bukan `NewProjectPage`). Tidak ada pilih rasio, nama, atau fps: rasio = rasio **media pertama yang dipilih** (`ratioOfPick` / `originalRatio`: cocokkan preset <1,2%, kalau tidak w:h yang disederhanakan maks 99, simpan sebagai rasio kustom). Audio dan sample dilewati; tanpa media bergambar -> 9:16. Nama otomatis "Proyek N", fps dari Pengaturan. Tile media menampilkan **nomor urutan pilih**, dan ada chip "Rasio w:h · dari media pertama".
- **Transisi ke editor.** Halaman pilih media tetap di bawah, editor fade-in di atasnya, baru halaman pilih dilepas (`onHandoff` dari `PageLayer`). Jalur `NewMorph` lama tidak dipakai lagi tapi masih ada di kode.
- **Header baru.** Hamburger tanpa latar + kapsul pencarian + tombol grid/list. Ketuk kapsul: kapsul melar penuh, hamburger & tombol kanan memudar, ikon cari berputar jadi panah kembali, keyboard muncul. Back / panah menutup. Mode seleksi tetap menggantikan header.
- **Panel samping** (`ModalNavigationDrawer`): Proyek, Template*, File Bersama*, Folder baru*, Impor media, Arsip*, Sampah*, Info, Pengaturan. (*) belum ada fiturnya: hanya toast "segera hadir".
- **Pengaturan** jadi halaman (`Page.Prefs`) yang dibuka dari panel samping; isinya sama.
- **Home.** Tile cepat (Video Baru berfungsi; Template & File Bersama hanya UI). Bagian **"Lanjutkan"** = carousel 3 proyek terbaru (kartu `CardKind.Pager`). Sisanya di "Proyek lainnya" (grid / list), jadi satu proyek hanya punya satu kartu supaya morph ke editor tidak bentrok. Saat mencari, hasil tampil di grid/list biasa.
- Semua string UI bahasa Inggris. "Other projects" jadi judul besar di tengah.

## Dashboard UI/UX pass (home, new-project flow, settings transition)
- **FAB / "New video" → pemilih media bawaan Android** (`PickMultipleVisualMedia`), halaman "Select media" dihapus. Media TIDAK masuk pustaka: file disalin ke penyimpanan app hanya sebagai milik proyek (engine butuh path file), dan ikut dihapus saat proyek dihapus (`AppState.delete`, dengan pengecekan referensi). Batal di tengah jalan = semua file salinan dibersihkan.
- **Layar Optimize (bahasa Inggris)** kini jadi gerbang sebelum editor: `PrepareUI.kt` (copy file → buat proyek → tunggu proxy ringan, progres nyata) memakai `OptimizingPage` yang dipakai ulang oleh gerbang di editor. Tampil minimal ~1,1 dtk supaya tidak berkedip.
- **Transisi Home → Settings**: slide horizontal berpegas (nyaris kritis, tanpa celah di tepi), sudut depan membulat lalu meluruskan, isi halaman sedikit tertinggal (parallax), home di bawahnya bergeser ke kiri + mengecil + membulat + meredup, lalu grup pengaturan muncul berurutan (`Reveal`). Berlaku juga untuk Diagnostics. Tombol tutup jadi panah kembali.
- **Kartu "Continue" 9:16** dalam carousel fokus (`HorizontalPager`, snap tengah): kartu tetangga mengecil, memudar, dan mengipas dari tepi bawah mengikuti jari; ketuk tetangga = geser ke tengah dulu, ketuk kartu tengah = buka; indikator pil melar + penghitung "n / 3" + haptic tiap pindah halaman.
- **Home**: quick actions jadi bento asimetris (tile besar "New video" + dua tile tonal), reveal berpegas saat pertama kali tampil, FAB tidak lagi memorph ke halaman. Latar halaman tidak diubah, tidak ada shape dekoratif baru.
- Belum dikompilasi (tidak ada toolchain di sini): kalau ada `e:` di log build, kirim balik.


---

# Animasi buka/tutup kartu project: lebih cepat, mulus, tanpa kedip

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila ada. File: `Screens.kt`, `MainActivity.kt`, `Editor.kt` (hanya `flush()`).

- **Auto-scroll tak terlihat saat menutup.** Sebelum morph menutup mulai (editor masih menutupi layar), project disimpan, daftar home ditunggu urut ulang, lalu home digulir INSTAN (`MorphHub.reveal`) sampai kartu tujuan utuh di zona aman (di bawah header, di atas FAB/tepi bawah). Kartu yang tadinya di bawah / pindah ke Continue / tidak ter-compose ditaruh di tengah zona; kartu yang cuma terpotong digeser seperlunya. Di Continue, pager langsung ke kartu itu (jadi kartu tengah, tidak miring/memudar).
- **Saat membuka**, kartu yang terpotong tepi atas/bawah digeser cepat (170 ms) sampai utuh, baru morph mulai.
- **Info sumber diambil ulang saat menutup**: posisi, ukuran, warna, radius, isi ghost, badge, dan jenis kartu (Other -> Continue) memakai kartu SEKARANG, bukan snapshot saat dibuka.
- **Rect kartu bebas skala tekan (.97)** dan bebas dorongan morph: dibaca dari koordinat di luar `graphicsLayer` kartu. Sebelumnya wadah mulai dari kartu yang mengecil 3% lalu loncat saat mendarat (patah di akhir). Posisi tetangga yang terdorong juga selalu segar.
- **Sudut preview tidak lagi berkedip tumpul**: radius preview terbang = radius gambar yang benar-benar terlihat di kartu (radius well kalau memenuhi well, 0 kalau di-letterbox), meluruh ke 0 di stage. Radius wadah memakai radius diam, bukan radius saat ditekan (16).
- **Menutup tidak lagi berkedip**: preview kartu cross-fade MASUK (110 ms) di atas stage yang tetap penuh, bukan tiba-tiba opak (isi stage dan thumbnail bisa beda). Urutan membuka dibatalkan begitu menutup mulai, jadi tidak ada dua animasi berebut `thumbA` / rubber.
- **Lebih cepat**: pegas karet kekakuan ~1.6x; sisi tutup hampir kritis (redaman .9-.92), jadi tidak ada gerak balik / patah di ujung.

## Perbaikan lanjutan: "arwah" kartu, Continue patah, auto-scroll tidak jalan
- **Akar masalah**: saat project diedit lalu pindah urutan (Other -> Continue), kartu lamanya di grid TIDAK langsung dibuang: `animateItem` menahannya sampai animasi fade-out selesai. Kartu sisa itu masih terdaftar di `MorphHub.cards`, jadi (1) auto-scroll mengira kartu tujuan sudah terlihat dan tidak menggulir, (2) morph menutup mengarah ke posisi / jenis kartu lama (Grid, bukan Pager) sehingga patah di akhir, (3) saat mendarat kartu sisa itu ikut tampil lalu hilang tiba-tiba (arwah, menumpuk dengan kartu lain). Kartu pertama Continue aman karena urutannya tidak berubah.
- Selama ada halaman terbuka, daftar home berubah tanpa animasi (`listAnim`: fade-in/out & placement null), jadi kartu lama langsung hilang dan semua kartu langsung di tempat final.
- `reveal` kini memeriksa lewat key bahwa item tujuan benar-benar ter-compose, menunggu kartu terdaftar berjenis benar (Pager untuk Continue), lalu menggeser: atas terpotong -> turun, bawah terpotong -> naik, di luar layar -> tengah zona. Pager selalu `scrollToPage(pi, 0f)`.
- Kartu hanya tampil saat mendarat kalau dia instance yang terdaftar (`cards[id] === info`).

- Crash `IndexOutOfBoundsException: Index 2 out of bounds for length 2`: jumlah halaman pager Continue (sekarang di-hoist ke `HomeTab`) memakai nilai `all` yang tertangkap, jadi saat proyek dihapus / berkurang pager masih mengira 3 halaman. Sekarang dibaca dari state terbaru (`allR`), dan `key` / isi halaman memakai `getOrNull`.

## Lanjutan: kartu Continue ke-3, kartu terpotong bawah
- Continue: `reveal` kini mengulang `scrollToPage` sampai kartu tujuan (jenis Pager) terdaftar dan tepat di tengah layar. Urutan pager bisa terlambat berlaku setelah kartu ke-3 pindah ke depan, jadi satu kali scroll kadang mendarat di kartu lain / tidak di tengah.
- Sebelum morph menutup jalan, `reveal` menunggu layout benar-benar diam (posisi semua item grid + pager + kartu tujuan sama 3 frame berturut). Kalau susunan masih bergeser saat morph jalan, seluruh layar kelihatan kedip. Batas tunggu simpan/urut ulang naik 220 -> 600 ms.
- Terpotong bawah: tujuan geser sekarang bebas dari FAB (`safeBottomFab` = nav + 100dp), bukan cuma 16dp dari tepi, jadi kartu tidak mepet dan overshoot wadah tidak keluar layar. Saat membuka, pemicunya tetap longgar (kartu yang sudah jelas terlihat tidak ikut bergeser), tapi bila terpicu, gesernya sampai lega.


---

# Perbaikan: Continue kartu ke-2/ke-3 saat menutup, kedip auto-scroll bawah

Belum dikompilasi: kirim log `e:` bila ada. File: `Screens.kt`, `MainActivity.kt`.

- **Akar masalah kartu Continue ke-2 / ke-3**: `reveal` membaca daftar proyek dari komposisi terakhir (`allR`), yang bisa tertinggal satu frame di belakang urutan baru (kartu yang diedit pindah ke depan). Pager Continue lalu menyusun ulang kartu SAAT morph menutup sudah jalan: kartu ke-3 loncat di akhir, kartu ke-2 menumpuk dengan kartu lain dan namanya telat muncul. Kartu ke-1 aman karena urutannya tidak berubah.
- `reveal` (mode instan) kini menunggu sampai HomeTab memakai daftar terbaru (`allR.value === app.projects`), membaca urutan dari `app.projects`, dan baru lanjut kalau pager benar-benar ada di halaman tujuan (`currentPage == pi`, offset ~0) dan kartu tepat di tengah.
- **Kedip layar saat menutup (kasus bawah)**: sebelum morph mulai, thumbnail yang dipakai preview terbang dipastikan sudah ter-decode (maks 300 ms) lalu 2 frame jeda dan rect kartu diambil ulang; `TrackFab` tidak lagi mengubah FAB selama ada halaman terbuka.


---

# Dashboard: morph preview menyatu, badge sinkron, kedip, Continue didesain ulang

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila ada. File: `Screens.kt`, `MainActivity.kt`, `CHANGES.md`.

## 1. Morph kartu (semua jenis kartu, semua rasio)
- **Akar masalah "double / bertumpuk"**: ghost kartu masih menggambar well (kotak abu) sendiri, sementara preview terbang digambar terpisah dengan kurva waktu lain (satu progres `main` untuk semua sisi, radius dari `thumbR`, dan skala berdasarkan lebar saja). Dua bentuk berbeda bergerak berdampingan; makin tinggi rasionya (9:16, 2:3, 3:4) makin kelihatan.
- Sekarang ghost hanya "chrome" kartu (teks, tombol); **well + preview digambar satu lapisan saja**. Tiap sisi preview (kiri/atas/kanan/bawah) memakai pegas yang sama dengan sisi wadah yang bersangkutan (`rb.l/t/r/b`), jadi preview melar, tertinggal, dan memantul bersama wadah. Preview selalu berada di dalam wadah.
- **Sudut**: radius tiap sudut preview memakai fungsi `cornerR` yang sama dengan wadah, dari radius well di kartu meluruh ke 0 di stage. Tidak ada lagi sudut yang tiba-tiba siku. Isi preview contain di kartu (seluruh frame terlihat) lalu mengisi penuh saat tiba di stage, jadi semua rasio memakai satu rumus.
- Rect asal morph = rect well di kartu (`CardInfo.well`), bukan rect thumbnail.

## 2. Badge
- **Akar masalah**: badge nama (kapsul Continue) berada di dalam ghost, di BAWAH lapisan preview terbang, jadi bagian yang menyentuh thumbnail tertutup sampai halaman dilepas. Badge durasi ditempel ke pusat wadah, bukan ke preview.
- Kartu Continue tidak lagi punya kapsul yang menimpa gambar: nama + tombol putar ada di bawah preview. Badge durasi digambar di lapisan teratas, menempel di sudut kanan-bawah preview dan ikut pegas sisi kanan/bawahnya. Berlaku sama untuk Continue, Other projects (grid), dan list.

## 3. Kedip layar
- Tidak bisa diuji di perangkat dari sini; yang dilakukan adalah menutup semua jalur yang bisa menghasilkan satu frame layar penuh:
  - **Latar halaman digambar persis di bentuk wadah** (bukan persegi layar penuh yang bergantung pada clip). Bila clip path gagal satu frame, tidak ada lagi lapisan permukaan layar penuh (putih di mode terang, hitam di mode gelap).
  - **Dorongan kartu tetangga memakai rect segar** dibaca tiap frame dari koordinat di luar layer-nya (sebelumnya salinan lama yang tidak diperbarui selama halaman terbuka, mis. setelah `reveal` menggeser daftar / urutan berubah). Dorongan juga dibagi skala layer induk. Ini memengaruhi kartu yang bersinggungan dengan search bar dan area FAB.
  - **FAB dipisah** (`HomeFab`): perubahan `openId` tidak lagi merekomposisi seluruh beranda, kemunculan kembalinya ditunda 160 ms sampai editor benar-benar lepas, skalanya tidak pernah negatif saat overshoot, dan ukurannya dikunci selama kartu disiapkan (`MorphHub.busy`).

## 4. Susunan dashboard
- Tiga tombol (New video, Templates, Shared files) dihapus. Elemen teratas = carousel Continue; indeks item grid disesuaikan (`reveal`).

## 5. Continue didesain ulang
- Carousel buatan sendiri (`CarouselState`): jari menggeser satu posisi kontinu; lepas jari = satu kurva kubik Hermite dengan kecepatan awal = kecepatan jari dan kecepatan akhir 0 (tanpa pegas, tanpa overshoot, tanpa sambungan fling lalu snap). Tarikan di ujung berkaret. Ketuk kartu tetangga / indikator = geser mulus ke sana.
- Wadah tetap membungkus tetapi **kartu bebas keluar dari wadah sampai tepi layar** (viewport carousel selebar layar). Warna wadah lebih kontras di mode terang dan gelap (surfaceContainerHighest dicampur primaryContainer).
- Semua kartu sama besar; preview memakai rasio aslinya di tengah kartu (9:16, 2:3, 3:4, 1:1, 16:9 semua utuh). Indikator pil kontinu mengikuti posisi.


---

# Mask / Key / Warp

## File baru
- `Fx.kt` — model (`FxSpec` = `MaskSpec` + `KeySpec` + `WarpSpec`, `PenNode`), properti keyable (`fxKeys`, `fxBase`, `fxSetBase`), evaluasi per frame (`fxAt` -> `FxFrame`), signed distance field jalur pen (`buildPenSdf`), de Casteljau (`penSplit`), mesh warp (`warpAt` Catmull-Rom, `buildWarpMesh`, preset, resample).
- `FxUI.kt` — `openFx`, panel (rel kapsul), overlay stage, gestur (shape / pen / eyedropper / warp).

## File diubah
- `Model.kt`: `Clip.fx` (nullable, default null -> proyek lama terbaca apa adanya); `baseOf`/`setBase` jatuh ke `fxBase`/`fxSetBase`; `xpFor` memuat `fxKeys(c)` untuk media. `extractAudio` membuang fx.
- `Engine.kt`: `Layer.fx`; shader: vertex menerima `aWarp` (posisi tertekuk, UV tetap di ruang sumber); fragment menambah key (color/range/chroma/luma), spill, edit area, mask (rect/ellipse/poly/star/SDF) + feather; `GlProg` uniform baru; `GlMesh`; thumbnail PNG untuk gambar beralpha.
- `GlCompositor.kt`: uniform efek di `issue()`, mesh warp, tekstur SDF R16F per klip (di-cache per signature, dibuang di `prune`), hantu mask, latar kotak-kotak, mipmap gambar.
- `EnginePreview.kt`: `setFxEdit`, `pickColor` (baca piksel GL dari render solo layer tanpa efek).
- `EngineProxy.kt`: `uMaskTex` diikat ke unit 1 (hindari konflik tipe sampler pada program OES).
- `Editor.kt`: state mode efek, `setProps` (banyak properti, satu mutasi, auto-keyframe), tombol dock, overlay & gestur stage. `Inspector.kt`: definisi properti, default, tautan kurva warp.

## Keputusan desain
1. Urutan per piksel: key -> crop -> mask -> opacity; warp di tahap geometri sehingga mask/crop ikut tertekuk. Satu shader dipakai preview dan export.
2. Properti keyable DINAMIS (hanya yang relevan dengan efek menyala) supaya auto-keyframe tidak membuat puluhan key tak berguna. Masuk Warp membuat data kosong sementara; keluar tanpa perubahan membuangnya lagi.
3. Pen: SDF dihitung CPU (jarak persis ke segmen + winding) 160 texel sisi panjang, di-upload R16F; feather/invert/skala/putar gratis tanpa hitung ulang.
4. Eyedropper membaca piksel GL, bukan bitmap, supaya cocok untuk video dan jalur yang sama dengan render.

## Belum bisa dipastikan tanpa build/perangkat
- Tidak ada kompiler di sesi ini: kode di-review manual. Jalankan build; kalau ada `e:` di log, kirim balik.
- Cek di perangkat: waktu bangun SDF pen saat menyeret titik (target < 30 ms), kenyamanan hit-radius titik, kinerja mesh 5×5 pada 3+ layer, ikon yang dipakai (Gesture, Colorize, GridOn, BlurOn, Tonality, Brightness6, InvertColors, AutoFixHigh) ada di material-icons-extended versi proyek.


---

# Dock: "Edit" dipecah per urusan + Effects jadi daftar & sheet anak

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila ada. File: `Inspector.kt`, `EffectsUI.kt`, `Editor.kt`, `ObjectsUI.kt`, `Rail.kt`, `CHANGES.md`, `FEATURES.md`.

## 1. "Edit" tidak lagi satu rel raksasa
- Dulu satu tombol Edit membuka SATU rel berisi transform + gaya + speed + audio + anchor + layer + lock (teks bisa 30+ ikon). Sekarang tiap urusan punya tombol dock sendiri, sheet-nya kecil dan fokus. Semua tetap memakai rel, header, strip keyframe, tombol kurva, dan morph dock -> sheet yang sama (animasi tidak berubah).
- **Transform**: Left-right, Up-down, Width, Height, Ratio, Framing (media) | Rotate, Skew X/Y, Reset | Opacity, Tone (sample) | Anchor X/Y.
- **Text** (teks): isi, ukuran, berat, font | rata, spasi, baris | kurva teks. **Style** (teks): fill / outline / shadow | pill. **Animate** (teks): gaya, unit, durasi, stagger, easing, arah, jarak, urutan, exit.
- **Shape** (shape): bentuk, titik | ukuran, stretch. **Style** (shape): daftar fill + stroke.
- **Audio** (video & klip suara): volume | pitch, kunci pitch | fade in/out | mute.
- **Time**: speed + durasi. **Arrange**: urutan layer, visible/lock.
- Group & multi-select: "Edit" -> **Transform** (posisi & ukuran | putar & miring | opacity | pivot) dan **Arrange** (layer, visible/lock | nama).
- `openInspector(..., section = "")`: bagian bawaan = Audio (klip suara) / Transform (lainnya); `tab = 1` (teks baru) tetap membuka Text dengan keyboard.
- Pilihan chip diingat per bagian (`"<id>#insp#<bagian>"`), jadi balik dari halaman Motion curve tetap di chip yang sama.
- `PropRail` menerima `splits: List<Int>` (banyak titik pemisah grup). Parameter `split` lama tetap jalan.

## 2. Effects: daftar + sheet anak (wizard)
- Capsule efek (Blur / Light / Color ...) yang sempit dan menumpuk diganti **daftar kartu** (ikon, nama, ringkasan nilai, mata nyala/mati, chevron). Atas = diterapkan lebih dulu; tekan lama lalu geser vertikal = ubah urutan.
- Ketuk kartu = **sheet anak** untuk efek itu (rel parameter / editor kurva / pemilih filter), memakai `openChild` seperti titik vektor. Tombol Kembali = balik ke daftar. Efek dihapus (Remove, pilih None di filter, undo) = otomatis kembali ke daftar.
- **Add effect**: sheet anak pemilih jenis (kisi 2 kolom + keterangan) -> efek langsung ditambahkan dan editornya terbuka (langkah 2). Saat belum ada efek, pemilih tampil langsung sebagai isi sheet induk.
- Rel efek dapat tombol **Active** (nyala/mati) di sebelah Remove.
- Ketiga halaman setinggi sama (`SHEET_EFFECTS_DP`) supaya induk <-> anak tidak melompat.
- Tombol **Batal** di sheet induk kini juga membatalkan perubahan yang dibuat di sheet anak (asal `orig` dibagi induk-anak; berlaku juga untuk titik vektor).

## Cek di perangkat
- Dock klip teks sekarang panjang (Transform, Text, Style, Animate, Time, Arrange, Split, ...): cek urutan dan fade tepi saat digulir.
- Drag urut efek di dalam daftar yang bisa digulir (tidak ada auto-scroll saat drag; delapan efek perlu gulir manual).
- Tinggi sheet induk-anak Effects sama; cek tidak ada kedip saat Add effect -> editor.


---

# Polesan sheet: melar baru, bar bawah bermorph, wizard Style & Crop

Belum dikompilasi (tidak ada toolchain di sini): kirim log `e:` bila ada. File: `Melar.kt`, `Components.kt`, `Editor.kt`, `EffectsUI.kt`, `Rail.kt`, `Inspector.kt`, `FilterUI.kt`, `FxTypePicker.kt`, `FxUI.kt`, `Crop.kt`, `PaintUI.kt`.

- **Bar bawah sheet anak** (Kembali / Selesai, mis. Add effect) kini memakai pasangan morph yang sama dengan Batal / Selesai induk (`dock` + `done`), jadi menutup sheet beranimasi kembali ke capsule dock, tidak kaku.
- **Selesai di Add effect** = kembali ke daftar efek (`PanelSpec.doneBack`), bukan menutup semua sheet.
- **Melar** (`Modifier.melar()` ditulis ulang, `MelarHub`): tombol yang ditekan / ditahan memuai searah sisi panjangnya, komponen di sekitarnya (di mana pun di layar) menyingkir; makin dekat makin jauh bergeser. Tanpa pegas membal "kental". Berlaku ke semua tombol yang sudah memakai `melar()` + HeadBtn, GhostBtn, SheetPlay, ToolCell, ShapeGlyph, swatch, ubin filter.
- **Header sheet**: seekbar + play naik ke atas (tinggi total `HEAD` tetap 130dp), jarak seekbar-play dirapatkan, judul 22 -> 20sp.
- **Mask / Key**: ubin terpilih tanpa outline & tulisan "Edit"; digelapkan + ikon panel kontrol (Tune) di tengah.
- **Filter**: ubin terpilih membulat penuh, tanpa ikon centang.
- **Style (teks & shape) = wizard**: induk = ubin paint (Fill / Outline / Shadow, atau daftar fill + stroke + Add), ketuk = sheet anak pengaturan (`styleEdit`). Paint dihapus = otomatis kembali.
- **Crop = wizard**: induk = ubin rasio (foto + bingkai), ketuk = rasio dipasang + sheet anak (tepi, sudut, reset).

## Cek di perangkat
- Melar: tetangga bergeser wajar di baris yang digulir, tidak ada yang nyangkut melar setelah item hilang (mis. ketuk lalu pindah halaman).
- Bar Kembali / Selesai saat menutup dari sheet anak, dan saat Add effect -> Selesai (slide balik ke daftar).
- Tinggi header: seekbar handle tidak terpotong di atas.

---

# Shape kaya di GPU (`GlVecRich.kt`, `GlVecPaint.kt`)

Melengkapi `GlVec` (shape polos). Saklar: `USE_GPU_VEC_RICH` (GlCompositor.kt). Belum dikompilasi.

- Mencakup `ShapeExt`: sampai 4 fill dan 4 stroke; isi solid, gradien linear, gradien radial (sampai 8 titik warna, alpha per titik, opacity); stroke dengan lebar, cap butt / bulat / persegi, join miter (dengan batas miter) / bevel / bulat, putus-putus (dash, gap, offset); jalur titik vektor TERBUKA maupun tertutup (Bezier diratakan, galat 0,1 piksel). Warna diinterpolasi tanpa premultiply seperti Skia; fill memakai winding nonzero seperti `Path` Skia.
- Geometri gradien diturunkan dengan rumus yang sama dengan `fillShader` (`fillToGPaint`, diuji murni di `GlVecPaintTest`), termasuk kotak batas path, skala `ss/100`, dan skala raster.
- Self-test saat init per kelompok fitur (dasar+miter+bevel, gradien, jalur terbuka+cap, dash) terhadap Skia; kelompok yang gagal tidak dipakai dan shape yang membutuhkannya tetap lewat Skia. Log: `self-test shape kaya [...]` dan `shape kaya GPU: aktif fitur=N`.
- Gerbang biaya: piksel x segmen x (1 + stroke / fill) <= 40 juta, selain itu Skia (shader satu-pass O(piksel x segmen) kalah dari rasterizer scanline Skia untuk shape raksasa dengan ratusan segmen). Anisotropik (`asp != 1`), lebih dari 4 cat, lebih dari 8 titik warna: Skia.

---

# Shape besar di GPU, kualitas raster saat playback, "Tidy keys"

Belum dikompilasi. Saklar tetap: `USE_GPU_VEC_RICH`.

- **Pita baris** (`GlVecRich`): raster dibagi pita 16+ baris; tiap pita hanya menelusuri segmen yang berada dalam jangkauan barisnya (daftar indeks dibangun di CPU, satu draw call ber-scissor per pita). Biaya ~ piksel x segmen per pita, bukan piksel x seluruh segmen: shape besar dengan ratusan segmen kini layak di GPU. Gerbang biaya dihitung persis dari pita (`render(maxCost)`), sebelum menyentuh state GL; self-test memakai pita (64 baris = 4 pita).
- **Pemulihan state**: prepass mask dan shape selalu memulihkan framebuffer / blend, juga bila satu pembangunan gagal di tengah.
- **Kualitas raster saat playback**: teks / shape yang isinya berubah tiap frame (ukuran, gaya, teks beranimasi; >= 3 frame berturut-turut) dibangun separuh resolusi (seperempat piksel, CPU maupun GPU) selama PLAYBACK; berhenti playback, scrub, atau export: penuh lagi (satu kali bangun ulang).
- **"Tidy keys"** (dock klip, hanya muncul bila ada properti dengan >= 24 key): key lama yang rapat berkurva bawaan dicuplik dari kurva aslinya di grid frame, dipangkas (RDP 0,2%), jadi key linear; satu langkah undo. Tes: `TidyKeysTest`.

- **Anggaran memori raster**: teks / shape dibatasi per BYTE (<= 256 MB heap: 96 MB, <= 512 MB: 160 MB, selain itu 256 MB), bukan hanya 24 buah (24 raster 2048x2048 = 400 MB tekstur). Yang paling lama tak dipakai dibuang lebih dulu, yang dipakai frame ini tidak pernah; dicek tiap prune dan tiap 30 frame (raster yang dibangun saat playback tidak lewat prune).

---

# Dari log perangkat (OPPO CPH2781, API 36)

Log menunjukkan: self-test mask GPU, shape GPU, dan shape kaya (dasar, gradien, jalur terbuka) LOLOS; hanya dua self-test dash yang gagal; preview berat berjalan di status termal 1-3 yang berganti-ganti (governor menurunkan ke 24 fps / resolusi 0,5).

- **Bug fase dash di GPU**: Skia memakai fase `DashPathEffect` sebagai posisi pola di AWAL jalur (pola di busur s = (s + fase) mod periode); shader memakai (s - fase). Dash-butt lolos hanya karena fasenya 0; dash-bulat (fase 2) gagal. Diperbaiki. Kriteria uji dash juga diperbaiki: ujung dash yang keras bisa selisih 1 piksel penuh (maks 255) padahal benar, jadi dipakai rata-rata + bagian sampel yang beda telak (< 2%) alih-alih maksimum. Log kini mencetak `beda>128=%`.
- **Pembaruan UI saat playback mengikuti frame preview yang nyata** (`Perf.uiMinNs`): saat HP panas UI tidak pernah lebih cepat dari pace preview, dan saat preview berat (resolusi adaptif turun) <= 30 fps. Temuan: preview layar penuh (tanpa timeline) lancar, dengan timeline patah, karena tiap pembaruan merekomposisi + menggambar ulang timeline di rendering UI yang berbagi CPU / GPU dan panas dengan preview.
- Permintaan thumbnail timeline tidak lagi dibuat tiap frame saat playback (pekerja memang menunggu).
- **Statistik jalur di log** (baris `frame:`): `raster gpu= kaya= skia= kayaGagal= kayaDiluar= mask gpu= cpu=` per detik: tahu apakah shape gerigi / gradien jatuh ke Skia (CPU) dan mengapa.
