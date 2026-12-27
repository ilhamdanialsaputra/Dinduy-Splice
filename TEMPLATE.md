# Format paket template (`.zip` / `.dinduy`)

```
template.dinduy
├── project.json
└── assets/
    ├── media/   foto / video placeholder
    ├── audio/
    ├── fonts/   .ttf / .otf
    └── luts/    .cube
```

Seluruh isi boleh dibungkus satu folder. Nama subfolder di `assets/` bebas, kecuali pencarian otomatis `fonts/` dan `luts/`.
File di luar `project.json` dan `assets/` diabaikan.

## project.json

Formatnya sama dengan model `Project` (Model.kt), boleh langsung atau dibungkus `{"project": {...}}`.
`id` dan `ts` diganti saat impor. Semua path aset relatif terhadap akar paket.

Yang perlu diperhatikan:

- Koordinat `x`, `y` = piksel kanvas dari **pusat** kanvas. Kanvas 9:16 = 563 × 1000.
- Waktu keyframe (`kf[].t`) = detik **lokal klip**.
- `m.fit` boleh dikosongkan (dianggap `"native"`). `w`, `h`, `srcDur` dibaca dari file.
- Warna boleh `"#RRGGBB"`, `"#AARRGGBB"`, atau integer ARGB.
- `tx.font`: `"sans"`, `"serif"`, `"mono"`, atau path file di `assets/`.
- Efek filter: `ref` = `"p:<preset>"` atau path `.cube`.

## Contoh

```json
{
  "name": "Intro Slide",
  "canvas": { "rw": 9, "rh": 16 },
  "fps": 30,
  "tracks": [
    { "clips": [
      { "id": "title", "type": "text", "start": 0, "dur": 4, "textSlotId": "judul",
        "tx": { "text": "LIBURAN", "size": 110, "color": "#FFFFFF", "font": "assets/fonts/Bebas.ttf" },
        "kf": { "y": [ { "t": 0, "v": 420 }, { "t": 0.8, "v": 300, "ease": { "t": "spring", "z": 0.45 } } ] } }
    ] },
    { "clips": [
      { "id": "foto1", "type": "media", "start": 0, "dur": 4, "slotId": "foto_utama",
        "m": { "kind": "image", "path": "assets/media/placeholder.jpg", "cl": 0.1, "cr": 0.1 },
        "kf": { "s": [ { "t": 0, "v": 1.6 }, { "t": 4, "v": 1.8 } ] },
        "efx": [ { "id": "blur1", "type": "blur", "p": { "rad": 12 } } ] }
    ] }
  ],
  "controls": [
    { "id": "gerak", "name": "Motion", "value": 1, "min": 0, "max": 2,
      "targets": [ { "props": ["move", "s"], "pivot": "first" } ] },
    { "id": "blur", "name": "Blur", "value": 1, "max": 3,
      "targets": [ { "props": ["efx:blur"], "slotIds": ["foto_utama"] } ] }
  ]
}
```

## Macro slider (`controls`)

`value` = pengali: 1 apa adanya, 0 diam / netral. Keyframe dikalikan amplitudonya terhadap `pivot`;
efek dan warp dikalikan intensitasnya. Transform tanpa keyframe tidak diubah (itu tata letak).

| `props` | Kena |
|---|---|
| `move` | x, y |
| `transform` | x, y, s, r, ar, skx, sky |
| `warp` | semua titik mesh warp |
| `efx`, `efx:<tipe>` | parameter efek |
| `motion` | kekuatan preset gerak (`mo.amt`) |
| nama properti (`r`, `o`, `mw`, `e:blur1:rad`, ...) | properti itu saja |

`pivot`: `auto` (keyframe: key terakhir; efek / warp: netral), `first`, `rest`, `neutral`, `value` (+ `at`).
`clipIds` / `slotIds` kosong = semua klip.

Efek katalog (shader): `efx` / `efx:<tipe>` hanya menskalakan `amt` (dan `shutter` motion blur), bukan kecepatan,
pilihan, atau benih.

## Efek, transisi, motion, teks, stiker di project.json

```json
{ "efx": [ { "id": "e1", "type": "vhs", "on": true, "p": { "amt": 1.0 } },
           { "id": "e2", "type": "mblur", "p": { "shutter": 180, "samples": 10 } } ],
  "trans": { "type": "gl:cube", "dur": 0.8, "p": { "persp": 0.7, "_ease": 1 } },
  "mo": { "enter": "pop", "exit": "slide_left", "loop": "float", "inDur": 0.6, "outDur": 0.5, "amt": 1.0 } }
```

- `type` efek: lihat `FxCatalog.kt`. Parameter yang tidak ditulis memakai bawaannya.
- `trans.type`: bawaan (`slide`, `zoom`, ...) atau `gl:<nama>` = `assets/transitions/<nama>.glsl`.
- `mo`: lihat `MOTION_IN` / `MOTION_LOOP` di `MotionFx.kt`.
- Teks: `tx.ext.anim` punya `style`, `loop`, `amp`, `speed`.
- Stiker = klip media gambar. Stiker beranimasi = lembar sprite bernama `..__spr_<kolom>_<baris>_<jumlah>_<fps>.png`
  (nama file harus dipertahankan); `w` / `h` = ukuran satu bingkai.

## Fallback saat impor

| Masalah | Hasil |
|---|---|
| Media hilang / rusak | placeholder `sample` (audio: senyap) |
| Font hilang / rusak | `sans` / `serif` / `mono` sesuai nama file |
| LUT / preset tidak ada | efek dilewati |
| Shape, efek, transisi tidak dikenal | `square` / dilewati |
| Nilai bertipe salah | default model |
| Key tanpa `t` atau `v` | key dibuang |

## API (Kotlin)

```kotlin
val r = TemplatePackageManager.prepare(ctx, uri)               // r.project, r.warnings (belum disimpan)
TemplatePackageManager.commit(ctx, r, repo)                    // simpan, atau TemplatePackageManager.discard(r)
project.mediaSlots(); project.textSlots()
project.replaceMediaSlot("foto_utama", asset).project
project.replaceTextSlot("judul", "Bali 2026")
project.setSlotOffset("foto_utama", MediaOffset(x = .05, y = 0.0, s = 1.2))
project.setControl("gerak", 0.5)
```
