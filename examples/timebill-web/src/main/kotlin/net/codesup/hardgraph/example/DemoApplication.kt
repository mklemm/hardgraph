/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.ws.rs.ApplicationPath
import jakarta.ws.rs.core.Application

/** Publishes the example REST API under /api. */
@ApplicationPath("/api")
class DemoApplication : Application()
