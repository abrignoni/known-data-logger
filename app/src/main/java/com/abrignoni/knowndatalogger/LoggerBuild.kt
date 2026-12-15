package com.abrignoni.knowndatalogger

import org.json.JSONArray
import org.json.JSONObject

/**
 * Which build of KDL and which rules a session ran under. Logged as a logger_build row at every
 * session start, and again during a session when the build or the rules in effect change, because
 * the manifest's logger version is read only at export.
 */
data class LoggerBuild(
    val versionName: String?,
    val versionCode: Long?,
    /** When this build was installed (PackageInfo.lastUpdateTime). Changes on every install, so it
     *  tells apart test builds that share a version name and code. */
    val lastUpdateMs: Long?,
    /** Git commit the APK was built from; null when the build had no git. */
    val commit: String?,
    /** True when the tree the APK was built from had changes not in that commit. */
    val dirty: Boolean?,
    val rulesSha256: String,
    val bundledRules: Int,
    val localRules: Int,
) {
    /** Everything that identifies the build itself, rules left out. */
    val buildKey: String get() = listOf(versionName, versionCode, lastUpdateMs, commit, dirty).joinToString("|")

    /** The row's detail: "key=value" pairs joined by "; ", read back by parseBuildDetail and the tools. */
    fun detail(reason: String): String = listOf(
        "reason" to reason,
        "version_name" to versionName,
        "version_code" to versionCode,
        "last_update_ms" to lastUpdateMs,
        "commit" to commit,
        "dirty" to dirty,
        "rules_sha256" to rulesSha256,
        "bundled_rules" to bundledRules,
        "local_rules" to localRules,
    ).joinToString("; ") { (k, v) -> "$k=${v ?: "unknown"}" }

    companion object {
        const val ACTION = "logger_build"
        const val SESSION_START = "session_start"
        const val BUILD_CHANGED = "build_changed"
        const val RULES_CHANGED = "rules_changed"

        /**
         * Why a row is due now, or null when nothing changed since the last one logged. The build
         * wins over the rules when both changed: the row carries both either way.
         */
        fun reasonToLog(lastBuildKey: String?, lastRulesSha: String?, now: LoggerBuild): String? = when {
            lastBuildKey != now.buildKey -> BUILD_CHANGED
            lastRulesSha != now.rulesSha256 -> RULES_CHANGED
            else -> null
        }
    }
}

/**
 * SHA-256 of the rules in effect, over a text that does not depend on the JSON library: rules
 * sorted by id, and for each rule its fields in a fixed order, each written as
 * name, ":", length in UTF-8 bytes, ":", value, "\n" (a null field is name, ":-\n"). Fixed order:
 * id, package, event, view_id, label_regex, action, content, verified_with.
 */
fun rulesDigest(rules: List<Rule>): String {
    val sb = StringBuilder()
    fun field(name: String, v: String?) {
        if (v == null) sb.append(name).append(":-\n")
        else sb.append(name).append(':').append(v.toByteArray(Charsets.UTF_8).size).append(':').append(v).append('\n')
    }
    for (r in rules.sortedBy { it.id }) {
        field("id", r.id); field("package", r.pkg); field("event", r.event); field("view_id", r.viewId)
        field("label_regex", r.labelRegex); field("action", r.action); field("content", r.content)
        field("verified_with", r.verifiedWith)
    }
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/** Reads a logger_build detail back into its pairs. "unknown" stays as written. */
fun parseBuildDetail(detail: String?): Map<String, String> =
    detail.orEmpty().split("; ").mapNotNull { part ->
        val i = part.indexOf('=')
        if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
    }.toMap()

/**
 * One object per session for the manifest: its start and stop rows and the logger_build rows
 * written inside it. Original rows only (revision 0); system rows are never revised.
 */
fun sessionBuilds(rows: List<Entry>): JSONArray {
    val out = JSONArray()
    var cur: JSONObject? = null
    var builds = JSONArray()
    fun close() { cur?.let { it.put("builds", builds); out.put(it) }; cur = null; builds = JSONArray() }
    for (e in rows.filter { it.revisionN == 0 }.sortedBy { it.seq }) {
        when (e.action) {
            "capture_session_start" -> {
                close()
                cur = JSONObject().put("start_seq", e.seq).put("start_utc_ms", e.stamp.utcMs)
                    .put("stop_seq", JSONObject.NULL).put("stop_utc_ms", JSONObject.NULL)
            }
            "capture_session_stop" -> cur?.let { it.put("stop_seq", e.seq).put("stop_utc_ms", e.stamp.utcMs); close() }
            LoggerBuild.ACTION -> if (cur != null) {
                val d = parseBuildDetail(e.detail)
                val b = JSONObject().put("seq", e.seq).put("utc_ms", e.stamp.utcMs)
                for (k in listOf("reason", "version_name", "version_code", "last_update_ms", "commit", "dirty", "rules_sha256")) {
                    b.put(k, d[k] ?: JSONObject.NULL)
                }
                builds.put(b)
            }
        }
    }
    close()
    return out
}
