/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.ClassRegistry
import net.codesup.hardgraph.core.meta.ClassRegistryBuilder
import net.codesup.hardgraph.core.store.ObjectStore
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.defaultConfig

fun testClasses(
    store: ByteStore = MemoryStore(),
    block: ClassRegistryBuilder.() -> Unit = {},
): TestSession = testClasses(store, ClassRegistryBuilder().defaultConfig(block).build())

fun testClasses(store: ByteStore, registry: ClassRegistry): TestSession {
    val codecs = registry.createCodecs()
    val server = ObjectStore(store, registry, codecs)
    val session = server.session()
    return TestSession(session, registry, codecs, session.codecContext)
}
