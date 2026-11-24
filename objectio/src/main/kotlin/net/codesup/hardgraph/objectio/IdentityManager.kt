package net.codesup.hardgraph.objectio

import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
interface IdentityManager<in T:Any> {
    fun obtainId(any: T): UUID
    fun assignId(any: T, id: UUID)
}

interface IdentityManagerFactory {
    fun <T : Any> identityManager(): IdentityManager<T>
}
