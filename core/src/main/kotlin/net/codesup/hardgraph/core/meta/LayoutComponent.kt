/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

/** Built-in and explicitly configured local defaults may omit a provider ID. */
interface LayoutComponent {
    /** Stable name and version used to select this component on reopen, or null for an unnamed component. */
    val providerId: ProviderId?
}
