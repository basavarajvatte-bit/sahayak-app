package com.sahayak.app

/** PDF viewer ka chhota hisaab (screen se alag, taaki test ho sake). */
object PdfLogic {
    const val MIN_ZOOM = 1.0f
    const val MAX_ZOOM = 4.0f
    val ZOOMS = listOf(1.0f, 1.5f, 2.0f, 3.0f, 4.0f)

    /** Zoom hamesha 100% se 400% ke beech rahe. */
    fun clampZoom(z: Float): Float = z.coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun zoomIn(z: Float): Float = ZOOMS.firstOrNull { it > z + 0.01f } ?: ZOOMS.last()

    /** Double tap: kitna bhi zoom ho to wapas 100% (asli size); 100% par ho to 200%. */
    fun doubleTapZoom(z: Float): Float = if (z > 1.05f) 1.0f else 2.0f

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

    // ----- PDF chhoti karna -----

    /**
     * Chhoti karne ka star. dpi = page ko photo banate time kitni saaf (Zyada tareeka),
     * maxSide = PDF ke andar ki photo ki lambi taraf kitne pixel se badi na ho (Halka tareeka),
     * quality = JPEG quality 1..100.
     */
    data class Squeeze(val dpi: Int, val maxSide: Int, val quality: Int)

    /** 0 = achhi quality, 1 = kam size, 2 = sabse kam size. Galat number ho to beech wala. */
    fun squeezeLevel(level: Int): Squeeze = when (level) {
        0 -> Squeeze(150, 2400, 75)
        2 -> Squeeze(80, 1200, 40)
        else -> Squeeze(110, 1700, 55)
    }

    /** Photo ko maxSide ke andar laao (aakar same). Pehle se chhoti ho to wahi size. */
    fun fitSide(w: Int, h: Int, maxSide: Int): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return 1 to 1
        val big = maxOf(w, h)
        if (maxSide <= 0 || big <= maxSide) return w to h
        val f = maxSide.toDouble() / big
        return maxOf(1, Math.round(w * f).toInt()) to maxOf(1, Math.round(h * f).toInt())
    }

    /** Page (points; 72 points = 1 inch) ko dpi par photo banane ka pixel size. Bahut bada na ho. */
    fun pagePixels(widthPt: Int, heightPt: Int, dpi: Int, maxPixels: Int = 8_000_000): Pair<Int, Int> {
        if (widthPt <= 0 || heightPt <= 0 || dpi <= 0) return 1 to 1
        var w = widthPt * dpi / 72.0
        var h = heightPt * dpi / 72.0
        if (w * h > maxPixels) {
            val s = Math.sqrt(maxPixels / (w * h))
            w *= s
            h *= s
        }
        return maxOf(1, w.toInt()) to maxOf(1, h.toInt())
    }

    /** "850 KB", "12.4 MB". Pata na ho (0 ya kam) to "?". */
    fun mb(bytes: Long): String = when {
        bytes <= 0 -> "?"
        bytes < 1_000_000 -> "${maxOf(1L, (bytes + 500) / 1000)} KB"
        else -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0)
    }

    /** "12.4 MB → 3.1 MB (75% kam)". Purana size pata na ho to sirf naya. */
    fun shrunkLabel(before: Long, after: Long): String {
        if (before <= 0) return mb(after)
        val cut = ((before - after) * 100 / before).toInt().coerceIn(0, 100)
        return "${mb(before)} → ${mb(after)} ($cut% kam)"
    }

    /** Nayi file rakhne layak hai? Kam se kam 10% chhoti ho. Purana size pata na ho to rakh lo. */
    fun worthKeeping(before: Long, after: Long): Boolean =
        after > 0 && (before <= 0 || after * 10 <= before * 9)

    /** File ka naam: "Bill march - chhoti.pdf". Galat akshar hata do, bahut lamba naam chhota karo. */
    fun squeezeName(base: String): String {
        val clean = base.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80).trim().ifEmpty { "PDF" }
        return "$clean - chhoti.pdf"
    }

    /**
     * Part ka jo naam user ne likha, use file ka naam banao: galat akshar hata do, ".pdf" khud lag jaye,
     * bahut lamba naam chhota ho. Khaali chhoda ho to fallback (poora naam, ".pdf" ke saath).
     */
    fun customName(typed: String, fallback: String): String {
        var s = typed.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        if (s.endsWith(".pdf", ignoreCase = true)) s = s.dropLast(4).trim()
        s = s.take(100).trim()
        return if (s.isEmpty()) fallback else "$s.pdf"
    }

    /** Do parts ka naam ek jaisa ho to doosre ko "(2)", "(3)" lagao (bade-chhote akshar ka fark nahi). */
    fun uniqueNames(names: List<String>): List<String> {
        val used = HashSet<String>()
        val out = ArrayList<String>(names.size)
        for (n in names) {
            var candidate = n
            var k = 2
            while (!used.add(candidate.lowercase())) {
                candidate = n.dropLast(4) + " ($k).pdf"
                k++
            }
            out += candidate
        }
        return out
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
