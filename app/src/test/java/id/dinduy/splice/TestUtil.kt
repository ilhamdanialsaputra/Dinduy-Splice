package id.dinduy.splice

/** Pembangun data kecil untuk unit test logika murni (tanpa Android). */
object T {
    fun shape(id: String, start: Double, dur: Double, x: Double = 0.0, y: Double = 0.0): Clip =
        Clip(id, "shape", id, start, dur, base = Base(x = x, y = y), sh = ShapeSpec("circle", 0))

    fun media(id: String, start: Double, dur: Double, kind: String = "image"): Clip =
        Clip(id, "media", id, start, dur, m = MediaRef(kind, srcDur = 3600.0))

    fun track(id: String, vararg c: Clip) = Track(id, c.toList())

    fun project(vararg rows: Track): Project =
        Project("p", "Test", CanvasSpec(1000, 1000, "1:1", 1, 1), 30, rows.toList(), 0L)

    fun ids(rows: List<Track>): List<List<String>> = rows.map { r -> r.clips.map { it.id } }
}
