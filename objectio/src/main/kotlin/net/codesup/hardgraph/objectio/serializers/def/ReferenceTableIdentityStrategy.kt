package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.IdentityStrategy
import java.util.*

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class ReferenceTableIdentityStrategy: IdentityStrategy {
    private val references = IdentityHashMap<Any, UUID>()

    override fun setId(any: Any, id: UUID) {
        references[any] = id
    }

    @OptIn(ExperimentalStdlibApi::class)
    override fun getId(any: Any): UUID {
        return references.getOrPutIfMissing(any) {
            UUID.randomUUID()
        }
    }
}
