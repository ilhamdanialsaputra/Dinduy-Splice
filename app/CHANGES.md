
# Motion Curves 3 tingkat + redesign Color Curves

- **Motion curve = 3 nested sheet** (hanya untuk easing antar-keyframe): timeline -> [1] daftar kurva -> [2] template kurva (`CurveTemplates.kt`) -> [3] editor kurva (`CurvePage`, `Inspector.kt`). Tiap tingkat ditumpuk di stack sheet yang sudah ada (`openPanel` / `panelSub`), jadi Back (`ed.back()`) otomatis naik satu tingkat: 3 -> 2 -> 1 -> timeline.
- **Tingkat 2**: grid template (Smooth / Expressive / Physical) dengan thumbnail animasi memakai foto contoh `fx_model.jpg`; sebuah jendela terang bergeser mengikuti kurva, jadi overshoot, anticipate, bounce, dan hold terlihat. Ketuk template = langsung dipakai (stage memutar segmen), tombol **Edit curve** membuka editor.
- **Tingkat 3**: hanya grafik + kontrol edit (reset, undo, redo, slider Bounce untuk Spring). Rel preset dihapus (sudah ada di tingkat 2).
- `CurveSession`: undo / redo / easing awal dibagi tingkat 2 dan 3, jadi tidak hilang saat pindah tingkat. Pilihan template dibaca dari easing di project.
- Capsule dock daftar kurva: **Back** sekarang tombol utama (highlight); **Reset curves** tonal biasa.
- **Color Curves** (sheet Effect) didesain ulang tanpa mengubah fungsinya: plot dengan grid seperempat, area di bawah kurva, kurva kanal lain samar, halo + garis bantu + nilai In/Out saat titik dipegang. Tidak memakai template maupun struktur 3 tingkat.
