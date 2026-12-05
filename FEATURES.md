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
- [x] Keyframe hanya dibuat lewat tombol Keyframe di inspektur. Geser/pinch/dial/slider TIDAK menambah key: tanpa key -> ubah nilai dasar; tepat di key -> ubah key itu; di antara key -> seluruh animasi properti bergeser (bentuk animasi tetap). Key pertama tidak lagi menyelipkan key tersembunyi di detik 0.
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
