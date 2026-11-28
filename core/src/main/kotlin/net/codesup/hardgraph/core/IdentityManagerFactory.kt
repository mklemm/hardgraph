/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

import net.codesup.hardgraph.core.meta.LayoutComponent

/**
 * Supplies the [IdentityManager] for a runtime class layout when the class has no explicit manager.
 * The registry requests a manager when it builds or binds a layout. Opening a session reuses
 * the manager held by that layout, so implementations must support concurrent session access.
 *
 * The standard factory gives each layout its own manager. Closing a session preserves the
 * manager's weak identity associations for live plain objects. Reopening with a fresh registry
 * creates new managers whose tables acquire the stored IDs of plain objects as they are decoded.
 */
interface IdentityManagerFactory : LayoutComponent {
    /** Supplies an identity manager for instances of [T] when configuring a class layout. */
    fun <T : Any> identityManager(): IdentityManager<T>
}
