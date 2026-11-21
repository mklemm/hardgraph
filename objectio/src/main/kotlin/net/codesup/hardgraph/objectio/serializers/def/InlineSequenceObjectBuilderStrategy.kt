package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.meta.SequenceKind
import net.codesup.hardgraph.objectio.meta.SequencePropertyLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.full.cast
import java.lang.reflect.Array as JvmArray

object InlineSequenceObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> {
        //requireNotNull(SequenceKind.forClass(kClass)) { "Unsupported inline sequence ${kClass.qualifiedName}" }
        return object : ObjectBuilderFactory<T> {
            override fun objectBuilder(classLayout: ClassLayout<T>, serializerContext: SerializerContext, id: UUID): ObjectBuilder<T> =
                InlineSequenceObjectBuilder(kClass)
        }
    }
}

private class InlineSequenceObjectBuilder<T : Any>(private val kClass: KClass<T>) : ObjectBuilder<T> {
    private var value: T? = null

    override fun <V : Any> propertyValue(propertyLayout: PropertyLayout<in T, V>, value: V?) {
        error("Inline sequence builders accept only the synthetic contents property")
    }

    override fun sequenceValue(propertyLayout: SequencePropertyLayout<in T>, elements: List<Any?>) {
        val componentType = propertyLayout.componentType
        val container = if (componentType == null) {
            ArrayList(elements)
        } else {
            val array = JvmArray.newInstance(componentType, elements.size)
            elements.forEachIndexed { index, element -> JvmArray.set(array, index, element) }
            array
        }
        value = kClass.cast(container)
    }

    override fun build(): T = checkNotNull(value) { "Missing inline sequence contents" }
}
