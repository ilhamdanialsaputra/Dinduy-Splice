package id.dinduy.splice

import kotlinx.serialization.Serializable

/* ================= model Template System (lihat Template.kt untuk perilakunya, TEMPLATE.md untuk format paket) ================= */

/**
 * Pan / zoom manual user untuk menempatkan subjek di dalam bingkai media. Lapisan TERPISAH dari animasi template
 * ([Clip.base] + [Clip.kf]): mengubahnya tidak menyentuh satu keyframe pun, dan bingkai yang terlihat di kanvas tidak bergeser.
 *
 * x, y = geseran ISI media sebagai pecahan kotak media (positif = isi bergerak ke kanan / bawah). s = zoom isi (1 = apa adanya).
 * Nilai dijepit saat render supaya bingkai selalu terisi (lihat [clampedOffset]).
 */
@Serializable data class MediaOffset(val x: Double = 0.0, val y: Double = 0.0, val s: Double = 1.0)

/**
 * Sasaran satu macro slider.
 *
 * props   : nama properti keyframe ("x", "s", "r", "mw", "w0x", "e:<idEfek>:rad", ...) atau alias:
 *           "move" (x, y), "transform" (x, y, s, r, ar, skx, sky), "warp" (semua titik warp), "efx" (semua parameter efek),
 *           "efx:<tipe>" (semua parameter efek bertipe itu, mis. "efx:blur"), "motion" (kekuatan preset gerak).
 * clipIds / slotIds : klip yang kena. slotIds cocok dengan slotId ATAU textSlotId. Keduanya kosong = semua klip.
 * pivot   : titik diam perkalian: "auto" (keyframe: nilai key terakhir; efek & warp: nilai netral), "first", "rest" (key terakhir),
 *           "neutral", atau "value" (pakai [at]).
 */
@Serializable data class MacroTarget(
    val props: List<String> = emptyList(),
    val clipIds: List<String> = emptyList(),
    val slotIds: List<String> = emptyList(),
    val pivot: String = "auto",
    val at: Double = 0.0,
)

/** Satu macro slider proyek. [value] = pengali (1 = persis seperti dibuat template; 0 = diam / efek netral). */
@Serializable data class MacroControl(
    val id: String = "",
    val name: String = "",
    val value: Double = 1.0,
    val min: Double = 0.0,
    val max: Double = 2.0,
    val def: Double = 1.0,
    val targets: List<MacroTarget> = emptyList(),
)
