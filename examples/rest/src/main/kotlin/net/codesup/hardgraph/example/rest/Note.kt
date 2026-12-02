/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.example.rest

import net.codesup.hardgraph.core.meta.RevisionIdentifiable
import net.codesup.hardgraph.core.store.VersionId

/** A note with an exact citation and an optional link to a changing note history. */
data class Note(override val id: VersionId, val title: String, val citation: Note?, val follow: Note?) : RevisionIdentifiable
