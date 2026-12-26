package app.dnsleaf

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class AppQueries(
    val uid: Int,
    val label: String,
    val count: Int,
    val first: String,
    val last: String,
    val types: Map<String, Int>,
    val outcomes: Map<String, Int>
)

data class DomainQueries(val domain: String, val apps: List<AppQueries>) {
    val count = apps.sumOf { it.count }
    val summary get() = apps.joinToString("、") { "${it.label} ${it.count} 次" }
}

class LogInput(val domains: List<DomainQueries>) {
    val count = domains.sumOf { it.count }
    val names = domains.map { it.domain }

    fun json(): String = JSONArray(domains.map { domain ->
        JSONObject().put("域名", domain.domain).put("查询次数", domain.count)
            .put("来源", JSONArray(domain.apps.map { app ->
                JSONObject().put("应用", app.label).put("次数", app.count)
                    .put("最早", app.first).put("最近", app.last)
                    .put("类型", JSONObject(app.types)).put("结果", JSONObject(app.outcomes))
            }))
    }).toString()

    companion object {
        fun from(rows: List<Lookup>, origin: (Int) -> Origin): LogInput {
            val clock = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
            val grouped = rows.groupBy { runCatching { normalize(it.host) }.getOrNull() }
            return LogInput(grouped.mapNotNull { (host, hits) ->
                if (host == null || host.endsWith(".arpa")) return@mapNotNull null
                val apps = hits.groupBy { it.uid }.map { (uid, queries) ->
                    val app = origin(uid)
                    val label = when (app.names.size) {
                        0 -> "来源未知"
                        1 -> app.label
                        else -> "共享应用，无法区分"
                    }
                    val types = queries.groupingBy {
                        when (it.type) { 1 -> "A"; 28 -> "AAAA"; 65 -> "HTTPS"; else -> "TYPE${it.type}" }
                    }.eachCount()
                    val outcomes = queries.groupingBy {
                        when {
                            it.denied -> "本地拦截"
                            it.code == 0 -> "NOERROR"
                            it.code == 3 -> "上游 NXDOMAIN"
                            it.code == -1 -> "超时"
                            else -> "RCODE ${it.code}"
                        }
                    }.eachCount()
                    AppQueries(uid, label, queries.size,
                        clock.format(Instant.ofEpochMilli(queries.minOf { it.time })),
                        clock.format(Instant.ofEpochMilli(queries.maxOf { it.time })), types, outcomes)
                }
                DomainQueries(host, apps)
            }.sortedByDescending { it.count })
        }
    }
}
