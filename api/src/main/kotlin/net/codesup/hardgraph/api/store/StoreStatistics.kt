/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.store

/** Committed store counts. Pins apply to individual object revisions. Layout histories count distinct
 * published class identities, while layout revisions include every stored version of those layouts.
 * [indexKeyCounts] counts distinct lookup keys in each active index, including empty indexes.
 * Both revision maxima are zero for an empty population.
 */
data class StoreStatistics(
    val classLayoutHistories: Long,
    val classLayoutRevisions: Long,
    val pinnedObjects: Long,
    val unpinnedObjects: Long,
    val maxObjectRevisions: Long,
    val maxClassLayoutRevisions: Long,
    val indexKeyCounts: Map<String, Long>,
)
