/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore;

/** A JVM sealed family whose permitted subclasses have no Kotlin metadata. */
public sealed interface JavaNotice permits JavaNotice.Received {
    final class Received implements JavaNotice {}
}
