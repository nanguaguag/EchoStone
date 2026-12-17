package com.melonhu.echovault.core.ai

import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.WRITE_CALENDAR
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars as C
import android.provider.CalendarContract.Events as E
import com.melonhu.echovault.storage.ActionItem
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

internal class TodoEvent(item: ActionItem, suffix: String = "") {
    private val uuid = UUID.fromString(item.segmentUuid)
    private val offset = item.startOffsetMs.also { require(it >= 0) }
    val key = if (suffix.isEmpty()) "echovault-todo-$uuid-$offset" else "echovault-todo-$uuid-$offset-$suffix"
    val title = item.description.replace(Regex("""[\p{Cc}\p{Cf}]"""), " ").trim().take(200)
    val note = "echo://segment/$uuid/$offset"
    val start = LocalDate.parse(item.day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}

internal class CalendarTodoSync(private val context: Context) {
    private val resolver = context.contentResolver

    fun calendars(): List<Pair<Long, String>> {
        check(context.checkSelfPermission(READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
        check(context.checkSelfPermission(WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED)
        return checkNotNull(resolver.query(C.CONTENT_URI, arrayOf(C._ID, C.CALENDAR_DISPLAY_NAME),
            "${C.ACCOUNT_TYPE}=? AND ${C.CALENDAR_ACCESS_LEVEL}>=? AND ${C.VISIBLE}=1",
            arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL, C.CAL_ACCESS_CONTRIBUTOR.toString()), null)).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to (c.getString(1) ?: "本地日历")) }
        }
    }

    fun save(id: Long, items: List<ActionItem>, contextItems: List<ActionItem> = items) = synchronized(lock) {
        check(calendars().any { it.first == id })
        for (event in buildEvents(items, contextItems).distinctBy { it.key }) {
            val values = ContentValues().apply {
                put(E.CALENDAR_ID, id)
                put(E.TITLE, event.title)
                put(E.DESCRIPTION, event.note)
                put(E.CUSTOM_APP_PACKAGE, context.packageName)
                put(E.CUSTOM_APP_URI, event.key)
                put(E.DTSTART, event.start)
                put(E.DTEND, event.start + 86400000L)
                put(E.ALL_DAY, 1)
                put(E.EVENT_TIMEZONE, "UTC")
            }
            val found = checkNotNull(resolver.query(E.CONTENT_URI, arrayOf(E._ID),
                "${E.CALENDAR_ID}=? AND ${E.CUSTOM_APP_PACKAGE}=? AND ${E.CUSTOM_APP_URI}=? AND ${E.DELETED}=0",
                arrayOf(id.toString(), context.packageName, event.key), null)).use {
                if (it.moveToFirst()) it.getLong(0) else null
            }
            if (found == null) checkNotNull(resolver.insert(E.CONTENT_URI, values))
            else check(resolver.update(ContentUris.withAppendedId(E.CONTENT_URI, found), values, null, null) == 1)
        }
    }

    internal companion object {
        private val lock = Any()

        fun buildEvents(items: List<ActionItem>, contextItems: List<ActionItem> = items): List<TodoEvent> {
            val orderedContext = if (contextItems.isEmpty()) items else contextItems
            val firstBySlot = HashMap<Pair<String, Long>, ActionItem>()
            orderedContext.forEach { entry ->
                firstBySlot.putIfAbsent(entry.segmentUuid to entry.startOffsetMs, entry)
            }
            val seenUnsavedCounts = HashMap<Pair<String, Long>, Int>()
            return items.map { item ->
                val slot = item.segmentUuid to item.startOffsetMs
                val first = firstBySlot[slot]
                val isFirst = first != null && (first === item || (item.id > 0L && first.id == item.id))
                val ordinal = seenUnsavedCounts.merge(slot, 1, Int::plus)!!
                val suffix = when {
                    isFirst && ordinal == 1 -> ""
                    item.id > 0L -> "id${item.id}"
                    ordinal > 1 -> "n$ordinal"
                    else -> ""
                }
                TodoEvent(item, suffix)
            }
        }
    }
}
