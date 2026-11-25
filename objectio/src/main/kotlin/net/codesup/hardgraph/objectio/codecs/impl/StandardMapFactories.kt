package net.codesup.hardgraph.objectio.codecs.impl

import com.sun.net.httpserver.Headers
import java.awt.RenderingHints
import java.util.Collections
import java.util.EnumMap
import java.util.Hashtable
import java.util.IdentityHashMap
import java.util.NavigableMap
import java.util.Properties
import java.util.SequencedMap
import java.util.SortedMap
import java.util.TreeMap
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap
import java.util.concurrent.ConcurrentNavigableMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.jar.Attributes
import javax.print.attribute.standard.PrinterStateReason
import javax.print.attribute.standard.PrinterStateReasons
import javax.print.attribute.standard.Severity
import javax.script.Bindings
import javax.script.SimpleBindings
import javax.swing.UIDefaults
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.typeOf

private typealias MapFactory = (Map<*, *>) -> Map<*, *>

private val immutableHeadersClass = Headers.of("x-example", "value")::class

/** Reconstructs maps from their entries using standard constructor settings. */
internal val standardMapFactories: Map<KClass<*>, MapFactory> = buildMap {
    val linkedMap: MapFactory = { LinkedHashMap(it) }
    val sortedMap: MapFactory = { TreeMap(it) }
    val concurrentSortedMap: MapFactory = { ConcurrentSkipListMap(it) }
    for (type in listOf(Map::class, SequencedMap::class, java.util.AbstractMap::class, LinkedHashMap::class)) {
        put(type, linkedMap)
    }
    for (type in listOf(SortedMap::class, NavigableMap::class, TreeMap::class)) put(type, sortedMap)
    for (type in listOf(ConcurrentNavigableMap::class, ConcurrentSkipListMap::class)) put(type, concurrentSortedMap)
    put(ConcurrentMap::class, { ConcurrentHashMap(it) })
    put(ConcurrentHashMap::class, { ConcurrentHashMap(it) })
    put(HashMap::class, { HashMap(it) })
    put(Hashtable::class, { Hashtable(it) })
    put(IdentityHashMap::class, { IdentityHashMap(it) })
    put(WeakHashMap::class, { WeakHashMap(it) })
    put(EnumMap::class, ::buildEnumMap)

    put(Properties::class, { entries -> Properties().apply { putAll(entries) } })
    put(Attributes::class, { entries ->
        Attributes(entries.size).apply { entries.forEach { (key, value) -> put(key as Attributes.Name, value as String) } }
    })
    put(Headers::class, { Headers(headerEntries(it)) })
    put(immutableHeadersClass, { Headers.of(headerEntries(it)) })
    put(PrinterStateReasons::class, { entries ->
        PrinterStateReasons(entries.map { (key, value) -> (key as PrinterStateReason) to (value as Severity) }.toMap())
    })
    put(RenderingHints::class, { entries ->
        RenderingHints(entries.map { (key, value) -> (key as RenderingHints.Key) to value }.toMap())
    })
    put(UIDefaults::class, { entries ->
        UIDefaults().apply { entries.forEach { (key, value) -> put(key, value) } }
    })
    val bindings: MapFactory = { entries ->
        SimpleBindings(entries.mapKeysTo(linkedMapOf()) { (key, _) -> key as String })
    }
    put(Bindings::class, bindings)
    put(SimpleBindings::class, bindings)

    put(emptyMap<Any?, Any?>()::class, { emptyMap(it, emptyMap<Any?, Any?>()) })
    put(Collections.emptyMap<Any?, Any?>()::class, { emptyMap(it, Collections.emptyMap<Any?, Any?>()) })
    put(Collections.emptyNavigableMap<Int, Int>()::class, { emptyMap(it, Collections.emptyNavigableMap<Int, Int>()) })
    put(Collections.singletonMap(0, 0)::class, { entries ->
        val (key, value) = entries.entries.single()
        Collections.singletonMap(key, value)
    })
    put(java.util.Map.of(0, 0)::class, { java.util.Map.copyOf(it) })
    put(java.util.Map.of(0, 0, 1, 1)::class, { java.util.Map.copyOf(it) })
    put(buildMap { put(0, 0) }::class, { entries -> buildMap { putAll(entries) } })
    put(Collections.unmodifiableMap(mapOf(0 to 0))::class, { Collections.unmodifiableMap(LinkedHashMap(it)) })
    put(Collections.unmodifiableSortedMap(sortedMapOf(0 to 0))::class, { Collections.unmodifiableSortedMap(TreeMap(it)) })
    put(Collections.unmodifiableNavigableMap(TreeMap(mapOf(0 to 0)))::class, {
        Collections.unmodifiableNavigableMap(TreeMap(it))
    })
    put(Collections.unmodifiableSequencedMap(linkedMapOf(0 to 0))::class, {
        Collections.unmodifiableSequencedMap(LinkedHashMap(it))
    })
    put(Collections.synchronizedMap(mapOf(0 to 0))::class, { Collections.synchronizedMap(LinkedHashMap(it)) })
    put(Collections.synchronizedSortedMap(sortedMapOf(0 to 0))::class, { Collections.synchronizedSortedMap(TreeMap(it)) })
    put(Collections.synchronizedNavigableMap(TreeMap(mapOf(0 to 0)))::class, {
        Collections.synchronizedNavigableMap(TreeMap(it))
    })
    put(linkedMapOf(0 to 0).reversed()::class, { entries ->
        val backing = linkedMapOf<Any?, Any?>()
        entries.entries.reversed().forEach { (key, value) -> backing[key] = value }
        backing.reversed()
    })
}

/** Key and value types for standard maps with no declared type parameters. */
internal val fixedMapArgumentTypes: Map<KClass<*>, List<KType>> = mapOf(
    Properties::class to listOf(typeOf<String>(), typeOf<String>()),
    Attributes::class to listOf(typeOf<Attributes.Name>(), typeOf<String>()),
    Headers::class to listOf(typeOf<String>(), typeOf<List<String>>()),
    immutableHeadersClass to listOf(typeOf<String>(), typeOf<List<String>>()),
    PrinterStateReasons::class to listOf(typeOf<PrinterStateReason>(), typeOf<Severity>()),
    RenderingHints::class to listOf(typeOf<RenderingHints.Key>(), typeOf<Any>()),
    UIDefaults::class to listOf(typeOf<Any>(), typeOf<Any>()),
    Bindings::class to listOf(typeOf<String>(), typeOf<Any?>()),
    SimpleBindings::class to listOf(typeOf<String>(), typeOf<Any?>()),
    // Kotlin's empty singleton never uses either delegate.
    emptyMap<Any?, Any?>()::class to listOf(typeOf<Boolean>(), typeOf<Boolean>()),
)

private fun headerEntries(entries: Map<*, *>): Map<String, List<String>> =
    entries.entries.associate { (key, values) -> (key as String) to (values as List<*>).map { it as String } }

private fun emptyMap(entries: Map<*, *>, empty: Map<*, *>): Map<*, *> {
    require(entries.isEmpty()) { "${empty.javaClass.name} requires an empty map" }
    return empty
}

/** Carries the key type for factories that need it when no entries were decoded. */
internal class DecodedMapEntries : LinkedHashMap<Any?, Any?>() {
    var keyClass: KClass<*>? = null
}

private val emptyEnumMapFactory = EnumMap::class.java.getConstructor(Class::class.java)

private fun buildEnumMap(entries: Map<*, *>): EnumMap<*, *> {
    if (entries.isNotEmpty()) return copyEnumMap(entries.keys.first() as Enum<*>, entries)
    val keyClass = (entries as? DecodedMapEntries)?.keyClass
    require(keyClass?.java?.isEnum == true) { "An empty EnumMap requires an enum key type" }
    return emptyEnumMapFactory.newInstance(keyClass.java)
}

private fun <K : Enum<K>> copyEnumMap(first: Enum<K>, entries: Map<*, *>): EnumMap<K, Any?> {
    val type = first.declaringJavaClass
    return EnumMap<K, Any?>(type).apply {
        entries.forEach { (key, value) -> put(type.cast(key), value) }
    }
}
