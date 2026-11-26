/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityManagerFactory
import net.codesup.hardgraph.objectio.IdentityManager

/**
 * Creates managers for classes whose instances carry their own revision IDs through
 * [Identifiable].
 */
class IdentifiableIdentityManagerFactory(): IdentityManagerFactory {
    override val providerId: ProviderId? get() = null
    override fun <T : Any> identityManager(): IdentityManager<T> {
        return IdentifiableIdentityManager()
    }

}
