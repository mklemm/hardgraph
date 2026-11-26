/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.store.ServerSession

/**
 * Groups an in-memory test session with its class registry and codecs so tests can inspect both
 * typed values and stored records.
 */
data class TestSession(
    val session: ServerSession,
    val classRegistry: ClassRegistry,
    val codecRegistry: CodecRegistry,
    val context: CodecContext,
) : AutoCloseable by session {
    val recordCount: Int get() = (session.storeSession as MemoryStore.MemorySession).size
}
