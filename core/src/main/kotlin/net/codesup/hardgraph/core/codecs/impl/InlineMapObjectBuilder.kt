/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.codecs.DecodedContent
import net.codesup.hardgraph.core.codecs.DecodedValue
import net.codesup.hardgraph.core.codecs.BuilderInput
import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import java.util.IdentityHashMap
import kotlin.reflect.KClass
import kotlin.reflect.full.cast
import kotlin.reflect.full.primaryConstructor

/**
 * Builds a map from decoded entries using the bound key type even for an empty map.
 *
 * @param kClass Map class to instantiate when assembling the decoded entries.
 */
class InlineMapObjectBuilder<T : Any>(private val kClass: KClass<T>) : ObjectBuilder<T> {
    private val entries: MutableMap<Any?, Any?> =
        if (kClass == IdentityHashMap::class) IdentityHashMap() else DecodedMapEntries()

    override fun beginObject(input: BuilderInput) {
        require(input.payloadArguments.size == 2) { "Map builders require key and value types" }
        (entries as? DecodedMapEntries)?.keyClass = input.payloadArguments.first().codec.valueClass
    }

    override fun accept(value: BuilderValue<T>) {
        require(value is BuilderValue.Embedded && value.content is DecodedContent.Group) { "Map builders require a group" }
        val members = value.content.members
        require(members.size == 2) { "Map builders require key and value slots" }
        val key = (members[0] as DecodedValue<*>).value
        require(!entries.containsKey(key)) { "Duplicate map key $key" }
        entries[key] = (members[1] as DecodedValue<*>).value
    }

    override fun build(): T {
        standardMapFactories[kClass]?.let { return kClass.cast(it(entries)) }
        return requireNotNull(kClass.primaryConstructor) {
            "Map type ${kClass.qualifiedName} requires a primary constructor"
        }.call(entries)
    }
}
