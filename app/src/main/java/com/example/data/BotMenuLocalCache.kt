package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic on-device JSON cache for the full `/bot/data` menu tree (`BotData`).
 * Allows the app to open and browse all menus, submenus, search results, posts,
 * and saved in-app downloads instantaneously even when completely offline.
 */
class BotMenuLocalCache(context: Context) {

    private val cacheDir = File(context.applicationContext.filesDir, "offline_cache")
    private val cacheFile = File(cacheDir, "bot_menu_cache.json")
    private val ioMutex = Mutex()

    suspend fun load(): BotData? = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            if (!cacheFile.exists() || cacheFile.length() <= 0L) return@withLock null
            runCatching {
                val raw = cacheFile.readText(Charsets.UTF_8)
                val root = JSONObject(raw)
                val map = jsonObjectToMap(root)
                BotTreeHelper.parseBotData(map)
            }.getOrNull()
        }
    }

    suspend fun save(data: BotData) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            runCatching {
                if (!cacheDir.exists()) cacheDir.mkdirs()
                val json = botDataToJson(data).toString()
                val tmp = File(cacheDir, "bot_menu_cache.json.tmp")
                tmp.writeText(json, Charsets.UTF_8)
                if (!tmp.renameTo(cacheFile)) {
                    cacheFile.writeText(json, Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    private fun botDataToJson(data: BotData): JSONObject {
        val root = JSONObject()
        root.put("bot_state", data.botState)

        val mainPostsArr = JSONArray()
        data.mainPosts.forEach { post -> mainPostsArr.put(mapToJsonObject(post.toFirestoreMap())) }
        root.put("main_posts", mainPostsArr)

        val buttonsArr = JSONArray()
        data.buttons.forEach { btn -> buttonsArr.put(mapToJsonObject(btn.toFirestoreMap())) }
        root.put("buttons", buttonsArr)

        root.put("buttons_layout", layoutToJsonObject(data.buttonsLayout))
        root.put("buttons_layout_user", layoutToJsonObject(data.buttonsLayoutUser))
        data.appUpdate?.let { update ->
            root.put("app_update", mapToJsonObject(update.toFirestoreMap()))
        }
        return root
    }

    private fun layoutToJsonObject(layout: Map<String, List<Int>>): JSONObject {
        val obj = JSONObject()
        for ((k, list) in layout) {
            val arr = JSONArray()
            list.forEach { arr.put(it) }
            obj.put(k, arr)
        }
        return obj
    }

    private fun mapToJsonObject(map: Map<*, *>): JSONObject {
        val obj = JSONObject()
        for ((k, v) in map) {
            val key = k as? String ?: continue
            obj.put(key, toJsonValue(v))
        }
        return obj
    }

    private fun toJsonValue(value: Any?): Any? = when (value) {
        null -> JSONObject.NULL
        is Map<*, *> -> mapToJsonObject(value)
        is List<*> -> JSONArray().apply { value.forEach { put(toJsonValue(it)) } }
        else -> value
    }

    private fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out[key] = fromJsonValue(obj.opt(key))
        }
        return out
    }

    private fun jsonArrayToList(arr: JSONArray): List<Any?> {
        val out = ArrayList<Any?>(arr.length())
        for (i in 0 until arr.length()) {
            out.add(fromJsonValue(arr.opt(i)))
        }
        return out
    }

    private fun fromJsonValue(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> jsonObjectToMap(value)
        is JSONArray -> jsonArrayToList(value)
        else -> value
    }
}
