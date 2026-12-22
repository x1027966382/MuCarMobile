package com.mucar.player.data

/**
 * 日志集中脱敏（1.4.15，用户规则：密钥/账号密码类不出现在日志）。
 *
 * 此前只有脚本请求 URL 一处脱敏，密钥仍从旧日志、异常信息、脚本
 * console 等路径漏进诊断日志并被分享外发。现在 AppLog 写入入口
 * （落盘+内存+logcat）与导出（覆盖旧日志文件与崩溃段）统一过这里。
 *
 * 只匹配明确敏感键名，避免误伤歌名/歌手/路径：普通文本里出现
 * "key" 单词、歌名带冒号等不应被改。纯函数，可单测。
 */
object LogRedactor {

    private const val MASK = "***"

    /** 敏感键名（长键在前，避免 api_key 先被 key 截断匹配）。 */
    private val KEYS = listOf(
        "access_token", "refresh_token", "id_token", "api_key", "apikey",
        "client_secret", "private_key", "x-api-key", "authorization",
        "password", "passwd", "secret", "token", "cookie", "session",
        "signature", "auth", "sign", "pwd", "key",
        "密钥", "密码", "口令",
    ).joinToString("|")

    // Authorization/Cookie 头：值可能带 Bearer/Basic 前缀或多段 cookie，
    // 整段遮掉（到行尾或引号为止），宁可多遮不漏。
    private val HEADER = Regex(
        "(?i)(?<![A-Za-z0-9_-])(authorization|cookie|set-cookie|x-api-key)(\\s*[:=]\\s*)(?:Bearer\\s+|Basic\\s+)?[^\\n\"']+",
    )

    // JSON 形式："token":"xxx" / 'password': 'xxx'
    private val JSON = Regex(
        "(?i)([\"'](?:$KEYS)[\"']\\s*:\\s*[\"'])[^\"']*([\"'])",
    )

    // 键值形式：key=xxx / token: xxx / 密码：xxx（URL query 含在内，
    // 值到 & 空格 , ; 引号为止；中文冒号也算分隔符）
    private val KV = Regex(
        "(?i)(?<![A-Za-z0-9_-])((?:$KEYS)\\s*[:=：]\\s*)[^\\s&,;\"'\\])}]+",
    )

    // Subsonic 鉴权短参数只在 URL query 里遮：?u=账号&t=token&s=salt&p=密码
    private val SUBSONIC_QUERY = Regex("(?i)([?&](?:u|t|s|p)=)[^&\\s\"']+")

    // URL 内嵌账号密码：scheme://user:pass@host
    private val URL_USERINFO = Regex("(?i)(://)[^/\\s:@\"']+:[^/\\s@\"']+@")

    // 裸 Bearer token 与 JWT
    private val BEARER = Regex("(?i)(?<![A-Za-z0-9_-])(Bearer\\s+)[A-Za-z0-9._~+/=-]{8,}")
    private val JWT = Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{4,}\\.[A-Za-z0-9_-]{4,}\\b")

    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        out = HEADER.replace(out) { it.groupValues[1] + it.groupValues[2] + MASK }
        out = JSON.replace(out) { it.groupValues[1] + MASK + it.groupValues[2] }
        out = KV.replace(out) { it.groupValues[1] + MASK }
        out = SUBSONIC_QUERY.replace(out) { it.groupValues[1] + MASK }
        out = URL_USERINFO.replace(out) { it.groupValues[1] + MASK + "@" }
        out = BEARER.replace(out) { it.groupValues[1] + MASK }
        out = JWT.replace(out, MASK)
        return out
    }
}
