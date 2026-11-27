/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.persistent.fixedClassRegistryVersionId
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.store.MVStoreByteStoreTest.VersionedReceipt

internal fun storedLayoutIds(store: ByteStore): Set<VersionId> =
    store.session().use { session ->
        session.loadAll(StoredType(fixedClassRegistryVersionId), StorePartition.Meta)
            .map { it.first }.toSet()
    }

internal fun ClassRegistryBuilder.registerOriginalReceiptLayout() {
    val constructorFactory = ValueConstructorObjectBuilderStrategy().factory(VersionedReceipt::class)
    referenceClass(VersionedReceipt::class) {
        setObjectBuilderFactory(object : ObjectBuilderFactory<VersionedReceipt> by constructorFactory {
            override fun resolveProperties() = setOf(VersionedReceipt::number)
        })
    }
}
