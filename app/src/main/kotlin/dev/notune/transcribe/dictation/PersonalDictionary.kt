package dev.notune.transcribe.dictation

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** A review decision always applies to the original immutable utterance. */
data class SpellingReview(val original: String, val range: IntRange, val spelling: String) {
    val heard get() = original.substring(range)
    fun resolve(accept: Boolean): String = if (accept) original.replaceRange(range, spelling) else original
}

/** Local after-decoding suggestions. No model prompt or editor access. */
object PersonalDictionary {
    const val MAX_ENTRIES = 128
    const val MAX_CHARS = 64
    private const val MAX_WORDS = 6
    private const val MIN_LENGTH = 6
    private val word = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val spaces = Regex("\\s+")
    private val separator = Regex("[ \\t‐‑-]+")
    private val spokenPattern = Regex("[\\p{L}\\p{M}\\p{N}]+(?:[ -][\\p{L}\\p{M}\\p{N}]+)*")
    private val protectedWords = setOf("no", "not", "never", "without", "stop", "mg", "mcg", "ml", "units")
    private fun key(text: String) = word.findAll(text).joinToString("") { it.value.lowercase(Locale.ROOT) }

    /** One preferred spelling per line, or a literal spoken alias = spelling. */
    fun normalize(text: String): String? {
        if (text.length > 20000) return null
        val lines = linkedMapOf<String, String>()
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('=').map { it.trim().replace(spaces, " ") }
            if (parts.size > 2 || parts.any { it.length !in 1..MAX_CHARS || it.none(Char::isLetter) ||
                    it.any(Char::isISOControl) }) return null
            val spoken = parts.first()
            if (word.findAll(spoken).count() !in 1..MAX_WORDS) return null
            if (parts.size == 2 && !spoken.matches(spokenPattern)) return null
            val normalized = spoken.lowercase(Locale.ROOT)
            val clean = parts.joinToString(" = ")
            if (lines.put(normalized, clean)?.let { it != clean } == true || lines.size > MAX_ENTRIES) return null
        }
        return lines.values.joinToString("\n")
    }

    private data class Hit(val span: IntRange, val target: String, val score: Double)

    /** Require one clear winner. Long-form text is deliberately left alone. */
    fun review(text: String, dictionary: String): SpellingReview? {
        if (text.isBlank() || dictionary.isBlank() || text.length > 1600) return null
        val lines = normalize(dictionary)?.takeIf { it.isNotEmpty() }?.lines() ?: return null
        val tokens = word.findAll(text).take(161).toList()
        if (tokens.isEmpty() || tokens.size > 160) return null
        val aliases = mutableMapOf<String, String>()
        val names = mutableMapOf<Int, MutableList<Pair<String, String>>>()
        for (line in lines) {
            if ('=' in line) {
                aliases[line.substringBefore(" = ").lowercase(Locale.ROOT)] = line.substringAfter(" = ")
            } else {
                // Never fuzzy-match numbers or symbols such as +, # or a decimal point.
                if (line.any { it.isDigit() || !(it.isLetter() || it == ' ' || it == '-') }) continue
                val compact = key(line)
                if (compact.length >= MIN_LENGTH) names.getOrPut(compact.length) { mutableListOf() }.add(compact to line)
            }
        }
        val work = IntArray(MAX_CHARS + 2)
        var exact = false
        var first: Hit? = null
        var second = 0.0
        var explicit: Hit? = null
        for (i in tokens.indices) {
            val start = tokens[i].range.first
            var guarded = false
            for (j in i until minOf(i + MAX_WORDS, tokens.size)) {
                val end = tokens[j].range.last
                if (end - start + 1 > MAX_CHARS) break
                if (j > i && !separator.matches(text.substring(tokens[j-1].range.last+1, tokens[j].range.first))) break
                val span = start..end
                val raw = text.substring(span)
                val lower = raw.lowercase(Locale.ROOT)
                val replacement = aliases[lower]
                if (replacement != null && replacement != raw) {
                    if (explicit != null) return null
                    explicit = Hit(span, replacement, 1.0)
                }
                val token = tokens[j].value
                guarded = guarded || token.any(Char::isDigit) || token.lowercase(Locale.ROOT) in protectedWords
                if (exact || explicit != null || names.isEmpty() || guarded) continue
                val observed = key(raw)
                if (observed.length !in 4..MAX_CHARS) continue
                for ((size, candidates) in names) {
                    val longest = max(size, observed.length)
                    if (abs(size - observed.length) * 100 > 38 * longest) continue
                    for ((name, spelling) in candidates) {
                        if (raw.equals(spelling, ignoreCase = true)) {
                            exact = true
                            break
                        }
                        val distance = edits(observed, name, longest * 38 / 100, work)
                        val score = 1.0 - distance.toDouble() / longest
                        if (score < .62) continue
                        val best = first
                        if (best == null || score > best.score) {
                            if (best != null && (best.target != spelling || !overlaps(best.span, span))) {
                                second = max(second, best.score)
                            }
                            first = Hit(span, spelling, score)
                        } else if (best.target != spelling || !overlaps(best.span, span)) second = max(second, score)
                    }
                }
            }
        }
        val best = explicit ?: first?.takeIf { !exact && it.score >= .72 && it.score - second >= .10 } ?: return null
        return SpellingReview(text, best.span, best.target)
    }

    private fun overlaps(a: IntRange, b: IntRange) = a.first <= b.last && b.first <= a.last

    // Banded Levenshtein, one reused row. No allocation in the comparison loop.
    private fun edits(a: String, b: String, limit: Int, row: IntArray): Int {
        val over = limit + 1
        for (j in 0..b.length) row[j] = j
        for (i in 1..a.length) {
            val lo = max(1, i - limit)
            val hi = minOf(b.length, i + limit)
            var diagonal = row[lo-1]
            row[lo-1] = if (lo == 1) i else over
            var minimum = over
            for (j in lo..hi) {
                val prev = row[j]
                row[j] = minOf(row[j-1]+1, prev+1, diagonal + if (a[i-1] == b[j-1]) 0 else 1)
                diagonal = prev
                minimum = minOf(minimum, row[j])
            }
            if (minimum > limit) return over
            row[hi+1] = over
        }
        return row[b.length]
    }
}
