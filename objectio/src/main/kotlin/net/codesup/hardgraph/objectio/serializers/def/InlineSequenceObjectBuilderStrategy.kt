package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.primaryConstructor

object InlineSequenceObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> {
        return object : ObjectBuilderFactory<T> {
            override fun objectBuilder(classLayout: ClassLayout<T>, serializerContext: SerializerContext, id: UUID): ObjectBuilder<T> =
                InlineSequenceObjectBuilder(kClass)
        }
    }
}

private class InlineSequenceObjectBuilder<T : Any>(private val kClass: KClass<T>) : ObjectBuilder<T> {
    private val aggregator = mutableListOf<Any?>()
    private val initFunction = kClass.primaryConstructor!!

    override fun <V : Any> propertyValue(propertyLayout: PropertyLayout<in T, V>, value: V?) {
        error("Inline sequence builders accept only the synthetic contents property")
    }

    override fun <E: Any> elementValue(propertyLayout: ElementLayout<in T, E>, element: E?) {
        aggregator.add(element)
    }

    override fun build(): T {
        return initFunction.call(aggregator)
    }
}
