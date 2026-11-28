/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.IdentityManager
import net.codesup.hardgraph.core.IdentityManagerFactory

/** Creates independent instance-to-revision tables for class layouts. */
class ReferenceTableIdentityManagerFactory: IdentityManagerFactory {
    override val providerId: ProviderId? get() = null
    override fun <T : Any> identityManager(): IdentityManager<T> {
        return ReferenceTableIdentityManager()
    }

}
