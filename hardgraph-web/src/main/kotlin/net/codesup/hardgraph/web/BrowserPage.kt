/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.web

import kotlinx.html.*
import kotlinx.html.stream.createHTML
import java.net.URI

/** Shared page frame and application-relative assets for the REST browser. */
internal class BrowserPage(val root: URI) {
    val stylesheet: URI = root.resolve(STYLESHEET_PATH)

    fun render(name: String, content: MAIN.() -> Unit): String =
        "<!DOCTYPE html>\n" + createHTML(xhtmlCompatible = true).html {
            lang = "en"
            head {
                meta { charset = "utf-8" }
                meta(name = "viewport", content = "width=device-width, initial-scale=1")
                title { +"$name · Hardgraph" }
                link(rel = "stylesheet", href = stylesheet.toASCIIString())
            }
            body {
                header {
                    a(href = root.toASCIIString(), classes = "brand") { +"Hardgraph" }
                }
                main(block = content)
            }
        }

    companion object {
        const val STYLESHEET_PATH = "assets/browser.css"
        val css: String by lazy {
            checkNotNull(BrowserPage::class.java.getResource("browser.css")).readText()
        }
    }
}
