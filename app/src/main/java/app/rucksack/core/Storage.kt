package app.rucksack.core

import android.content.Context
import android.os.StatFs
import java.io.File
import java.util.Locale

/** Ordner für Inhalte. Alles liegt im App-Speicher, damit keine Speicher-Berechtigung nötig ist. */
object Storage {
    fun zimDir(ctx: Context): File = dir(ctx, "zim")
    fun modelDir(ctx: Context): File = dir(ctx, "models")

    private fun dir(ctx: Context, name: String): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(base, name).apply { mkdirs() }
    }

    fun freeBytes(ctx: Context): Long = try {
        StatFs((ctx.getExternalFilesDir(null) ?: ctx.filesDir).path).availableBytes
    } catch (e: Exception) {
        -1
    }

    fun totalBytes(ctx: Context): Long = try {
        StatFs((ctx.getExternalFilesDir(null) ?: ctx.filesDir).path).totalBytes
    } catch (e: Exception) {
        -1
    }

    fun usedBy(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}

/** "1,3 GB" usw. */
fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "?"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1000 && i < units.lastIndex) {
        v /= 1000
        i++
    }
    return if (i <= 1) String.format(Locale.GERMAN, "%.0f %s", v, units[i])
    else String.format(Locale.GERMAN, "%.1f %s", v, units[i])
}
