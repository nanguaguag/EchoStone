package com.melonhu.echovault.storage

/**
 * Counts meaningful spoken units (CJK ideographs/kana/hangul + alphanumeric words),
 * strictly ignoring punctuation, symbols, and whitespace.
 */
internal object TranscriptTextMetrics {
    fun count(text: String?): Int {
        if (text.isNullOrBlank()) return 0
        var count = 0
        var inLatinWord = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val step = Character.charCount(cp)
            if (isCjk(cp)) {
                if (inLatinWord) {
                    count++
                    inLatinWord = false
                }
                count++
            } else if (Character.isLetterOrDigit(cp)) {
                inLatinWord = true
            } else if (cp == '\''.code && inLatinWord && i + step < text.length &&
                Character.isLetterOrDigit(text.codePointAt(i + step))
            ) {
                // Keep contractions like "don't" or "I'm" as one word.
            } else {
                if (inLatinWord) {
                    count++
                    inLatinWord = false
                }
            }
            i += step
        }
        if (inLatinWord) count++
        return count
    }

    private fun isCjk(cp: Int): Boolean =
        (cp in 0x4E00..0x9FFF) ||
            (cp in 0x3400..0x4DBF) ||
            (cp in 0xF900..0xFAFF) ||
            (cp in 0x3040..0x30FF) ||
            (cp in 0xAC00..0xD7AF) ||
            (cp in 0x20000..0x2FA1F)
}
