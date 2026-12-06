package com.automacroking.core.text

enum class TextEditMode {
    REPLACE_ALL,
    APPEND,
    PREPEND,
    FIND_REPLACE,
    DELETE_SUBSTRING,
    ;

    companion object {
        fun fromNameOrDefault(raw: String?): TextEditMode =
            entries.firstOrNull { it.name == raw } ?: REPLACE_ALL
    }
}

object TextTransform {

    fun substituteVars(template: String, vars: Map<String, String>): String {
        if (vars.isEmpty() || !template.contains('{')) return template
        var out = template
        for ((k, v) in vars) {
            out = out.replace("{$k}", v)
        }
        return out
    }

    fun apply(
        existing: String,
        mode: TextEditMode,
        payload: String,
        findText: String = "",
        vars: Map<String, String> = emptyMap(),
    ): String {
        val resolvedPayload = substituteVars(payload, vars)
        val resolvedFind = substituteVars(findText, vars)
        return when (mode) {
            TextEditMode.REPLACE_ALL -> resolvedPayload
            TextEditMode.APPEND -> existing + resolvedPayload
            TextEditMode.PREPEND -> resolvedPayload + existing
            TextEditMode.FIND_REPLACE -> if (resolvedFind.isEmpty()) existing else existing.replace(resolvedFind, resolvedPayload)
            TextEditMode.DELETE_SUBSTRING -> if (resolvedFind.isEmpty()) existing else existing.replace(resolvedFind, "")
        }
    }
}
