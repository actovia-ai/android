package app.yancey.actovia

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import java.util.UUID

class ProtocolTest {
    private val pin = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32))
    private val link = "actovia://pair?h=studio.ts.net%2C192.168.2.4%2Cstudio.local&p=63129" +
        "&f=$pin&c=abc-_123&n=Studio+%2B+%E5%AE%B6"

    @Test fun desktopLinkPreservesAllAddressesAndEscapes() {
        val pairing = requireNotNull(Pairing.parse("  $link\n"))
        assertEquals(listOf("studio.ts.net", "192.168.2.4", "studio.local"), pairing.computer.hosts)
        assertEquals("Studio + 家", pairing.computer.name)
        assertEquals(63129, pairing.computer.port)
        assertEquals("abc-_123", pairing.code)
        assertNull(pairing.computer.token)
        val computer = pairing.computer.paired(JSONObject("""{"deviceId":"test","token":"secret"}"""), "studio.local")
        assertEquals("studio.local", computer.hosts.first())
        assertEquals("secret", Computer.decode(computer.encode()).token)
        assertFalse(computer.encode().toString().contains(pairing.code))
        assertFalse(computer.toString().contains("secret"))
    }

    @Test fun rejectInvalidOrAmbiguousRoutes() {
        listOf(
            link.replace("actovia:", "https:"), link.replace("pair?", "pair/go?"),
            link.replace("63129", "65536"), link.replace("63129", "0"),
            link.replace(pin, "no"), link.replace("abc-_123", ""), "$link&c=abc",
            link.replace("studio.ts.net", "other%40name"), link.replace("studio.local", "a%2Fb"),
            link.replace("pair?", "a@pair?"), "$link#fragment"
        ).forEach { assertNull(it, Pairing.parse(it)) }
    }

    @Test fun pagingAndSearchUseDesktopShapes() {
        val index = Index.parse(JSONObject("""{
          "chats":[{"id":"one","title":"One"},{"id":"two","title":"Two"}],
          "favorites":[{"id":"two","title":"Two","favorite":true}],"olderCursor":"date|one"}"""))
        assertEquals(listOf("two", "one"), index.threads.map { it.id })
        assertTrue(index.threads.first().favorite)
        assertEquals("date|one", index.cursor)
        val matches = Index.parse(JSONArray("""[{"chatId":"id","title":"A","snippets":[{"text":"found"}]}]"""))
        assertEquals("found", matches.threads.single().snippet)
        val groups = Index.parse(JSONArray("""[{"id":"a","archived":true},{"id":"b"}]"""), true)
        assertEquals("b", groups.threads.single().id)
        assertTrue(groups.threads.single().group)
    }

    @Test fun submitOnlyTheNewQuestionWithProtocolTwo() {
        val chat = UUID.randomUUID().toString()
        val question = Line(UUID.randomUUID().toString(), "user", "请解释")
        val payload = turn(chat, question, Options())
        assertEquals(2, payload.getInt("protocol"))
        assertFalse(payload.has("messages"))
        assertFalse(payload.has("reasoningEffort"))
        assertEquals(2, payload.getInt("interactiveUI"))
        assertTrue(payload.getBoolean("followUps"))
        assertFalse(payload.has("interactiveUIData"))
        val message = payload.getJSONObject("message")
        assertEquals(question.id, message.getString("runId"))
        assertEquals(question.text, message.getString("content"))
        val image = turn(chat, question, Options("high", true), "Zg==")
        assertFalse(image.has("interactiveUI"))
        assertFalse(image.has("followUps"))
        assertEquals("high", image.getString("reasoningEffort"))
        assertEquals("Deep Research", image.getJSONArray("advancedTools").getString(0))
        val parts = image.getJSONObject("message").getJSONArray("content")
        assertEquals("image/jpeg", parts.getJSONObject(1).getString("mimeType"))
    }

    @Test fun replaceSnapshotByIdAndMergeStoredRunWithoutLosingOlderRows() {
        val first = Line("r1", "user", "prior")
        val next = Line("r2", "user", "question")
        val initial = listOf(first, Line("a1", "assistant", "prior answer", "r1"), next)
        val partial = initial.upsert(Line("a2", "assistant", "hi", "r2"))
            .upsert(Line("a2", "assistant", "hi!", "r2"))
        assertEquals(4, partial.size)
        val result = partial.finish(JSONObject("""{
          "messages":[{"id":"r2","role":"user","content":"question"},
          {"id":"a3","role":"assistant","content":[{"type":"text","text":"stored"}]}],
          "attempts":{"r1":"folded","r2":"chosen"}}"""), "r2")
        assertEquals(4, result.size)
        assertEquals(listOf("question", "stored"), result.visible().map { it.text })
        assertEquals("r1", result.first().id)
        val legacy = result.finish(JSONObject("""{"messages":[{"role":"user","id":"r1","content":"only"}]}"""), "r1")
        assertEquals("only", legacy.single().text)
    }

    @Test fun regenerateCopiesTheEntireOriginalQuestionAndItsGroup() {
        val original = JSONObject("""{"id":"old","role":"user","alternateOf":"first","content":[
            {"type":"text","text":"a file","file":{"name":"notes.txt","contentType":"text/plain"}},
            {"type":"image","data":"Zg==","mimeType":"image/png"}
        ]}""")
        val payload = turn("chat", Line("new", "user", "shortened"), Options(), original = original)
        val message = payload.getJSONObject("message")
        assertEquals("new", message.getString("runId"))
        assertEquals("first", message.getString("alternateOf"))
        assertEquals(original.get("content").toString(), message.get("content").toString())
        assertTrue(runCatching { turn("chat", Line("new", "user", ""), Options(),
            original = original.put("truncated", true)) }.isFailure)
    }

    @Test fun multilineSseHandlesHeartbeatsCrLfAndUnknownFrames() {
        val frames = mutableListOf<String>()
        val stream = ": ping\r\n\r\ndata: {\"type\":\r\ndata:\"future\"}\r\n\r\n" +
            "data:{\"type\":\"done\"}\n\ndata: {\"type\":\"cut"
        readEvents(stream.reader().buffered()) { frames.add(it.getString("type")) }
        assertEquals(listOf("future", "done"), frames)
    }

    @Test fun approvalsHaveExplicitScopeAndSafeDisplay() {
        val approval = Approval("turn", "call", "terminal", "test", 123L, false)
        assertEquals("deny", approval.decision(false).getString("decision"))
        assertEquals("allow", approval.decision(true).getString("decision"))
        assertEquals("turn", approval.decision(true).getString("runId"))
        assertEquals("call", approval.decision(true).getString("toolCallId"))
        assertEquals("left⏎right⇥�", sanitize("left\r\n\u202Eright\t\u0001"))
    }

    @Test fun pendingGroupQuestionsAndOptionsAreRestored() {
        val row = JSONObject("""{"id":"one","role":"pm","content":"Which?",
            "parts":[{"kind":"question","questionId":"qid","status":"pending","options":["A","B"]}]}""")
        val message = Line.parse(row)
        assertEquals("qid", message.question)
        assertEquals(listOf("A", "B"), message.options)
        row.getJSONArray("parts").getJSONObject(0).put("status", "answered")
        assertNull(Line.parse(row).question)
    }
}
