@file:OptIn(ExperimentalUnsignedTypes::class)
@file:Suppress("DEPRECATION")

package net.codesup.hardgraph.objectio.codecs.impl

import com.sun.source.tree.CompilationUnitTree
import com.sun.source.tree.Tree
import com.sun.source.util.TreePath
import java.beans.beancontext.BeanContext
import java.beans.beancontext.BeanContextServices
import java.beans.beancontext.BeanContextServicesSupport
import java.beans.beancontext.BeanContextSupport
import java.util.Arrays
import java.util.Collections
import java.util.Deque
import java.util.EnumSet
import java.util.LinkedList
import java.util.NavigableSet
import java.util.PriorityQueue
import java.util.Queue
import java.util.SequencedCollection
import java.util.SequencedSet
import java.util.SortedSet
import java.util.Stack
import java.util.TreeSet
import java.util.Vector
import java.util.concurrent.TimeUnit
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.BlockingDeque
import java.util.concurrent.BlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ConcurrentSkipListSet
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.DelayQueue
import java.util.concurrent.Delayed
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.LinkedTransferQueue
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.TransferQueue
import javax.management.Attribute
import javax.management.AttributeList
import javax.management.relation.Role
import javax.management.relation.RoleList
import javax.management.relation.RoleUnresolved
import javax.management.relation.RoleUnresolvedList
import javax.print.attribute.standard.JobStateReason
import javax.print.attribute.standard.JobStateReasons
import kotlin.enums.EnumEntries
import kotlin.enums.enumEntries
import kotlin.reflect.KClass
import java.util.ArrayDeque as JavaArrayDeque

private typealias SequenceFactory = (List<*>) -> Iterable<*>

private class ArrayListView(
    example: List<*>,
    val elementType: KClass<*>,
    val factory: SequenceFactory,
) {
    val type = example::class
}

private val arrayListViews = listOf(
    ArrayListView(byteArrayOf().asList(), Byte::class) { v -> ByteArray(v.size) { v[it] as Byte }.asList() },
    ArrayListView(shortArrayOf().asList(), Short::class) { v -> ShortArray(v.size) { v[it] as Short }.asList() },
    ArrayListView(intArrayOf().asList(), Int::class) { v -> IntArray(v.size) { v[it] as Int }.asList() },
    ArrayListView(longArrayOf().asList(), Long::class) { v -> LongArray(v.size) { v[it] as Long }.asList() },
    ArrayListView(floatArrayOf().asList(), Float::class) { v -> FloatArray(v.size) { v[it] as Float }.asList() },
    ArrayListView(doubleArrayOf().asList(), Double::class) { v -> DoubleArray(v.size) { v[it] as Double }.asList() },
    ArrayListView(charArrayOf().asList(), Char::class) { v -> CharArray(v.size) { v[it] as Char }.asList() },
    ArrayListView(booleanArrayOf().asList(), Boolean::class) { v -> BooleanArray(v.size) { v[it] as Boolean }.asList() },
    ArrayListView(ubyteArrayOf().asList(), UByte::class) { v -> UByteArray(v.size) { v[it] as UByte }.asList() },
    ArrayListView(ushortArrayOf().asList(), UShort::class) { v -> UShortArray(v.size) { v[it] as UShort }.asList() },
    ArrayListView(uintArrayOf().asList(), UInt::class) { v -> UIntArray(v.size) { v[it] as UInt }.asList() },
    ArrayListView(ulongArrayOf().asList(), ULong::class) { v -> ULongArray(v.size) { v[it] as ULong }.asList() },
)

/**
 * Reconstructs elements using public constructors and factories. Constructor settings such
 * as a custom comparator, capacity or backing collection are outside the sequence payload.
 */
internal val standardSequenceFactories: Map<KClass<*>, SequenceFactory> = buildMap {
    val list: SequenceFactory = { ArrayList(it) }
    val set: SequenceFactory = { LinkedHashSet(it) }
    val sortedSet: SequenceFactory = { TreeSet(it) }
    val queue: SequenceFactory = { LinkedList(it) }
    val blockingQueue: SequenceFactory = { LinkedBlockingQueue(it) }

    // Declared collection types can use these concrete defaults when an implementation is unknown.
    for (type in listOf(
        Iterable::class, Collection::class, List::class, SequencedCollection::class,
        java.util.AbstractCollection::class, java.util.AbstractList::class,
    )) put(type, list)
    for (type in listOf(Set::class, SequencedSet::class, java.util.AbstractSet::class)) {
        put(type, set)
    }
    for (type in listOf(SortedSet::class, NavigableSet::class)) put(type, sortedSet)
    for (type in listOf(Queue::class, Deque::class, java.util.AbstractSequentialList::class)) put(type, queue)
    put(java.util.AbstractQueue::class, { ConcurrentLinkedQueue(it) })
    put(BlockingQueue::class, blockingQueue)
    put(BlockingDeque::class, { LinkedBlockingDeque(it) })
    put(TransferQueue::class, { LinkedTransferQueue(it) })

    put(ArrayList::class, list)
    put(LinkedList::class, queue)
    put(Vector::class, { Vector(it) })
    put(Stack::class, { elements -> Stack<Any?>().apply { addAll(elements) } })
    put(ArrayDeque::class, { ArrayDeque(it) })
    put(JavaArrayDeque::class, { JavaArrayDeque(it) })
    put(HashSet::class, { HashSet(it) })
    put(LinkedHashSet::class, set)
    put(TreeSet::class, sortedSet)
    put(EnumSet::class, ::buildEnumSet)
    put(EnumEntries::class, ::buildEnumEntries)
    put(enumEntries<TimeUnit>()::class, ::buildEnumEntries)
    put(PriorityQueue::class, { PriorityQueue(it) })
    put(ArrayBlockingQueue::class, { ArrayBlockingQueue(it.size.coerceAtLeast(1), false, it) })
    put(LinkedBlockingQueue::class, blockingQueue)
    put(LinkedBlockingDeque::class, { LinkedBlockingDeque(it) })
    put(LinkedTransferQueue::class, { LinkedTransferQueue(it) })
    put(PriorityBlockingQueue::class, { PriorityBlockingQueue(it) })
    put(DelayQueue::class, { elements -> DelayQueue(elements.map { it as Delayed }) })
    put(SynchronousQueue::class, { elements -> emptySequence(elements, SynchronousQueue<Any>()) })
    put(ConcurrentLinkedQueue::class, { ConcurrentLinkedQueue(it) })
    put(ConcurrentLinkedDeque::class, { ConcurrentLinkedDeque(it) })
    put(ConcurrentSkipListSet::class, { ConcurrentSkipListSet(it) })
    put(CopyOnWriteArrayList::class, { CopyOnWriteArrayList(it) })
    put(CopyOnWriteArraySet::class, { CopyOnWriteArraySet(it) })
    put(ConcurrentHashMap.KeySetView::class, { elements ->
        ConcurrentHashMap.newKeySet<Any?>().apply { addAll(elements) }
    })

    val beanContext: SequenceFactory = { elements ->
        BeanContextSupport().apply { elements.forEach { add(it) } }
    }
    val beanContextServices: SequenceFactory = { elements ->
        BeanContextServicesSupport().apply { elements.forEach { add(it) } }
    }
    put(BeanContext::class, beanContext)
    put(BeanContextSupport::class, beanContext)
    put(BeanContextServices::class, beanContextServices)
    put(BeanContextServicesSupport::class, beanContextServices)
    put(AttributeList::class, { elements -> AttributeList(elements.map { it as Attribute }) })
    put(RoleList::class, { elements -> RoleList(elements.map { it as Role }) })
    put(RoleUnresolvedList::class, { elements -> RoleUnresolvedList(elements.map { it as RoleUnresolved }) })
    put(JobStateReasons::class, { elements -> JobStateReasons(elements.map { it as JobStateReason }) })
    put(TreePath::class, { elements ->
        require(elements.isNotEmpty()) { "A tree path requires a compilation unit" }
        val root = TreePath(elements.last() as CompilationUnitTree)
        elements.asReversed().drop(1).fold(root) { path, node -> TreePath(path, node as Tree) }
    })

    addFactoryProducts()
    addKotlinNumericSequences()
    arrayListViews.forEach { put(it.type, it.factory) }
}

/** Element types for standard sequences whose Kotlin type has no element parameter. */
internal val fixedSequenceElementClasses: Map<KClass<*>, KClass<*>> = mapOf(
    BeanContext::class to Any::class,
    BeanContextSupport::class to Any::class,
    BeanContextServices::class to Any::class,
    BeanContextServicesSupport::class to Any::class,
    AttributeList::class to Attribute::class,
    RoleList::class to Role::class,
    RoleUnresolvedList::class to RoleUnresolved::class,
    JobStateReasons::class to JobStateReason::class,
    TreePath::class to Tree::class,
    UByteArray::class to UByte::class,
    UShortArray::class to UShort::class,
    UIntArray::class to UInt::class,
    ULongArray::class to ULong::class,
    CharRange::class to Char::class,
    IntRange::class to Int::class,
    LongRange::class to Long::class,
    UIntRange::class to UInt::class,
    ULongRange::class to ULong::class,
    CharProgression::class to Char::class,
    IntProgression::class to Int::class,
    LongProgression::class to Long::class,
    UIntProgression::class to UInt::class,
    ULongProgression::class to ULong::class,
    // Kotlin's empty singletons have no element type and never invoke the delegate.
    emptyList<Any?>()::class to Boolean::class,
    emptySet<Any?>()::class to Boolean::class,
) + arrayListViews.associate { it.type to it.elementType }

private fun MutableMap<KClass<*>, SequenceFactory>.addFactoryProducts() {
    // Obtain implementation keys from public factories so no package-private class names are needed.
    put(emptyList<Any?>()::class, { emptySequence(it, emptyList<Any?>()) })
    put(emptySet<Any?>()::class, { emptySequence(it, emptySet<Any?>()) })
    put(Collections.emptyList<Any?>()::class, { emptySequence(it, Collections.emptyList<Any?>()) })
    put(Collections.emptySet<Any?>()::class, { emptySequence(it, Collections.emptySet<Any?>()) })
    put(Collections.emptyNavigableSet<Int>()::class, { emptySequence(it, Collections.emptyNavigableSet<Int>()) })
    put(Collections.singletonList(0)::class, { Collections.singletonList(it.single()) })
    put(Collections.singleton(0)::class, { Collections.singleton(it.single()) })
    put(Collections.nCopies(2, 0)::class, { elements ->
        val value = elements.firstOrNull()
        require(elements.all { it == value }) { "A copies list requires equal elements" }
        Collections.nCopies(elements.size, value)
    })
    put(Arrays.asList(0)::class, { Arrays.asList(*it.toTypedArray()) })
    put(java.util.List.of(0)::class, { java.util.List.copyOf(it) })
    put(java.util.List.of(0, 1, 2)::class, { it.stream().toList() })
    put(java.util.Set.of(0)::class, { java.util.Set.copyOf(it) })
    put(java.util.Set.of(0, 1, 2)::class, { java.util.Set.copyOf(it) })
    put(buildList { add(0) }::class, { elements -> buildList { addAll(elements) } })
    put(buildSet { add(0) }::class, { elements -> buildSet { addAll(elements) } })
    put(arrayListOf(0, 1).subList(0, 1)::class, { ArrayList(it).subList(0, it.size) })
    put(LinkedList(listOf(0, 1)).subList(0, 1)::class, { LinkedList(it).subList(0, it.size) })
    put(buildList { addAll(listOf(0, 1)) }.subList(0, 1)::class, { elements ->
        buildList { addAll(elements) }.subList(0, elements.size)
    })
    put(listOf(0).asReversed()::class, { it.reversed().asReversed() })
    put(arrayListOf(0).asReversed()::class, { ArrayList(it.reversed()).asReversed() })
    put(JavaArrayDeque(listOf(0)).reversed()::class, { JavaArrayDeque(it.reversed()).reversed() })
    put(linkedSetOf(0).reversed()::class, { LinkedHashSet(it.reversed()).reversed() })
    put(Collections.unmodifiableCollection(listOf(0))::class, { Collections.unmodifiableCollection(ArrayList(it)) })
    put(Collections.unmodifiableList(arrayListOf(0))::class, { Collections.unmodifiableList(ArrayList(it)) })
    put(Collections.unmodifiableList(LinkedList(listOf(0)))::class, { Collections.unmodifiableList(LinkedList(it)) })
    put(Collections.unmodifiableSet(setOf(0))::class, { Collections.unmodifiableSet(LinkedHashSet(it)) })
    put(Collections.unmodifiableSortedSet(sortedSetOf(0))::class, { Collections.unmodifiableSortedSet(TreeSet(it)) })
    put(Collections.unmodifiableNavigableSet(sortedSetOf(0))::class, { Collections.unmodifiableNavigableSet(TreeSet(it)) })
    put(Collections.unmodifiableSequencedCollection(LinkedList(listOf(0)))::class, {
        Collections.unmodifiableSequencedCollection(LinkedList(it))
    })
    put(Collections.unmodifiableSequencedSet(linkedSetOf(0))::class, {
        Collections.unmodifiableSequencedSet(LinkedHashSet(it))
    })
    put(Collections.synchronizedCollection(listOf(0))::class, { Collections.synchronizedCollection(ArrayList(it)) })
    put(Collections.synchronizedList(arrayListOf(0))::class, { Collections.synchronizedList(ArrayList(it)) })
    put(Collections.synchronizedList(LinkedList(listOf(0)))::class, { Collections.synchronizedList(LinkedList(it)) })
    put(Collections.synchronizedSet(setOf(0))::class, { Collections.synchronizedSet(LinkedHashSet(it)) })
    put(Collections.synchronizedSortedSet(sortedSetOf(0))::class, { Collections.synchronizedSortedSet(TreeSet(it)) })
    put(Collections.synchronizedNavigableSet(sortedSetOf(0))::class, { Collections.synchronizedNavigableSet(TreeSet(it)) })
    put(Collections.asLifoQueue(JavaArrayDeque<Int>())::class, { Collections.asLifoQueue(JavaArrayDeque(it)) })
    put(Collections.newSetFromMap(linkedMapOf<Int, Boolean>())::class, { elements ->
        Collections.newSetFromMap(linkedMapOf<Any?, Boolean>()).apply { addAll(elements) }
    })
    put(Collections.newSequencedSetFromMap(linkedMapOf<Int, Boolean>())::class, { elements ->
        Collections.newSequencedSetFromMap(linkedMapOf<Any?, Boolean>()).apply { addAll(elements) }
    })
}

private fun MutableMap<KClass<*>, SequenceFactory>.addKotlinNumericSequences() {
    put(UByteArray::class, { elements -> UByteArray(elements.size) { elements[it] as UByte } })
    put(UShortArray::class, { elements -> UShortArray(elements.size) { elements[it] as UShort } })
    put(UIntArray::class, { elements -> UIntArray(elements.size) { elements[it] as UInt } })
    put(ULongArray::class, { elements -> ULongArray(elements.size) { elements[it] as ULong } })
    put(CharRange::class, { elements -> progression(elements, CharRange.EMPTY) { first: Char, _, last -> first..last } })
    put(IntRange::class, { elements -> progression(elements, IntRange.EMPTY) { first: Int, _, last -> first..last } })
    put(LongRange::class, { elements -> progression(elements, LongRange.EMPTY) { first: Long, _, last -> first..last } })
    put(UIntRange::class, { elements -> progression(elements, UIntRange.EMPTY) { first: UInt, _, last -> first..last } })
    put(ULongRange::class, { elements -> progression(elements, ULongRange.EMPTY) { first: ULong, _, last -> first..last } })
    put(CharProgression::class, { elements ->
        progression<Char, CharProgression>(elements, CharRange.EMPTY) { first, second, last ->
            CharProgression.fromClosedRange(first, last, second?.let { it - first } ?: 1)
        }
    })
    put(IntProgression::class, { elements ->
        progression<Int, IntProgression>(elements, IntRange.EMPTY) { first, second, last ->
            IntProgression.fromClosedRange(first, last, second?.let { Math.subtractExact(it, first) } ?: 1)
        }
    })
    put(LongProgression::class, { elements ->
        progression<Long, LongProgression>(elements, LongRange.EMPTY) { first, second, last ->
            LongProgression.fromClosedRange(first, last, second?.let { Math.subtractExact(it, first) } ?: 1L)
        }
    })
    put(UIntProgression::class, { elements ->
        progression<UInt, UIntProgression>(elements, UIntRange.EMPTY) { first, second, last ->
            val step = second?.let { Math.toIntExact(it.toLong() - first.toLong()) } ?: 1
            UIntProgression.fromClosedRange(first, last, step)
        }
    })
    put(ULongProgression::class, { elements ->
        progression<ULong, ULongProgression>(elements, ULongRange.EMPTY) { first, second, last ->
            ULongProgression.fromClosedRange(first, last, second?.let { unsignedStep(first, it) } ?: 1L)
        }
    })
}

private fun <T : Iterable<*>> emptySequence(elements: List<*>, empty: T): T {
    require(elements.isEmpty()) { "${empty.javaClass.name} requires an empty sequence" }
    return empty
}

private inline fun <reified E : Any, T : Iterable<E>> progression(
    elements: List<*>, empty: T, construct: (E, E?, E) -> T,
): T {
    if (elements.isEmpty()) return empty
    val result = construct(elements.first() as E, elements.getOrNull(1)?.let { it as E }, elements.last() as E)
    val iterator = result.iterator()
    require(elements.all { iterator.hasNext() && iterator.next() == it } && !iterator.hasNext()) {
        "Elements do not form a ${result.javaClass.simpleName}"
    }
    return result
}

private fun unsignedStep(first: ULong, second: ULong): Long {
    val distance = if (second >= first) second - first else first - second
    require(distance <= Long.MAX_VALUE.toULong()) { "ULong progression step is too large" }
    return if (second >= first) distance.toLong() else -distance.toLong()
}

/** Carries the delegate's element type even when there are no decoded elements. */
internal class DecodedSequenceElements : ArrayList<Any?>() {
    var elementClass: KClass<*>? = null
}

private val emptyEnumSetFactory = EnumSet::class.java.getMethod("noneOf", Class::class.java)

private fun buildEnumSet(elements: List<*>): EnumSet<*> {
    if (elements.isNotEmpty()) return copyEnumSet(elements.first() as Enum<*>, elements)
    val elementClass = (elements as? DecodedSequenceElements)?.elementClass
    require(elementClass?.java?.isEnum == true) { "An empty EnumSet requires an enum element type" }
    return emptyEnumSetFactory.invoke(null, elementClass.java) as EnumSet<*>
}

private fun <E : Enum<E>> copyEnumSet(first: Enum<E>, elements: List<*>): EnumSet<E> {
    val type = first.declaringJavaClass
    return EnumSet.noneOf(type).apply {
        elements.forEach { add(type.cast(it)) }
    }
}

private val enumEntriesFactory by lazy {
    // Kotlin's reified API calls this public JVM overload with the enum constants.
    Class.forName("kotlin.enums.EnumEntriesKt").getMethod("enumEntries", arrayOfNulls<Enum<*>>(0).javaClass)
}

private fun buildEnumEntries(elements: List<*>): EnumEntries<*> {
    val elementClass = (elements.firstOrNull() as? Enum<*>)?.declaringJavaClass
        ?: (elements as? DecodedSequenceElements)?.elementClass?.java
    val constants = requireNotNull(elementClass?.enumConstants) { "EnumEntries requires an enum element type" }
    require(constants.asList() == elements) { "EnumEntries requires every constant in declaration order" }
    return enumEntriesFactory.invoke(null, constants) as EnumEntries<*>
}
