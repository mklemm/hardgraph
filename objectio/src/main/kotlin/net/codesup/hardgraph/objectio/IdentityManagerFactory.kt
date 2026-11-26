package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.meta.LayoutComponent

interface IdentityManagerFactory : LayoutComponent {
    fun <T : Any> identityManager(): IdentityManager<T>
}
