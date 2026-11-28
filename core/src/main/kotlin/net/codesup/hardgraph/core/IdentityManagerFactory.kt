/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

import net.codesup.hardgraph.core.meta.LayoutComponent

/** Supplies the identity manager used by a class layout when the class has no explicit manager. */
interface IdentityManagerFactory : LayoutComponent {
    /** Supplies an identity manager for instances of [T] when configuring a class layout. */
    fun <T : Any> identityManager(): IdentityManager<T>
}
