package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId
import kotlin.reflect.KClass

/** Stable application contract. Bump the version when a previous implementation is no longer compatible. */
data class ProviderId(val name: String, val version: UInt = 1u) {
    init { require(name.isNotBlank()) }
}

/** Built-in and explicitly configured local defaults may omit a provider ID. */
interface LayoutComponent {
    val providerId: ProviderId?
}

internal val PayloadEncoding.Codec.providerKey get() = ProviderId(formatId, formatVersion)

internal class ProviderTable<F : LayoutComponent>(private val role: String) {
    private val providers = mutableMapOf<ProviderId, (KClass<*>) -> F>()

    fun register(id: ProviderId, factory: (KClass<*>) -> F) {
        require(providers.putIfAbsent(id, factory) == null) { "Duplicate $role provider $id" }
    }

    fun <T : Any> register(id: ProviderId, type: KClass<T>, factory: (KClass<T>) -> F) =
        register(id) { target ->
            require(target == type) { "$role provider $id supports ${type.java.name}, requested ${target.java.name}" }
            factory(type)
        }

    operator fun contains(id: ProviderId): Boolean = id in providers

    fun resolve(id: ProviderId, type: KClass<*>, layout: VersionId): F {
        val provider = requireNotNull(providers[id]) { "Missing $role provider $id for layout $layout (${type.java.name})" }
        return provider(type).also { component ->
            require(component.providerId == null || component.providerId == id) {
                "$role provider $id returned ${component.providerId} for layout $layout"
            }
        }
    }
}
