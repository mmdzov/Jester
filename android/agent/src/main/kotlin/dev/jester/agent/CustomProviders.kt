package dev.jester.agent

import java.security.MessageDigest
import java.util.Locale

/**
 * A provider you added yourself: any service or server with an OpenAI-compatible API, the same as
 * jester_core.keys.add_custom on the computer. Only its name and address live here; the key itself is kept
 * with the other keys, under [keyEnv], and is never part of this value or of the plain settings.
 */
data class CustomProvider(val id: String, val label: String, val baseUrl: String, val hasKey: Boolean = false) {
    /** Where its key is kept, derived from the id so renaming the provider never orphans the key. */
    val keyEnv: String get() = CustomProviders.keyEnv(id)

    /** The entry the agent config carries for it, shaped like a catalogue provider. */
    fun configMap(): Map<String, Any?> = linkedMapOf<String, Any?>(
        "label" to label, "kind" to "openai", "base_url" to baseUrl,
    ).also { if (hasKey) it["key_env"] = keyEnv }

    /** What the plain settings keep: name, address, and whether a key exists. Never the key. */
    fun toMap(): Map<String, Any?> = linkedMapOf<String, Any?>(
        "id" to id, "label" to label, "base_url" to baseUrl, "has_key" to hasKey,
    ).also { if (hasKey) it["key_env"] = keyEnv }

    companion object {
        /** One stored provider, or null when what was stored can't be trusted (hand-edited, half-written). */
        fun fromMap(m: Map<String, Any?>): CustomProvider? {
            val id = m.str("id")
            val label = CustomProviders.cleanName(m.str("label"))
            val url = runCatching { CustomProviders.checkUrl(m.str("base_url")) }.getOrNull() ?: return null
            if (!CustomProviders.isCustom(id) || label.isEmpty()) return null
            return CustomProvider(id, label, url, m.bool("has_key") || m.str("key_env").isNotEmpty())
        }
    }
}

/** Naming, addressing and labelling your own providers. Pure, so it is tested without a phone. */
object CustomProviders {
    const val PREFIX = "custom-"

    fun isCustom(pid: String) = pid.startsWith(PREFIX) && pid.length > PREFIX.length

    /** The name as shown: one line, at most 40 characters, like the computer's. */
    fun cleanName(name: String): String = name.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(40).trim()

    /**
     * The id's readable part. A name with no Latin letters or digits (Persian, say) still needs one, so it
     * falls back to a short fingerprint of the name itself: stable, and different names get different ids.
     */
    fun slug(name: String): String {
        val plain = cleanName(name).lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-')
        if (plain.isNotEmpty()) return plain
        val digest = MessageDigest.getInstance("SHA-256").digest(cleanName(name).toByteArray(Charsets.UTF_8))
        return "provider-" + digest.take(4).joinToString("") { "%02x".format(it) }
    }

    /** A new provider's id. Throws when the name is empty or one of yours already has that id. */
    fun newId(name: String, taken: Set<String>): String {
        val clean = cleanName(name)
        if (clean.isEmpty()) throw IllegalArgumentException("Give the provider a name.")
        val id = PREFIX + slug(clean)
        if (id in taken) throw IllegalArgumentException("There is already a provider called $clean.")
        return id
    }

    /** `custom-token-harbor` -> `JESTER_TOKEN_HARBOR_API_KEY`, as on the computer. */
    fun keyEnv(id: String): String =
        "JESTER_" + id.removePrefix(PREFIX).uppercase(Locale.ROOT).replace('-', '_') + "_API_KEY"

    /** The name to show for a provider: the label you gave yours, else null (the caller knows the rest). */
    fun label(pid: String, provider: Map<String, Any?>?): String? =
        if (!isCustom(pid)) null   // a built-in provider keeps its own name, whatever entry is at hand
        else provider?.str("label")?.let { cleanName(it) }?.ifEmpty { null }

    /**
     * The base URL tidied up: no trailing slash, and a pasted `…/chat/completions` cut back to the base.
     * Throws unless it is https, or http to this phone, your own network or a server with a local name —
     * over plain http to the open internet the key would travel unprotected.
     */
    fun checkUrl(url: String): String {
        // No ${'$'}{...} placeholders: the agent expands those from the key store, so an address must never carry one.
        if (url.any { it == '$' || it == '{' || it == '}' })
            throw IllegalArgumentException("The base URL must look like https://api.example.com/v1")
        var u = url.trim()
        while (true) {
            val cut = u.trimEnd('/').removeSuffix("/chat/completions").trimEnd('/')
            if (cut == u) break
            u = cut
        }
        // Parsed by hand, not URI: a server on your network may have an underscore in its name, which URI refuses.
        val m = Regex("""(?i)^(https?)://(\[[0-9a-f:.]+]|[^/?#@\s:]+)(?::(\d{1,5}))?(/[^?#\s]*)?$""").matchEntire(u)
        val scheme = m?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        val host = m?.groupValues?.get(2)?.removeSurrounding("[", "]")?.lowercase(Locale.ROOT)
        val port = m?.groupValues?.get(3)?.toIntOrNull()
        if (m == null || host.isNullOrEmpty() || (m.groupValues[3].isNotEmpty() && (port == null || port !in 1..65535)))
            throw IllegalArgumentException("The base URL must look like https://api.example.com/v1")
        if (scheme == "http" && !localHost(host))
            throw IllegalArgumentException("Use https:// (http is only allowed for a server on this phone or your own " +
                "network): the key would travel unprotected.")
        val shown = if (':' in host) "[$host]" else host
        return "$scheme://$shown${port?.let { ":$it" } ?: ""}${m.groupValues[4].trimEnd('/')}"
    }

    /** This phone, your own network, or a name only your network knows. */
    private fun localHost(host: String): Boolean {
        if (':' in host) {   // IPv6: loopback, link-local and unique-local only
            val first = host.substringBefore(':').ifEmpty { "0" }.toIntOrNull(16) ?: return false
            return host == "::1" || first in 0xfe80..0xfebf || first in 0xfc00..0xfdff
        }
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
            host.endsWith(".home.arpa") || '.' !in host) return true
        val v4 = host.split(".").map { it.toIntOrNull() }
        if (v4.size == 4 && v4.all { it != null && it in 0..255 }) {
            val (a, b) = v4[0]!! to v4[1]!!
            return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 169 && b == 254) || (a == 100 && b in 64..127) || a == 0
        }
        return false
    }
}
