package net.codesup.hardgraph.objectio.meta

/** Built-in and explicitly configured local defaults may omit a provider ID. */
interface LayoutComponent {
    val providerId: ProviderId?
}
