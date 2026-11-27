/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.meta

import net.codesup.hardgraph.api.IdentityManagerFactory
import net.codesup.hardgraph.api.IdentityManager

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
