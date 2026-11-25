package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.TypeRefLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.inlineObjectId
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class ValueConstructorObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> =
        SingletonObjectBuilderFactory.forClass(kClass) ?: ValueConstructorObjectBuilderFactory(kClass)

}

class ValueConstructorObjectBuilderFactory<T : Any>(private val kClass: KClass<T>) : ObjectBuilderFactory<T> {
    override val providerId: ProviderId? get() = null
    val constructor: KFunction<T> by lazy {
        requireNotNull(kClass.primaryConstructor) {
            "Class ${kClass.qualifiedName} must have a primary constructor."
        }
    }

    override fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: VersionId): ObjectBuilder<T> {
        return ValueConstructorObjectBuilder(classLayout, id, constructor)
    }

    override fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) =
        validateConstructorFields(classLayout.id, properties.map { it.name })

    internal fun validateConstructorFields(id: VersionId, fields: List<String>) {
        val parameters = constructor.parameters
        require(fields.all { name -> parameters.any { it.name == name } } &&
            parameters.all { it.isOptional || it.name in fields }) {
            "Constructor of ${kClass.java.name} cannot bind fields $fields for layout $id"
        }
    }

    override fun resolveProperties(): Set<KProperty1<T, *>> {
        val parameters = kClass.primaryConstructor?.parameters ?: return emptySet()
        val propertiesByName = kClass.memberProperties.associateBy { it.name }
        return parameters.mapNotNull { parameter -> propertiesByName[parameter.name] }.toSet()
    }

}

class ValueConstructorObjectBuilder<P : Any>(
    val classLayout: ClassLayout<P>,
    val id: VersionId,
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
        propertyLayout: TypeRefLayout<in P, T>,
        element: T?
    ) {
        error("Non-collection objects cannot be built with elements")
    }

    override fun build(): P {
        val result = constructor.callBy(propertyValues)
        if (id != inlineObjectId) classLayout.identityManager.assignId(result, id)
        return result
    }

}
