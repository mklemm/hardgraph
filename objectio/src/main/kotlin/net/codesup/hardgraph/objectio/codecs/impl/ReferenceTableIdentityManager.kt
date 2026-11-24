package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.IdentityManagerFactory
import java.util.*

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class ReferenceTableIdentityManager<T :Any>: IdentityManager<T> {
    private val references = IdentityHashMap<Any, UUID>()

    override fun assignId(any: T, id: UUID) {
        references[any] = id
    }

    @OptIn(ExperimentalStdlibApi::class)
    override fun obtainId(any: T): UUID {
        return references.getOrPutIfMissing(any) {
            UUID.randomUUID()
        }
    }
}

class ReferenceTableIdentityManagerFactory: IdentityManagerFactory {
    override fun <T : Any> identityManager(): IdentityManager<T> {
        return ReferenceTableIdentityManager()
    }

}
