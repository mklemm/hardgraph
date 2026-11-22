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

class ValueConstructorObjectBuilderFactory<T : Any>(private val kClass: KClass<T>) : ObjectBuilderFactory<T> {
    override fun objectBuilder(classLayout: ClassLayout<T>, serializerContext: SerializerContext, id: UUID): ObjectBuilder<T> {
        val constructor = requireNotNull(kClass.primaryConstructor) {
            "Class ${kClass.qualifiedName} must have a primary constructor."
        }
        return ValueConstructorObjectBuilder(classLayout, serializerContext, id, constructor)
    }

}

class ValueConstructorObjectBuilder<P : Any>(
    val classLayout: ClassLayout<P>,
    val serializerContext: SerializerContext,
    val id: UUID,
    val constructor: KFunction<P>
) : ObjectBuilder<P> {
    private val propertyValues = mutableMapOf<KParameter, Any?>()

    override fun <T:Any> propertyValue(propertyLayout: PropertyLayout<in P, T>, value: T?) {
        val parameter = requireNotNull(constructor.parameters.find { it.name == propertyLayout.prop.name }) {
            "No constructor parameter for property ${propertyLayout.prop.name} on ${classLayout.kClass.qualifiedName}"
        }
        propertyValues[parameter] = value
    }

    override fun <T : Any> elementValue(
        propertyLayout: ElementLayout<in P, T>,
        element: T?
    ) {
        error("Non-collection objects cannot be built with elements")
    }

    override fun build(): P {
        val result = constructor.callBy(propertyValues)
        serializerContext.classRegistry.identityStrategy.setId(result, id)
        return result
    }

}
