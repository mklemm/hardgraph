/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

/**
 * Committed store counts. Pins apply to individual object revisions. Layout histories count distinct
 * published class identities, while layout revisions include every stored version of those layouts.
 * [indexKeyCounts] counts distinct lookup keys in each active index, including empty indexes.
 * Both revision maxima are zero for an empty population.
 *
 * @property classLayoutHistories Number of distinct published class layout histories.
 * @property classLayoutRevisions Total published layout revisions across those histories.
 * @property pinnedObjects Number of object revisions pinned as roots.
 * @property unpinnedObjects Number of object revisions without a root pin, including those retained by hard references.
 * @property maxObjectRevisions Largest revision count in a single object history, or zero for an empty object partition.
 * @property maxClassLayoutRevisions Largest revision count in a single layout history, or zero if no layouts are published.
 * @property indexKeyCounts Distinct canonical key count by active index name, including indexes with zero keys.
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
