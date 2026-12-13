package com.maktabah.utils

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import com.maktabah.models.SnippetResult

val arabicDigits = listOf("٠", "١", "٢", "٣", "٤", "٥", "٦", "٧", "٨", "٩")

private val SPAN_REGEX = Regex("<[^>]*>")
private val WHITESPACE_REGEX = Regex("\\s+")
private val PUNCT_REGEX = Regex("[\\s\\p{Punct}]+")

fun Char.isArabicHarakat(): Boolean {
    val v = this.code
    return v in 0x0610..0x061A ||
        v in 0x064B..0x065F ||
        v == 0x0670 ||
        v in 0x06D6..0x06DC ||
        v in 0x06DF..0x06E8 ||
        v in 0x06EA..0x06ED ||
        v == 0x08D4 ||
        v in 0x08D6..0x08E1 ||
        v in 0x08E3..0x08FF
}

fun String.normalizeArabic(removeDiacritics: Boolean = true): String {
    val sb = StringBuilder(this.length)
    for (char in this) {
        val v = char.code

        if (removeDiacritics && char.isArabicHarakat()) continue
        if (v == 0x0640) continue // Tatweel

        when (v) {
            0x0623, 0x0625, 0x0622, 0x0671 -> {
                sb.append('\u0627') // Alif
            }
            0x0629 -> {
                sb.append('\u0647')
            }
            0x0649 -> {
                sb.append('\u064A')
            }
            0x060C -> {
                sb.append(',') // Arabic comma to English comma
            }
            else -> {
                sb.append(char)
            }
        }
    }
    return sb.toString()
}

fun String.removingHarakat(): String = this.filter { !it.isArabicHarakat() }

/**
 * Checks whether the first non-whitespace character in this string is an Arabic character.
 */
fun String.startsWithArabic(): Boolean {
    val firstChar = this.firstOrNull { !it.isWhitespace() } ?: return false
    val code = firstChar.code
    return code in 0x0600..0x06FF ||
        code in 0x0750..0x077F ||
        code in 0x08A0..0x08FF ||
        code in 0xFB50..0xFDFF ||
        code in 0xFE70..0xFEFF
}

/**
 * Checks the first strong letter of the text/paragraph to determine if it is RTL (Arabic, Hebrew, etc.).
 * Returns `true` if RTL or empty/neutral, and `false` if LTR.
 */
fun CharSequence.isParagraphRTL(): Boolean {
    var i = 0
    val len = length
    while (i < len) {
        val codePoint = java.lang.Character.codePointAt(this, i)
        i += java.lang.Character.charCount(codePoint)

        if (java.lang.Character.isWhitespace(codePoint) || java.lang.Character.isIdentifierIgnorable(codePoint)) {
            continue
        }

        val type = java.lang.Character.getType(codePoint)
        val isLetter = type == java.lang.Character.UPPERCASE_LETTER.toInt() ||
            type == java.lang.Character.LOWERCASE_LETTER.toInt() ||
            type == java.lang.Character.TITLECASE_LETTER.toInt() ||
            type == java.lang.Character.MODIFIER_LETTER.toInt() ||
            type == java.lang.Character.OTHER_LETTER.toInt()

        if (isLetter) {
            return (codePoint in 0x0590..0x08FF) ||
                (codePoint in 0xFB1D..0xFDFF) ||
                (codePoint in 0xFE70..0xFEFF) ||
                (codePoint in 0x10800..0x1EFFF)
        }
    }
    return true
}

/**
 * Builds an [AnnotatedString] with per-paragraph RTL/LTR alignment and text direction.
 */
fun String.toAutoDirectionAnnotatedString(): AnnotatedString {
    if (isEmpty()) return AnnotatedString("")
    val builder = AnnotatedString.Builder(this)
    var start = 0
    val len = length
    while (start < len) {
        val nextNewline = indexOf('\n', start)
        val end = if (nextNewline != -1) nextNewline + 1 else len
        val paragraphText = if (nextNewline != -1) substring(start, nextNewline) else substring(start)
        val isRtl = paragraphText.isParagraphRTL()
        builder.addStyle(
            style = ParagraphStyle(
                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left,
                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
            ),
            start = start,
            end = end
        )
        start = end
    }
    return builder.toAnnotatedString()
}

fun String.convertToArabicDigits(): String {
    val builder = java.lang.StringBuilder(this.length)
    for (char in this) {
        if (char in '0'..'9') {
            builder.append(arabicDigits[char - '0'])
        } else {
            builder.append(char)
        }
    }
    return builder.toString()
}

fun String.stripSpanTags(): String = replace(SPAN_REGEX, "")

// ─── Honorific replacement dengan range tracking ───────────────────────────


val HONORIFIC_PHRASES =
    listOf(
        "صلى الله عليه وسلم" to "\uFDFA",
        "رحمهم الله" to "\uFD4F",
        "رحمه الله" to "\uFD40",
        "رضي الله عنهما" to "\uFD44",
        "رضي الله عنهم" to "\uFD43",
        "رضي الله عنها" to "\uFD42",
        "رضي الله عنه" to "\uFD41",
        "سبحانه وتعالى" to "\uFDFE",
        "تبارك وتعالى" to "\uFD4E",
        "عليهم السلام" to "\uFD48",
        "عليها السلام" to "\uFD4D",
        "عليه السلام" to "\uFD47",
        "عز وجل" to "\uFDFF",
    )

/**
 * Buat versi teks tanpa harakat, sekaligus simpan mapping offset
 * dari posisi normalized → posisi di teks asli (UTF-16 units).
 */
private fun String.normalizedHonorificSearchText(): Pair<String, IntArray> {
    val sb = StringBuilder(length)
    // normalizedToOriginal[i] = offset UTF-16 di string asli untuk karakter normalized ke-i
    val offsets = ArrayList<Int>(length)
    var originalOffset = 0
    for (ch in this) {
        val charLen = ch.toString().length // selalu 1 untuk BMP; surrogate pairs = 2
        if (!ch.isArabicHarakat()) {
            offsets.add(originalOffset)
            sb.append(ch)
        }
        originalOffset += charLen
    }
    offsets.add(originalOffset) // sentinel untuk end-of-string
    return sb.toString() to offsets.toIntArray()
}

fun String.replacingHonorificPhrasesWithEvents(): HonorificReplacementResult {
    val (normalized, offsets) = normalizedHonorificSearchText()

    data class Match(
        val normalizedStart: Int, // idx di normalized string
        val normalizedEnd: Int, // idx di normalized string (exclusive)
        val originalStart: Int, // offset di teks asli
        val originalEnd: Int,
        val glyph: String,
    )

    val matches = mutableListOf<Match>()
    var searchStart = 0

    while (searchStart < normalized.length) {
        var best: Match? = null
        for ((phrase, glyph) in HONORIFIC_PHRASES) {
            val idx = normalized.indexOf(phrase, searchStart)
            if (idx < 0) continue
            if (best == null || idx < best.normalizedStart) {
                best =
                    Match(
                        normalizedStart = idx,
                        normalizedEnd = idx + phrase.length,
                        originalStart = offsets[idx],
                        originalEnd = offsets[idx + phrase.length],
                        glyph = glyph,
                    )
            }
        }
        if (best == null) break
        matches.add(best)
        searchStart = best.normalizedEnd // lanjut setelah frasa yang di-match
    }

    if (matches.isEmpty()) return HonorificReplacementResult(this, this, emptyList())

    val finalText = StringBuilder(length)
    val events = mutableListOf<HonorificReplacementEvent>()
    var cursor = 0
    val nsThis = this

    for (m in matches) {
        if (cursor < m.originalStart) finalText.append(nsThis, cursor, m.originalStart)
        finalText.append(m.glyph)
        events.add(HonorificReplacementEvent(m.originalStart, m.originalEnd, m.glyph.length))
        cursor = m.originalEnd
    }
    if (cursor < nsThis.length) finalText.append(nsThis, cursor, nsThis.length)

    return HonorificReplacementResult(this, finalText.toString(), events)
}

// ─── Range diacritics ↔ plain ─────────────────────────────────────────────

/**
 * Hitung range equivalen di teks *tanpa* harakat,
 * dari [com.maktabah.ui.annotation.AnnotationCoordinator.calculateBothRanges]
 * di [sourceTextWithHarakat].
 *
 * Mengembalikan (start, length) dalam unit UTF-16.
 */
fun calculateRangeWithoutHarakat(
    sourceStart: Int,
    sourceLength: Int,
    sourceTextWithHarakat: String,
): Pair<Int, Int> {
    var startOffset = 0
    for (i in 0 until sourceStart) {
        if (!sourceTextWithHarakat[i].isArabicHarakat()) startOffset++
    }
    var selLength = 0
    for (i in sourceStart until sourceStart + sourceLength) {
        if (!sourceTextWithHarakat[i].isArabicHarakat()) selLength++
    }
    return startOffset to selLength
}

/**
 * Dari teks *dengan* harakat (this), temukan range yang cocok
 * dengan [selectedText] (tanpa harakat) mendekati [approxStart].
 *
 * [approxStart] berada dalam koordinat NO-HARAKAT (sourceText yang sudah di-strip),
 * sedangkan [this] adalah teks WITH-HARAKAT (nash asli).
 *
 * Solusi: bangun versi no-harakat dari this + offsetMap ke posisi asli,
 * cari di no-harakat space (koordinat cocok dengan approxStart) dalam radius tertentu,
 * lalu gunakan offsetMap untuk menghasilkan range di with-harakat string.
 *
 * Mengembalikan (start, length) di teks dengan harakat.
 */
fun String.findRangeInOriginal(
    selectedText: String,
    approxStart: Int,
): Pair<Int, Int> {
    val cleanSelected = selectedText.normalizeArabic()
    if (cleanSelected.isEmpty()) return approxStart to selectedText.length

    // Bangun versi no-harakat dari this + offsetMap: noHarakatIdx → withHarakatIdx
    val noHarakatSb = StringBuilder(length)
    val offsetMap = ArrayList<Int>(length + 1)

    for (i in indices) {
        val ch = this[i]
        if (!ch.isArabicHarakat() && ch.code != 0x0640) {
            offsetMap.add(i)
            val normalizedChar = when (ch.code) {
                0x0623, 0x0625, 0x0622, 0x0671 -> '\u0627'
                0x0629 -> '\u0647'
                0x0649 -> '\u064A'
                0x060C -> ','
                else -> ch
            }
            noHarakatSb.append(normalizedChar)
        }
    }
    offsetMap.add(length) // sentinel

    // Cari di no-harakat space (koordinat sama dengan approxStart)
    val noHarakatText = noHarakatSb.toString()
    val totalLen = noHarakatText.length
    val cleanLen = cleanSelected.length
    val radius = 300
    val searchStart = maxOf(0, approxStart - radius)
    val searchEnd = minOf(totalLen, approxStart + cleanLen + radius)

    var foundIdx = -1
    if (searchStart < searchEnd) {
        foundIdx = noHarakatText.indexOf(cleanSelected, searchStart)
        if (foundIdx < 0 || foundIdx >= searchEnd) {
            // tidak ditemukan dalam radius, coba full search
            foundIdx = noHarakatText.indexOf(cleanSelected)
        }
    } else {
        foundIdx = noHarakatText.indexOf(cleanSelected)
    }

    if (foundIdx < 0) return approxStart to selectedText.length

    // Map noHarakat index → withHarakat index via offsetMap
    val mapStart = foundIdx.coerceAtMost(offsetMap.size - 1)
    val mapEnd = (foundIdx + cleanLen).coerceAtMost(offsetMap.size - 1)
    val harakatStart = offsetMap[mapStart]
    val harakatEnd = offsetMap[mapEnd]
    return harakatStart to maxOf(0, harakatEnd - harakatStart)
}

// ─── Lucene Arabic Light10 Stemmer ──────────────────────────────────────────

object ArabicLightStemmer {
    private val prefixStrings = listOf(
        "والله", "وبالله", "فالله", "فبالله",
        "والل", "فالل", "بالل", "كالل", "وللم", "فللم",
        "وال", "فال", "بال", "كال", "لل", "ال"
    ).map { it.removingHarakat() }

    private val suffixStrings = listOf(
        "هما", "تاني", "تَيْن", "كُمَا", "هُمَا",
        "ان", "ات", "ون", "ين", "يه", "ية", "هم", "هن", "كم", "نا", "ها", "وا", "يا", "ك"
    ).map { it.removingHarakat() }

    private fun stemWordToBuffer(input: CharSequence, output: StringBuilder) {
        val clean = StringBuilder(input.length)
        for (i in input.indices) {
            val ch = input[i]
            if (ch.isArabicHarakat() || ch.code == 0x0640) continue

            val valCode = ch.code
            when (valCode) {
                0x0623, 0x0625, 0x0622, 0x0671 -> {
                    clean.append('\u0627')
                }
                0x0629 -> {
                    clean.append('\u0647')
                }
                0x0649 -> {
                    clean.append('\u064A')
                }
                else -> {
                    clean.append(ch)
                }
            }
        }

        var start = 0
        var count = clean.length

        // Prefix trimming
        for (prefix in prefixStrings) {
            val pLen = prefix.length
            if (count - pLen >= 3) {
                var isMatch = true
                for (i in 0 until pLen) {
                    if (clean[0 + i] != prefix[i]) {
                        isMatch = false
                        break
                    }
                }
                if (isMatch) {
                    start += pLen
                    count -= pLen
                    break
                }
            }
        }

        // Suffix trimming
        for (suffix in suffixStrings) {
            val sLen = suffix.length
            if (count - sLen >= 3) {
                var isMatch = true
                for (i in 0 until sLen) {
                    if (clean[start + count - sLen + i] != suffix[i]) {
                        isMatch = false
                        break
                    }
                }
                if (isMatch) {
                    count -= sLen
                    break
                }
            }
        }

        if (count > 0) {
            output.append(clean, start, start + count)
        }
    }

    /**
     * Stems all Arabic words in a given text block in a single pass.
     */
    fun stemText(text: String): String {
        if (text.isEmpty()) return text

        val output = StringBuilder(text.length)
        val currentToken = StringBuilder(32)

        for (i in text.indices) {
            val ch = text[i]
            val valCode = ch.code
            val isArabic = valCode in 0x0600..0x06FF ||
                    valCode in 0x0750..0x077F ||
                    valCode in 0x08A0..0x08FF

            if (isArabic) {
                currentToken.append(ch)
            } else {
                if (currentToken.isNotEmpty()) {
                    stemWordToBuffer(currentToken, output)
                    currentToken.setLength(0)
                }
                output.append(ch)
            }
        }

        if (currentToken.isNotEmpty()) {
            stemWordToBuffer(currentToken, output)
        }

        return output.toString()
    }
}

/**
 * Stems Arabic text using Lucene Light10 algorithm.
 */
fun String.stemArabicLight10(): String = ArabicLightStemmer.stemText(this)

// ─── Arabic Matching Ranges & Snippet Around ──────────────────────────────────

data class RangeWithIndex(
    val range: IntRange,
    val keywordIndex: Int,
    val wordStartIdx: Int = -1,
    val wordEndIdx: Int = -1,
    val isExactOrPrefix: Boolean = false,
)

/**
 * Returns all IntRanges in `this` string that match any of the given Arabic keywords or multi-word phrases,
 * handling Alif, Ta Marbuta/Ha, Alif Maqsura/Ya, diacritics/tatweel stripping, and prefix variations.
 */
fun String.findArabicMatchingRanges(keywords: List<String>): List<IntRange> {
    return findArabicMatchingRangesWithIndex(keywords).map { it.range }
}

fun String.findArabicMatchingRangesWithIndex(keywords: List<String>): List<RangeWithIndex> {
    if (keywords.isEmpty() || this.isEmpty()) return emptyList()

    val normalizedChars = StringBuilder(this.length)
    val indexMap = IntArray(this.length)
    var normCount = 0

    var utf16Offset = 0
    var idx = 0
    while (idx < this.length) {
        val char = this[idx]
        val isDiacritic = char.isArabicHarakat()
        val isTatweel = char.code == 0x0640

        if (isDiacritic || isTatweel) {
            utf16Offset++
            idx++
            continue
        }

        val normalizedChar: Char = when (char.code) {
            0x0623, 0x0625, 0x0622, 0x0671 -> 'ا'
            0x0629 -> 'ه'
            0x0649 -> 'ي'
            else -> char
        }

        if (normCount < indexMap.size) {
            indexMap[normCount] = utf16Offset
        }
        normalizedChars.append(normalizedChar)
        normCount++
        utf16Offset++
        idx++
    }

    val normalizedText = normalizedChars.toString()
    val ranges = mutableListOf<RangeWithIndex>()

    fun coreWord(s: String): String = s.stemArabicLight10()

    fun isExactOrArticleMatch(text: String, query: String): Boolean {
        if (text == query) return true
        val diff = text.length - query.length
        if (diff !in 1..3 || !text.endsWith(query)) return false
        return text.substring(0, diff) in setOf(
            "ال", "و", "ف", "ب", "ك", "ل", "وال", "بال", "فال", "كال", "لل",
        )
    }

    fun normalizeToken(token: CharSequence): String {
        val norm = StringBuilder()
        for (i in token.indices) {
            val ch = token[i]
            if (ch.isArabicHarakat() || ch.code == 0x0640) continue
            when (ch.code) {
                0x0623, 0x0625, 0x0622, 0x0671 -> norm.append('ا')
                0x0629 -> norm.append('ه')
                0x0649 -> norm.append('ي')
                else -> norm.append(ch)
            }
        }
        return norm.toString()
    }

    class TextWord(
        val text: String,
        val core: String,
        val normStartIdx: Int,
        val normEndIdx: Int
    )

    val textWords = mutableListOf<TextWord>()
    var wordStart: Int? = null

    for (idx in normalizedText.indices) {
        val ch = normalizedText[idx]
        if (ch.isWhitespace() || !ch.isLetterOrDigit()) {
            if (wordStart != null) {
                val start = wordStart
                val wordStr = normalizedText.substring(start, idx)
                val core = coreWord(wordStr)
                textWords.add(TextWord(wordStr, core, start, idx))
                wordStart = null
            }
        } else {
            if (wordStart == null) {
                wordStart = idx
            }
        }
    }
    if (wordStart != null) {
        val start = wordStart
        val wordStr = normalizedText.substring(start)
        val core = coreWord(wordStr)
        textWords.add(TextWord(wordStr, core, start, normalizedText.length))
    }

    if (textWords.isEmpty()) return emptyList()

    for ((keywordIndex, keyword) in keywords.withIndex()) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) continue

        val rawTokens = trimmed.split(PUNCT_REGEX).filter { it.isNotEmpty() }
        class QueryWord(val norm: String, val core: String)

        val queryWords = rawTokens.mapNotNull { token ->
            val norm = normalizeToken(token)
            if (norm.isEmpty()) null else QueryWord(norm, coreWord(norm))
        }

        if (queryWords.isEmpty()) continue
        val m = queryWords.size

        if (m <= textWords.size) {
            for (i in 0..textWords.size - m) {
                var sequenceMatches = true
                var isExactOrPrefix = true
                for (j in 0 until m) {
                    val tw = textWords[i + j]
                    val qw = queryWords[j]
                    if (tw.text != qw.norm && tw.core != qw.core && tw.text != qw.core && tw.core != qw.norm) {
                        sequenceMatches = false
                        break
                    }
                    if (!isExactOrArticleMatch(tw.text, qw.norm)) isExactOrPrefix = false
                }

                if (sequenceMatches) {
                    val firstWord = textWords[i]
                    val lastWord = textWords[i + m - 1]

                    val normStartIdx = firstWord.normStartIdx
                    val normEndIdx = lastWord.normEndIdx

                    if (normStartIdx < normCount) {
                        val rawUtf16Start = indexMap[normStartIdx]
                        val rawUtf16End = if (normEndIdx < normCount) {
                            indexMap[normEndIdx]
                        } else {
                            utf16Offset
                        }

                        if (rawUtf16End > rawUtf16Start) {
                            val range = IntRange(rawUtf16Start, rawUtf16End - 1)
                            if (!ranges.any { it.range == range && it.keywordIndex == keywordIndex }) {
                                ranges.add(
                                    RangeWithIndex(
                                        range = range,
                                        keywordIndex = keywordIndex,
                                        wordStartIdx = i,
                                        wordEndIdx = i + m - 1,
                                        isExactOrPrefix = isExactOrPrefix,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    ranges.sortBy { it.range.first }
    return ranges
}

private data class SnippetWindow(
    val range: IntRange,
    val score: Int,
)

/** Returns up to three high-signal, non-overlapping snippets around matching clusters. */
fun String.snippetAround(keywords: List<String>, contextLength: Int = 60): SnippetResult {
    val hits = findArabicMatchingRangesWithIndex(keywords).sortedBy { it.range.first }
    if (hits.isEmpty()) return fallbackPrefixSnippet(contextLength)
    return buildMultiWindowSnippet(buildAroundWindows(hits, contextLength), contextLength)
}

private fun String.buildAroundWindows(
    sortedHits: List<RangeWithIndex>,
    contextLength: Int,
): List<SnippetWindow> {
    val windows = mutableListOf<SnippetWindow>()
    val maxSpan = contextLength * 2
    var i = 0

    while (i < sortedHits.size) {
        val start = sortedHits[i].range.first
        var endExclusive = sortedHits[i].range.last + 1
        var keywordMask = 1L shl sortedHits[i].keywordIndex.coerceAtMost(62)
        var exactBonus = if (sortedHits[i].isExactOrPrefix) 1 else 0
        var j = i + 1

        while (j < sortedHits.size) {
            val nextEnd = sortedHits[j].range.last + 1
            if (nextEnd - start > maxSpan) break
            endExclusive = nextEnd
            keywordMask = keywordMask or (1L shl sortedHits[j].keywordIndex.coerceAtMost(62))
            if (sortedHits[j].isExactOrPrefix) exactBonus++
            j++
        }

        windows += SnippetWindow(
            range = start until endExclusive,
            score = java.lang.Long.bitCount(keywordMask) * 1000 + exactBonus * 100,
        )
        i = j
    }

    return windows
}

private fun String.fallbackPrefixSnippet(contextLength: Int): SnippetResult {
    val limit = minOf(length, (contextLength * 2).coerceAtLeast(0))
    val text = substring(0, limit)
        .replace("\\n", " ")
        .replace("\n", " ")
        .replace("\r", " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    return SnippetResult(text = text, remainingCount = 0)
}

private fun String.buildSnippetString(target: IntRange, contextLength: Int): String {
    val targetEndExclusive = target.last + 1
    var start = maxOf(0, target.first - contextLength)
    var end = minOf(length, targetEndExclusive + contextLength)

    if (start > 0) {
        val spaceIndex = lastIndexOf(' ', start)
        if (spaceIndex >= 0) start = spaceIndex + 1
    }
    if (end < length) {
        val spaceIndex = indexOf(' ', end)
        if (spaceIndex >= 0) end = spaceIndex
    }

    var snippet = substring(start, end)
        .replace("\\n", " ")
        .replace("\n", " ")
        .replace("\r", " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    if (start > 0) snippet = "...$snippet"
    if (end < length) snippet = "$snippet..."
    return snippet
}

private fun String.buildMultiWindowSnippet(
    windows: List<SnippetWindow>,
    baseContextLength: Int,
): SnippetResult {
    if (windows.isEmpty()) return fallbackPrefixSnippet(baseContextLength)

    val sorted = windows.sortedWith(compareByDescending<SnippetWindow> { it.score }.thenBy { it.range.first })
    val accepted = mutableListOf<IntRange>()
    val minGap = baseContextLength.coerceAtLeast(0)

    for (window in sorted) {
        val overlaps = accepted.any { existing ->
            window.range.first < existing.last + 1 + minGap &&
                existing.first < window.range.last + 1 + minGap
        }
        if (!overlaps) accepted += window.range
    }

    val selected = accepted.take(3)
    if (selected.isEmpty()) return fallbackPrefixSnippet(baseContextLength)
    val perClusterContext = when (selected.size) {
        1 -> baseContextLength
        2 -> maxOf(25, baseContextLength / 2)
        else -> maxOf(18, baseContextLength / 3)
    }
    val text = selected.joinToString(" ~ ") { buildSnippetString(it, perClusterContext) }
    return SnippetResult(
        text = text,
        remainingCount = (accepted.size - selected.size).coerceAtLeast(0),
    )
}

fun String.snippetNear(
    keywords: List<String>,
    nearDistance: Int,
    contextLength: Int = 60,
): SnippetResult {
    val hits = findArabicMatchingRangesWithIndex(keywords).sortedBy { it.range.first }
    if (hits.isEmpty()) return fallbackPrefixSnippet(contextLength)

    val uniqueKeywordCount = hits.map { it.keywordIndex }.toSet().size
    if (uniqueKeywordCount <= 1) {
        return buildMultiWindowSnippet(buildAroundWindows(hits, contextLength), contextLength)
    }

    val maxAllowedDistance = nearDistance * (uniqueKeywordCount - 1) + 5
    val windows = mutableListOf<SnippetWindow>()
    for (i in hits.indices) {
        var keywordMask = 0L
        var exactMask = 0L
        for (j in i until hits.size) {
            val bit = 1L shl hits[j].keywordIndex.coerceAtMost(62)
            keywordMask = keywordMask or bit
            if (hits[j].isExactOrPrefix) exactMask = exactMask or bit
            if (java.lang.Long.bitCount(keywordMask) != uniqueKeywordCount) continue

            val wordsBetween = maxOf(0, hits[j].wordStartIdx - hits[i].wordEndIdx - 1)
            if (wordsBetween <= maxAllowedDistance) {
                windows += SnippetWindow(
                    range = hits[i].range.first..hits[j].range.last,
                    score = java.lang.Long.bitCount(exactMask) * 1000 - wordsBetween,
                )
            }
            break
        }
    }

    if (windows.isEmpty()) {
        return buildMultiWindowSnippet(listOf(SnippetWindow(hits.first().range, 0)), contextLength)
    }
    return buildMultiWindowSnippet(windows, contextLength)
}

fun String.filterRangesForNearMode(rangesWithIndex: List<RangeWithIndex>, keywordsCount: Int, nearDistance: Int): List<IntRange> {
    if (rangesWithIndex.size < 2 || keywordsCount <= 1) return rangesWithIndex.map { it.range }

    val sortedRanges = rangesWithIndex.sortedBy { it.range.first }
    val uniqueKeywordsCount = sortedRanges.map { it.keywordIndex }.toSet().size
    if (uniqueKeywordsCount <= 1) return emptyList()

    val maxAllowedDistance = nearDistance * (uniqueKeywordsCount - 1) + 5
    val validRanges = mutableSetOf<IntRange>()

    var left = 0
    val countMap = mutableMapOf<Int, Int>()
    var satisfiedTypes = 0

    for (right in sortedRanges.indices) {
        val rightKw = sortedRanges[right].keywordIndex
        val count = countMap.getOrDefault(rightKw, 0)
        countMap[rightKw] = count + 1
        if (countMap[rightKw] == 1) satisfiedTypes++

        while (satisfiedTypes == uniqueKeywordsCount) {
            val leftKw = sortedRanges[left].keywordIndex
            val leftCount = countMap.getOrDefault(leftKw, 0)
            if (leftCount > 1) {
                countMap[leftKw] = leftCount - 1
                left++
            } else {
                break
            }
        }

        if (satisfiedTypes != uniqueKeywordsCount) continue

        val startRange = sortedRanges[left].range
        val endRange = sortedRanges[right].range

        if (startRange == endRange) {
            validRanges.add(startRange)
            continue
        }

        val startBound = startRange.last + 1
        val endBound = endRange.first

        if (startBound <= endBound && endBound <= this.length) {
            val textBetween = this.substring(startBound, endBound)
            val wordsBetween = textBetween.split(WHITESPACE_REGEX).count { it.isNotEmpty() }

            if (wordsBetween <= maxAllowedDistance) {
                for (k in left..right) {
                    validRanges.add(sortedRanges[k].range)
                }
            }
        }
    }

    return sortedRanges.map { it.range }.filter { validRanges.contains(it) }
}



fun String.cleaningLineBreaks(): String {
    val result = StringBuilder(this.length)
    var i = 0
    val len = this.length
    while (i < len) {
        val c = this[i]
        if (c == '\n' || c == '\r') {
            result.append(' ')
        } else if (c == '\\' && i + 1 < len) {
            val next = this[i + 1]
            if (next == 'n' || next == 'r') {
                result.append(' ')
                i++
            } else {
                result.append(c)
                result.append(next)
                i++
            }
        } else {
            result.append(c)
        }
        i++
    }
    return result.toString()
}
