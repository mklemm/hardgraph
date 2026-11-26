package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.IdentityManager

class IdentifiableIdentityManager<T : Any>: IdentityManager<T> {
    override val providerId: ProviderId? get() = null
    override fun obtainId(any: T): VersionId {
        return (any as Identifiable).id
    }

    override fun assignId(any: T, id: VersionId) {
       // Do nothing, objects get their Identity right from the start
    }
}
