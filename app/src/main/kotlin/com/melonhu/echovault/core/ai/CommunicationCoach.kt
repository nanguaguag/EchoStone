package com.melonhu.echovault.core.ai

import com.melonhu.echovault.storage.CoachMetric
import com.melonhu.echovault.storage.Utterance

/**
 * Computes deterministic communication coaching metrics (filler words, speech rate,
 * and rapid speaker interruptions) on meeting/interview/call segments.
 */
internal object CommunicationCoach {
    private val cjkFillers = listOf("那个", "就是", "然后", "其实", "嗯", "呃", "啊")
    private val latinFillerRegex = Regex("""\b(um|uh|like|you know|actually)\b""", RegexOption.IGNORE_CASE)

    fun analyzeSegment(segmentUuid: String, day: String, utterances: List<Utterance>): CoachMetric? {
        if (utterances.isEmpty()) return null
        val ordered = utterances.sortedWith(
            compareBy<Utterance> { it.segmentUuid }.thenBy { it.startMs }.thenBy { it.index }
        )
        var fillers = 0
        var totalUnits = 0
        var speechMs = 0L
        var interruptions = 0
        var prev: Utterance? = null

        for (u in ordered) {
            val text = u.text.trim()
            if (text.isEmpty()) continue
            fillers += countFillers(text)
            totalUnits += countSpokenUnits(text)
            speechMs += (u.endMs - u.startMs).coerceAtLeast(100L)
            val previous = prev
            if (previous != null &&
                previous.segmentUuid == u.segmentUuid &&
                !previous.speaker.isNullOrBlank() &&
                !u.speaker.isNullOrBlank() &&
                previous.speaker != "未识别" &&
                u.speaker != "未识别" &&
                previous.speaker != u.speaker
            ) {
                val gap = u.startMs - previous.endMs
                if (gap <= 400L) interruptions++
            }
            prev = u
        }
        if (totalUnits == 0 || speechMs <= 0L) return null
        val cpm = ((totalUnits * 60_000L) / speechMs).toInt().coerceIn(0, 1000)
        val note = buildNote(fillers, cpm, interruptions)
        return CoachMetric(
            segmentUuid = segmentUuid,
            day = day,
            fillerCount = fillers,
            speechRateCpm = cpm,
            interruptions = interruptions,
            coachingNote = note
        )
    }

    internal fun countFillers(text: String): Int {
        var count = 0
        for (token in cjkFillers) {
            var idx = text.indexOf(token)
            while (idx >= 0) {
                count++
                idx = text.indexOf(token, idx + token.length)
            }
        }
        count += latinFillerRegex.findAll(text).count()
        return count
    }

    private fun countSpokenUnits(text: String): Int {
        var cjk = 0
        val latin = StringBuilder()
        for (ch in text) {
            when {
                Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN -> cjk++
                ch.isLetterOrDigit() || ch.isWhitespace() -> latin.append(ch)
                else -> latin.append(' ')
            }
        }
        val words = latin.toString().trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        return cjk + words
    }

    private fun buildNote(fillers: Int, cpm: Int, interruptions: Int): String = buildList {
        if (cpm > 260) add("语速偏快（${cpm}字/分），关键结论处建议稍作停顿")
        else if (cpm in 1..110) add("语速较稳健（${cpm}字/分）")
        if (fillers >= 5) add("口头禅偏多（${fillers}次），可练习用短停顿替代填充词")
        if (interruptions >= 3) add("检测到${interruptions}次紧凑插话切换，建议留出对方完整表达窗口")
        if (isEmpty()) add("表达清晰流畅（${cpm}字/分，填充词${fillers}次）")
    }.joinToString("；")
}
