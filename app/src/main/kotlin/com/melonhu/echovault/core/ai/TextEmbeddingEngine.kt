package com.melonhu.echovault.core.ai

import com.melonhu.echovault.storage.normalize
import java.text.Normalizer

internal object SearchNative {
    init { System.loadLibrary("echovault_search") }
    external fun create(path: String): Long
    external fun embed(handle: Long, ids: LongArray): FloatArray?
    external fun destroy(handle: Long)
    external fun distance(query: FloatArray, vector: FloatArray): Float
}

internal class WordPiece(private val vocab: Map<String, Long>) {
    fun encode(text: String): LongArray {
        val ids = mutableListOf(vocab.getValue("[CLS]"))
        val value = Normalizer.normalize(text.take(4096).lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        for (token in Regex("\\p{IsHan}|[a-z0-9]+|[^\\s\\p{C}]").findAll(value)) {
            val word = token.value
            val pieces = mutableListOf<Long>()
            var pos = 0
            while (pos < word.length && word.length <= 100) {
                var end = word.length
                while (end > pos) {
                    val key = (if (pos == 0) "" else "##") + word.substring(pos, end)
                    val id = vocab[key]
                    if (id != null) {
                        pieces.add(id)
                        break
                    }
                    end--
                }
                if (end == pos) break
                pos = end
            }
            if (pos == word.length) ids.addAll(pieces) else ids.add(vocab.getValue("[UNK]"))
            if (ids.size >= 511) break
        }
        return (ids.take(511) + vocab.getValue("[SEP]")).toLongArray()
    }
}

internal class TextEmbeddingEngine(models: ModelManager) : AutoCloseable {
    private val tokenizer = WordPiece(models.verified(ModelManager.vocab).readLines()
        .mapIndexed { index, word -> word to index.toLong() }.toMap())
    private var handle = SearchNative.create(models.verified(ModelManager.bge).absolutePath).also { check(it != 0L) }

    fun encode(text: String): FloatArray {
        check(handle != 0L)
        return normalize(checkNotNull(SearchNative.embed(handle, tokenizer.encode(text))))
    }

    override fun close() {
        SearchNative.destroy(handle)
        handle = 0
    }
}
