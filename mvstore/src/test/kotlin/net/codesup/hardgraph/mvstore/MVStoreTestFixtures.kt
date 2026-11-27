/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.api.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.api.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.api.meta.ClassRegistryBuilder
import net.codesup.hardgraph.api.meta.persistent.fixedClassRegistryVersionId
import net.codesup.hardgraph.api.store.ByteStore
import net.codesup.hardgraph.api.store.StorePartition
import net.codesup.hardgraph.api.store.StoredType
import net.codesup.hardgraph.api.store.VersionId
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.VersionedReceipt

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
