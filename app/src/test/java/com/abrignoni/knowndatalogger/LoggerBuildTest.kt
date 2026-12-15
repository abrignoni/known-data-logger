package com.abrignoni.knowndatalogger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggerBuildTest {
    private val ruleA = Rule(id = "a", pkg = "com.y", viewId = "com.y:id/send", labelRegex = null, action = "sent_message",
        content = null, verifiedWith = null, event = "tap")
    private val ruleB = Rule(id = "b", pkg = "com.x", viewId = null, labelRegex = "^Send$", action = "sent_message",
        content = "last_typed", verifiedWith = "Pixel, é", event = "tap")

    private val build = LoggerBuild(versionName = "0.6.0", versionCode = 9, lastUpdateMs = 1_700_000_000_000,
        commit = "4702a96" + "0".repeat(33), dirty = false, rulesSha256 = "r1", bundledRules = 40, localRules = 2)

    /** The value written out in SPEC's recipe, computed separately in Python from that text. */
    @Test fun rulesDigestMatchesTheSpecRecipe() {
        assertEquals("36bff10655d055079849fc0a66727050f8fd5ea95741ddb5b3998ce795299774", rulesDigest(listOf(ruleB, ruleA)))
    }

    @Test fun rulesDigestIgnoresOrderButSeesEveryField() {
        assertEquals(rulesDigest(listOf(ruleA, ruleB)), rulesDigest(listOf(ruleB, ruleA)))
        assertNotEquals(rulesDigest(listOf(ruleA, ruleB)), rulesDigest(listOf(ruleA, ruleB.copy(labelRegex = "^Send!$"))))
        assertNotEquals(rulesDigest(listOf(ruleA, ruleB)), rulesDigest(listOf(ruleA, ruleB.copy(verifiedWith = null))))
        // A null field and an empty one are different rules.
        assertNotEquals(rulesDigest(listOf(ruleA)), rulesDigest(listOf(ruleA.copy(content = ""))))
        assertNotEquals(rulesDigest(listOf(ruleA)), rulesDigest(emptyList()))
    }

    @Test fun detailReadsBack() {
        val d = parseBuildDetail(build.detail(LoggerBuild.SESSION_START))
        assertEquals("session_start", d["reason"])
        assertEquals("0.6.0", d["version_name"])
        assertEquals("9", d["version_code"])
        assertEquals("1700000000000", d["last_update_ms"])
        assertEquals(build.commit, d["commit"])
        assertEquals("false", d["dirty"])
        assertEquals("r1", d["rules_sha256"])
        assertEquals("40", d["bundled_rules"])
        assertEquals("2", d["local_rules"])
        val none = parseBuildDetail(build.copy(commit = null, dirty = null).detail(LoggerBuild.BUILD_CHANGED))
        assertEquals("unknown", none["commit"])
        assertEquals("unknown", none["dirty"])
    }

    @Test fun aNewRowIsDueOnlyWhenSomethingChanged() {
        assertNull(LoggerBuild.reasonToLog(build.buildKey, "r1", build))
        assertEquals(LoggerBuild.RULES_CHANGED, LoggerBuild.reasonToLog(build.buildKey, "r0", build))
        assertEquals(LoggerBuild.BUILD_CHANGED, LoggerBuild.reasonToLog(null, null, build))
        // A test build that kept the version name and code still shows as a new build.
        val reinstalled = build.copy(lastUpdateMs = build.lastUpdateMs!! + 60_000)
        assertEquals(LoggerBuild.BUILD_CHANGED, LoggerBuild.reasonToLog(build.buildKey, "r1", reinstalled))
        assertEquals(LoggerBuild.BUILD_CHANGED, LoggerBuild.reasonToLog(build.buildKey, "r1", build.copy(dirty = true)))
    }

    private fun row(seq: Long, action: String, detail: String? = null, rev: Int = 0) = Entry(
        seq = seq, entryId = "e$seq", revisionN = rev, kind = Kind.SYSTEM_EVENT, scenarioId = "sc", deviceLabel = "d", profileId = 1,
        stamp = Stamp(1_000 * seq, "UTC", 0, seq, 1, null, null), timeQuality = "exact", windowS = null, editedUtcMs = 0,
        appPackage = null, appVersion = null, account = null, action = action, content = null, counterpart = null,
        direction = null, conversationId = null, refersTo = null, expectedArtifacts = emptyList(), detail = detail,
        source = "system", reviewed = true,
    )

    @Test fun sessionsListTheBuildsLoggedInsideThem() {
        val rows = listOf(
            row(1, LoggerBuild.ACTION, build.detail(LoggerBuild.SESSION_START)), // outside any session: not listed
            row(2, "capture_session_start"),
            row(3, LoggerBuild.ACTION, build.detail(LoggerBuild.SESSION_START)),
            row(4, LoggerBuild.ACTION, build.copy(dirty = true).detail(LoggerBuild.BUILD_CHANGED)),
            row(5, "capture_session_stop"),
            row(6, "capture_session_start"),
        )
        val s = sessionBuilds(rows)
        assertEquals(2, s.length())
        val first = s.getJSONObject(0)
        assertEquals(2L, first.getLong("start_seq"))
        assertEquals(5L, first.getLong("stop_seq"))
        val builds = first.getJSONArray("builds")
        assertEquals(2, builds.length())
        assertEquals("session_start", builds.getJSONObject(0).getString("reason"))
        assertEquals("true", builds.getJSONObject(1).getString("dirty"))
        assertEquals(3L, builds.getJSONObject(0).getLong("seq"))
        // The second session has no stop and, being from before the row existed, no build.
        val second = s.getJSONObject(1)
        assertTrue(second.isNull("stop_seq"))
        assertEquals(0, second.getJSONArray("builds").length())
    }
}
