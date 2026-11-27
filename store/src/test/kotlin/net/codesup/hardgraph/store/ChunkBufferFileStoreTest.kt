/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.persistent.getStoredTypeRefs
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.getVersionId
import org.h2.mvstore.MVStore
import org.h2.mvstore.WriteBuffer
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** Verifies buffer ownership and compatibility of files written with the extended pool. */
class ChunkBufferFileStoreTest {
    @TempDir lateinit var directory: Path

    @Test
    fun concurrentReturnsKeepOneLargeBufferAndCheckoutsHaveExclusiveOwnership() {
        val file = ChunkBufferFileStore(16 * 1024)
        file.open(directory.resolve("pool.mv").toString(), false, null)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val size = 6 * 1024 * 1024
            val buffers = List(2) { WriteBuffer().limit(size).position(size) }
            val barrier = CyclicBarrier(2)
            val releases = buffers.map { buffer ->
                workers.submit {
                    barrier.await(10, TimeUnit.SECONDS)
                    file.releaseWriteBuffer(buffer)
                }
            }
            releases.forEach { it.get(15, TimeUnit.SECONDS) }

            val checkouts = (1..2).map { marker ->
                workers.submit<WriteBuffer> {
                    barrier.await(10, TimeUnit.SECONDS)
                    val buffer = file.writeBuffer
                    assertEquals(0, buffer.position())
                    assertEquals(buffer.capacity(), buffer.limit())
                    buffer.putInt(marker)
                    barrier.await(10, TimeUnit.SECONDS)
                    assertEquals(marker, buffer.buffer.getInt(0))
                    buffer
                }
            }.map { it.get(15, TimeUnit.SECONDS) }
            assertNotSame(checkouts.first(), checkouts.last())
            val reused = checkouts.single { it in buffers }
            assertEquals(size, reused.capacity())
            checkouts.forEach(file::releaseWriteBuffer)
        } finally {
            workers.shutdownNow()
            file.close()
        }
    }

    @Test
    fun oversizeChunksAreDiscardedAndSmallBuffersStillUseTheStockPool() {
        val file = ChunkBufferFileStore(16 * 1024)
        file.open(directory.resolve("bounds.mv").toString(), false, null)
        try {
            val small = WriteBuffer(4096)
            file.releaseWriteBuffer(small)
            file.releaseWriteBuffer(WriteBuffer(16 * 1024 * 1024 + 1))
            assertSame(small, file.writeBuffer)
            assertTrue(file.writeBuffer.capacity() <= 4 * 1024 * 1024)
        } finally {
            file.close()
        }
    }

    @Test
    fun stockMVStoreReadsHardgraphRecordsAfterSuccessiveLargeCommits() {
        val path = directory.resolve("large-chunks.mv")
        val type = StoredType(VersionId(UUID.randomUUID()))
        val ids = List(24) { VersionId(UUID.randomUUID()) }
        fun payload(index: Int) = ByteArray(1024 * 1024) { (it + index).toByte() }
        MVStoreByteStore(path).use { bytes ->
            for (batch in ids.indices.chunked(6)) {
                bytes.session().use { session ->
                    batch.forEach { session.store(ids[it], type, payload(it)) }
                    session.commit()
                }
            }
        }
        MVStore.Builder().fileName(path.toString()).readOnly().open().use { database ->
            val transactions = TransactionStore(database).also { it.init() }
            val tx = transactions.begin()
            try {
                val rows = tx.openMap("hardgraph.objects.v14.tx", VersionKeyType(), ByteArrayDataType.INSTANCE)
                assertEquals(ids.size, rows.size)
                ids.forEachIndexed { index, id ->
                    val row = checkNotNull(rows[VersionKeyType.encode(id)])
                    val record = MVRecordFormat.decode(id, row)
                    assertContentEquals(row.copyOf(row.size - record.bytes.size), record.mvRecordHeader())
                    val source = ByteBufferDataSource(row)
                    source.getByte() // Record version
                    assertFalse(source.getBoolean())
                    assertEquals(0L, source.getLong())
                    assertEquals(0, source.getInt())
                    assertEquals(type.typeId, source.getVersionId())
                    assertEquals(type.arguments, source.getStoredTypeRefs())
                    assertContentEquals(payload(index), ByteArray(source.remaining).also { source.getBytes(it) })
                }
            } finally {
                tx.rollback()
            }
        }
    }
}
