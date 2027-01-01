package dev.gunsweat.remoteagent

import dev.gunsweat.remoteagent.data.EventDto
import dev.gunsweat.remoteagent.data.LiveReducer
import dev.gunsweat.remoteagent.data.MessageDto
import dev.gunsweat.remoteagent.util.CodeHighlighter
import dev.gunsweat.remoteagent.util.CodeTokenType
import dev.gunsweat.remoteagent.util.DiffLineType
import dev.gunsweat.remoteagent.util.DiffParser
import dev.gunsweat.remoteagent.util.LinkParser
import dev.gunsweat.remoteagent.util.MarkdownParser
import dev.gunsweat.remoteagent.util.MdBlock
import dev.gunsweat.remoteagent.util.ParsedLink
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkParserTest {
    @Test
    fun pairingLinkAtRoot() {
        val parsed = LinkParser.parse("https://oc.example.com/auth/connect/AbC_123-x") as ParsedLink.Pairing
        assertEquals("https://oc.example.com", parsed.baseUrl)
        assertEquals("AbC_123-x", parsed.code)
    }

    @Test
    fun pairingLinkUnderMountPath() {
        val parsed = LinkParser.parse("https://example.com/oc/auth/connect/CODE/?foo=1") as ParsedLink.Pairing
        assertEquals("https://example.com/oc", parsed.baseUrl)
        assertEquals("CODE", parsed.code)
    }

    @Test
    fun pairingLinkKeepsFallbackPassword() {
        val parsed = LinkParser.parse("https://example.com/auth/connect/CODE?password=hunter2") as ParsedLink.Pairing
        assertEquals("hunter2", parsed.fallbackToken)
    }

    @Test
    fun passwordQueryIsExtractedAndStripped() {
        val parsed = LinkParser.parse("http://192.168.1.20:4096/?password=s3cret") as ParsedLink.Server
        assertEquals("http://192.168.1.20:4096", parsed.baseUrl)
        assertEquals("s3cret", parsed.password)
    }

    @Test
    fun hashPairAndTokenAreSupported() {
        val pair = LinkParser.parse("https://remote.example.com/#pair=PAIR_99") as ParsedLink.Pairing
        assertEquals("PAIR_99", pair.code)
        assertEquals("https://remote.example.com", pair.baseUrl)

        val token = LinkParser.parse("https://remote.example.com/prefix/#token=tok123") as ParsedLink.Server
        assertEquals("https://remote.example.com/prefix", token.baseUrl)
        assertEquals("tok123", token.password)
    }

    @Test
    fun bareLocalHostGetsHttp() {
        val parsed = LinkParser.parse("localhost:4096") as ParsedLink.Server
        assertEquals("http://localhost:4096", parsed.baseUrl)
        assertEquals(null, parsed.password)
    }

    @Test
    fun publicBareHostGetsHttps() {
        assertEquals("https://opencode.example.com", LinkParser.parsePlainServer("opencode.example.com/"))
        assertEquals("http://10.0.2.2:4096", LinkParser.parsePlainServer("10.0.2.2:4096"))
    }

    @Test
    fun pastedChatMessageIsRecovered() {
        val parsed = LinkParser.parse("OpenCode link:\nhttp://127.0.0.1:49374/auth/connect/XYZ123\nExpires in 5 min.") as ParsedLink.Pairing
        assertEquals("http://127.0.0.1:49374", parsed.baseUrl)
        assertEquals("XYZ123", parsed.code)
    }

    @Test
    fun serverQueryOverride() {
        val parsed = LinkParser.parse("https://proxy.example.com/?server=https%3A%2F%2Fbox.example.com&password=pw") as ParsedLink.Server
        assertEquals("https://box.example.com", parsed.baseUrl)
        assertEquals("pw", parsed.password)
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankIsRejected() {
        LinkParser.parse("   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPairingCodeIsRejected() {
        LinkParser.parse("https://example.com/auth/connect/bad%20code")
    }
}

class MarkdownParserTest {
    @Test
    fun parsesCommonBlocks() {
        val md = """
            # Title

            Hello **world** and `code`.

            > quoted line

            - one
            - [x] done
              - nested

            1. first
            2. second

            | Name | Value |
            | --- | ---: |
            | a | 1 |
            | b | 2 |

            ```kotlin
            fun main() = println("hi")
            ```

            ---
        """.trimIndent()
        val blocks = MarkdownParser.parse(md)
        assertTrue(blocks[0] is MdBlock.Heading)
        assertEquals(1, (blocks[0] as MdBlock.Heading).level)
        assertTrue(blocks[1] is MdBlock.Paragraph)
        assertTrue(blocks[2] is MdBlock.Quote)
        val bullets = blocks[3] as MdBlock.ListBlock
        assertEquals(false, bullets.ordered)
        assertEquals(3, bullets.items.size)
        assertEquals(true, bullets.items[1].checked)
        assertEquals(1, bullets.items[2].level)
        val ordered = blocks[4] as MdBlock.ListBlock
        assertEquals(true, ordered.ordered)
        assertEquals(2, ordered.items[1].number)
        val table = blocks[5] as MdBlock.Table
        assertEquals(listOf("Name", "Value"), table.header)
        assertEquals(2, table.rows.size)
        val code = blocks[6] as MdBlock.Code
        assertEquals("kotlin", code.language)
        assertTrue(code.code.contains("println"))
        assertEquals(MdBlock.Rule, blocks[7])
    }

    @Test
    fun unclosedFenceBecomesCodeBlock() {
        val blocks = MarkdownParser.parse("intro\n\n```python\nprint('still streaming')\n")
        assertEquals(2, blocks.size)
        val code = blocks[1] as MdBlock.Code
        assertEquals("python", code.language)
        assertEquals("print('still streaming')", code.code)
    }

    @Test
    fun blankMarkdownProducesNoBlocks() {
        assertTrue(MarkdownParser.parse("  \n\n ").isEmpty())
    }
}

class CodeHighlighterTest {
    @Test
    fun highlightsKotlinBasics() {
        val tokens = CodeHighlighter.highlight("fun main() {\n  // hi\n  val x = \"s\"\n}", "kotlin")
        assertTrue(tokens.any { it.type == CodeTokenType.KEYWORD && it.text == "fun" })
        assertTrue(tokens.any { it.type == CodeTokenType.COMMENT && it.text.contains("hi") })
        assertTrue(tokens.any { it.type == CodeTokenType.STRING && it.text == "\"s\"" })
    }

    @Test
    fun unknownLanguageIsSinglePlainToken() {
        val code = "hello <world>"
        val tokens = CodeHighlighter.highlight(code, "brainfuck")
        assertEquals(1, tokens.size)
        assertEquals(code, tokens[0].text)
        assertEquals(CodeTokenType.PLAIN, tokens[0].type)
    }

    @Test
    fun diffLinesAreClassified() {
        val tokens = CodeHighlighter.highlight("@@ -1 +1 @@\n-old\n+new\n same", "diff")
        assertTrue(tokens.any { it.type == CodeTokenType.META && it.text.startsWith("@@") })
        assertTrue(tokens.any { it.type == CodeTokenType.REMOVED && it.text == "-old" })
        assertTrue(tokens.any { it.type == CodeTokenType.ADDED && it.text == "+new" })
    }

    @Test
    fun filenameToLanguage() {
        assertEquals("kotlin", CodeHighlighter.languageForFilename("src/Main.kt"))
        assertEquals("typescript", CodeHighlighter.languageForFilename("App.tsx"))
        assertEquals("diff", CodeHighlighter.languageForFilename("fix.patch"))
    }
}

class DiffParserTest {
    @Test
    fun classifiesUnifiedDiff() {
        val lines = DiffParser.parse("--- a/f\n+++ b/f\n@@ -1,2 +1,2 @@\n-old\n+new\n keep\n")
        assertEquals(DiffLineType.HEADER, lines[0].type)
        assertEquals(DiffLineType.HUNK, lines[2].type)
        assertEquals(DiffLineType.REMOVED, lines[3].type)
        assertEquals(DiffLineType.ADDED, lines[4].type)
        assertEquals(DiffLineType.CONTEXT, lines[5].type)
        assertEquals(6, lines.size)
    }
}

class LiveReducerTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val sid = "ses_test"

    private fun event(type: String, data: String, created: Long = 1_000L): EventDto =
        EventDto(type = type, created = created, data = json.parseToJsonElement(data).jsonObject)

    @Test
    fun buildsAssistantMessageFromEvents() {
        var live = emptyMap<String, MessageDto>()
        live = LiveReducer.apply(sid, live, event("session.step.started", """{"sessionID":"$sid","assistantMessageID":"msg_a","agent":"build","model":{"id":"m","providerID":"p"},"started":1000}"""))
        assertEquals("build", live["msg_a"]?.agent)
        live = LiveReducer.apply(sid, live, event("session.reasoning.started", """{"sessionID":"$sid","assistantMessageID":"msg_a","ordinal":0}"""))
        live = LiveReducer.apply(sid, live, event("session.reasoning.delta", """{"sessionID":"$sid","assistantMessageID":"msg_a","ordinal":0,"delta":"Think"}"""))
        live = LiveReducer.apply(sid, live, event("session.reasoning.ended", """{"sessionID":"$sid","assistantMessageID":"msg_a","ordinal":0,"text":"Thinking"}"""))
        live = LiveReducer.apply(sid, live, event("session.text.started", """{"sessionID":"$sid","assistantMessageID":"msg_a","ordinal":0}"""))
        live = LiveReducer.apply(sid, live, event("session.text.delta", """{"sessionID":"$sid","assistantMessageID":"msg_a","ordinal":0,"delta":"Hel"}"""))
        live = LiveReducer.apply(sid, live, event("session.text.delta", """{"sessionID":"$sid","assistantMessageID":"msg_a","ordinal":0,"delta":"lo"}"""))
        live = LiveReducer.apply(sid, live, event("session.text.ended", """{"sessionID":"$sid","assistantMessageID":"msg_a","ordinal":0,"text":"Hello"}"""))
        val message = live.getValue("msg_a")
        assertEquals(2, message.content.size)
        assertEquals("Thinking", message.content[0].text)
        assertNotNull(message.content[0].time?.completed)
        assertEquals("Hello", message.content[1].text)
    }

    @Test
    fun streamedToolLifecycle() {
        var live = emptyMap<String, MessageDto>()
        live = LiveReducer.apply(sid, live, event("session.step.started", """{"sessionID":"$sid","assistantMessageID":"msg_t","agent":"build","model":{"id":"m","providerID":"p"},"started":1000}"""))
        live = LiveReducer.apply(sid, live, event("session.tool.input.started", """{"sessionID":"$sid","assistantMessageID":"msg_t","id":"call_1","name":"shell"}"""))
        live = LiveReducer.apply(sid, live, event("session.tool.input.delta", """{"sessionID":"$sid","assistantMessageID":"msg_t","id":"call_1","delta":"{\"command\":\"ls\"}"}"""))
        live = LiveReducer.apply(sid, live, event("session.tool.input.ended", """{"sessionID":"$sid","assistantMessageID":"msg_t","id":"call_1","text":"{\"command\":\"ls\"}"}"""))
        live = LiveReducer.apply(sid, live, event("session.tool.called", """{"sessionID":"$sid","assistantMessageID":"msg_t","id":"call_1","input":{"command":"ls"},"executed":true}"""))
        var part = live.getValue("msg_t").content.single()
        assertEquals("shell", part.name)
        assertEquals("running", part.state?.status)
        live = LiveReducer.apply(sid, live, event("session.tool.success", """{"sessionID":"$sid","assistantMessageID":"msg_t","id":"call_1","content":[{"type":"text","text":"README.md"}],"executed":true}"""))
        part = live.getValue("msg_t").content.single()
        assertEquals("completed", part.state?.status)
        assertEquals("README.md", part.state?.content?.single()?.text)
        assertNotNull(part.time?.completed)
    }

    @Test
    fun ignoresOtherSessions() {
        val before = emptyMap<String, MessageDto>()
        val after = LiveReducer.apply(sid, before, event("session.text.delta", """{"sessionID":"ses_other","assistantMessageID":"msg_x","ordinal":0,"delta":"x"}"""))
        assertTrue(after === before)
    }
}
