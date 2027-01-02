package app.yancey.actovia

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RichReplyTest {
    @Test fun codeLanguageNamesMatchDesktopAndIos() {
        assertEquals("TypeScript", displayCodeLanguage("typescript"))
        assertEquals("TypeScript", displayCodeLanguage("ts"))
        assertEquals("TSX", displayCodeLanguage("tsx"))
        assertEquals("JavaScript", displayCodeLanguage("js"))
        assertEquals("JSON", displayCodeLanguage("json"))
        assertEquals("Python", displayCodeLanguage("py"))
        assertEquals("Shell", displayCodeLanguage("sh"))
        assertEquals("Objective-C", displayCodeLanguage("objc"))
        assertEquals("C++", displayCodeLanguage("cpp"))
        assertEquals("C#", displayCodeLanguage("cs"))
        assertEquals("Swift", displayCodeLanguage("Swift"))
        assertEquals("Actovia-ask", displayCodeLanguage("actovia-ask"))
        assertEquals("CSS", displayCodeLanguage(" CSS "))
        assertEquals("", displayCodeLanguage(""))
        assertTrue(isPlainCodeLanguage(""))
        assertTrue(isPlainCodeLanguage("Plaintext"))
        assertTrue(isPlainCodeLanguage("text"))
        assertTrue(isPlainCodeLanguage("txt"))
        assertFalse(isPlainCodeLanguage("typescript"))
    }

    @Test fun syntaxHighlightingPreservesTheOriginalSourceAndAdaptsToTheTheme() {
        for ((language, code) in mapOf(
            "kt" to "val answer = 42 // 注释",
            "py" to "def f(x):\n    return x + 1",
            "ts" to "const x: number = 42",
            "json" to """{"x":true,"tag":"<b>"}""",
            "sh" to "echo 'hello' | grep --color",
            "swift" to "let answer = 42",
            "diff" to "@@ -1 +1 @@\r\n-before\r\n+after",
            "postgresql" to "SELECT id FROM messages"
        )) {
            val light = highlightCode(code, language, false)
            val dark = highlightCode(code, language, true)
            assertEquals(code, light.text)
            assertEquals(code, dark.text)
            assertTrue(language, light.spanStyles.size >= 2)
            assertNotEquals(language, light.spanStyles, dark.spanStyles)
        }
        assertTrue(highlightCode("val x = 42", "unknown", true).spanStyles.isEmpty())
        assertTrue(highlightCode("val x = 42".repeat(2500), "kt", true).spanStyles.isEmpty())
    }

    @Test fun streamingCodeKeepsColorsOnlyForAnUnchangedPrefix() {
        val first = highlightCode("val greeting = ", "kt", true)
        val next = pendingCode("val greeting = \"你好\"", first)
        assertEquals("val greeting = \"你好\"", next.text)
        assertEquals(first.spanStyles, next.spanStyles)
        val rewrite = pendingCode("fun greet()", next)
        assertEquals("fun greet()", rewrite.text)
        assertTrue(rewrite.spanStyles.isEmpty())
    }

    @Test fun generatedImagesRemainInlineAndOnlyUseLocalMediaIds() {
        val row = JSONObject("""{"id":"r","role":"toolResult","toolName":"image_generation","content":[],
            "details":{"size":"1536x1024","images":[
                {"chatId":"chat-1","mediaId":"img-1.png","width":1024,"height":1536},
                {"chatId":"chat-1","mediaId":"img-2.webp"}]}}""")
        val result = listOf(Line.parse(row)).transcript().single().body.single().result!!
        assertEquals("", result.output)
        assertEquals(listOf("media/chat-1/img-1.png", "media/chat-1/img-2.webp"), result.images.map { it.path() })
        assertEquals(2f / 3f, result.images.first().ratio)
        assertEquals(1.5f, result.images.last().ratio)
        assertNull(result.images.first().copy(chat = "..").path())
        for (name in listOf("bad.svg", "../other.png", "http://site.com/img.png", "image%2fpath.jpg")) {
            assertNull(result.images.first().copy(file = name).path())
        }
        assertTrue(Line.parse(row.put("isError", true)).result!!.images.isEmpty())
    }

    private val opening = "\n\n```actovia-follow-ups\n"

    @Test fun comparisonTableAndSuggestedPromptsAreSeparateFromCopyableBody() {
        val body = "比较\n\n| | A | B |\n|---|:---:|---:|\n|a\\|b|**高**|10|\n|少|1|\n\n结论"
        val text = body + opening + """[{"type":"prompt","text":" 下一步 "},{"type":"schedule","text":"每天检查"}]""" + "\n```"
        val reply = parseReply(text.replace("\n", "\r\n"))
        assertEquals(body, reply.body)
        assertEquals(3, reply.parts.size)
        val table = reply.parts[1] as ReplyPart.Table
        assertEquals(listOf("a|b", "**高**", "10"), table.rows[1])
        assertEquals(listOf("少", "1", ""), table.rows[2])
        assertEquals(AlignmentHint.End, table.align.last())
        assertEquals(listOf(FollowUp("下一步", false), FollowUp("每天检查", true)), reply.suggestions)
    }

    @Test fun streamingAndMalformedSuggestionMetadataStayOutOfProse() {
        val invalid = listOf(
            "[]", "null", "oops", """[{"type":"prompt","text":"ok","url":"file:/"}]""",
            """[{"type":"unknown","text":"hello"}]""", """[{"type":"prompt","text":"a\nb"}]""",
            """[{"type":"prompt","text":"a"},{"type":"prompt","text":" a"}]""",
            """[{"type":"prompt","text":"ok"}] tail"""
        )
        for (source in invalid + "[]".padEnd(2000)) {
            val reply = parseReply("reply" + opening + source + "\n```")
            assertTrue(reply.suggestions.isEmpty())
            assertEquals(listOf(ReplyPart.Prose("reply")), reply.parts)
        }
        assertEquals("reply", parseReply("reply" + opening + "[{").body)
    }

    @Test fun literalExamplesDoNotBecomeActionsOrTables() {
        val example = "a | b\n--- | ---\nx | y" + opening + "[]\n```"
        for (mark in listOf("~~~~", "````")) {
            val code = parseReply(mark + "md\n" + example + "\n" + mark).parts.single()
            assertEquals(ReplyPart.Code("md", example, true), code)
        }
        assertEquals("a", (parseReply("```kt\na").parts.single() as ReplyPart.Code).text)
        val embedded = "before" + opening + "[]\n```\nafter"
        assertEquals(embedded, parseReply(embedded).body)
    }

    @Test fun optionalPipesWorkButProseAndBrokenHeadersStayIntact() {
        assertTrue(parseReply("a | b\n-- | --\n1 | 2").parts.single() is ReplyPart.Table)
        for (line in listOf("one | two", "a | b\n:--- | :-- | --", "x | y\nz | ---")) {
            assertEquals(ReplyPart.Prose(line), parseReply(line).parts.single())
        }
    }

    @Test fun typedQuestionsAndDecisionsRoundTripAsDesktopAnswers() {
        val q = """{"id":"a","text":"Pick","type":"single","options":["A","B"]}"""
        assertNull(parseInteractive("ask", """{"title":"T","questions":[$q,$q]}"""))
        assertNull(parseInteractive("ask", """{"title":"T","questions":[null]}"""))
        val ask = parseInteractive("ask", """{"title":"Title","questions":[$q]}""")!!
        val answer = ask.answer("run", null, listOf("**Pick** B"))
        assertEquals("**Pick** B", readableAnswer(answer))
        assertEquals("run", JSONObject(answer.lines()[1]).getString("ref"))
        assertNull(readableAnswer("```actovia-answer\n{}\n```\n\nprivate"))
        val confirm = parseInteractive("confirm", """{"title":"OK?"}""")!!
        val head = JSONObject(confirm.answer("run", false, listOf("No")).lines()[1])
        assertEquals("reject", head.getString("decision"))
        assertNull(parseInteractive("stock", """{"symbol":"X:BAD?url"}"""))
    }

    @Test fun researchDoesNotRequestInteractiveResponses() {
        val line = Line("m", "user", "question")
        val body = turn("c", line, Options())
        assertTrue(body.getBoolean("followUps"))
        assertEquals(2, body.getInt("interactiveUI"))
        val research = turn("c", line, Options(research = true))
        assertFalse(research.has("interactiveUI"))
        assertFalse(research.has("followUps"))
    }

    private val call = Line.parse(JSONObject("""{"id":"a","runId":"r","role":"assistant","content":[
        {"type":"thinking","thinking":"private"},
        {"type":"toolCall","id":"x","name":"terminal","arguments":{"command":"ls"}}]}"""))
    private val result = Line.parse(JSONObject("""{"id":"b","runId":"r","role":"toolResult","toolCallId":"x",
        "toolName":"terminal","details":{"command":"ls","exitCode":1,"stderr":"error"}}"""))

    @Test fun oneExpandableResultPerToolWithoutExposingReasoningOrCrossingRuns() {
        assertEquals("", call.text)
        assertEquals("ls", listOf(call).visible().single().calls.single().summary)
        val terminal = listOf(call, result).visible().single().result!!
        assertTrue(terminal.failed)
        assertTrue(terminal.output.contains("error"))
        assertEquals("ls", terminal.call?.summary)
        assertEquals(2, listOf(call.copy(text = "Intro"), result).visible().size)
        assertEquals(2, listOf(call, result.copy(run = "other")).visible().size)
        assertNull(listOf(call, Line("u", "user", "new"), result).visible().last().result?.call)
        assertTrue(listOf(call.copy(attempt = "folded"), result).visible().isEmpty())
    }

    @Test fun sourcesAllowOnlyBrowsableWebAddresses() {
        val row = JSONObject("""{"toolName":"web_search","details":[{"link":"https://example.com/about"},
            {"link":"javascript:alert(0)"},{"link":"file:///private"},{"link":"https://user@site.com"},
            {"link":"https://example.com/about"}]}""")
        assertEquals("example.com", ToolResult.parse(row, "").links.single().host)
    }

    @Test fun fileContentAndArtifactsAreDecodedByToolNameAndStatus() {
        val read = JSONObject("""{"toolName":"read_file","details":{"content":"hello","path":"a.md"}}""")
        assertEquals("hello", ToolResult.parse(read, "").output)
        val row = JSONObject("""{"toolName":"create_artifact","details":{"type":"artifact","artifactId":"abc","code":"demo"}}""")
        assertEquals("demo", ToolResult.parse(row, "").artifact?.code)
        assertNull(ToolResult.parse(row.put("isError", true), "").artifact)
        assertNull(ToolResult.parse(row.put("isError", false).put("toolName", "web_search"), "").artifact)
    }

    @Test fun artifactRequestsAreRestrictedToBuildAssetsAndSimpleIds() {
        assertEquals("artifacts/c-1/a_2", artifactPath("c-1", "a_2"))
        for (bad in listOf("", ".", "..", "/chat", "%2e", "a?b", "sandbox")) {
            assertTrue(runCatching { artifactPath(bad, "a") }.isFailure)
        }
        assertEquals(setOf("assets/main-abc.js", "assets/style.css"), sandboxDependencies(
            """<script src="../../../../assets/main-abc.js"></script><link href="/assets/style.css">"""))
        for (bad in listOf("assets/../chat.js", "assets/a?b.css", "https://example.com/assets/evil.js",
            "assets/evil.html", "assets/%2f.js", "assets/.js")) {
            assertTrue(runCatching { sandboxDependencies("""<script src="$bad"></script>""") }.isFailure)
        }
    }
}
