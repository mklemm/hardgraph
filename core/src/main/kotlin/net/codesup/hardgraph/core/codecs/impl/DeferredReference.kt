/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import java.util.UUID
import java.util.function.Supplier
import net.codesup.hardgraph.core.codecs.CodecArgument
import net.codesup.hardgraph.core.codecs.CodecContext
import net.codesup.hardgraph.core.store.VersionId

/** Resolves within the originating session, which owns the threading and rollback contract. */
internal class DeferredReference<T : Any>(
    origin: CodecContext,
    val revision: VersionId,
    val history: UUID?,
    private val argument: CodecArgument<T>,
) : Supplier<T> {
    var origin: CodecContext? = origin
        private set
    private var value: T? = null
    private var resolving = false

    override fun get(): T {
        value?.let { return it }
        val context = checkNotNull(origin)
        check(!context.closed) { "Cannot resolve reference $revision after its session closed" }
        if (resolving) {
            val failure = IllegalStateException("Reentrant resolution of reference $revision")
            context.markReadFailure(failure)
            throw failure
        }
        resolving = true
        try {
            return context.loadReference(revision, argument).also {
                value = it
                origin = null
            }
        } catch (failure: Throwable) {
            context.markReadFailure(failure)
            throw failure
        } finally {
            resolving = false
        }
    }
}
