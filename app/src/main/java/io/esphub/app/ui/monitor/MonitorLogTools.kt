package io.esphub.app.ui.monitor

import java.util.Locale

data class LineEntry(
    val id: Long,
    val text: String,
    val isRx: Boolean,
    val timestampMs: Long,
    val bytes: ByteArray = text.toByteArray(),
)

enum class SearchMode { Smart, Literal, Regex }
enum class LogDirection { All, Rx, Tx }
enum class LogLevel { All, Error, Warning, Info, Debug }

data class MonitorQuery(
    val search: String = "",
    val mode: SearchMode = SearchMode.Smart,
    val matchCase: Boolean = false,
    val direction: LogDirection = LogDirection.All,
    val level: LogLevel = LogLevel.All,
    val include: String = "",
    val exclude: String = "",
    val onlyMatches: Boolean = false,
    val keywords: String = "error,fail,panic,warn,ready,connected",
    val hex: Boolean = false,
)

data class LogSpan(val start: Int, val end: Int, val color: Int = 0)
data class SearchHit(val lineId: Long, val span: LogSpan)
data class RenderedLogLine(
    val entry: LineEntry,
    val body: String,
    val level: LogLevel,
    val matches: List<LogSpan>,
    val keywords: List<LogSpan>,
)
data class MonitorQueryResult(
    val rows: List<RenderedLogLine> = emptyList(),
    val hits: List<SearchHit> = emptyList(),
    val error: String? = null,
)

/** Pure log processing: filters never change the captured buffer. */
object MonitorLogTools {
    private data class Term(val regex: Regex, val excluded: Boolean)
    private val ansi = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")
    private val levelPatterns = listOf(
        LogLevel.Error to Regex("(?i)(?:^\\s*E\\s*\\(|\\b(?:error|err|fail(?:ed|ure)?|fatal|panic|abort|assert|watchdog)\\b|错误|失败|崩溃)"),
        LogLevel.Warning to Regex("(?i)(?:^\\s*W\\s*\\(|\\b(?:warn(?:ing)?|timeout)\\b|警告|超时)"),
        LogLevel.Debug to Regex("(?i)(?:^\\s*[DV]\\s*\\(|\\b(?:debug|verbose|trace)\\b)"),
        LogLevel.Info to Regex("(?i)(?:^\\s*I\\s*\\(|\\binfo\\b)"),
    )

    fun level(text: String): LogLevel = levelPatterns.firstOrNull { it.second.containsMatchIn(ansi.replace(text, "")) }?.first ?: LogLevel.Info

    fun body(line: LineEntry, hex: Boolean): String = if (hex) {
        line.bytes.joinToString(" ") { "%02X".format(Locale.US, it.toInt() and 255) }
    } else ansi.replace(line.text, "")

    fun parseHex(text: String): ByteArray {
        val clean = text.replace(Regex("(?i)0x"), "").replace(Regex("[\\s,]+"), "")
        require(clean.isNotEmpty() && clean.length % 2 == 0 && clean.all { it.digitToIntOrNull(16) != null })
        return clean.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    fun process(lines: List<LineEntry>, query: MonitorQuery): MonitorQueryResult {
        val options = if (query.matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
        var error: String? = null
        val groups = try {
            when {
                query.search.isBlank() -> emptyList()
                query.mode == SearchMode.Regex -> listOf(listOf(Term(Regex(query.search, options), false)))
                query.mode == SearchMode.Literal -> listOf(listOf(Term(Regex(Regex.escape(query.search), options), false)))
                else -> smartTerms(query.search, options)
            }
        } catch (e: IllegalArgumentException) {
            error = e.message
            emptyList()
        }
        fun words(value: String) = value.split(',', '，', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val include = words(query.include)
        val exclude = words(query.exclude)
        val keywords = words(query.keywords).distinct().map { Regex(Regex.escape(it), options) }
        val rows = ArrayList<RenderedLogLine>()
        val hits = ArrayList<SearchHit>()
        for (line in lines) {
            if (query.direction == LogDirection.Rx && !line.isRx || query.direction == LogDirection.Tx && line.isRx) continue
            val body = body(line, query.hex)
            val level = level(line.text)
            if (query.level != LogLevel.All && query.level != level) continue
            if (include.isNotEmpty() && include.none { body.contains(it, !query.matchCase) }) continue
            if (exclude.any { body.contains(it, !query.matchCase) }) continue
            val matched = groups.filter { group -> group.all { it.regex.containsMatchIn(body) != it.excluded } }
            val spans = matched.flatMap { group ->
                group.filterNot { it.excluded }.flatMap { term ->
                    term.regex.findAll(body).take(512).map { LogSpan(it.range.first, it.range.last + 1) }.toList()
                }
            }.distinct().sortedBy { it.start }
            if (query.onlyMatches && groups.isNotEmpty() && matched.isEmpty()) continue
            val colored = keywords.flatMapIndexed { index, regex ->
                regex.findAll(body).take(512).map { LogSpan(it.range.first, it.range.last + 1, index % 3) }.toList()
            }
            rows += RenderedLogLine(line, body, level, spans, colored)
            spans.forEach { hits += SearchHit(line.id, it) }
            // Negative-only searches still support navigation to each matching line.
            if (matched.isNotEmpty() && spans.isEmpty()) hits += SearchHit(line.id, LogSpan(0, 0))
        }
        return MonitorQueryResult(rows, hits, error)
    }

    /** Space = AND, pipe = OR, leading minus = NOT; quotes preserve phrases. */
    private fun smartTerms(input: String, options: Set<RegexOption>): List<List<Term>> {
        val groups = mutableListOf<List<Term>>()
        var terms = mutableListOf<Term>()
        var index = 0
        while (index < input.length) {
            if (input[index].isWhitespace()) { index++; continue }
            if (input[index] == '|') {
                require(terms.isNotEmpty()) { "OR 两侧需要关键词" }
                groups += terms
                terms = mutableListOf()
                index++
                continue
            }
            val excluded = input[index] == '-'
            if (excluded) index++
            val token = StringBuilder()
            var quoted = false
            while (index < input.length) {
                val c = input[index]
                if (c == '"') { quoted = !quoted; index++; continue }
                if (c == '\\' && index + 1 < input.length && input[index + 1] in "\"\\") {
                    token.append(input[index + 1]); index += 2; continue
                }
                if (!quoted && (c.isWhitespace() || c == '|')) break
                token.append(c)
                index++
            }
            require(!quoted) { "请补全双引号" }
            require(token.isNotEmpty()) { "排除符号后需要关键词" }
            terms += Term(Regex(Regex.escape(token.toString()), options), excluded)
        }
        require(terms.isNotEmpty()) { "OR 两侧需要关键词" }
        groups += terms
        return groups
    }
}
