package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityManagerFactory
import net.codesup.hardgraph.objectio.IdentityManager

class IdentifiableIdentityManagerFactory(): IdentityManagerFactory {
    override val providerId: ProviderId? get() = null
    override fun <T : Any> identityManager(): IdentityManager<T> {
        return IdentifiableIdentityManager()
    }

}
