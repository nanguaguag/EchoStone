package com.melonhu.echovault

import com.melonhu.echovault.core.ai.WordPiece
import com.melonhu.echovault.storage.HybridSearchEngine
import org.junit.Assert.*
import org.junit.Test

class HybridVectorSearchTest {
    @Test
    fun rankingDeduplicatesAndPreservesAgreement() {
        assertEquals(listOf(2, 1, 3), HybridSearchEngine.fuse(listOf(1, 2, 1), listOf(2, 3)))
        assertEquals(listOf(1, 2), HybridSearchEngine.fuse(listOf(1, 2), emptyList()))
    }

    @Test
    fun mixedChineseWordPiecesAndBound() {
        val pieces = WordPiece(listOf("[CLS]", "[SEP]", "[UNK]", "回", "响", "ab", "##c")
            .mapIndexed { i, token -> token to i.toLong() }.toMap())
        assertArrayEquals(longArrayOf(0, 3, 4, 5, 6, 2, 1), pieces.encode("回响 ABC ?"))
        assertEquals(512, pieces.encode("回".repeat(600)).size)
    }
}
