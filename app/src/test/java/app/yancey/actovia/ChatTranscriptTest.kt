package app.yancey.actovia

import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class ChatTranscriptTest {
    private val user = Line("q", "user", "Which phone?")
    private val answer = Line("a", "assistant", "Answer", "q", timestamp = 1000L, durationMs = 9500L)
    private fun call(i: Int, name: String = "web_search", text: String = "") =
        Line("c$i", "assistant", text, "q", calls = listOf(ToolCall("id$i", name, "query$i", null)))
    private fun result(i: Int, name: String = "web_search", failed: Boolean = false) =
        Line("r$i", "toolResult", "found", "q", tool = name,
            result = ToolResult("id$i", failed, null, "output$i", listOf(
                SourceLink("Result", "example.com", "https://example.com/${i % 2}")
            ), null))

    @Test fun sixToolsAndTheirNarrationBecomeOneTurnWithOneFooter() {
        val input = mutableListOf(user)
        repeat(6) {
            val name = if (it < 4) "web_search" else "web_fetch"
            input += call(it, name, if (it == 0) "Checking…" else "")
            input += result(it, name)
        }
        val turns = (input + answer).transcript()
        assertEquals(2, turns.size)
        val turn = turns.last()
        assertEquals(listOf(answer), turn.body)
        assertEquals(6, turn.steps.count { !it.isNote })
        assertEquals("Checking…", turn.steps.first().line.text)
        assertEquals("query5", turn.steps.last().call?.summary)
        assertEquals(2, turn.sources.size)
        assertEquals(9500L, turn.durationMs)
        assertEquals(1000L, turn.timestamp)
        assertFalse(turn.liveSteps())
    }

    @Test fun runIdDoesNotChangeAsStepsSettleAndTheAnswerStarts() {
        val pending = listOf(user, call(0)).transcript().last()
        assertTrue(pending.liveSteps())
        assertEquals("web_search", pending.pending?.name)
        val complete = listOf(user, call(0), result(0, failed = true), answer).transcript().last()
        assertEquals(pending.id, complete.id)
        assertNull(complete.pending)
        assertEquals(1, complete.failed)
        assertEquals(1, complete.steps.size)
        assertEquals(1, complete.body.size)
    }

    @Test fun legacyPagesWithoutRunIdsRespectUserBoundariesAndHiddenAttempts() {
        val a = call(1).copy(run = "c1")
        val b = result(1).copy(run = "r1", truncated = true)
        val second = Line("next", "user", "Second")
        val copy = b.copy(id = "r2", run = "r2")
        val turns = listOf(user, a, b, second, copy).transcript()
        assertEquals(4, turns.size)
        assertTrue(turns[1].steps.single().line.truncated)
        assertEquals("query1", turns[1].steps.single().call?.summary)
        assertNull(turns.last().steps.single().call)
        assertTrue(listOf(user.copy(attempt = "folded"), a, b).transcript().isEmpty())
    }

    @Test fun userFacingResultsAndMcpTextStayInBody() {
        val weather = result(1, "weather")
        val image = result(3).copy(pictures = listOf("base64"))
        val turn = listOf(user, call(1, "weather"), weather, call(2, "mcp", "Intro"),
            result(2, "mcp"), image, answer).transcript().last()
        assertEquals(listOf("r1", "c2", "r3", "a"), turn.body.map { it.id })
        assertEquals("Intro", turn.body[1].text)
        assertEquals("mcp", turn.steps.single().name)
    }

    @Test fun parallelCallsWithOnlyOneResultLeaveTheOtherPending() {
        val batch = call(1).copy(calls = call(1).calls + call(2).calls)
        val turn = listOf(user, batch, result(1)).transcript().last()
        assertEquals(2, turn.steps.size)
        assertEquals("id2", turn.pending?.call?.id)
        assertEquals(2, listOf(user, batch, result(1), result(2)).transcript().last().steps.size)
    }

    @Test fun speechOmitsMetadataCitationsAndInteractiveMarkup() {
        val text = "Hello 【1,2-source】.\n\n```actovia-ui\n<UI/>\n```\n\n```actovia-follow-ups\n[]\n```"
        assertEquals("Hello.", speechText(text) { it })
        assertTrue(parseReply(text).canSpeak())
        assertFalse(parseReply(text.substringAfter("\n\n")).canSpeak())
        assertFalse(parseReply("```kotlin\nval x = 1\n```").canSpeak())
        val parsed = Line.parse(JSONObject("""{"id":"m","role":"assistant","timestamp":300,"durationMs":2179}"""))
        assertEquals(300L, parsed.timestamp)
        assertEquals(2179L, parsed.durationMs)
    }

    @Test fun historyUsesIsoDateAndLiveFramesCanFallBackToTimestamp() {
        val row = JSONObject("""{"id":"m","role":"assistant","createdAt":"2026-01-01T08:00:00.123+08:00","timestamp":20}""")
        assertEquals(1767225600123L, Line.parse(row).timestamp)
        assertEquals(20L, Line.parse(row.put("createdAt", "unknown")).timestamp)
    }

    @Test fun faviconUsesOnlyTheSiteDomainAndAnHttpsImageRedirect() {
        val page = sourceLink(JSONObject("""{"link":"https://Docs.Example.com:8443/private?q=notes","siteName":"Example Docs"}"""))!!
        assertEquals("Example Docs", page.badgeLabel)
        assertEquals("https://www.google.com/s2/favicons?domain=docs.example.com&sz=64",
            googleFavicon(page.host).toString())
        val cdn = iconEndpoint(googleFavicon(page.host)!!)
        assertTrue(isIconRedirect(cdn))
        assertEquals("https://docs.example.com", cdn.queryParameter("url"))
        assertEquals("64", cdn.queryParameter("size"))
        assertFalse("private" in cdn.toString())
        for (host in listOf("127.0.0.1", "[::1]", "localhost", "computer.local", "a.test", "printer.lan",
            "a.invalid", "host.localhost", "user@site.com", "site.com/q", "host:8080")) {
            assertNull(host, googleFavicon(host))
        }
        assertTrue(isIconRedirect("https://t2.gstatic.com/faviconV2?size=64".toHttpUrl()))
        for (url in listOf("http://t2.gstatic.com/faviconV2", "https://t1.gstatic.com:8443/faviconV2",
            "https://t3.gstatic.com/other", "https://t1.gstatic.com.example.org/faviconV2")) {
            assertFalse(url, isIconRedirect(url.toHttpUrl()))
        }
    }

    @Test fun citationsUseOnlyPreviousOrCurrentSourcesAndKeepFirstMentionOrder() {
        val old = SourceLink("Earlier", "example.com", "https://example.com/old", 5)
        val later = old.copy(link = "https://example.com/later")
        val main = sourceLink(JSONObject("""{"rank":3,"link":"https://example.net","title":"Main"}"""))!!
        val other = old.copy(link = "https://example.com/more", rank = 11)
        fun search(id: String, entries: List<SourceLink>) =
            Line("search$id", "toolResult", "", id, tool = "web_search",
                result = ToolResult(id, false, null, "", entries, null))
        val first = answer.copy(text = "See【3, 5,7-source】 and【5, 99-source】.")
        val second = Line("b", "assistant", "Again【5-source】", "q2")
        val rows = listOf(user, search("q", listOf(other, main, main.copy(rank = 7))), first,
            Line("q2", "user", "Next"), search("q2", listOf(later)), second)
        val prior = priorSources(listOf("old" to old, "q2" to later), rows)
        assertEquals(listOf(old), prior)
        val turns = rows.transcript(prior)
        assertEquals(listOf(main, old, other), turns[1].sources)
        assertEquals("See[1][2] and[2].\n\n---\n\n## References\n\n" +
            "- [1] Main (example.net) https://example.net\n- [2] Earlier (example.com) https://example.com/old",
            turns[1].copyAnswer(first.text, "References"))
        assertEquals(listOf(later), turns.last().sources)
        val previousOnly = listOf(user, first).transcript(prior).last()
        assertEquals(listOf(old), previousOnly.sources)
        assertEquals("Nothing.", previousOnly.copyAnswer("Nothing【404-source】.", "References"))
    }
}
