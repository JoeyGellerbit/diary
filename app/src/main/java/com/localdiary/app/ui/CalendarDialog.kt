package com.localdiary.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun CalendarDialog(recorded: Set<LocalDate>, today: LocalDate, dismiss: () -> Unit, select: (LocalDate) -> Unit) {
    var yearText by rememberSaveable { mutableStateOf(today.year.toString()) }
    var monthText by rememberSaveable { mutableStateOf(today.monthValue.toString()) }
    val year = yearText.toIntOrNull()?.takeIf { it in 1..9999 }
    val month = monthText.toIntOrNull()?.takeIf { it in 1..12 }
    val showing = if (year != null && month != null) YearMonth.of(year, month) else null
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth(.98f)) {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 16.dp).verticalScroll(rememberScrollState())) {
                Text("按日期查找", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(12.dp))
                Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(yearText, { if (it.length <= 4 && it.all(Char::isDigit)) yearText = it },
                        label = { Text("年份") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f))
                    OutlinedTextField(monthText, { if (it.length <= 2 && it.all(Char::isDigit)) monthText = it },
                        label = { Text("月份") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f))
                }
                if (showing != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = {
                            val previous = showing.minusMonths(1)
                            yearText = previous.year.toString(); monthText = previous.monthValue.toString()
                        }, enabled = showing > YearMonth.of(1, 1)) { Text("上月") }
                        Text("${showing.year}年${showing.monthValue}月")
                        TextButton(onClick = {
                            val next = showing.plusMonths(1)
                            yearText = next.year.toString(); monthText = next.monthValue.toString()
                        }, enabled = showing < YearMonth.of(9999, 12)) { Text("下月") }
                    }
                    Row {
                        listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                            Box(Modifier.weight(1f).height(36.dp), contentAlignment = Alignment.Center) {
                                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    val offset = showing.atDay(1).dayOfWeek.value - 1
                    repeat((offset + showing.lengthOfMonth() + 6) / 7) { week ->
                        Row(Modifier.fillMaxWidth()) {
                            repeat(7) { column ->
                                val day = week * 7 + column - offset + 1
                                Box(Modifier.weight(1f).height(56.dp), contentAlignment = Alignment.Center) {
                                    if (day in 1..showing.lengthOfMonth()) {
                                        val date = showing.atDay(day)
                                        val hasDiary = date in recorded
                                        TextButton(onClick = { select(date) }, enabled = hasDiary,
                                            contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp).semantics {
                                            contentDescription = "$date${if (hasDiary) "，已有日记" else "，未记录"}"
                                        }) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(day.toString(), fontSize = 14.sp, lineHeight = 20.sp,
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (hasDiary) 1f else .38f))
                                                if (hasDiary) Text("•", fontSize = 8.sp, lineHeight = 8.sp, color = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else Text("请输入有效的年份和月份", modifier = Modifier.padding(16.dp))
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { select(today) }, enabled = today in recorded) { Text("今天") }
                    TextButton(onClick = dismiss) { Text("关闭") }
                }
            }
        }
    }
}
