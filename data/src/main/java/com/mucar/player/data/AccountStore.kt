package com.mucar.player.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地多用户档（借鉴弥音「登录 / 多用户」，但落地为纯端侧、无服务器、无云）。
 *
 * 为什么是本地档而非官方登录：MuCar 的哲学是「无登录本地播放」，云端账号需要后端、
 * 违背设计。这里做「设备上的本地档案」——每个人一套独立的收藏 / 播放历史 / 歌单，
 * 可选 PIN 保护，切换档案即切换个人数据。数据始终留在本机。
 *
 * 存储：mucar_accounts（档案列表 + 当前档 id）。各档案的数据用 id 作键前缀命名空间，
 * 见 Prefs / Playlists 中的 accountScopedKey 使用。
 */
object AccountStore {

    private const val MAX_ACCOUNTS = 8
    private lateinit var sp: SharedPreferences
    val ready: Boolean get() = this::sp.isInitialized

    const val DEFAULT_ID = "default"

    data class Account(val id: String, val name: String, val createdAt: Long, val pinHash: String)

    fun init(context: Context) {
        if (!ready) sp = context.applicationContext.getSharedPreferences("mucar_accounts", Context.MODE_PRIVATE)
    }

    fun accounts(): List<Account> {
        if (!ready) return listOf(Account(DEFAULT_ID, "本机", System.currentTimeMillis(), ""))
        val arr = runCatching { JSONArray(sp.getString("accounts", "[]")) }.getOrDefault(JSONArray())
        val list = ArrayList<Account>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(Account(o.optString("id"), o.optString("name"), o.optLong("createdAt"), o.optString("pinHash")))
        }
        if (list.isEmpty()) list.add(Account(DEFAULT_ID, "本机", System.currentTimeMillis(), ""))
        return list
    }

    private fun saveList(list: List<Account>) {
        if (!ready) return
        val arr = JSONArray()
        for (a in list) arr.put(JSONObject().put("id", a.id).put("name", a.name).put("createdAt", a.createdAt).put("pinHash", a.pinHash))
        sp.edit().putString("accounts", arr.toString()).apply()
    }

    val activeId: String
        get() = if (ready) sp.getString("activeId", DEFAULT_ID) ?: DEFAULT_ID else DEFAULT_ID

    fun active(): Account = accounts().firstOrNull { it.id == activeId } ?: accounts().first()

    /** 切换当前档案；设 [pin] 校验（若该档有 PIN） */
    fun switchTo(id: String, pin: String? = null): Boolean {
        if (!ready) return false
        val a = accounts().firstOrNull { it.id == id } ?: return false
        if (a.pinHash.isNotBlank() && sha256(pin ?: "") != a.pinHash) return false
        sp.edit().putString("activeId", id).apply()
        return true
    }

    fun create(name: String, pin: String? = null): Account? {
        if (!ready) return null
        val list = accounts().toMutableList()
        if (list.size >= MAX_ACCOUNTS) return null
        val id = "acc-" + System.currentTimeMillis().toString(36)
        val acc = Account(id, name.ifBlank { "档案 ${list.size + 1}" }, System.currentTimeMillis(), if (pin.isNullOrBlank()) "" else sha256(pin))
        list.add(acc); saveList(list)
        return acc
    }

    fun rename(id: String, name: String) {
        if (!ready) return
        saveList(accounts().map { if (it.id == id) it.copy(name = name) else it })
    }

    fun setPin(id: String, pin: String?) {
        if (!ready) return
        saveList(accounts().map { if (it.id == id) it.copy(pinHash = if (pin.isNullOrBlank()) "" else sha256(pin)) else it })
    }

    /** 删除档案（不能删最后一个；连带清其命名空间数据）。返回被删 id */
    fun delete(id: String): Boolean {
        if (!ready) return false
        val list = accounts()
        if (list.size <= 1) return false
        val target = list.firstOrNull { it.id == id } ?: return false
        if (id == DEFAULT_ID) return false // 保留本机默认档
        saveList(list.filterNot { it.id == id })
        if (activeId == id) sp.edit().putString("activeId", DEFAULT_ID).apply()
        clearAccountData(target.id)
        return true
    }

    fun verifyPin(id: String, pin: String): Boolean {
        val a = accounts().firstOrNull { it.id == id } ?: return true
        return a.pinHash.isBlank() || sha256(pin) == a.pinHash
    }

    fun hasPin(id: String): Boolean = accounts().firstOrNull { it.id == id }?.pinHash?.isNotBlank() == true

    /** 给某个 key 加上当前档案命名空间前缀，实现数据隔离 */
    fun scopedKey(base: String): String = "${activeId}::$base"

    /** 删除某档的全部数据（收藏 / 计数 / 最近 / 歌单命名空间键） */
    private fun clearAccountData(id: String) {
        if (!ready) return
        // mucar 主档里的该档键
        val main = spOf("mucar")
        val editor = main.edit()
        main.all.keys.filter { it.startsWith("$id::") }.forEach { editor.remove(it) }
        editor.apply()
        // mucar_playlists 同理
        val pl = spOf("mucar_playlists")
        val ed = pl.edit()
        pl.all.keys.filter { it.startsWith("$id::") }.forEach { ed.remove(it) }
        ed.apply()
    }

    private fun spOf(name: String): SharedPreferences =
        com.mucar.player.AppContext.ctx().getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun sha256(s: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return md.digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
