package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import java.lang.reflect.Array
import java.util.ArrayList
import kotlin.reflect.KClass
import kotlin.reflect.full.cast
import kotlin.reflect.full.primaryConstructor

class InlineSequenceObjectBuilder<T : Any>(private val kClass: KClass<T>) : ObjectBuilder<T> {
    private val aggregator = mutableListOf<Any?>()
    private val entries = linkedMapOf<Any?, Any?>()

    override fun mapEntry(key: Any?, value: Any?) {
        require(!entries.containsKey(key)) { "Duplicate map key $key" }
        entries[key] = value
    }

    override fun <V : Any> propertyValue(propertyLayout: PropertyLayout<in T, V>, value: V?) {
        error("Inline sequence builders accept only the synthetic contents property")
    }

    override fun <E: Any> elementValue(propertyLayout: ElementLayout<in T, E>, element: E?) {
        aggregator.add(element)
    }

    override fun build(): T {
        return when {
            kClass.java.isArray -> {
                val array = Array.newInstance(kClass.java.componentType, aggregator.size)
                aggregator.forEachIndexed { index, value -> Array.set(array, index, value) }
                kClass.cast(array)
            }
            kClass == Map::class || kClass == LinkedHashMap::class -> kClass.cast(entries)
            kClass == HashMap::class -> kClass.cast(HashMap(entries))
            kClass.java == ArrayList::class.java -> kClass.cast(ArrayList(aggregator))
            kClass.java == LinkedHashSet::class.java -> kClass.cast(LinkedHashSet(aggregator))
            else -> requireNotNull(kClass.primaryConstructor) {
                "Sequence type ${kClass.qualifiedName} requires a primary constructor"
            }.call(aggregator)
        }
    }
}
