package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.full.primaryConstructor

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class ValueConstructorObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> =
        ValueConstructorObjectBuilderFactory<T>(kClass)

}

class ValueConstructorObjectBuilderFactory<T : Any>(kClass: KClass<T>) : ObjectBuilderFactory<T> {
    private val constructor = requireNotNull(kClass.primaryConstructor) {
        "Class ${kClass.qualifiedName} must have primary constructor."
    }

    override fun objectBuilder(classLayout: ClassLayout<T>, serializerContext: SerializerContext, id: UUID): ObjectBuilder<T> =
        ValueConstructorObjectBuilder<T>(classLayout, serializerContext, id, constructor)

}

class ValueConstructorObjectBuilder<P : Any>(
    val classLayout: ClassLayout<P>,
    val serializerContext: SerializerContext,
    val id: UUID,
    val constructor: KFunction<P>
) : ObjectBuilder<P> {
    private val propertyValues = mutableMapOf<KParameter, Any?>()

    override fun <T : Any> propertyValue(
        propertyLayout: PropertyLayout<P, T>,
        value: T
    ) {
        propertyValues[constructor.parameters.first { it.name == propertyLayout.prop.name }] = value
    }

    override fun build(): P {
        return constructor.callBy(propertyValues)
    }

}
