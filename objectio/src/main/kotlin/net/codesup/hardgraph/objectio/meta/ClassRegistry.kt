package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.CodecRegistry
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.full.isSubclassOf

class ClassRegistry internal constructor(
    val classes: List<ClassLayout<*>>,
    history: StoredClassRegistry?,
) {
    companion object {
        fun build(block: ClassRegistryBuilder.() -> Unit): ClassRegistry {
            return ClassRegistryBuilder().apply(block).build()
        }
        fun fromStored(stored: StoredClassRegistry, block: ClassRegistryBuilder.() -> Unit): ClassRegistry {
            return ClassRegistryBuilder.fromStored(stored).apply(block).build()
        }
    }
    private val byId = classes.associateBy { it.id }
    private val byClass = classes.associateBy { it.kClass }
    private val historicalById = buildMap {
        val byName = classes.associateBy { it.kClass.java.name }
        for (head in history?.currentLayouts()?.values.orEmpty()) {
            val current = byName.getValue(head.layout.className)
            for (version in generateSequence(head) { it.previousVersion }) {
                if (version.id != current.id) put(version.id, lazy { current.historicalLayout(version) })
            }
        }
    }

    internal fun layoutById(typeId: UUID): ClassLayout<*>? = byId[typeId] ?: historicalById[typeId]?.value

    internal fun hasLayoutFor(kClass: KClass<out Any>): Boolean = byClass.containsKey(kClass)

    fun <T : Any> layoutFor(kClass: KClass<T>): ClassLayout<T> {
        val layout = requireNotNull(byClass[kClass]) { "Unregistered class ${kClass.qualifiedName}" }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }

    fun <T : Any> layoutFor(type: TypeRef<T>): ClassLayout<T> {
        val layout = requireNotNull(layoutById(type.typeId)) { "Unknown type ID ${type.typeId}" }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }

    internal fun <T : Any> runtimeLayoutFor(typeId: UUID, declaredClass: KClass<T>): ClassLayout<out T> {
        val layout = requireNotNull(layoutById(typeId)) { "Unknown encoded type ID $typeId" }
        require(layout.kClass.isSubclassOf(declaredClass)) {
            "Type ID $typeId resolves to ${layout.kClass.qualifiedName}, expected a subtype of ${declaredClass.qualifiedName}"
        }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<out T>
    }

    internal fun elementTypeFor(typeId: UUID, nullable: Boolean, kind: TypeKind): TypeRef<Any> {
        val isPrimitive = PrimitiveCodecs.classFor(typeId) != null
        require(isPrimitive == (kind == TypeKind.Primitive)) {
            "Sequence element type ID $typeId is incompatible with $kind"
        }
        require(isPrimitive || typeId in byId || typeId in historicalById) { "Unknown sequence element type ID $typeId" }
        return TypeRef(typeId, nullable, kind)
    }

    fun createCodecs():CodecRegistry = CodecRegistryBuilder(this, CodecRegistry()).build()
}
