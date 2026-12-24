# FEATURES (centang = kode sudah ditulis; belum diuji build/device)
- [x] Home: grid/list, select, duplicate, delete, header collapse, FAB, bottom nav + pager spring
- [x] Media: import (Photo Picker), sample, select -> Create project
- [x] Settings (tanpa hue/AMOLED; Material You dinamis)
- [x] New project: ratio picker, custom ratio, nama, fps
- [x] Editor: stage (move/scale/rotate/pinch, snap, guides, double-tap inspector), timeline (scrub, fling, zoom, drag, trim, split, join/transition, snap, ruler), dock
- [x] Inspector: transform + keyframe (scrub, prev/next, tombol key), style teks/shape/media, speed, fit
- [x] Curve editor, Transition, Canvas, Export (progress, cancel, share)
- [x] Undo/redo, autosave, restore proses mati (id editor)
- [x] Export MP4 (H.264) + foreground service
- [ ] Beda dari HTML: format MOV/WebM dihapus (MediaMuxer hanya MP4); "Save" hanya toast karena file sudah di Movies/DinduySplice
- [ ] Font Google Sans Flex/Outfit belum ada di res/font (fallback font sistem); tambahkan google_sans_flex.ttf

## Update: keyframe manual, M3 expressive sheet
- [x] ~~Keyframe hanya lewat tombol~~ (aturan lama TIDAK berlaku lagi, diganti auto-keyframe di bagian "Update: auto-keyframe & trim" di bawah).
- [x] Tombol play/pause karet (spring rendah, menyempit saat ditekan, ikon morph) + pil waktu ringkas di kiri (berubah warna/bentuk saat play).
- [x] Inspektur: header "bercak", kartu animasi, tab pil dengan indikator memantul, dial berbentuk titik, label tidak teknis.
- [x] Sheet dari capsule clip (Edit / Transition) mengembang morph dari capsule (lebar, tinggi, radius, warna), pegas lebih membal dari capsule +Add. Sheet lain: pegas lebih halus.
- [x] Bug geser sheet: DSlider & KeyScrub tidak lagi menelan geseran vertikal (hanya klaim gestur setelah melewati touch-slop horizontal); `detectTapGestures` penelan di PanelHost dihapus.

## Update: timeline M3 Expressive, keyframe drag, indikator transisi, nama project
- [x] Klip: posisi (waktu & baris) beranimasi pegas saat swap/undo/redo/baris baru; klip yang dilepas dari drag MELUNCUR mendarat ke slot (tidak lompat); muncul dengan pop membal; radius morph (diam 16 / terpilih 12 / diangkat 24); bayangan + skala terangkat, miring mengikuti arah geser, goyang tegak saat dilepas.
- [x] Lane tiap baris + lane tujuan menyala saat drag; slot drop meluncur pegas antar-baris.
- [x] Gagang trim melebar + grip memanjang + label durasi di klip saat di-trim.
- [x] Playhead: saat scrub kepala melebar jadi pil berisi timecode (membal), saat play menyempit-memanjang.
- [x] Titik keyframe baru (Keyframes.kt): permata yang MORPH jadi cookie saat playhead mendekat (kontinu), terangkat + halo + gelembung waktu saat di-drag; garis penghubung antar-key menunjukkan rentang animasi.
- [x] Drag titik keyframe: langsung dari timeline utama (geser horizontal pada titik, auto-scroll di tepi) DAN dari strip keyframe di inspektur. Magnet ke playhead / awal / akhir klip, lalu grid frame; tidak bisa melewati/menimpa key lain (jarak min .05 dtk). Grup key yang berdempetan di strip inspektur bergeser bersama.
- [x] Indikator transisi di dalam kotak klip: pita bergaris miring (pekat di titik sambung, memudar ke ujung, ditutup kait) di akhir klip A dan awal klip B, lebar = durasi transisi/2 per sisi (sesuai engine); lebar memantul saat slider durasi digeser. Chip sambungan terpilih melebar jadi pil "Nama · durasi".
- [x] Nama project: pil bertepi + pensil -> morph jadi field (semua teks terpilih, tombol hapus, penghitung n/40, tombol centang); Done / ketuk luar = simpan, Back = batal, kosong = nama lama; kontrol kanan menyingkir saat mengetik.
- [ ] Belum dibuild di lingkungan ini (tanpa Kotlin compiler): jalankan build, lalu cek terutama drag keyframe di klip yang sangat panjang (mode `huge`).

## Main Features Part 1: objek, multi-select, group
- [x] Model: `Grp` (group nyata, bersarang, punya transform + keyframe sendiri, pivot, visible, lock) di `Project.groups`; `Clip.gid/hidden/locked/ax/ay`. Klip tetap di baris timeline-nya, jadi trim/split/drag per klip tidak berubah. Data lama tetap terbaca (semua field baru punya default).
- [x] Render: `renderFrame` mengomposisi transform group + anchor ke (x, y, s, r, o) layer (`worldProps`, Objects.kt). Preview GL, Painter, dan export memakai jalur yang sama dan tidak perlu tahu soal group. Klip hidden dilewati.
- [x] Multi-select: tombol Multi di dock -> ketuk objek di stage / timeline / hierarki untuk tambah-kurang; seret memindahkan semua; cubit memutar/menskala tiap objek. Cincin seleksi sinkron di stage, timeline (cincin tertiary untuk anggota), dan hierarki.
- [x] Group / Ungroup: Group dari multi-select (level induk harus sama). Ungroup memanggang transform group ke anak sehingga posisi/rotasi/skala/opacity tidak berubah; keyframe anak tetap (group beranimasi disampel rapat, easing antar-sampel linear). Ketuk group = pilih group (seret = pindah, gagang = skala/putar di pivot); ketuk anggota group terpilih = masuk ke anak langsung di bawahnya.
- [x] Object management: panel objek (group / multi) + chip Anchor, Time, Layer, Visible/Lock di inspektur klip; urutan layer (front/forward/backward/back) = urutan baris timeline; duplikat & hapus mendukung group/multi; sheet hierarki (tombol di top bar) dengan eye/lock per objek.
- [x] Dock berubah bentuk antar-toolbar (Clip / Group / Multi) dengan pegas yang sama; haptik di seleksi, group, lock.
- [ ] Belum dibuild (tanpa Android SDK di sesi ini). Logika murni (Objects.kt) diuji terpisah: group/ungroup (statis, beranimasi, bersarang), anchor, pivot, urutan layer, duplikat, hapus. Perlu dicek di perangkat: gestur stage multi/group, drag keyframe pada klip dalam group, dan tombol Multi di layar sempit (6 tombol x 52dp).
- Catatan perilaku: anchor & pivot dikompensasi (tampilan tidak bergeser) hanya bila x/y/s/r tidak beranimasi; waktu keyframe group ABSOLUT timeline; ungroup group beranimasi menambah banyak key sampel.

## Update: auto-keyframe & trim
- [x] Auto-keyframe (CapCut / Alight Motion): tombol Keyframe tetap pemicu manual pertama. Klip "armed" (punya >= 1 key di properti keyable mana pun; diturunkan dari data, tanpa state tersimpan) -> SETIAP perubahan x, y, s, r, o (+ ts, tw teks; ss, sw shape) di playhead: ada key di t -> key itu diperbarui; belum ada -> snapshot semua properti di t lalu perubahan diterapkan. Satu gestur = paling banyak satu key = satu langkah undo.
- [x] Klip tanpa key (atau semua key dihapus) -> ubah nilai dasar (base), tanpa key. Properti non-keyable (warna, isi teks, fit, speed, anchor, nama) tidak pernah membuat key.
- [x] Aturan lama "di antara key = geser seluruh animasi" DIHAPUS. Armed + playhead di luar klip -> tidak mengubah apa pun, toast "Move the playhead inside this clip".
- [x] Umpan balik: baris status kartu animasi bertambah "· Auto" (klip & group), toast "Auto-keyframe on for this clip" sekali per klip per sesi.
- [x] Trim kiri tidak menggeser keyframe: waktu ABSOLUT key tetap. Key di luar rentang klip tetap tersimpan dan muncul lagi bila klip dipanjangkan; tampilan, hit-test, prev/next, dan drag hanya memakai key yang terlihat.

## Update: layar Motion curve
- [x] Grafik interaktif (handle besar + magnet + haptic, zona overshoot), pratinjau nilai dengan Play/Pause + scrub waktu, preset berupa kartu kurva mini, pembacaan handle, slider Spring, Reset/Undo/Redo.

## Update: seleksi stage & drag klip antar-baris (tugas 2)
- [x] Stage: dengan seleksi, geser 1 jari (di mana pun) dan cubit/putar 2 jari hanya memengaruhi seleksi; sentuhan awal tidak mengganti seleksi; seleksi berganti lewat ketukan (ketuk kosong = batal pilih). Klip di layer belakang aman dimanipulasi.
- [x] Timeline: `resolveDrop` murni (Free / Swap / NewRow) pada daftar baris generik; satu keputusan untuk pratinjau dan drop.
- [x] Zona vertikal (tengah baris vs batas antar-baris, histeresis), baris baru lewat gestur di batas atas/tengah/bawah.
- [x] Tukar hanya bila muat; bila tidak, baris baru di sebelah baris tujuan (tak ada tukar seluruh baris).
- [x] Pratinjau: slot putus-putus, dua slot untuk tukar, bar tebal + celah pegas untuk baris baru; lane muncul/menutup dengan animasi.
- [x] Auto-scroll vertikal saat drag mendekati tepi atas/bawah; haptik tick antar-target, confirm saat lepas.
- [ ] Belum dibuild/diuji di perangkat: cek kalibrasi zona drop dan kenyamanan auto-scroll.
- [x] Motion curve: sheet lebih pendek (0,6 tinggi layar), grafik lebih ringkas, morph tinggi + isi dengan pegas, header tetap, scroll lebih responsif (pratinjau jeda saat scroll).

## Update: group = klip sungguhan (tugas 3)
- [x] Group punya timeline sendiri (waktu anak relatif), tampil sebagai SATU kapsul di timeline (ikon, nama, jumlah anak, mini-bar anak); bisa di-trim, di-split, diberi transisi, di-keyframe seperti klip biasa; bersarang sampai 16 level.
- [x] Masuk: ketuk dua kali kapsul/stage atau pill "Open"; keluar: chip breadcrumb, tombol keluar, Back sistem. Animasi container-transform, permukaan timeline tonal berbeda, jendela group bertepi + area luar berpola garis.
- [x] Stage di dalam scope: hanya anak yang bisa disentuh, komposisi penuh tetap tampil; toggle Isolate.
- [x] Render rekursif; efek tingkat group (iris/wipe/expand/spin/zoom, opacity bersama) lewat FBO di GL; audio di dalam group ikut jendela trim.
- [x] Migrasi otomatis proyek lama (group struktur) saat dibuka.
- [x] Hierarki objek berupa pohon bersarang; ketuk = masuk scope.

## Update: fitur audio
- [x] Add (+) menu jadi 2 kolom: Media | Audio, Text | Shape, Record voice (tinggi pil TIDAK bertambah).
- [x] Audio: impor file audio (pemilih dokumen), rekam suara (capsule dock jadi bar rekaman + gelombang hidup, tombol centang = selesai -> langsung jadi klip), ekstrak audio dari klip video (video dibisukan).
- [x] Gelombang M3 Expressive: bar kapsul, hening = garis bergelombang, mengembung dekat playhead; tinggi = gain nyata. Ada di timeline, strip keyframe inspektur, dan kartu pustaka.
- [x] Volume keyframe ("v") + kurva (Motion curve), fade in/out, mute, pitch +-12 semiton, speed, kunci nada (WSOLA) / mode kaset. Split, trim, duplikat, undo berlaku.
- [x] Mixer & export memakai jalur yang sama (gain, pitch, fade ikut ter-export).
- [ ] Belum dibuild/diuji di perangkat. Fallback ExoPlayer (jarang) mengabaikan volume/pitch.

## Update: stage selebar layar tanpa bingkai
- [x] Preview kanvas selebar layar, tanpa wadah/bingkai, sudut tajam (tepi dibulatkan ke piksel utuh).
- [x] Ganti rasio kanvas beranimasi dengan pegas yang sama dengan sheet; kanvas dan isi melar mulus.
- [x] Gagang skala/putar tetap terlihat dan bisa disentuh di tepi layar.
- [ ] Belum dibuild. Cek di perangkat: gagang di sudut kanvas penuh, animasi ganti rasio saat sheet Canvas terbuka, transisi New project -> editor.

## Update: Mask, Key, Warp (gambar PNG alpha, masking, chroma key, mesh warp)
- [x] Gambar: PNG/WebP dengan alpha dirender dengan alpha asli (premultiplied, blend yang sama dengan video); thumbnail gambar beralpha disimpan PNG (tidak hitam); tekstur gambar memakai mipmap (tajam saat diperkecil).
- [x] Tiga tombol baru di dock klip media (setelah Crop): **Mask**, **Key**, **Warp**. Masing-masing = mode edit dengan sheet yang sama dengan inspektur/Crop (header, strip keyframe, rel kapsul); preview terkunci ke klip; semua gestur stage menjadi gestur efek.
- [x] **Mask** (shape): rect / ellipse / polygon (3–12 sisi) / bintang; geser = pindah, titik tepi = ubah lebar/tinggi (tepi seberang tetap), dua jari = skala + putar (snap 45°, magnet tengah). Feather, invert, sudut (rect), depth (bintang). Bagian yang terpotong tampil samar ("hantu") selama mode edit.
- [x] **Mask** (pen / Bézier): ketuk = titik, tarik = kurva, ketuk jalur = sisipkan titik tanpa mengubah bentuk (de Casteljau), seret titik/gagang, Smooth/Sharp/Delete/Smooth all/Clear. Jalur otomatis tertutup mulai 3 titik. Feather memakai signed distance field (tepi halus tanpa blur kasar).
- [x] **Key**: Color (warna terpilih), Hue range, Chroma (green/blue screen), Luma (rentang kecerahan). Aksi Remove / Keep only / Edit (edit area: geser hue, saturasi, terang hanya di area terpilih). **Spill suppression** (chroma/color/hue). Eyedropper: ketuk atau seret di gambar untuk memilih; membaca warna ASLI media (sebelum efek). Latar kotak-kotak untuk melihat transparansi.
- [x] **Warp**: kisi 3×3 / 4×4 / 5×5, tarik titik (bikubik Catmull-Rom, melewati titik), "Pull" = tetangga ikut lembut, ketuk dua kali titik = kembali, preset Bulge/Pinch/Wave/Lean/Twist, Flatten. Mask dan crop ikut tertekuk (dihitung di ruang sumber).
- [x] Keyframe: mask (mx my mw mh mr mq mf), key (kt ks kp kh kw kn ll lh lf ea es eb), dan SETIAP titik warp (w{i}x/w{i}y) animatable lewat strip keyframe, auto-keyframe, dan Motion curve (kurva warp berbagi satu kurva per waktu key). Daftar properti hanya yang relevan dengan efek yang menyala.
- [x] Undo/redo (satu gestur = satu langkah), non-destruktif (data di `Clip.fx`, sumber tak berubah; null = proyek lama identik), preview dan export memakai shader yang sama (`GlCompositor`).
- [ ] Belum dibuild / diuji di perangkat. Batasan yang diketahui: titik jalur pen statis (posisi/skala/putar/feather mask-nya yang beranimasi); jalur fallback Canvas (hanya bila GL gagal) mengabaikan mask/key/warp; ganti kepadatan kisi warp menghapus key warp.
- [x] **Teks kaya**: align (kiri / tengah / kanan / justify), letter spacing, line spacing, gradient fill (linear / radial, titik warna keyable), outline (warna, lebar, join, dash), shadow (warna, blur, X, Y, opacity). Semua keyable kecuali pilihan diskret.
- [x] **Animasi teks**: per huruf / kata / baris; fade, slide, pop, typewriter; stagger, durasi, kurva easing (preset), urutan, animasi keluar; teks mengikuti jalur lengkung (editor pen yang sama dengan mask).
- [x] **Shape fill + stroke**: beberapa fill dan stroke sekaligus, gradient linear / radial (titik warna di-keyframe), stroke cap / join / dash.
- [x] **Shape titik vektor**: Edit points (tambah, hapus, geser, kurvakan; pakai ulang editor pen mask); titik di-keyframe = morph antar bentuk.
- [ ] Belum dibuild / diuji di perangkat: jalankan `./gradlew testDebugUnitTest` (PaintsTest, VecPathTest, TextAnimTest) lalu coba di perangkat.

## Update: dock Edit dipecah, Effects jadi daftar
- [x] Dock klip: Edit diganti Transform / Text / Style / Animate / Shape / Audio / Time / Arrange (sesuai tipe klip); group & multi: Transform + Arrange. Animasi morph dock -> sheet tidak berubah.
- [x] Effects: daftar kartu efek (urutkan dengan tekan-lama + geser, mata nyala/mati), tiap efek & pemilih jenis efek = sheet anak; Add effect = alur 2 langkah (pilih jenis -> editor).
- [ ] Belum dibuild; cek di perangkat (lihat CHANGES.md bagian terakhir).

## Update: Fase 3 waktu (reverse, freeze frame, speed ramp)

- [x] Reverse video dan audio (dock + kartu Time), proxy all-intra otomatis, export mundur
- [x] Freeze frame (klip beku 2 dtk di playhead, ripple, tampilan diwarisi)
- [x] Speed ramp: grafik kecepatan, titik digeser, kurva halus, preset montage / hero / bullet / flash in / flash out
- [x] Audio ikut kurva (WSOLA) dan durasi klip menyesuaikan
- Belum diuji build / device. Fallback ExoPlayer: klip mundur / berkurva senyap.

## Update: Fase 5 copy / paste (klip, atribut, keyframe)

#### Copy / paste
- [x] **Copy klip, paste di playhead atau baris lain**: Copy di dock (satu klip, group, atau multi-select) -> Paste menaruh salinan tepat di playhead. Tanpa seleksi: baris depan pertama yang muat (aturan yang sama dengan klip baru). Ada klip terpilih: masuk ke BARIS klip itu (pilih klip di baris tujuan lalu Paste); bila tidak muat, baris baru tepat di depannya. Multi-copy menjaga jarak waktu dan susunan baris. Klip audio ke baris audio (atau baris baru paling bawah). Group ikut isinya dengan id baru; tautan parent di dalam salinan ikut diarahkan ke salinannya. Salinan tidak terkunci dan tanpa transisi. Clipboard satu untuk seluruh aplikasi (bisa tempel lintas proyek).
- [x] **Paste attributes** (dock: Attributes -> sheet induk bergaya wizard, tiga kartu): **Effects** (tumpukan efek + keyframe-nya, Blend, Mask / Key / Warp), **Transform** (posisi, ukuran, putar, miring, opacity, anchor; nilai saat disalin, lewat jalur ubah-nilai yang sama dengan tangan jadi klip beranimasi mendapat auto-keyframe), **Keyframes** (animasi properti yang sama; hanya properti yang bisa dianimasikan klip tujuan; key lewat ujung klip dilewati). Keterangan kartu menampilkan isi yang akan ditempel. Berlaku untuk semua klip terpilih; satu kategori = satu langkah undo.
- [x] **Copy / paste keyframe di strip** (satu atau banyak titik): tombol **Keys** di dock klip / group membuka mode Keys (bilah mode seperti Multi: Done, All, Copy, Paste). Ketuk titik di timeline = pilih / batal; titik terpilih tampil sebagai cookie tertiary terangkat. Copy menyalin semua properti di titik terpilih (atau titik di bawah playhead bila belum ada pilihan), Paste menempel di playhead dengan jarak antar titik terjaga dan kurva easing ikut. Tahan titik terpilih lalu geser = semua titik terpilih bergeser bersama. Klip yang sudah beranimasi tetap utuh (properti baru diberi key bernilai dasar di waktu key yang ada).
- [x] Dock: tombol **Copy** yang dulu menggandakan klip kini bernama **Duplicate** (perilaku sama: salinan menempel di ujung klip); **Copy** sekarang benar-benar menyalin ke clipboard.
- [ ] Belum dibuild / diuji di perangkat. Logika murni diuji di `ClipboardTest`. Perlu dicek di perangkat: penempatan baris saat Paste, sheet Attributes, mode Keys (ketuk / tahan titik di timeline, bilah dock).

## Update: rasa timeline & sheet Arrange
- [x] Scroll vertikal berinersia + karet; reveal klip dari preview; magnet keyframe; drag klip lebih tenang.
- [x] Sheet Arrange 4 tombol + kapsul Visible / Lock; wizard 3 kolom; wilayah klip lebih kontras.
- [ ] Belum dibuild / diuji di device.
