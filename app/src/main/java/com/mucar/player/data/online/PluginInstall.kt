package com.mucar.player.data.online

/**
 * 插件安装/更新合并（纯逻辑，可单测）：导入、订阅同步、srcUrl
 * 更新共用同一入口，保证版本防降级规则一致。
 *
 * 身份规则（对齐 MusicFree 协议）：platform（插件名）是唯一标识，
 * 同名视为同一插件的更新，不再堆积同名副本；同 SHA 视为无变化。
 * 防降级：新版 version 低于已装 version 时拒绝覆盖；已装版本可
 * 解析而新版版本缺失/无法解析时同样拒绝（无法证明不是降级）。
 * 两边版本都无法解析时允许覆盖（无从判断，保留旧行为）。
 * 更新保留用户状态：id（健康/缓存键）、优先级、开关、平台开关、
 * 已填 userVariables 值。
 */
object PluginInstall {

    enum class Outcome { INSTALLED, UPDATED, UNCHANGED, DOWNGRADE_REFUSED }

    data class Result(
        val list: List<PluginStore.Meta>,
        val outcome: Outcome,
        /** 面向用户的说明（导入汇总/订阅同步结果直接展示）。 */
        val message: String,
        /** appVersion 不匹配等非拦截提示（空 = 无）。 */
        val warning: String = "",
    )

    /** 已装同名插件（支持的 MusicFree 插件才算同一身份）。 */
    fun existingOf(
        current: List<PluginStore.Meta>,
        name: String,
    ): PluginStore.Meta? =
        current.firstOrNull { it.supported && it.name.trim() == name.trim() }

    /**
     * 降级预检说明（在线导入待确认列表展示用）：将拒绝时返回
     * 说明，否则 null。不改列表。
     */
    fun downgradeNote(
        current: List<PluginStore.Meta>,
        init: PluginStore.InitResult,
    ): String? {
        val old = existingOf(current, init.name) ?: return null
        return downgradeReason(old.version, init.version)?.let { reason ->
            "将拒绝降级「${init.name}」：$reason"
        }
    }

    /** 拒绝降级的原因；允许覆盖返回 null。 */
    fun downgradeReason(oldVersion: String, newVersion: String): String? {
        val cmp = PluginVersion.compare(newVersion, oldVersion)
        return when {
            cmp != null && cmp < 0 ->
                "现有版本 $oldVersion 高于新版 $newVersion，未覆盖"
            cmp == null &&
                PluginVersion.parse(oldVersion) != null &&
                PluginVersion.parse(newVersion) == null ->
                "现有版本 $oldVersion，新版未声明可解析的版本号，未覆盖"
            else -> null
        }
    }

    /** 把已验证插件并入列表（不落盘，调用方 PluginStore.save）。 */
    fun merge(
        current: List<PluginStore.Meta>,
        content: String,
        init: PluginStore.InitResult,
    ): Result {
        val sha = PluginStore.computeSha256(content)
        val warning = init.warning
        val sameContent = current.firstOrNull { it.sha256 == sha }
        if (sameContent != null && sameContent.supported) {
            return Result(
                current, Outcome.UNCHANGED,
                "「${init.name}」已是最新（同内容）", warning,
            )
        }
        val old = existingOf(current, init.name)
        if (old != null) {
            downgradeReason(old.version, init.version)?.let { reason ->
                return Result(
                    current, Outcome.DOWNGRADE_REFUSED,
                    "拒绝降级「${init.name}」：$reason", warning,
                )
            }
            val keptVars = if (init.userVariables.isNotEmpty()) {
                val declared = init.userVariables.map { it.key }.toSet()
                old.userVars.filterKeys { it in declared }
            } else {
                old.userVars
            }
            val updated = old.copy(
                name = init.name,
                version = init.version,
                author = init.author,
                description = init.description,
                content = content,
                sha256 = sha,
                sources = init.sources,
                actions = init.actions,
                qualitys = init.qualitys,
                disabledPlatforms = old.disabledPlatforms
                    .filter { it in init.sources },
                autoDisabledPlatforms = old.autoDisabledPlatforms
                    .filter { it in init.sources },
                protocol = init.protocol,
                userVars = keptVars,
                userVariables = init.userVariables,
                srcUrl = init.srcUrl,
                appVersionReq = init.appVersionReq,
            )
            val next = current.map { if (it.id == old.id) updated else it }
            val versionNote = when {
                old.version.isBlank() && init.version.isBlank() -> ""
                old.version == init.version -> "（${init.version}）"
                else -> "（${old.version.ifBlank { "?" }} → " +
                    "${init.version.ifBlank { "?" }}）"
            }
            return Result(
                next, Outcome.UPDATED,
                "已更新「${init.name}」$versionNote", warning,
            )
        }
        val meta = PluginStore.Meta(
            id = java.util.UUID.randomUUID().toString(),
            name = init.name,
            version = init.version,
            author = init.author,
            description = init.description,
            content = content,
            enabled = true,
            sha256 = sha,
            priority = (current.maxOfOrNull { it.priority } ?: -1) + 1,
            sources = init.sources,
            actions = init.actions,
            qualitys = init.qualitys,
            protocol = init.protocol,
            userVariables = init.userVariables,
            srcUrl = init.srcUrl,
            appVersionReq = init.appVersionReq,
        )
        return Result(
            current + meta, Outcome.INSTALLED,
            "已导入「${init.name}」", warning,
        )
    }
}
