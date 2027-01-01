package dev.gunsweat.remoteagent.util

enum class CodeTokenType {
    PLAIN, KEYWORD, STRING, COMMENT, NUMBER, TYPE, FUNCTION, ANNOTATION,
    ADDED, REMOVED, META,
}

data class CodeToken(val text: String, val type: CodeTokenType)

/**
 * Lightweight regex-free syntax highlighter. It scans once and emits coalesced spans so it is
 * cheap enough to run on code blocks while a response is still streaming.
 */
object CodeHighlighter {
    private val cLike = setOf("kotlin", "java", "javascript", "typescript", "jsx", "tsx", "c", "cpp", "c++", "csharp", "cs", "go", "rust", "swift", "dart", "scala", "php")
    private val hashLike = setOf("python", "py", "bash", "sh", "shell", "zsh", "yaml", "yml", "toml", "ruby", "rb", "perl", "r", "powershell", "ps1", "dockerfile", "ini")
    private val dashLike = setOf("sql", "lua")
    private val backtickStrings = setOf("javascript", "typescript", "jsx", "tsx", "go", "bash", "sh", "shell", "zsh")

    private val keywords: Map<String, Set<String>> = mapOf(
        "kotlin" to setOf("package", "import", "class", "interface", "object", "fun", "val", "var", "if", "else", "when", "for", "while", "do", "return", "break", "continue", "try", "catch", "finally", "throw", "is", "as", "in", "out", "null", "true", "false", "this", "super", "override", "open", "data", "sealed", "enum", "companion", "private", "public", "protected", "internal", "lateinit", "suspend", "inline", "const", "by", "where", "init", "constructor", "typealias", "abstract", "final", "annotation", "operator", "infix", "tailrec", "vararg", "reified", "expect", "actual"),
        "java" to setOf("package", "import", "class", "interface", "enum", "extends", "implements", "public", "private", "protected", "static", "final", "abstract", "void", "int", "long", "double", "float", "boolean", "char", "byte", "short", "if", "else", "for", "while", "do", "switch", "case", "default", "return", "break", "continue", "try", "catch", "finally", "throw", "throws", "new", "null", "true", "false", "this", "super", "record", "sealed", "permits", "var", "instanceof", "synchronized", "volatile", "transient", "native", "yield"),
        "javascript" to setOf("const", "let", "var", "function", "return", "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue", "try", "catch", "finally", "throw", "new", "class", "extends", "super", "this", "null", "undefined", "true", "false", "typeof", "instanceof", "in", "of", "import", "export", "from", "as", "async", "await", "yield", "static", "get", "set", "delete", "void"),
        "typescript" to setOf("const", "let", "var", "function", "return", "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue", "try", "catch", "finally", "throw", "new", "class", "extends", "super", "this", "null", "undefined", "true", "false", "typeof", "instanceof", "in", "of", "import", "export", "from", "as", "async", "await", "yield", "static", "get", "set", "interface", "type", "enum", "implements", "public", "private", "protected", "readonly", "abstract", "namespace", "declare", "keyof", "infer", "satisfies"),
        "python" to setOf("def", "class", "return", "if", "elif", "else", "for", "while", "break", "continue", "try", "except", "finally", "raise", "with", "as", "import", "from", "pass", "lambda", "yield", "async", "await", "global", "nonlocal", "assert", "del", "in", "is", "not", "and", "or", "None", "True", "False", "self", "match", "case"),
        "rust" to setOf("fn", "let", "mut", "const", "static", "struct", "enum", "trait", "impl", "for", "in", "while", "loop", "if", "else", "match", "return", "break", "continue", "pub", "use", "mod", "crate", "super", "self", "Self", "as", "where", "type", "unsafe", "async", "await", "move", "ref", "dyn", "true", "false", "Some", "None", "Ok", "Err", "extern", "macro_rules"),
        "go" to setOf("package", "import", "func", "var", "const", "type", "struct", "interface", "map", "chan", "go", "defer", "select", "case", "default", "switch", "if", "else", "for", "range", "return", "break", "continue", "fallthrough", "goto", "nil", "true", "false", "iota"),
        "c" to setOf("int", "long", "short", "char", "float", "double", "void", "unsigned", "signed", "const", "static", "extern", "struct", "union", "enum", "typedef", "if", "else", "for", "while", "do", "switch", "case", "default", "return", "break", "continue", "goto", "sizeof", "NULL", "true", "false"),
        "cpp" to setOf("int", "long", "short", "char", "float", "double", "void", "unsigned", "signed", "const", "constexpr", "static", "extern", "struct", "class", "union", "enum", "typedef", "using", "namespace", "template", "typename", "public", "private", "protected", "virtual", "override", "final", "if", "else", "for", "while", "do", "switch", "case", "default", "return", "break", "continue", "new", "delete", "try", "catch", "throw", "nullptr", "true", "false", "auto", "this"),
        "csharp" to setOf("using", "namespace", "class", "struct", "interface", "enum", "record", "public", "private", "protected", "internal", "static", "readonly", "const", "virtual", "override", "abstract", "sealed", "async", "await", "var", "void", "int", "long", "string", "bool", "double", "float", "decimal", "if", "else", "for", "foreach", "in", "while", "do", "switch", "case", "default", "return", "break", "continue", "try", "catch", "finally", "throw", "new", "null", "true", "false", "this", "base", "get", "set"),
        "bash" to setOf("if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until", "case", "esac", "function", "return", "exit", "export", "local", "readonly", "source", "set", "unset", "echo", "printf", "cd", "pwd", "read", "shift", "trap", "test", "sudo", "true", "false"),
        "json" to setOf("true", "false", "null"),
        "yaml" to setOf("true", "false", "null", "yes", "no"),
        "sql" to setOf("select", "from", "where", "insert", "into", "values", "update", "set", "delete", "create", "table", "alter", "drop", "index", "view", "join", "inner", "left", "right", "outer", "on", "group", "by", "order", "having", "limit", "offset", "as", "and", "or", "not", "null", "is", "in", "like", "between", "distinct", "union", "all", "case", "when", "then", "else", "end", "primary", "key", "foreign", "references", "default", "constraint", "begin", "commit", "rollback"),
    ).let { base ->
        val merged = base.toMutableMap()
        merged["kt"] = base["kotlin"]!!
        merged["kts"] = base["kotlin"]!!
        merged["js"] = base["javascript"]!!
        merged["jsx"] = base["javascript"]!!
        merged["ts"] = base["typescript"]!!
        merged["tsx"] = base["typescript"]!!
        merged["py"] = base["python"]!!
        merged["rs"] = base["rust"]!!
        merged["golang"] = base["go"]!!
        merged["c++"] = base["cpp"]!!
        merged["cc"] = base["cpp"]!!
        merged["hpp"] = base["cpp"]!!
        merged["cs"] = base["csharp"]!!
        merged["sh"] = base["bash"]!!
        merged["shell"] = base["bash"]!!
        merged["zsh"] = base["bash"]!!
        merged["yml"] = base["yaml"]!!
        merged["jsonc"] = base["json"]!!
        merged["json5"] = base["json"]!!
        merged["postgres"] = base["sql"]!!
        merged["postgresql"] = base["sql"]!!
        merged["mysql"] = base["sql"]!!
        merged["sqlite"] = base["sql"]!!
        merged
    }

    fun normalizeLanguage(language: String): String =
        language.trim().lowercase().substringBefore(' ').substringBefore('{').removePrefix("language-").trim()

    fun highlight(code: String, language: String): List<CodeToken> {
        val lang = normalizeLanguage(language)
        if (lang == "diff" || lang == "patch") return highlightDiff(code)
        val known = lang in cLike || lang in hashLike || lang in dashLike || lang in backtickStrings || lang in keywords
        if (!known) return listOf(CodeToken(code, CodeTokenType.PLAIN))
        val keys = keywords[lang] ?: keywords[when (lang) {
            "jsx", "tsx" -> "typescript"
            "kts" -> "kotlin"
            else -> lang
        }] ?: emptySet()

        val out = ArrayList<CodeToken>()
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isNotEmpty()) {
                out += CodeToken(plain.toString(), CodeTokenType.PLAIN)
                plain.clear()
            }
        }
        fun emit(text: String, type: CodeTokenType) {
            flushPlain()
            if (out.isNotEmpty() && out.last().type == type) {
                out[out.lastIndex] = CodeToken(out.last().text + text, type)
            } else {
                out += CodeToken(text, type)
            }
        }

        val n = code.length
        var i = 0
        while (i < n) {
            val ch = code[i]
            val next = code.getOrNull(i + 1)

            // Comments
            if (lang in cLike && ch == '/' && next == '/') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                emit(code.substring(i, end), CodeTokenType.COMMENT); i = end; continue
            }
            if (lang in cLike && ch == '/' && next == '*') {
                val close = code.indexOf("*/", i + 2)
                val end = if (close < 0) n else close + 2
                emit(code.substring(i, end), CodeTokenType.COMMENT); i = end; continue
            }
            if (lang in hashLike && ch == '#') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                emit(code.substring(i, end), CodeTokenType.COMMENT); i = end; continue
            }
            if (lang in dashLike && ch == '-' && next == '-') {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                emit(code.substring(i, end), CodeTokenType.COMMENT); i = end; continue
            }
            if ((lang == "sql" || lang == "xml" || lang == "html") && ch == '<' && code.startsWith("<!--", i)) {
                val close = code.indexOf("-->", i + 4)
                val end = if (close < 0) n else close + 3
                emit(code.substring(i, end), CodeTokenType.COMMENT); i = end; continue
            }

            // Strings
            if (ch == '"' || ch == '\'' || (ch == '`' && lang in backtickStrings)) {
                val triple = ch == '"' && code.startsWith("\"\"\"", i)
                val quote = if (triple) "\"\"\"" else ch.toString()
                var j = i + quote.length
                while (j < n) {
                    if (code[j] == '\\' && lang != "json") { j += 2; continue }
                    if (code.startsWith(quote, j)) { j += quote.length; break }
                    if (!triple && code[j] == '\n' && ch != '`') { break }
                    j++
                }
                val end = j.coerceAtMost(n)
                emit(code.substring(i, end), CodeTokenType.STRING); i = end; continue
            }

            // Annotations
            if (ch == '@' && lang in setOf("kotlin", "java", "typescript", "swift", "dart") && code.getOrNull(i + 1)?.isLetter() == true) {
                var j = i + 1
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                emit(code.substring(i, j), CodeTokenType.ANNOTATION); i = j; continue
            }

            // Numbers
            if (ch.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit())) {
                var j = i + 1
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '_' || code[j] == '.')) j++
                emit(code.substring(i, j), CodeTokenType.NUMBER); i = j; continue
            }

            // Identifiers / keywords
            if (ch.isLetter() || ch == '_' || ch == '$') {
                var j = i + 1
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '_' || code[j] == '$')) j++
                val word = code.substring(i, j)
                val lookup = if (lang in setOf("sql", "sqlite", "mysql", "postgres", "postgresql")) word.lowercase() else word
                var k = j
                while (k < n && code[k] == ' ') k++
                val type = when {
                    lookup in keys -> CodeTokenType.KEYWORD
                    code.getOrNull(k) == '(' -> CodeTokenType.FUNCTION
                    word.first().isUpperCase() && lang != "bash" && lang != "sh" -> CodeTokenType.TYPE
                    else -> CodeTokenType.PLAIN
                }
                if (type == CodeTokenType.PLAIN) plain.append(word) else emit(word, type)
                i = j; continue
            }

            plain.append(ch)
            i++
        }
        flushPlain()
        return out
    }

    private fun highlightDiff(code: String): List<CodeToken> {
        val out = ArrayList<CodeToken>()
        code.split('\n').forEachIndexed { index, line ->
            if (index > 0) out += CodeToken("\n", CodeTokenType.PLAIN)
            val type = when {
                line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") || line.startsWith("diff ") || line.startsWith("index ") -> CodeTokenType.META
                line.startsWith("+") -> CodeTokenType.ADDED
                line.startsWith("-") -> CodeTokenType.REMOVED
                else -> CodeTokenType.PLAIN
            }
            out += CodeToken(line, type)
        }
        return out
    }

    /** Maps a filename to a highlight language. */
    fun languageForFilename(name: String): String {
        val lower = name.lowercase().substringAfterLast('/')
        return when {
            lower.endsWith(".kt") || lower.endsWith(".kts") -> "kotlin"
            lower.endsWith(".java") -> "java"
            lower.endsWith(".ts") || lower.endsWith(".tsx") -> "typescript"
            lower.endsWith(".js") || lower.endsWith(".jsx") || lower.endsWith(".mjs") -> "javascript"
            lower.endsWith(".py") -> "python"
            lower.endsWith(".rs") -> "rust"
            lower.endsWith(".go") -> "go"
            lower.endsWith(".c") || lower.endsWith(".h") -> "c"
            lower.endsWith(".cpp") || lower.endsWith(".cc") || lower.endsWith(".hpp") -> "cpp"
            lower.endsWith(".cs") -> "csharp"
            lower.endsWith(".json") -> "json"
            lower.endsWith(".yaml") || lower.endsWith(".yml") -> "yaml"
            lower.endsWith(".toml") -> "toml"
            lower.endsWith(".xml") || lower.endsWith(".svg") -> "xml"
            lower.endsWith(".html") || lower.endsWith(".htm") -> "html"
            lower.endsWith(".css") || lower.endsWith(".scss") -> "css"
            lower.endsWith(".sh") || lower.endsWith(".bash") || lower.endsWith(".zsh") -> "bash"
            lower.endsWith(".sql") -> "sql"
            lower.endsWith(".md") || lower.endsWith(".markdown") -> "markdown"
            lower.endsWith(".diff") || lower.endsWith(".patch") -> "diff"
            lower == "dockerfile" -> "bash"
            else -> ""
        }
    }
}
