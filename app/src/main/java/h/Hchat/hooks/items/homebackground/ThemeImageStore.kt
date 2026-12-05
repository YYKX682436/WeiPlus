package h.Hchat.hooks.items.homebackground

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import h.Hchat.preferences.HchatStorage
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.roundToInt

internal open class ThemeImageStore(
    private val prefsName: String,
    private val directoryName: String,
    val targets: List<String>,
    private val maxEdge: Int,
    private val iconSlots: Set<Int> = emptySet()
) {
    companion object { const val IMAGES = "images" }
    private val fileName = Regex("[0-9a-f-]{36}\\.(?:jpg|png)")

    fun prefs(context: Context) = HchatStorage.preferences(context, prefsName)
    fun images(prefs: SharedPreferences): List<String> {
        val names = prefs.getString(IMAGES, "").orEmpty().split(',')
        return targets.indices.map { names.getOrNull(it)?.takeIf(fileName::matches).orEmpty() }
    }

    private fun directory(context: Context) = File(context.filesDir, directoryName)

    // One immutable file can serve several tabs. Publish all references in one write.
    @Synchronized
    fun assign(context: Context, tab: Int?, name: String) {
        val dir = directory(context)
        require(tab == null || tab in targets.indices)
        require(name.isEmpty() || (fileName.matches(name) && File(dir, name).isFile))
        val prefs = prefs(context)
        val previous = images(prefs)
        val next = previous.mapIndexed { index, old -> if (tab == null || tab == index) name else old }
        check(prefs.edit().putString(IMAGES, next.joinToString(",")).commit())
        (previous.toSet() - next.toSet()).filter(fileName::matches).forEach { File(dir, it).delete() }
    }

    fun import(context: Context, tab: Int?, uri: Uri) {
        val icon = tab in iconSlots
        val limit = if (icon) 256 else maxEdge
        val resolver = context.contentResolver
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val factor = (limit.toDouble() / maxOf(info.size.width, info.size.height)).coerceAtMost(1.0)
                decoder.setTargetSize((info.size.width * factor).roundToInt().coerceAtLeast(1),
                    (info.size.height * factor).roundToInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            require(options.outWidth > 0 && options.outHeight > 0)
            options.inJustDecodeBounds = false
            options.inSampleSize = sample(maxOf(options.outWidth, options.outHeight), limit)
            requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
        }
        try {
            val dir = directory(context).apply { check(isDirectory || mkdirs()) }
            val extension = if (icon) "png" else "jpg"
            val name = "${UUID.randomUUID()}.$extension"
            val temp = File(dir, "$name.tmp")
            val target = File(dir, name)
            try {
                FileOutputStream(temp).use {
                    check(bitmap.compress(if (icon) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it))
                    it.fd.sync()
                }
                check(temp.renameTo(target))
                try { assign(context, tab, name) } catch (e: Throwable) { target.delete(); throw e }
            } finally { temp.delete() }
        } finally { bitmap.recycle() }
    }

    fun read(context: Context, name: String, thumbnail: Boolean = false): Bitmap? {
        if (!fileName.matches(name)) return null
        val path = File(directory(context), name).path
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        if (options.outWidth !in 1..maxEdge || options.outHeight !in 1..maxEdge) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = sample(maxOf(options.outWidth, options.outHeight), if (thumbnail) 192 else maxEdge)
        return BitmapFactory.decodeFile(path, options)
    }

    private fun sample(edge: Int, limit: Int): Int {
        var value = 1
        while (edge.toLong() > limit.toLong() * value) value *= 2
        return value
    }
}
