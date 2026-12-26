package app.dnsleaf

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class Lookup(val time: Long, val host: String, val uid: Int, val type: Int, val denied: Boolean, val code: Int)
data class Origin(val names: List<String>, val label: String)
data class Snapshot(val rows: List<Lookup>, val total: Long, val blocked: Long)

class Store private constructor(private val ctx: Context) : SQLiteOpenHelper(ctx, "queries.db", null, 2) {
    private val pref = ctx.getSharedPreferences("leaf", Context.MODE_PRIVATE)
    private val disk = Executors.newSingleThreadScheduledExecutor()
    private val cache = ConcurrentHashMap<Int, Origin>()
    @Volatile var onChange: (() -> Unit)? = null
    @Volatile var rules = Rules(readRules())
        private set

    private fun readRules(): List<Rule> {
        val data = pref.getString("rules", null) ?: return emptyList()
        val rows = JSONArray(data)
        return List(rows.length()) { i ->
            val r = rows.getJSONArray(i)
            Rule(r.getString(0), r.getBoolean(1), r.getBoolean(2), r.getString(3), r.getBoolean(4))
        }
    }

    fun update(old: Rule?, next: Rule?) {
        val all = rules.entries.filter { it != old && (next == null || !it.sameTarget(next)) }.toMutableList()
        if (next != null) all.add(0, next)
        saveRules(all)
    }

    fun blockDomains(domains: Set<String>) {
        val retained = rules.entries.filterNot { it.pkg.isEmpty() && !it.suffix && it.host in domains }
        saveRules(domains.map { Rule(it) } + retained)
    }

    private fun saveRules(all: List<Rule>) {
        rules = Rules(all)
        val json = JSONArray()
        all.forEach { json.put(JSONArray().put(it.host).put(it.suffix).put(it.deny).put(it.pkg).put(it.enabled)) }
        pref.edit().putString("rules", json.toString()).apply()
        onChange?.invoke()
    }

    fun origin(uid: Int): Origin = cache.getOrPut(uid) {
        val pm = ctx.packageManager
        val apps = if (uid < 0) emptyList() else pm.getPackagesForUid(uid)?.toList().orEmpty()
        val label = when (apps.size) {
            0 -> if (uid < 0) "来源未知" else "UID $uid"
            1 -> runCatching { pm.getApplicationLabel(pm.getApplicationInfo(apps[0], 0)).toString() }.getOrDefault(apps[0])
            else -> "共享 UID $uid"
        }
        Origin(apps, label)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE requests(t INTEGER, host TEXT, uid INTEGER, qtype INTEGER, blocked INTEGER, code INTEGER)")
        db.execSQL("CREATE INDEX byTime ON requests(t, blocked)")
        createHistory(db)
    }

    private fun createHistory(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE analyzed(uid INTEGER, host TEXT, PRIMARY KEY(uid, host))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createHistory(db)
    }

    private fun android.database.Cursor.lookup() = Lookup(getLong(0), getString(1), getInt(2),
        getInt(3), getInt(4) != 0, getInt(5))

    // Recheck the current rules too: a previously allowed host may now be blocked.
    // Filter before counting toward the user's limit, without changing the raw log.
    fun analysisRows(search: String, limit: Int, since: Long? = null): List<Lookup> {
        val start = maxOf(since ?: 0, System.currentTimeMillis() - 86400000L)
        val delta = if (since == null) "" else
            "AND NOT EXISTS (SELECT 1 FROM analyzed a WHERE a.uid=r.uid AND a.host=r.host)"
        val order = if (since == null) "DESC" else "ASC"
        val rows = mutableListOf<Lookup>()
        val active = rules
        readableDatabase.rawQuery("""
            SELECT r.* FROM requests r
            WHERE r.t >= ? AND r.blocked = 0 AND instr(r.host, ?) > 0 $delta
            ORDER BY r.rowid $order
        """.trimIndent(), arrayOf(start.toString(), search)).use { c ->
            while ((limit < 0 || rows.size < limit) && c.moveToNext()) {
                val row = c.lookup()
                val host = runCatching { normalize(row.host) }.getOrNull() ?: continue
                if (host.endsWith(".arpa")) continue
                if (active.match(host, origin(row.uid).names)?.deny == true) continue
                rows.add(row)
            }
        }
        return rows
    }

    fun unseen(since: Long) = analysisRows("", logLimit, since)

    fun loadAnalysis(search: String, full: Boolean, callback: (LogInput) -> Unit) {
        disk.execute {
            val rows = analysisRows(if (full) "" else search, if (full) -1 else logLimit)
            callback(LogInput.from(rows, ::origin))
        }
    }

    fun markAnalyzed(input: LogInput, result: Analysis) {
        val answered = result.rows.filter { it.returned }.map { it.domain }.toSet()
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (domain in input.domains) {
                if (domain.domain !in answered) continue
                for (app in domain.apps) {
                    db.execSQL("INSERT OR IGNORE INTO analyzed(uid,host) VALUES(?,?)", arrayOf(app.uid, domain.domain))
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // Only schedule writes on demand. Page loads often trigger many parallel queries.
    private val pending = mutableListOf<Lookup>()
    fun record(row: Lookup) {
        synchronized(pending) {
            pending.add(row)
            if (pending.size == 1) disk.schedule(::flush, 350, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    fun finishBatch() { disk.execute(::flush) }

    private fun flush() {
        val batch = synchronized(pending) {
            if (pending.isEmpty()) return
            pending.toList().also { pending.clear() }
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (row in batch) {
                db.insert("requests", null, ContentValues().apply {
                    put("t", row.time); put("host", row.host); put("uid", row.uid)
                    put("qtype", row.type); put("blocked", row.denied); put("code", row.code)
                })
            }
            db.delete("requests", "t < ?", arrayOf((System.currentTimeMillis() - 86400000L).toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        onChange?.invoke()
    }

    var logLimit: Int
        get() = pref.getInt("logLimit", 200)
        set(value) { pref.edit().putInt("logLimit", value).apply() }

    fun load(search: String, blockedOnly: Boolean, limit: Int = logLimit, callback: (Snapshot) -> Unit) {
        disk.execute {
            val db = readableDatabase
            val midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val stats = db.rawQuery("SELECT count(*),sum(blocked) FROM requests WHERE t >= ?", arrayOf(midnight.toString())).use {
                it.moveToFirst()
                it.getLong(0) to it.getLong(1)
            }
            val list = mutableListOf<Lookup>()
            val filter = if (blockedOnly) " AND blocked = 1" else ""
            db.rawQuery("SELECT * FROM requests WHERE t >= ? AND instr(host,?) > 0$filter ORDER BY rowid DESC LIMIT ?",
                arrayOf((System.currentTimeMillis() - 86400000L).toString(), search, limit.toString())).use {
                while (it.moveToNext()) list.add(it.lookup())
            }
            callback(Snapshot(list, stats.first, stats.second))
        }
    }

    companion object {
        private var store: Store? = null
        @Synchronized fun get(context: Context) = store ?: Store(context.applicationContext).also { store = it }
    }
}
