package com.automacroking.core.macro

import com.automacroking.core.coordinate.NormalizedPoint
import java.util.Locale
import kotlin.math.floor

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

/** JSON 문자열 리터럴 본문으로 안전하게 넣기 위해 이스케이프한다. */
internal fun jsonEscape(value: String): String = buildString(value.length) {
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append(String.format(Locale.US, "\\u%04x", ch.code)) else append(ch)
        }
    }
}

/** Float.toString이 0.001 미만에서 지수 표기(9.0E-4)를 쓰지 않도록 고정 소수로 적는다. */
private fun formatRatio(value: Float): String =
    String.format(Locale.US, "%.5f", value.coerceIn(0f, 1f))

object MacroScriptCodec {

    fun serialize(script: MacroScript): String {
        val stepsJson = script.steps.sortedBy { it.order }.joinToString(prefix = "[", postfix = "]", separator = ",") { s ->
            val sx = formatRatio(s.start?.xRatio ?: 0f)
            val sy = formatRatio(s.start?.yRatio ?: 0f)
            val ex = formatRatio(s.end?.xRatio ?: 0f)
            val ey = formatRatio(s.end?.yRatio ?: 0f)
            val pid = s.start?.id ?: s.id
            val safeTarget = jsonEscape(s.targetText)
            val safeMode = jsonEscape(s.textMode)
            val safeFind = jsonEscape(s.findText)
            """{"id":${s.id},"order":${s.order},"kind":"${s.kind.name}","pid":$pid,"sx":$sx,"sy":$sy,"ex":$ex,"ey":$ey,"dur":${s.durationMs},"delay":${s.delayAfterMs},"txt":"$safeTarget","tmode":"$safeMode","ftxt":"$safeFind"}"""
        }
        val safeName = jsonEscape(script.name)
        val safeId = jsonEscape(script.id)
        return """{"id":"$safeId","name":"$safeName","repeat":${script.repeatCount},"steps":$stepsJson}"""
    }

    /**
     * 손상되었거나 임의로 편집된 JSON이 들어와도 예외를 던지지 않는다.
     * 숫자 파싱에 실패하거나 값이 유효하지 않은 스텝은 건너뛴다.
     */
    fun deserialize(raw: String): MacroScript? {
        if (raw.isBlank()) return null
        val root = try {
            MiniJson.parse(raw)
        } catch (_: Exception) {
            return null
        } as? Map<*, *> ?: return null
        return fromMap(root)
    }

    /** 이미 파싱된 JSON 객체 하나를 매크로로 바꾼다. 라이브러리 파서가 재사용한다. */
    internal fun fromMap(root: Map<*, *>): MacroScript? {
        val id = (root["id"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val name = root["name"] as? String ?: "기본 매크로"
        val repeat = longValue(root["repeat"])?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 1
        val stepsRaw = root["steps"] as? List<*> ?: emptyList<Any?>()
        val steps = stepsRaw.mapNotNull { item ->
            (item as? Map<*, *>)?.let { parseStep(it) }
        }.sortedBy { it.order }
        return try {
            MacroScript(id = id, name = name, steps = steps, repeatCount = repeat)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun parseStep(m: Map<*, *>): MacroStep? {
        return try {
            val kindName = m["kind"] as? String ?: return null
            val kind = StepKind.entries.firstOrNull { it.name == kindName } ?: return null
            val sid = intValue(m["id"]) ?: return null
            val order = intValue(m["order"]) ?: return null
            val pid = intValue(m["pid"])?.takeIf { it > 0 } ?: sid
            val sx = floatValue(m["sx"]) ?: return null
            val sy = floatValue(m["sy"]) ?: return null
            val ex = floatValue(m["ex"]) ?: return null
            val ey = floatValue(m["ey"]) ?: return null
            val dur = longValue(m["dur"]) ?: return null
            val delay = longValue(m["delay"]) ?: return null
            if (sid <= 0 || order < 0 || pid <= 0) return null
            if (!sx.isFinite() || !sy.isFinite() || !ex.isFinite() || !ey.isFinite()) return null
            val txt = m["txt"] as? String ?: ""
            val tmode = (m["tmode"] as? String).orEmpty().ifEmpty { "REPLACE_ALL" }
            val ftxt = m["ftxt"] as? String ?: ""
            val needsStart = kind == StepKind.TAP || kind == StepKind.LONG_PRESS || kind == StepKind.SWIPE
            MacroStep(
                id = sid,
                order = order,
                kind = kind,
                start = if (needsStart) NormalizedPoint(pid, order, sx.coerceIn(0f, 1f), sy.coerceIn(0f, 1f)) else null,
                end = if (kind == StepKind.SWIPE) NormalizedPoint(pid, order, ex.coerceIn(0f, 1f), ey.coerceIn(0f, 1f)) else null,
                durationMs = dur.coerceAtLeast(20L),
                delayAfterMs = delay.coerceAtLeast(0L),
                targetText = txt,
                textMode = tmode,
                findText = ftxt,
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    internal fun longValue(value: Any?): Long? {
        val raw = (value as? MiniJson.JsonNumber)?.raw ?: return null
        return raw.toLongOrNull() ?: raw.toDoubleOrNull()?.let { d ->
            if (d.isFinite() && d == floor(d) && d >= Long.MIN_VALUE.toDouble() && d <= Long.MAX_VALUE.toDouble()) {
                d.toLong()
            } else {
                null
            }
        }
    }

    private fun intValue(value: Any?): Int? {
        val l = longValue(value) ?: return null
        if (l < Int.MIN_VALUE.toLong() || l > Int.MAX_VALUE.toLong()) return null
        return l.toInt()
    }

    private fun floatValue(value: Any?): Float? {
        val raw = (value as? MiniJson.JsonNumber)?.raw ?: return null
        return raw.toFloatOrNull()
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
        val items = library.scripts.joinToString(prefix = "[", postfix = "]", separator = ",") {
            MacroScriptCodec.serialize(it)
        }
        return """{"schema":${library.schemaVersion},"activeId":"${jsonEscape(library.activeId)}","scripts":$items}"""
    }

    /**
     * @param enforceImportLimits true이면 외부(클립보드)에서 가져온 백업에 크기·개수 제한을 적용한다.
     *   false는 앱이 직접 저장한 SharedPreferences를 읽을 때 쓰며, 큰 매크로도 그대로 복구한다.
     */
    fun deserialize(raw: String, enforceImportLimits: Boolean = true): MacroLibrary? {
        if (raw.isBlank()) return null
        if (enforceImportLimits && raw.length > MAX_IMPORT_BYTES) return null
        val root = try {
            MiniJson.parse(raw)
        } catch (_: Exception) {
            return null
        } as? Map<*, *> ?: return null

        val schema = MacroScriptCodec.longValue(root["schema"])?.toInt() ?: 1
        if (schema < 1 || schema > 10) return null
        val activeId = root["activeId"] as? String ?: ""
        val scriptsRaw = root["scripts"] as? List<*> ?: return null

        val maxSteps = if (enforceImportLimits) MAX_STEPS_PER_SCRIPT else Int.MAX_VALUE
        val parsed = mutableListOf<MacroScript>()
        for (item in scriptsRaw) {
            val map = item as? Map<*, *> ?: continue
            val script = MacroScriptCodec.fromMap(map) ?: continue
            if (script.steps.size > maxSteps) continue
            parsed.add(script)
            if (enforceImportLimits && parsed.size >= MAX_SCRIPTS) break
        }
        if (parsed.isEmpty()) return null
        val resolvedActive = if (parsed.any { it.id == activeId }) activeId else parsed.first().id
        return MacroLibrary(schemaVersion = schema, activeId = resolvedActive, scripts = parsed)
    }
}
