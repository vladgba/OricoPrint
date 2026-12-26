package org.oricoprint.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import kotlinx.serialization.json.Json
import org.oricoprint.model.LabelTemplate
import org.oricoprint.model.SharedLabels
import java.io.File

/**
 * Templates are plain JSON files, so other open-source tools can generate or read them.
 * Two places: app-internal storage (always works) and the shared folder /sdcard/PrintLabels
 * (needs "All files access"; easy to copy, back up, or edit on a PC).
 */
class TemplateStore(private val ctx: Context, private val json: Json) {
    enum class Location(val title: String) { INTERNAL("Internal"), SHARED("PrintLabels") }
    data class Entry(val location: Location, val file: File, val template: LabelTemplate)

    private val internalDir = File(ctx.filesDir, "templates").apply { mkdirs() }
    val sharedDir = File(Environment.getExternalStorageDirectory(), "PrintLabels")
    private val current = File(ctx.filesDir, "current.json")

    fun hasSharedAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun dir(l: Location) = when (l) { Location.INTERNAL -> internalDir; Location.SHARED -> sharedDir.apply { mkdirs() } }

    fun listAll(): List<Entry> = Location.entries.flatMap { l ->
        if (l == Location.SHARED && !hasSharedAccess()) emptyList()
        else dir(l).listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name.lowercase() }
            .mapNotNull { f -> read(f)?.let { Entry(l, f, it) } }
    }

    fun save(t: LabelTemplate, l: Location) =
        File(dir(l), safe(t.name) + ".json").writeText(json.encodeToString(LabelTemplate.serializer(), t))

    fun saveCurrent(t: LabelTemplate) = current.writeText(json.encodeToString(LabelTemplate.serializer(), t))
    fun loadCurrent(): LabelTemplate? = read(current)

    /** Puts the bundled sticker/meme labels into /sdcard/PrintLabels; never overwrites the user's edits. */
    fun seedShared(): Int {
        if (!hasSharedAccess()) return 0
        var n = 0
        // Bump when bundled labels change: older copies are replaced once (v3 = memes on public-domain paintings).
        val marker = File(dir(Location.SHARED), ".oricoprint-seed")
        val upgrade = (marker.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 1) < SEED_VERSION
        if (upgrade) {   // drop bundled memes from older versions whose pictures no longer exist
            val keep = SharedLabels.all.map { safe(it.name) + ".json" }.toSet()
            dir(Location.SHARED).listFiles { f -> f.name.startsWith("Meme - ") && f.name !in keep }?.forEach { it.delete() }
        }
        SharedLabels.all.forEach { t ->
            val f = File(dir(Location.SHARED), safe(t.name) + ".json")
            if (!f.exists() || upgrade) { f.writeText(json.encodeToString(LabelTemplate.serializer(), t)); n++ }
        }
        // Add the calibration template for existing installations too, without replacing user edits.
        val test = SharedLabels.calibrationCheck
        val testFile = File(dir(Location.SHARED), safe(test.name) + ".json")
        if (!testFile.exists()) {
            testFile.writeText(json.encodeToString(LabelTemplate.serializer(), test))
            n++
        }
        marker.writeText(SEED_VERSION.toString())
        return n
    }

    /**
     * Anything dropped into Download/PrintLabels-import (templates + a memes/ or images/ folder)
     * is moved into /sdcard/PrintLabels on start. Handy for adding personal labels from a PC.
     */
    fun importFromDownloads(): Int {
        if (!hasSharedAccess()) return 0
        val src = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "PrintLabels-import")
        if (!src.isDirectory) return 0
        val dst = dir(Location.SHARED)
        var n = 0
        src.walkTopDown().filter { it.isFile }.forEach { f ->
            val target = File(dst, f.relativeTo(src).path)
            target.parentFile?.mkdirs()
            if (f.copyTo(target, overwrite = true).exists()) { if (f.extension == "json") n++; f.delete() }
        }
        src.deleteRecursively()
        return n
    }

    companion object { const val SEED_VERSION = 3 }

    private fun read(f: File) = runCatching { json.decodeFromString(LabelTemplate.serializer(), f.readText()) }.getOrNull()
    // keeps Cyrillic and other letters, replaces only characters that are unsafe in file names
    private fun safe(s: String) = s.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "template" }
}
