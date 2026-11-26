/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

/** Built-in and explicitly configured local defaults may omit a provider ID. */
interface LayoutComponent {
    val providerId: ProviderId?
}
