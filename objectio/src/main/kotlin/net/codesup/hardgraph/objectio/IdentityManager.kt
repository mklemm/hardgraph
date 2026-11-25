package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.meta.LayoutComponent
import net.codesup.hardgraph.objectio.store.VersionId

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
interface IdentityManager<in T:Any> : LayoutComponent {
    fun obtainId(any: T): VersionId
    fun assignId(any: T, id: VersionId)
}

interface IdentityManagerFactory : LayoutComponent {
    fun <T : Any> identityManager(): IdentityManager<T>
}
