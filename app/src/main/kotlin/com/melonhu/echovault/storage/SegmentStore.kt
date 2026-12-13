package com.melonhu.echovault.storage

/** Synchronous repository. The caller owns I/O dispatch. */
internal interface SegmentStore : AutoCloseable {
    fun insert(record: SegmentRecord): Long
    fun markTierMigrated(segmentUuid: String, relativePath: String, sizeBytes: Long? = null): Boolean
    fun queryRange(startInclusiveMs: Long, endExclusiveMs: Long): List<SegmentRecord>
    fun queryExpired(beforeMs: Long): List<SegmentRecord>
    fun deleteByIds(ids: Collection<Long>): Int
    fun recentSegments(limit: Int): List<SegmentRecord>
    fun countByTier(tier: StorageTier): Long
    fun setFlags(id: Long, flags: Int): Boolean
    fun findById(id: Long): SegmentRecord?
    fun pathsInTier(tier: StorageTier): Set<String>
    fun isEvicted(uuid: String): Boolean
    fun evictIfVerified(id: Long, cutoffMs: Long, preparePayload: () -> Unit): Boolean

    override fun close() = Unit
}
