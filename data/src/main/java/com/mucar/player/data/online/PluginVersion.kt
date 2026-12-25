package com.mucar.player.data.online

/**
 * 插件版本比较与 appVersion 要求判定（纯函数，可单测）。
 *
 * 插件 `version` 与 `appVersion` 均按 MusicFree 协议约定遵循
 * semver：version 决定更新/防降级，appVersion 是插件声明的
 * 宿主 App 版本范围（如 ">0.0.0"、">=1.0.0"、"^1.0.0"）。
 * 本文件为独立实现，只借协议字段约定。
 */
object PluginVersion {

    /** 解析后的版本：数字段 + 预发布标识（build 元数据忽略）。 */
    data class Parsed(val core: List<Int>, val prerelease: List<String>)

    /** 解析 semver-ish 版本；无法解析（空/非数字段/通配）返回 null。 */
    fun parse(raw: String): Parsed? {
        var s = raw.trim().removePrefix("v").removePrefix("V")
            .removePrefix("=").trim()
        if (s.isEmpty()) return null
        s = s.substringBefore('+')
        val corePart = s.substringBefore('-')
        val prePart = if ('-' in s) s.substringAfter('-') else ""
        if (corePart.isEmpty()) return null
        val segments = corePart.split('.')
        if (segments.size > 4) return null
        val core = segments.map { seg ->
            if (seg.isEmpty() || !seg.all { it.isDigit() }) return null
            seg.toIntOrNull() ?: return null
        }
        val prerelease = if (prePart.isEmpty()) {
            emptyList()
        } else {
            prePart.split('.').filter { it.isNotEmpty() }
        }
        return Parsed(core, prerelease)
    }

    /**
     * 比较两个版本：负数 a<b、0 相等、正数 a>b。
     * 任一无法解析返回 null（调用方决定保守策略）。
     */
    fun compare(a: String, b: String): Int? {
        val pa = parse(a) ?: return null
        val pb = parse(b) ?: return null
        val len = maxOf(pa.core.size, pb.core.size)
        for (i in 0 until len) {
            val x = pa.core.getOrElse(i) { 0 }
            val y = pb.core.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        // 无预发布 > 有预发布（1.0.0 > 1.0.0-beta）
        if (pa.prerelease.isEmpty() && pb.prerelease.isEmpty()) return 0
        if (pa.prerelease.isEmpty()) return 1
        if (pb.prerelease.isEmpty()) return -1
        val preLen = maxOf(pa.prerelease.size, pb.prerelease.size)
        for (i in 0 until preLen) {
            val x = pa.prerelease.getOrNull(i) ?: return -1
            val y = pb.prerelease.getOrNull(i) ?: return 1
            val xn = x.toIntOrNull()
            val yn = y.toIntOrNull()
            val c = when {
                xn != null && yn != null -> xn.compareTo(yn)
                xn != null -> -1 // 数字标识 < 字母标识
                yn != null -> 1
                else -> x.compareTo(y)
            }
            if (c != 0) return c
        }
        return 0
    }

    /**
     * 宿主版本 [host] 是否满足插件 appVersion 要求 [requirement]。
     * 支持 >= <= > < =、^、~、通配（1.2.x / 1.x / *）、空格/逗号 AND、
     * || OR 与连字符范围（1.2.3 - 2.3.4）。要求为空视为满足；
     * 要求无法解析返回 null。
     */
    fun satisfies(host: String, requirement: String): Boolean? {
        val req = requirement.trim()
        if (req.isEmpty() || req == "*" || req.equals("latest", true)) {
            return true
        }
        if (parse(host) == null) return null
        val orParts = req.split("||").map { it.trim() }.filter { it.isNotEmpty() }
        if (orParts.isEmpty()) return null
        var anyParseable = false
        for (part in orParts) {
            val r = satisfiesAnd(host, part)
            if (r != null) {
                anyParseable = true
                if (r) return true
            }
        }
        return if (anyParseable) false else null
    }

    private fun satisfiesAnd(host: String, part: String): Boolean? {
        // 连字符范围：1.2.3 - 2.3.4
        val hyphen = Regex("""^(\S+)\s+-\s+(\S+)$""").find(part)
        if (hyphen != null) {
            val lo = compare(host, hyphen.groupValues[1]) ?: return null
            val hi = compare(host, hyphen.groupValues[2]) ?: return null
            return lo >= 0 && hi <= 0
        }
        val tokens = part.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        // ">=" 与版本被空格拆开的写法合并（">= 1.0.0"）
        val merged = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t in setOf(">=", "<=", ">", "<", "=", "^", "~") &&
                i + 1 < tokens.size
            ) {
                merged += t + tokens[i + 1]
                i += 2
            } else {
                merged += t
                i++
            }
        }
        for (token in merged) {
            val r = satisfiesToken(host, token) ?: return null
            if (!r) return false
        }
        return true
    }

    private fun satisfiesToken(host: String, token: String): Boolean? {
        var op = "="
        var rest = token
        for (prefix in listOf(">=", "<=", ">", "<", "=", "^", "~")) {
            if (rest.startsWith(prefix)) {
                op = prefix
                rest = rest.removePrefix(prefix)
                break
            }
        }
        rest = rest.trim().removePrefix("v").removePrefix("V")
        if (rest.isEmpty() || rest == "*" ||
            rest.equals("x", true)
        ) {
            return true
        }
        // 通配：1.2.x / 1.x / 1.2.*
        val segments = rest.substringBefore('-').split('.')
        val wildAt = segments.indexOfFirst {
            it.equals("x", true) || it == "*"
        }
        if (wildAt >= 0) {
            if (op != "=") return null
            if (wildAt == 0) return true
            val prefixSegs = segments.subList(0, wildAt)
            if (prefixSegs.any { seg -> seg.toIntOrNull() == null }) return null
            val lo = prefixSegs.joinToString(".")
            val hiSegs = prefixSegs.map { it.toInt() }.toMutableList()
            hiSegs[hiSegs.lastIndex] = hiSegs.last() + 1
            val hi = hiSegs.joinToString(".")
            val cLo = compare(host, lo) ?: return null
            val cHi = compare(host, hi) ?: return null
            return cLo >= 0 && cHi < 0
        }
        val parsed = parse(rest) ?: return null
        val cmp = compare(host, rest) ?: return null
        return when (op) {
            "=" -> cmp == 0
            ">=" -> cmp >= 0
            "<=" -> {
                // <=1.2 语义为 <1.3.0（部分版本）
                if (parsed.core.size < 3) {
                    val hi = bumpSegment(parsed.core, parsed.core.size - 1)
                    (compare(host, hi) ?: return null) < 0
                } else {
                    cmp <= 0
                }
            }
            ">" -> {
                // >1.2 语义为 >=1.3.0（部分版本）
                if (parsed.core.size < 3) {
                    val lo = bumpSegment(parsed.core, parsed.core.size - 1)
                    (compare(host, lo) ?: return null) >= 0
                } else {
                    cmp > 0
                }
            }
            "<" -> cmp < 0
            "^" -> {
                if (cmp < 0) {
                    false
                } else {
                    val core = parsed.core + List(3 - parsed.core.size) { 0 }
                    val hi = when {
                        core[0] > 0 -> "${core[0] + 1}.0.0"
                        core[1] > 0 -> "0.${core[1] + 1}.0"
                        else -> "0.0.${core[2] + 1}"
                    }
                    (compare(host, hi) ?: return null) < 0
                }
            }
            "~" -> {
                if (cmp < 0) {
                    false
                } else {
                    val hi = if (parsed.core.size >= 2) {
                        "${parsed.core[0]}.${parsed.core[1] + 1}.0"
                    } else {
                        "${parsed.core[0] + 1}.0.0"
                    }
                    (compare(host, hi) ?: return null) < 0
                }
            }
            else -> null
        }
    }

    /** 把第 [index] 段 +1 并截断其后段（1.2 -> 1.3）。 */
    private fun bumpSegment(core: List<Int>, index: Int): String {
        val segs = core.subList(0, index + 1).toMutableList()
        segs[index] = segs[index] + 1
        return segs.joinToString(".")
    }

    /**
     * appVersion 不匹配提示（空 = 匹配或未声明）。
     * 只提示不拦截：宿主协议版本与官方 App 版本并非同一编号，
     * 插件可能仍可正常工作，由用户判断。
     */
    fun appVersionWarning(requirement: String, hostVersion: String): String {
        val req = requirement.trim()
        if (req.isEmpty()) return ""
        return when (satisfies(hostVersion, req)) {
            true -> ""
            false -> "插件要求 App 版本 $req，当前宿主协议版本 " +
                "$hostVersion，可能不兼容（仍可导入）"
            null -> "插件 appVersion 要求无法解析：$req（仍可导入）"
        }
    }
}
