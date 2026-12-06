package com.sahayak.app

/** PDF viewer ka chhota hisaab (screen se alag, taaki test ho sake). */
object PdfLogic {
    val ZOOMS = listOf(1.0f, 1.5f, 2.0f, 3.0f)

    fun zoomIn(z: Float): Float = ZOOMS.firstOrNull { it > z + 0.01f } ?: ZOOMS.last()

    /** Double tap: 100% par ho to 200%, warna wapas 100%. */
    fun doubleTapZoom(z: Float): Float = if (z < 1.25f) 2.0f else 1.0f

    fun zoomOut(z: Float): Float = ZOOMS.lastOrNull { it < z - 0.01f } ?: ZOOMS.first()

    /** "Page 3 / 12" */
    fun pageLabel(page: Int, count: Int): String = if (count <= 0) "" else "Page ${page.coerceIn(1, count)} / $count"

    /** Page ki bitmap kitni chaudi aur oonchi bane: screen ki chaudai × zoom, PDF page ka aakar same rahe. Bahut badi na ho. */
    fun bitmapSize(screenWidth: Int, zoom: Float, pageW: Int, pageH: Int, maxPixels: Int = 12_000_000): Pair<Int, Int> {
        if (pageW <= 0 || pageH <= 0 || screenWidth <= 0) return 1 to 1
        var w = (screenWidth * zoom).toInt()
        var h = (w.toLong() * pageH / pageW).toInt()
        if (w.toLong() * h > maxPixels) {
            val scale = Math.sqrt(maxPixels.toDouble() / (w.toLong() * h))
            w = (w * scale).toInt()
            h = (h * scale).toInt()
        }
        return w.coerceAtLeast(1) to h.coerceAtLeast(1)
    }

    /** "Bill march.pdf" -> "Bill march" */
    fun title(name: String?): String {
        val n = name?.substringAfterLast('/')?.trim().orEmpty()
        if (n.isEmpty()) return "PDF"
        return if (n.endsWith(".pdf", ignoreCase = true)) n.dropLast(4) else n
    }

    /** Page par ek akshar ki jagah, 0 se 1 ke hisaab mein (baayein, upar, daayein, neeche). */
    data class Box(val l: Float, val t: Float, val r: Float, val b: Float)

    /** Ek mila hua shabd: kaunsa page, page ke text mein kahan se kahan tak. */
    data class Match(val page: Int, val start: Int, val end: Int)

    /** Saare pages mein dhoondo (chhote-bade akshar ka fark nahi, beech ke kai space ek gine). */
    fun find(pages: List<String>, query: String, limit: Int = 2000): List<Match> {
        val q = query.trim().replace(Regex("\\s+"), " ").lowercase()
        if (q.isEmpty()) return emptyList()
        val out = mutableListOf<Match>()
        pages.forEachIndexed { p, text ->
            val low = text.lowercase()
            var i = low.indexOf(q)
            while (i >= 0 && out.size < limit) {
                out += Match(p, i, i + q.length)
                i = low.indexOf(q, i + 1)
            }
        }
        return out
    }

    /** Mile hue aksharon ke dabbe, har line ka ek bada dabba. */
    fun boxes(chars: List<Box?>, start: Int, end: Int): List<Box> {
        val out = mutableListOf<Box>()
        for (i in start until minOf(end, chars.size)) {
            val b = chars[i] ?: continue
            val last = out.lastOrNull()
            val sameLine = last != null && b.t < last.b && b.b > last.t
            if (sameLine) out[out.size - 1] = Box(minOf(last!!.l, b.l), minOf(last.t, b.t), maxOf(last.r, b.r), maxOf(last.b, b.b))
            else out += b
        }
        return out
    }

    /** "3 / 17" ya "Nahi mila" */
    fun resultLabel(current: Int, total: Int): String = if (total == 0) "Nahi mila" else "${current + 1} / $total"

    /** Kitna kaam ho gaya, 0 se 100 tak. */
    fun percent(done: Long, total: Long): Int = if (total <= 0) 0 else (done * 100 / total).toInt().coerceIn(0, 100)

    /** Photo wali (scan ki hui) bhaari PDF? Har page ~300 KB se zyada ho to haan. */
    fun isHeavy(bytes: Long, pages: Int): Boolean = pages > 0 && bytes / pages > 300_000

    /**
     * Split ke liye jaanch: sab theek ho to null, warna seedhi bhasha me galti.
     * from/to = kaun se page se kaun se page tak (dono shamil), parts = kitne tukde.
     */
    fun splitCheck(from: Int?, to: Int?, parts: Int?, count: Int): String? = when {
        count <= 0 -> "Pehle koi PDF kholo."
        from == null || to == null || parts == null -> "Teeno khaane bharo."
        from < 1 || to > count -> "Page 1 se $count ke beech ka number daalo."
        from > to -> "'Se' wala page, 'tak' wale page se bada nahi ho sakta."
        parts < 1 -> "Kam se kam 1 part chahiye."
        parts > to - from + 1 -> "${to - from + 1} pages ke ${parts} parts nahi ban sakte. Parts kam karo."
        else -> null
    }

    /** from..to pages ko barabar parts me baanto. Bachi hui pages pehle parts me ek-ek karke jaati hain. */
    fun splitRanges(from: Int, to: Int, parts: Int): List<IntRange> {
        val total = to - from + 1
        if (total <= 0 || parts < 1 || parts > total) return emptyList()
        val base = total / parts
        val extra = total % parts
        val out = ArrayList<IntRange>(parts)
        var start = from
        for (i in 0 until parts) {
            val size = base + if (i < extra) 1 else 0
            out += start..(start + size - 1)
            start += size
        }
        return out
    }

    /** "Part 1: 1-50, Part 2: 51-100" (bahut parts ho to shuru ke kuch dikha ke "…"). */
    fun splitPreview(ranges: List<IntRange>, show: Int = 4): String {
        if (ranges.isEmpty()) return ""
        val shown = ranges.take(show).mapIndexed { i, r -> "Part ${i + 1}: ${r.first}-${r.last}" }.joinToString(", ")
        return if (ranges.size > show) "$shown … (kul ${ranges.size} parts)" else shown
    }

    /** Galti ek line me: "IOException: No space left on device" (bahut lamba na ho). */
    fun why(e: Throwable): String = "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(200)

    /** File ka naam: "Bill march - part 2 of 3 (pages 34-66).pdf". Galat akshar hata do, bahut lamba naam chhota karo. */
    fun partName(base: String, part: Int, total: Int, from: Int, to: Int): String {
        val clean = base.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80).trim().ifEmpty { "PDF" }
        return "$clean - part $part of $total (pages $from-$to).pdf"
    }

    /** Last padha hua page yaad rakhne ki chaabi: file ka naam + size. */
    fun resumeKey(name: String?, size: Long): String = "${name.orEmpty()}#$size"

    /** "page|zoom" ban kar save hota hai. */
    fun packResume(page: Int, zoom: Float): String = "$page|$zoom"

    /** Save ki hui cheez wapas kholo. Kharab ho to null. */
    fun unpackResume(s: String?): Pair<Int, Float>? {
        val parts = s?.split('|') ?: return null
        if (parts.size != 2) return null
        val p = parts[0].toIntOrNull() ?: return null
        val z = parts[1].toFloatOrNull() ?: return null
        if (p < 0 || z < 0.5f || z > 5f) return null
        return p to z
    }
}
