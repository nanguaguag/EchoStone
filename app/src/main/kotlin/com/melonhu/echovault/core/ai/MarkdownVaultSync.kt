package com.melonhu.echovault.core.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import com.melonhu.echovault.storage.*
import java.time.LocalDate

internal object VaultNote {
    private fun safe(text: String): String {
        val cleaned = buildString {
            for (c in text) when {
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '&' -> append("&amp;")
                c.isWhitespace() -> append(' ')
                !c.isISOControl() -> append(c)
            }
        }.replace("![", "!\\[")
        val trimmed = cleaned.trim()
        return if (trimmed == "---" || trimmed.matches(Regex("^-{3,}$"))) "\\$trimmed" else cleaned
    }

    fun render(day: String, body: String, items: List<ActionItem>, coach: List<CoachMetric>, health: DailyHealthMetric?) =
        buildString {
            appendLine("---\ndate: ${LocalDate.parse(day)}\nsource: EchoStone\n---")
            appendLine("# 每日简报")
            body.lineSequence().filterNot { it.startsWith("- [ ]") }.forEach { appendLine(safe(it)) }
            appendLine("\n## 待办")
            for (task in items) appendLine("- [${if (task.completed) "x" else " "}] ${safe(task.description)}")
            appendLine("\n## 沟通建议")
            coach.filter { it.day == day }.forEach { appendLine(safe(it.coachingNote)) }
            appendLine("\n## 声学健康")
            health?.let {
                appendLine("鼾声 ${it.snore} · 磨牙 ${it.bruxism} · 咳嗽 ${it.cough} · 喷嚏 ${it.sneeze}")
                appendLine("间隔 ${it.gaps} · 高噪声 ${it.exposureMs / 60000.0} 分钟")
            }
        }
}

internal class MarkdownVaultSync(context: Context) {
    private val prefs = context.getSharedPreferences("local_markdown", 0)
    private val resolver = context.contentResolver
    private val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    fun enabled() = prefs.contains("folder")

    fun select(tree: Uri?) = synchronized(lock) {
        val old = prefs.getString("folder", null)?.let(Uri::parse)
        if (tree != null) {
            require(tree.authority == "com.android.externalstorage.documents" && Docs.isTreeUri(tree))
            resolver.takePersistableUriPermission(tree, flags)
        }
        check(prefs.edit().putString("folder", tree?.toString()).commit())
        if (old != null && old != tree) runCatching { resolver.releasePersistableUriPermission(old, flags) }
        Unit
    }

    fun sync(db: SqlcipherSegmentStore) {
        syncRecent(db, lookbackDays = 7)
    }

    fun syncRecent(db: SqlcipherSegmentStore, lookbackDays: Int = 7): Int = synchronized(lock) {
        val tree = Uri.parse(prefs.getString("folder", null) ?: return@synchronized 0)
        val entries = db.digests.recentDigests(lookbackDays)
        if (entries.isEmpty()) return@synchronized 0

        val parent = Docs.getTreeDocumentId(tree)
        val children = Docs.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(Docs.Document.COLUMN_DISPLAY_NAME, Docs.Document.COLUMN_DOCUMENT_ID)
        val existingByName = HashMap<String, Uri>()
        checkNotNull(resolver.query(children, columns, null, null, null)).use { c ->
            while (c.moveToNext()) {
                val display = c.getString(0) ?: continue
                val docId = c.getString(1) ?: continue
                existingByName[display] = Docs.buildDocumentUriUsingTree(tree, docId)
            }
        }

        val coach = db.digests.recentCoachMetrics(100)
        val healthByDay = db.health.recent().associateBy { it.day }
        var exported = 0
        for ((day, markdown) in entries) {
            val content = VaultNote.render(day, markdown, db.digests.actionItems(day), coach, healthByDay[day])
            val name = "$day-EchoStone.md"
            val legacyName = "$day-EchoVault.md"
            val existing = existingByName[name]
                ?: existingByName["$name.md"]
                ?: existingByName[legacyName]
                ?: existingByName["$legacyName.md"]
            if (existing != null) {
                val currentText = resolver.openInputStream(existing)?.bufferedReader()?.use { it.readText() }
                    ?: error("Unable to read existing Obsidian note $name")
                val headerLines = currentText.lineSequence().take(3).toList()
                check(
                    headerLines.size == 3 &&
                        headerLines[0] == "---" &&
                        headerLines[1] == "date: $day" &&
                        (headerLines[2] == "source: EchoStone" || headerLines[2] == "source: EchoVault")
                )
                if (currentText == content) {
                    exported++
                    continue
                }
            }
            val target = existing ?: checkNotNull(
                Docs.createDocument(resolver, Docs.buildDocumentUriUsingTree(tree, parent), "text/markdown", name)
            )
            checkNotNull(resolver.openOutputStream(target, "wt")).use { it.write(content.toByteArray()) }
            existingByName[name] = target
            exported++
        }
        exported
    }

    private companion object { val lock = Any() }
}
