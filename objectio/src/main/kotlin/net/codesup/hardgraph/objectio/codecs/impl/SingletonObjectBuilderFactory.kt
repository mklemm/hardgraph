package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.inlineObjectId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeRefLayout
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.cast

class SingletonObjectBuilderFactory<T : Any>(private val instance: T) : ObjectBuilderFactory<T> {
    override fun resolveProperties(): Set<KProperty1<T, *>> = emptySet()

    override fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: UUID): ObjectBuilder<T> =
        object : ObjectBuilder<T> {
            override fun <V : Any> propertyValue(propertyLayout: PropertyLayout<in T, V>, value: V?) {
                error("Singletons do not accept property values")
            }

            override fun <E : Any> elementValue(propertyLayout: TypeRefLayout<in T, E>, element: E?) {
                error("Singletons do not accept elements")
            }

            override fun build(): T {
                if (id != inlineObjectId) classLayout.identityManager.assignId(instance, id)
                return instance
            }
        }

    internal companion object {
        fun <T : Any> forClass(kClass: KClass<T>): SingletonObjectBuilderFactory<T>? {
            val instance = try {
                kClass.objectInstance
            } catch (e: IllegalAccessException) {
                // Kotlin reflection identifies the object but may lack access to its JVM field.
                val field = if (kClass.isCompanion) {
                    kClass.java.enclosingClass.getDeclaredField(checkNotNull(kClass.simpleName))
                } else {
                    kClass.java.getDeclaredField("INSTANCE")
                }
                if (!field.trySetAccessible()) throw e
                kClass.cast(field.get(null))
            }
            return instance?.let(::SingletonObjectBuilderFactory)
        }
    }
}
