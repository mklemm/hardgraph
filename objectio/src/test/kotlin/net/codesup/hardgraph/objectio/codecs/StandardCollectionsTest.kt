/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.VersionId
import com.sun.net.httpserver.Headers
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.codecs.impl.InlineSequenceObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ProviderId
import kotlin.reflect.KClass
import java.time.DayOfWeek
import java.util.Collections
import java.util.EnumMap
import java.util.EnumSet
import java.util.IdentityHashMap
import java.util.Properties
import java.util.TreeMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentHashMap.KeySetView
import kotlin.enums.EnumEntries
import kotlin.enums.enumEntries
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Exercises reconstruction of standard collection implementations, including collections that
 * need runtime element or key types.
 */
@OptIn(ExperimentalUnsignedTypes::class)
class StandardCollectionsTest {
    data class EmptyEnumCollections(val days: EnumSet<DayOfWeek>, val labels: EnumMap<DayOfWeek, String>)

    data class KeySetHolder(val keys: KeySetView<String, Boolean>)

    @Test
    fun sequenceBuilderReceivesBothClassArgumentsAndOnlyTheElementPayloadSlot() {
        val type = KeySetView::class
        val factory = InlineSequenceObjectBuilderStrategy.factory(type)
        val inputs = mutableListOf<BuilderInput>()
        testClasses {
            valueClass(type) {
                setObjectBuilderFactory(object : ObjectBuilderFactory<KeySetView<*, *>> by factory {
                    override fun objectBuilder(classLayout: ClassLayout<KeySetView<*, *>>): ObjectBuilder<KeySetView<*, *>> {
                        val delegate = factory.objectBuilder(classLayout)
                        return object : ObjectBuilder<KeySetView<*, *>> by delegate {
                            override fun beginObject(input: BuilderInput) {
                                inputs.add(input)
                                delegate.beginObject(input)
                            }
                        }
                    }
                })
            }
            referenceClass<KeySetHolder>()
        }.use { (session) ->
            val keys = ConcurrentHashMap.newKeySet<String>().apply { add("key") }
            val restored = session.get(session.put(KeySetHolder(keys)), KeySetHolder::class)
            assertEquals(keys, restored.keys)
            val input = inputs.single()
            assertEquals(listOf(String::class, Boolean::class), input.typeArguments.map { it.codec.valueClass })
            assertEquals(listOf(String::class), input.payloadArguments.map { it.codec.valueClass })
        }
    }

    @Test
    fun reopensEmptyEnumCollectionsWithDelegatingBuilders() {
        val objects = mutableMapOf<VersionId, StoredObject>()
        val metadata = mutableMapOf<VersionId, StoredObject>()
        val heads = mutableMapOf<String, VersionId>()
        val built = mutableListOf<KClass<*>>()

        fun <T : Any> delegatingFactory(type: KClass<T>): ObjectBuilderFactory<T> {
            val factory = InlineSequenceObjectBuilderStrategy.factory(type)
            return object : ObjectBuilderFactory<T> by factory {
                override val providerId = ProviderId("test.delegating." + type.java.name)
                override fun objectBuilder(classLayout: ClassLayout<T>): ObjectBuilder<T> {
                    val delegate = factory.objectBuilder(classLayout)
                    return object : ObjectBuilder<T> by delegate {
                        override fun build(): T = delegate.build().also { built.add(type) }
                    }
                }
            }
        }

        val setFactory = delegatingFactory(EnumSet::class)
        val mapFactory = delegatingFactory(EnumMap::class)
        val id = MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore {
                valueClass(EnumSet::class) { setObjectBuilderFactory(setFactory) }
                valueClass(EnumMap::class) { setObjectBuilderFactory(mapFactory) }
                referenceClass<EmptyEnumCollections>()
            }.session().use { session ->
                session.put(EmptyEnumCollections(EnumSet.noneOf(DayOfWeek::class.java), EnumMap(DayOfWeek::class.java)))
                    .also { session.commit() }
            }
        }
        MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore {
                builderProvider(requireNotNull(setFactory.providerId), EnumSet::class) { setFactory }
                builderProvider(requireNotNull(mapFactory.providerId), EnumMap::class) { mapFactory }
            }.session().use { session ->
                val restored = session.get(id, EmptyEnumCollections::class)
                assertEquals(1, built.count { it == EnumSet::class })
                assertEquals(1, built.count { it == EnumMap::class })
                assertEquals(emptySet(), restored.days)
                assertEquals(emptyMap(), restored.labels)
                restored.days.add(DayOfWeek.FRIDAY)
                restored.labels[DayOfWeek.MONDAY] = "Monday"
                assertEquals(setOf(DayOfWeek.FRIDAY), restored.days)
                assertEquals("Monday", restored.labels[DayOfWeek.MONDAY])
            }
        }
    }

    @Test
    fun roundTripsStandardIterableImplementations() {
        testClasses { referenceClass<Sequences>() }.use { (session) ->
            val lists = listOf(
                emptyList(),
                listOf(null),
                listOf("first", null),
                java.util.List.of("first", "second", "third"),
                buildList { add("first"); add(null) },
                Collections.unmodifiableList(listOf("first", null)),
                arrayListOf("unused", "first", null).subList(1, 3),
                listOf("first", null).asReversed(),
            )
            val queue = ArrayBlockingQueue(4, false, listOf(3, 1, 2))
            val keys = ConcurrentHashMap.newKeySet<String>().apply { add("key") }
            for (list in lists) {
                val input = Sequences(
                    list, queue, ArrayDeque(list), 9 downTo 1 step 2, 2u..4u, uintArrayOf(0u, UInt.MAX_VALUE),
                    EnumSet.noneOf(DayOfWeek::class.java), EnumSet.of(DayOfWeek.MONDAY), keys,
                )
                val restored = session.get(session.put(input), Sequences::class)
                assertEquals(list, restored.list)
                assertEquals(list.javaClass, restored.list.javaClass)
                assertEquals(input.queue.toList(), restored.queue.toList())
                assertEquals(input.deque.toList(), restored.deque.toList())
                assertEquals(input.progression.toList(), restored.progression.toList())
                assertEquals(input.range, restored.range)
                assertEquals(input.unsigned.toList(), restored.unsigned.toList())
                assertEquals(input.empty, restored.empty)
                assertEquals(input.days, restored.days)
                assertEquals(keys, restored.keys)
                assertEquals(true, restored.keys.mappedValue)
            }
            val range = 4..7
            assertEquals(range, session.get(session.put(range), IntRange::class))
        }
    }

    @Test
    fun roundTripsStandardMapImplementations() {
        testClasses { referenceClass<Maps>() }.use { (session) ->
            val properties = Properties().apply { setProperty("name", "hardgraph") }
            val headers = Headers().apply {
                add("x-test", "first")
                add("x-test", "second")
            }
            val maps = listOf(
                emptyMap(),
                mapOf("key" to null),
                java.util.Map.of("key", 1, "other", 2),
                buildMap { put("key", null) },
                Collections.unmodifiableMap(linkedMapOf("key" to null)),
            )
            for (map in maps) {
                val input = Maps(
                    map, TreeMap(mapOf(3 to null, 1 to "first")), properties, Headers.of(headers),
                    EnumMap(DayOfWeek::class.java),
                    EnumMap<DayOfWeek, String?>(DayOfWeek::class.java).apply { put(DayOfWeek.FRIDAY, null) },
                )
                val restored = session.get(session.put(input), Maps::class)
                assertEquals(input, restored)
                assertEquals(map.javaClass, restored.map.javaClass)
                assertEquals(listOf(1, 3), restored.sorted.keys.toList())
                restored.empty[DayOfWeek.MONDAY] = "typed empty map"
                assertEquals("typed empty map", restored.empty[DayOfWeek.MONDAY])
            }
            assertEquals(properties, session.get(session.put(properties), Properties::class))
        }
    }

    @Test
    fun preservesEqualButDistinctKeysInAnIdentityHashMap() {
        testClasses { referenceClass<IdentityKeys>() }.use { (session) ->
            val input = IdentityKeys(IdentityHashMap<Key, String>().apply {
                put(Key(1), "first")
                put(Key(1), "second")
            })
            val restored = session.get(session.put(input), IdentityKeys::class)
            assertEquals(2, restored.map.size)
            assertEquals(setOf("first", "second"), restored.map.values.toSet())
        }
    }

    @Test
    fun restoresFactoryProducedCollectionsWithAFreshRegistry() {
        val objects = mutableMapOf<VersionId, StoredObject>()
        val metadata = mutableMapOf<VersionId, StoredObject>()
        val heads = mutableMapOf<String, VersionId>()
        val input = Views(
            Collections.unmodifiableList(listOf("first", "second")),
            linkedMapOf("first" to 1, "second" to 2).reversed(),
            intArrayOf(3, 1, 2).asList(),
            enumEntries<DayOfWeek>(),
        )
        val id = MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore { referenceClass<Views>() }.session().use { session ->
                session.put(input).also { session.commit() }
            }
        }
        MemoryStore(objects, metadata, heads).use { store ->
            store.objectStore().session().use { session ->
                val restored = session.get(id, Views::class)
                assertEquals(input.list, restored.list)
                assertEquals(input.map.entries.toList(), restored.map.entries.toList())
                assertEquals(input.list.javaClass, restored.list.javaClass)
                assertEquals(input.map.javaClass, restored.map.javaClass)
                assertEquals(input.numbers, restored.numbers)
                assertEquals(input.numbers.javaClass, restored.numbers.javaClass)
                assertEquals(input.days, restored.days)
            }
        }
    }

    data class Sequences(
        val list: List<String?>,
        val queue: ArrayBlockingQueue<Int>,
        val deque: ArrayDeque<String?>,
        val progression: IntProgression,
        val range: UIntRange,
        val unsigned: UIntArray,
        val empty: EnumSet<DayOfWeek>,
        val days: EnumSet<DayOfWeek>,
        val keys: KeySetView<String, Boolean>,
    )

    data class Maps(
        val map: Map<String, Int?>,
        val sorted: TreeMap<Int, String?>,
        val properties: Properties,
        val headers: Headers,
        val empty: EnumMap<DayOfWeek, String?>,
        val days: EnumMap<DayOfWeek, String?>,
    )

    data class Key(val id: Int)
    data class IdentityKeys(val map: IdentityHashMap<Key, String>)
    data class Views(
        val list: List<String>,
        val map: Map<String, Int>,
        val numbers: List<Int>,
        val days: EnumEntries<DayOfWeek>,
    )
}
