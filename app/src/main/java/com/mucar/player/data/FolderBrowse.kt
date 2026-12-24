package com.mucar.player.data

/**
 * 文件夹层级浏览 + 扫描目录黑白名单 + 外部打开音频的纯逻辑（可单测）。
 */
object FolderBrowse {

    data class DirNode(
        val name: String,
        val path: String,
        /** 递归歌曲数 */
        val songCount: Int,
    )

    fun parentOf(path: String): String {
        val p = path.trimEnd('/')
        val idx = p.lastIndexOf('/')
        return if (idx <= 0) "/" else p.substring(0, idx)
    }

    fun nameOf(path: String): String =
        path.trimEnd('/').substringAfterLast('/').ifBlank { "/" }

    /** 曲库共同根目录：所有歌曲父目录的最长公共前缀（按路径段）。 */
    fun rootDir(paths: List<String>): String {
        val dirs = paths.filter { it.startsWith("/") }.map { parentOf(it) }
        if (dirs.isEmpty()) return "/"
        var common = dirs.first().split('/').filter { it.isNotEmpty() }
        for (dir in dirs.drop(1)) {
            val parts = dir.split('/').filter { it.isNotEmpty() }
            var i = 0
            while (i < common.size && i < parts.size && common[i] == parts[i]) i++
            common = common.take(i)
            if (common.isEmpty()) break
        }
        return "/" + common.joinToString("/")
    }

    /**
     * 某目录的直接子目录（带递归歌曲数）与直接歌曲路径。
     * currentDir 为空时用共同根。
     */
    fun childrenOf(
        paths: List<String>,
        currentDir: String,
    ): Pair<List<DirNode>, List<String>> {
        val dir = currentDir.trimEnd('/').ifBlank { "/" }
        val prefix = if (dir == "/") "/" else "$dir/"
        val subCounts = mutableMapOf<String, Int>()
        val here = mutableListOf<String>()
        for (path in paths) {
            if (!path.startsWith("/")) continue
            if (parentOf(path) == dir) {
                here += path
                continue
            }
            if (!path.startsWith(prefix)) continue
            val rest = path.removePrefix(prefix)
            val first = rest.substringBefore('/')
            if (first.isBlank() || first == rest) continue
            val subPath = if (dir == "/") "/$first" else "$dir/$first"
            subCounts[subPath] = (subCounts[subPath] ?: 0) + 1
        }
        val dirs = subCounts.entries
            .map { DirNode(nameOf(it.key), it.key, it.value) }
            .sortedBy { it.name.lowercase() }
        return dirs to here.sortedBy { nameOf(it).lowercase() }
    }

    /** 面包屑：从根到当前目录的 (名称, 路径) 列表。 */
    fun breadcrumbs(root: String, current: String): List<Pair<String, String>> {
        val r = root.trimEnd('/').ifBlank { "/" }
        val c = current.trimEnd('/').ifBlank { "/" }
        if (c == r || !c.startsWith(r)) return listOf(nameOf(r) to r)
        val out = mutableListOf(nameOf(r) to r)
        var acc = r
        c.removePrefix(r).trim('/').split('/').filter { it.isNotEmpty() }
            .forEach { seg ->
                acc = if (acc == "/") "/$seg" else "$acc/$seg"
                out += seg to acc
            }
        return out
    }
}

/** 扫描目录过滤：全部 / 白名单（只扫所选）/ 黑名单（排除所选）。 */
object ScanFilter {
    const val MODE_ALL = 0
    const val MODE_WHITELIST = 1
    const val MODE_BLACKLIST = 2

    fun normalizeMode(v: Int): Int = v.coerceIn(MODE_ALL, MODE_BLACKLIST)

    /** 路径是否在目录内（按段边界，/Music2 不算在 /Music 内）。 */
    fun isUnder(path: String, dir: String): Boolean {
        val d = dir.trim().trimEnd('/')
        if (d.isBlank() || !path.startsWith("/")) return false
        return path == d || path.startsWith("$d/")
    }

    fun shouldInclude(path: String, mode: Int, dirs: Collection<String>): Boolean {
        // 非文件路径（在线/下载 content://）不受扫描目录影响
        if (!path.startsWith("/")) return true
        return when (normalizeMode(mode)) {
            MODE_WHITELIST -> dirs.any { isUnder(path, it) }
            MODE_BLACKLIST -> dirs.none { isUnder(path, it) }
            else -> true
        }
    }

    /**
     * SAF 目录树 documentId 转真实路径：
     * primary:Music/Album -> /storage/emulated/0/Music/Album；
     * XXXX-XXXX:Music -> /storage/XXXX-XXXX/Music。无法识别返回 null。
     */
    fun treeDocIdToPath(docId: String): String? {
        val idx = docId.indexOf(':')
        if (idx <= 0) return null
        val volume = docId.substring(0, idx)
        val rest = docId.substring(idx + 1).trim('/')
        val base = if (volume == "primary") "/storage/emulated/0"
        else "/storage/$volume"
        return if (rest.isBlank()) base else "$base/$rest"
    }
}

/** 外部打开（VIEW intent）音频识别：含 m4b 有声书等 MediaStore 不一定标 audio 的扩展名。 */
object ExternalAudio {
    val EXTENSIONS = setOf(
        "mp3", "m4a", "m4b", "aac", "flac", "ogg", "oga", "opus",
        "wav", "wave", "wma", "ape", "aiff", "aif", "dsf", "dff",
        "mp4", "mkv", "webm", "amr", "mid", "midi",
    )

    fun extensionOf(nameOrPath: String): String =
        nameOrPath.substringBefore('?').substringAfterLast('.', "")
            .lowercase()

    fun isAudio(nameOrPath: String, mimeType: String?): Boolean {
        if (mimeType != null && mimeType.startsWith("audio/")) return true
        return extensionOf(nameOrPath) in EXTENSIONS
    }

    /** 外部文件稳定负 id（独立区段，不与曲库/在线/Subsonic 冲突）。 */
    fun externalId(uri: String): Long {
        var hash = -3750763034362895579L
        for (b in uri.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xff)
            hash *= 1099511628211L
        }
        return -(6_000_000_000_001L + (hash and Long.MAX_VALUE) % 1_000_000_000_000L)
    }

    fun titleOf(displayName: String?): String {
        val name = displayName?.substringAfterLast('/')?.trim().orEmpty()
        if (name.isBlank()) return "外部音频"
        val ext = extensionOf(name)
        return if (ext in EXTENSIONS) name.dropLast(ext.length + 1)
            .ifBlank { name } else name
    }
}
