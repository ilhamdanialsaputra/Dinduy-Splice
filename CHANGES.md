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
