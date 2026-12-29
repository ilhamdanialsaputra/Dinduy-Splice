# Audit fitur JJ / motion graphics

Belum dikompilasi (tanpa Android SDK / kotlinc) dan belum diuji di HP.

## Sudah ada, dipakai apa adanya
- Kurva keyframe bezier dengan overshoot (nilai Y boleh keluar 0..1), spring, bounce.
- Pinch / Bulge, Zoom blur, Directional blur, Exposure / gamma / offset, RGB split.

## Sudah ada, di-upgrade
- Kurva: tambah Elastic.
- Motion tile: sekarang ikut transform layer. Crop = kebalikan parameter "Tiles" (Tiles 2 = ubin setengah ukuran).
- Wave warp: tambah Phase dan Pin edges. Spacing = parameter "Waves" (makin banyak gelombang, makin rapat).
- Turbulent displace: tambah Offset X/Y, Evolution, Octaves.
- Ripple: tambah Radius. Swirl: tambah Direction.
- Motion blur: tambah Tune dan saklar Position / Scale / Angle.
- Parenting: anak sekarang ikut dock Motion dan efek gerak milik induk.

## Sebelumnya belum ada
- Oscillate (Magnitude, Frequency, Angle), Swing (Frequency, Angle 1, Angle 2).
- Random displacement (Magnitude, Evolution, Seed), Blink (Frequency).
- Null object (menu Parent > New null object).

## Rombakan
- Jalur render ruang layer / group.
- Waktu sumber selama transisi (TransTime.kt).
- Motion tile ruang layer (GlTile.kt).
- Tepi mask pen dihitung per piksel.

## Urutan render
Transform + parent, gerak prosedural, distorsi UV, tile, motion blur, warna / flash. Berlaku untuk layer dan group.
Kalau ada Motion tile, distorsi yang ditaruh SESUDAH tile di daftar tetap dijalankan sesudahnya (urutan pilihan Anda).

## Disempurnakan di ronde kedua
- Motion blur sekarang dihitung sesudah distorsi, juga tanpa Motion tile.
- Motion tile pada group mengikuti transform group.
- Mask bertumpuk (sampai 8) dihitung persis di tepinya.
- Transisi: stiker, teks, efek, dan dock Motion tetap berjalan; suara bersilang (termasuk transisi group).
- Tombol Overlap di panel transisi: potong seperti CapCut supaya kedua video tetap 1x.

## Yang memang tetap begitu
- Tanpa sisa footage dan tanpa Overlap, video melambat di sambungan: tidak ada frame tambahan untuk diputar.
- Klip reverse / kurva kecepatan: suaranya memudar tanpa diperpanjang. Isi group tidak memakai sisa footage.
- Lebih dari 8 mask bertumpuk memakai tekstur biasa.

## Cek di HP
1. Dua video utuh (tanpa trim) + transisi: keduanya terus bergerak.
2. Video hasil split + transisi.
3. Mask pen berujung lancip, diputar, lalu export.
4. Motion tile + dock Motion (Shake / Swing) + Motion blur.
5. Teks ber-Motion tile saat playback.
6. Null object + Oscillate, anaknya ikut.
7. Transisi tanpa sisa footage: tekan Overlap, lalu Undo.
8. Motion tile pada group yang bergerak + Motion blur.
9. Wave warp + Motion blur pada teks dan video.
10. Dua mask bertumpuk dengan ujung lancip.
