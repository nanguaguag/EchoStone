package com.melonhu.echovault.audio

import com.melonhu.echovault.storage.SegmentRecord

internal class KwsTriggerDetector(private val phrase: String) {
    var flags = 0
        private set

    fun observe(word: String) {
        if (phrase.isNotBlank() && word == phrase) {
            flags = SegmentRecord.FLAG_INSPIRATION or SegmentRecord.FLAG_PINNED
        }
    }

    fun reset() {
        flags = 0
    }
}
