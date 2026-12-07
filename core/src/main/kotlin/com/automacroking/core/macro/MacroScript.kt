package com.automacroking.core.macro

import com.automacroking.core.coordinate.NormalizedPoint

enum class StepKind {
    TAP,
    LONG_PRESS,
    SWIPE,
    WAIT,
    FIND_TAP,
    SET_TEXT,
    WAIT_FOR_TEXT,
    GLOBAL_ACTION,
    LAUNCH_APP,
}

data class MacroStep(
    val id: Int,
    val order: Int,
    val kind: StepKind,
    val start: NormalizedPoint? = null,
    val end: NormalizedPoint? = null,
    val durationMs: Long = 80L,
    val delayAfterMs: Long = 350L,
    val targetText: String = "",
    val textMode: String = "REPLACE_ALL",
    val findText: String = "",
) {
    init {
        require(id > 0) { "스텝 ID는 1 이상이어야 합니다." }
        require(durationMs >= 20L) { "동작 시간은 20ms 이상이어야 합니다." }
        require(delayAfterMs >= 0L) { "대기 시간은 0ms 이상이어야 합니다." }
    }
}

data class MacroScript(
    val id: String,
    val name: String,
    val steps: List<MacroStep>,
    /** 0은 중지 전까지 무한 반복, 1 이상은 지정 횟수 반복. */
    val repeatCount: Int = 1,
) {
    init {
        require(id.isNotBlank()) { "매크로 ID는 비어 있을 수 없습니다." }
        require(repeatCount >= 0) { "반복 횟수는 0 이상이어야 합니다." }
    }
}

object MacroScriptCodec {

    fun serialize(script: MacroScript): String {
        val stepsJson = script.steps.sortedBy { it.order }.joinToString(prefix = "[", postfix = "]", separator = ",") { s ->
            val sx = s.start?.xRatio ?: 0f
            val sy = s.start?.yRatio ?: 0f
            val ex = s.end?.xRatio ?: 0f
            val ey = s.end?.yRatio ?: 0f
            val pid = s.start?.id ?: s.id
            val safeTarget = escapeJson(s.targetText)
            val safeMode = escapeJson(s.textMode)
            val safeFind = escapeJson(s.findText)
            """{"id":${s.id},"order":${s.order},"kind":"${s.kind.name}","pid":$pid,"sx":$sx,"sy":$sy,"ex":$ex,"ey":$ey,"dur":${s.durationMs},"delay":${s.delayAfterMs},"txt":"$safeTarget","tmode":"$safeMode","ftxt":"$safeFind"}"""
        }
        val safeName = escapeJson(script.name)
        val safeId = escapeJson(script.id)
        return """{"id":"$safeId","name":"$safeName","repeat":${script.repeatCount},"steps":$stepsJson}"""
    }

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "'").replace("\n", "\\n").replace("\r", "")

    private fun unescapeJson(value: String): String =
        value.replace("\\n", "\n").replace("\\\\", "\\")

    fun deserialize(raw: String): MacroScript? {
        if (raw.isBlank()) return null
        val id = Regex(""""id"\s*:\s*"([^"]+)"""").find(raw)?.groupValues?.get(1) ?: return null
        val name = unescapeJson(Regex(""""name"\s*:\s*"([^"]*)"""").find(raw)?.groupValues?.get(1) ?: "기본 매크로")
        val repeat = Regex(""""repeat"\s*:\s*(\d+)""").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 1

        val stepRegex = Regex(
            """\{\s*"id"\s*:\s*(\d+)\s*,\s*"order"\s*:\s*(\d+)\s*,\s*"kind"\s*:\s*"(TAP|LONG_PRESS|SWIPE|WAIT|FIND_TAP|SET_TEXT|WAIT_FOR_TEXT|GLOBAL_ACTION|LAUNCH_APP)"\s*,\s*"pid"\s*:\s*(\d+)\s*,\s*"sx"\s*:\s*([0-9.]+)\s*,\s*"sy"\s*:\s*([0-9.]+)\s*,\s*"ex"\s*:\s*([0-9.]+)\s*,\s*"ey"\s*:\s*([0-9.]+)\s*,\s*"dur"\s*:\s*(\d+)\s*,\s*"delay"\s*:\s*(\d+)(?:\s*,\s*"txt"\s*:\s*"([^"]*)")?(?:\s*,\s*"tmode"\s*:\s*"([^"]*)")?(?:\s*,\s*"ftxt"\s*:\s*"([^"]*)")?\s*\}""",
        )
        val steps = stepRegex.findAll(raw).map { m ->
            val sid = m.groupValues[1].toInt()
            val order = m.groupValues[2].toInt()
            val kind = StepKind.valueOf(m.groupValues[3])
            val pid = m.groupValues[4].toInt()
            val sx = m.groupValues[5].toFloat().coerceIn(0f, 1f)
            val sy = m.groupValues[6].toFloat().coerceIn(0f, 1f)
            val ex = m.groupValues[7].toFloat().coerceIn(0f, 1f)
            val ey = m.groupValues[8].toFloat().coerceIn(0f, 1f)
            val dur = m.groupValues[9].toLong().coerceAtLeast(20L)
            val delay = m.groupValues[10].toLong().coerceAtLeast(0L)
            val txt = unescapeJson(m.groupValues[11])
            val tmode = m.groupValues[12].ifEmpty { "REPLACE_ALL" }
            val ftxt = unescapeJson(m.groupValues[13])
            MacroStep(
                id = sid,
                order = order,
                kind = kind,
                start = if (kind == StepKind.TAP || kind == StepKind.LONG_PRESS || kind == StepKind.SWIPE) NormalizedPoint(pid, order, sx, sy) else null,
                end = if (kind == StepKind.SWIPE) NormalizedPoint(pid, order, ex, ey) else null,
                durationMs = dur,
                delayAfterMs = delay,
                targetText = txt,
                textMode = tmode,
                findText = ftxt,
            )
        }.sortedBy { it.order }.toList()

        return MacroScript(id = id, name = name, steps = steps, repeatCount = repeat)
    }
}

data class MacroLibrary(
    val schemaVersion: Int = 1,
    val activeId: String,
    val scripts: List<MacroScript>,
)

object MacroLibraryCodec {
    const val MAX_IMPORT_BYTES = 512 * 1024
    const val MAX_SCRIPTS = 100
    const val MAX_STEPS_PER_SCRIPT = 500

    fun serialize(library: MacroLibrary): String {
        val items = library.scripts.take(MAX_SCRIPTS).joinToString(prefix = "[", postfix = "]", separator = ",") {
            MacroScriptCodec.serialize(it)
        }
        return """{"schema":${library.schemaVersion},"activeId":"${library.activeId}","scripts":$items}"""
    }

    fun deserialize(raw: String): MacroLibrary? {
        if (raw.isBlank() || raw.length > MAX_IMPORT_BYTES) return null
        val schema = Regex(""""schema"\s*:\s*(\d+)""").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        if (schema < 1 || schema > 10) return null
        val activeId = Regex(""""activeId"\s*:\s*"([^"]+)"""").find(raw)?.groupValues?.get(1) ?: ""
        val scriptsBlock = Regex(""""scripts"\s*:\s*\[(.*)]\s*\}""", RegexOption.DOT_MATCHES_ALL)
            .find(raw)?.groupValues?.get(1) ?: return null

        val parsed = mutableListOf<MacroScript>()
        var depth = 0
        var startIdx = -1
        var inQuotes = false
        for (i in scriptsBlock.indices) {
            val ch = scriptsBlock[i]
            if (ch == '"' && (i == 0 || scriptsBlock[i - 1] != '\\')) {
                inQuotes = !inQuotes
            }
            if (inQuotes) continue
            if (ch == '{') {
                if (depth == 0) startIdx = i
                depth++
            } else if (ch == '}') {
                depth--
                if (depth == 0 && startIdx >= 0) {
                    val chunk = scriptsBlock.substring(startIdx, i + 1)
                    val script = MacroScriptCodec.deserialize(chunk)
                    if (script != null && script.steps.size <= MAX_STEPS_PER_SCRIPT) {
                        parsed.add(script)
                        if (parsed.size >= MAX_SCRIPTS) break
                    }
                    startIdx = -1
                }
            }
        }
        if (parsed.isEmpty()) return null
        val resolvedActive = if (parsed.any { it.id == activeId }) activeId else parsed.first().id
        return MacroLibrary(schemaVersion = schema, activeId = resolvedActive, scripts = parsed)
    }
}
