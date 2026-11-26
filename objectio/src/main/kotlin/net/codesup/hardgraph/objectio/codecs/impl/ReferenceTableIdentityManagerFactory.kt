package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.IdentityManagerFactory

class ReferenceTableIdentityManagerFactory: IdentityManagerFactory {
    override val providerId: ProviderId? get() = null
    override fun <T : Any> identityManager(): IdentityManager<T> {
        return ReferenceTableIdentityManager()
    }

}
