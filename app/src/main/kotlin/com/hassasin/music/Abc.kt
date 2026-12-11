package com.hassasin.music

import java.text.CollationKey
import java.text.Collator
import java.util.Locale

/**
 * Alphabetical order the way people read it, for every list in the app.
 * A plain string compare puts "Ā", "É", curly quotes and other scripts after "z",
 * so Z songs ended up in the middle of an A→Z list. A Collator sorts by letter:
 * accents and case do not matter, and other scripts come after Latin.
 */
object Abc {
    private val lead = Regex("^[^\\p{L}\\p{N}]+")

    /** What a name is sorted by: leading quotes, brackets and dots skipped. */
    fun text(s: String): String = s.replace(lead, "").ifBlank { s }

    /**
     * A song title, sorted exactly as it is shown: a number at the front ("2 Many Girls", "02 Taal Se Taal")
     * puts it with the numbers at the top, never in the middle of the letters.
     */
    fun title(s: String): String = text(s)

    private fun collator(): Collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.SECONDARY }

    /** Sorts by one or more names; blank names go last. Stable, so ties keep their order. */
    fun <T> sort(list: List<T>, vararg names: (T) -> String): List<T> = sortWith(list, names.toList(), null)

    /** Sorts by names, then by [then] for ties (disc/track numbers and so on). */
    fun <T> sortWith(list: List<T>, names: List<(T) -> String>, then: Comparator<T>?): List<T> {
        if (list.size < 2) return list
        val c = collator()
        val blank = c.getCollationKey("")
        val keys = java.util.IdentityHashMap<Any?, Array<Pair<Boolean, CollationKey>>>(list.size * 2)
        fun keysOf(x: T) = keys.getOrPut(x) {
            Array(names.size) { i -> val s = names[i](x); s.isBlank() to (if (s.isBlank()) blank else c.getCollationKey(s)) }
        }
        val cmp = Comparator<T> { a, b ->
            val ka = keysOf(a); val kb = keysOf(b)
            for (i in ka.indices) {
                val (ea, xa) = ka[i]; val (eb, xb) = kb[i]
                if (ea != eb) return@Comparator if (ea) 1 else -1
                val r = xa.compareTo(xb)
                if (r != 0) return@Comparator r
            }
            then?.compare(a, b) ?: 0
        }
        return list.sortedWith(cmp)
    }
}
