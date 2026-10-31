package com.localdiary.app.data

import java.io.InputStream
import java.time.LocalDate
import org.json.JSONObject

data class LegacyDiary(val day: LocalDate, val title: String, val text: String)
data class LegacyImportResult(val imported: Int = 0, val conflicts: List<String> = emptyList())

internal fun readLegacyDiaries(source: InputStream): List<LegacyDiary> {
    val bundle = source.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
    require(bundle.getString("batchId") == "old-diary-20261031") { "旧日记批次不匹配" }
    val entries = bundle.getJSONArray("entries")
    require(entries.length() > 0) { "旧日记数据为空" }
    val diaries = (0 until entries.length()).map { index ->
        val entry = entries.getJSONObject(index)
        val date = entry.get("day") as? String ?: error("旧日记日期格式不正确")
        val day = LocalDate.parse(date)
        require(day.toString() == date) { "旧日记日期格式不正确" }
        val title = entry.get("title") as? String ?: error("旧日记标题格式不正确")
        val text = entry.get("text") as? String ?: error("旧日记正文格式不正确")
        require(text.isNotBlank()) { "旧日记正文为空" }
        LegacyDiary(day, title, text)
    }
    require(diaries.map { it.day }.distinct().size == diaries.size) { "旧日记日期重复" }
    return diaries
}
