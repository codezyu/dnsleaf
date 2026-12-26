package app.dnsleaf

import java.net.IDN
import java.util.Locale

data class Rule(
    val host: String,
    val suffix: Boolean = false,
    val deny: Boolean = true,
    val pkg: String = "",
    val enabled: Boolean = true
) {
    fun sameTarget(other: Rule) = host == other.host && suffix == other.suffix && pkg == other.pkg
    fun title() = if (suffix) "*.$host" else host
}

fun normalize(input: String): String {
    val host = IDN.toASCII(input.trim().removeSuffix("."), IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
    require(host.length in 1..253 && '.' in host && host.any { it.isLetter() } &&
        host.split('.').all { it.isNotEmpty() && it.length <= 63 })
    return host
}

// Among matching rules prefer an app over all apps, then the most specific domain.
class Rules(val entries: List<Rule>) {
    private val active = entries.filter { it.enabled }.groupBy { it.host }
    fun match(name: String, packages: List<String>): Rule? {
        val host = name.lowercase(Locale.ROOT).removeSuffix(".")
        var key = host
        var general: Rule? = null
        while (key.isNotEmpty()) {
            for (rule in active[key].orEmpty().sortedBy { it.suffix }) {
                if (!rule.suffix && key != host) continue
                if (rule.pkg.isEmpty()) {
                    if (general == null) general = rule
                } else if (packages.singleOrNull() == rule.pkg) return rule
            }
            key = key.substringAfter('.', "")
        }
        return general
    }
}
