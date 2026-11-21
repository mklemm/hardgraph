package net.codesup.hardgraph.objectio

import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
interface IdentityStrategy {
    fun getId(any: Any): UUID
    fun setId(any: Any, id: UUID)
}
