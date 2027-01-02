package app.yancey.actovia

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import io.noties.prism4j.Prism4j
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val codeLanguageNames = mapOf(
    "bash" to "Bash", "c" to "C", "c++" to "C++", "cpp" to "C++", "cs" to "C#", "csharp" to "C#", "css" to "CSS",
    "dart" to "Dart", "diff" to "Diff", "dockerfile" to "Dockerfile", "docker" to "Dockerfile",
    "elixir" to "Elixir", "erlang" to "Erlang", "go" to "Go", "golang" to "Go", "graphql" to "GraphQL",
    "groovy" to "Groovy", "haskell" to "Haskell", "hs" to "Haskell", "html" to "HTML", "http" to "HTTP",
    "ini" to "INI", "java" to "Java", "javascript" to "JavaScript", "js" to "JavaScript", "json" to "JSON",
    "json5" to "JSON5", "jsonc" to "JSON", "jsx" to "JSX", "kotlin" to "Kotlin", "kt" to "Kotlin",
    "latex" to "LaTeX", "tex" to "LaTeX", "less" to "Less", "lua" to "Lua", "makefile" to "Makefile",
    "make" to "Makefile", "markdown" to "Markdown", "md" to "Markdown", "mermaid" to "Mermaid",
    "nginx" to "Nginx", "objc" to "Objective-C", "objectivec" to "Objective-C", "objective-c" to "Objective-C",
    "ocaml" to "OCaml", "perl" to "Perl", "php" to "PHP", "plaintext" to "Text", "text" to "Text",
    "txt" to "Text", "powershell" to "PowerShell", "ps1" to "PowerShell", "pwsh" to "PowerShell",
    "proto" to "Protobuf", "protobuf" to "Protobuf", "py" to "Python", "python" to "Python", "r" to "R",
    "rb" to "Ruby", "ruby" to "Ruby", "rs" to "Rust", "rust" to "Rust", "scala" to "Scala", "scss" to "SCSS",
    "sass" to "Sass", "sh" to "Shell", "shell" to "Shell", "zsh" to "Zsh", "fish" to "Fish",
    "console" to "Console", "shell-session" to "Console", "sql" to "SQL", "postgres" to "PostgreSQL",
    "postgresql" to "PostgreSQL", "mysql" to "MySQL", "sqlite" to "SQLite", "svelte" to "Svelte",
    "swift" to "Swift", "toml" to "TOML", "ts" to "TypeScript", "typescript" to "TypeScript",
    "tsx" to "TSX", "vue" to "Vue", "wasm" to "WebAssembly", "xml" to "XML", "yaml" to "YAML",
    "yml" to "YAML", "zig" to "Zig"
)

internal fun displayCodeLanguage(language: String): String {
    val key = language.trim().lowercase()
    codeLanguageNames[key]?.let { return it }
    return key.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}

internal fun isPlainCodeLanguage(language: String): Boolean =
    language.trim().lowercase() in setOf("", "plaintext", "plain", "text", "txt")

// Same light/dark token colours as the iOS and desktop code themes. Apply spans to
// the source itself: neither a grammar nor HTML escaping can change what gets copied.
private fun tokenColor(kind: String, dark: Boolean): Color? = when (kind) {
    "keyword", "boolean", "tag", "important", "deleted" -> Color(if (dark) 0xFFFC5FA3 else 0xFF9B2393)
    "string", "attr-value", "regex", "char", "string-property" -> Color(if (dark) 0xFFFC6A5D else 0xFFC41A16)
    "number", "symbol", "constant" -> Color(if (dark) 0xFFD0BF69 else 0xFF1C00CF)
    "comment", "prolog", "doctype" -> Color(if (dark) 0xFF92A1B1 else 0xFF5D6C79)
    "class-name", "type" -> Color(if (dark) 0xFF5DD8FF else 0xFF0B4F79)
    "function", "selector", "variable", "inserted" -> Color(if (dark) 0xFF67B7A4 else 0xFF326D74)
    "builtin", "annotation" -> Color(if (dark) 0xFFD0A8FF else 0xFF3900A0)
    "property", "attr-name", "atrule" -> Color(if (dark) 0xFFDEAA63 else 0xFF815F03)
    else -> null
}

private val highlighter by lazy { CodeLanguages.create() }
private val highlighting = Dispatchers.Default.limitedParallelism(1)
private const val maxHighlightedChars = 20_000
private val diffLine = Regex("""(?m)^(?:[+-]|@@|diff |index )[^\r\n]*""")
private val shellToken = Regex("""(?m)#[^\n]*|"[^"\n]*"|'[^'\n]*'|\$\{?\w+\}?|(?:^|(?<=[|;&]))[ \t]*[\w./-]+|\B--?[\w-]+""")

internal fun highlightCode(code: String, language: String, dark: Boolean): AnnotatedString {
    val plain = AnnotatedString(code)
    if (code.length > maxHighlightedChars || code.isBlank()) return plain
    val name = when (val id = language.trim().substringBefore(' ').lowercase()) {
        "kt", "kts" -> "kotlin"
        "ts", "tsx", "jsx", "js", "javascript", "typescript" -> "javascript"
        "xml", "svg", "html", "vue" -> "markup"
        "py", "python3" -> "python"
        "golang" -> "go"
        "jsonc", "json5" -> "json"
        "postgres", "postgresql", "mysql", "sqlite" -> "sql"
        "tex" -> "latex"
        "md" -> "markdown"
        "make" -> "makefile"
        "shell-session", "fish" -> "shell"
        "yml" -> "yaml"
        "rs", "rust" -> "clike"
        "c++" -> "cpp"
        "c#", "cs" -> "csharp"
        "" -> if (code.trimStart().firstOrNull() in listOf('{', '[')) "json" else return plain
        else -> id
    }
    val result = AnnotatedString.Builder(code)
    fun color(kind: String, start: Int, end: Int) {
        tokenColor(kind, dark)?.let { result.addStyle(SpanStyle(color = it), start, end) }
    }
    if (name == "diff" || name == "patch") {
        for (line in diffLine.findAll(code)) {
            val kind = when {
                line.value.startsWith("+++ ") || line.value.startsWith("--- ") -> "comment"
                line.value.startsWith('+') -> "inserted"
                line.value.startsWith('-') -> "deleted"
                else -> "type"
            }
            color(kind, line.range.first, line.range.last + 1)
        }
        return result.toAnnotatedString()
    }
    if (name in setOf("shell", "bash", "sh", "zsh", "console")) {
        for (token in shellToken.findAll(code)) {
            val kind = when (token.value.first()) {
                '#' -> "comment"
                '"', '\'' -> "string"
                '$' -> "variable"
                '-' -> "property"
                else -> "keyword"
            }
            color(kind, token.range.first, token.range.last + 1)
        }
        return result.toAnnotatedString()
    }
    var offset = 0
    fun visit(nodes: List<Prism4j.Node>) {
        for (node in nodes) when (node) {
            is Prism4j.Text -> offset += node.literal().length
            is Prism4j.Syntax -> {
                color(node.type(), offset, offset + node.matchedString().length)
                visit(node.children())
            }
        }
    }
    return try {
        val grammar = highlighter.grammar(name) ?: return plain
        visit(highlighter.tokenize(code, grammar))
        if (offset == code.length) result.toAnnotatedString() else plain
    } catch (_: RuntimeException) { plain }
      catch (_: StackOverflowError) { plain }
}

// While the next batch is tokenized, keep the colors of the completed prefix.
// Only an append may reuse the previous spans. Rewrites are shown immediately.
internal fun pendingCode(code: String, previous: AnnotatedString?): AnnotatedString = when {
    previous == null || code.length > maxHighlightedChars -> AnnotatedString(code)
    previous.text == code -> previous
    previous.spanStyles.isNotEmpty() && code.startsWith(previous.text) ->
        previous + AnnotatedString(code.substring(previous.length))
    else -> AnnotatedString(code)
}

@Composable
internal fun highlighted(language: String, code: String): AnnotatedString {
    val dark = isSystemInDarkTheme()
    return key(language, dark) {
        val result by produceState<AnnotatedString?>(null, code) {
            value = withContext(highlighting) { highlightCode(code, language, dark) }
        }
        pendingCode(code, result)
    }
}
