package de.ble1st.nachrichten.telephony

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.telephony.SmsManager
import de.ble1st.nachrichten.telephony.mmspdu.MmsPart
import java.io.ByteArrayOutputStream
import java.io.InputStream

sealed interface AttachmentPreparation {
    data class Ready(val parts: List<MmsPart>) : AttachmentPreparation
    data class TooLarge(val name: String) : AttachmentPreparation
    data class Unreadable(val name: String) : AttachmentPreparation
}

object AttachmentLimits {
    const val DEFAULT_MAX_MESSAGE_BYTES = 300_000
    private const val PDU_OVERHEAD_BYTES = 2_048
    private const val PER_PART_OVERHEAD_BYTES = 512
    val MAX_DIMENSIONS = listOf(1920, 1600, 1280, 1024, 800, 640, 480, 320)
    val JPEG_QUALITIES = listOf(85, 70, 55, 40)

    fun effectiveMaxMessageBytes(carrierValue: Int): Int = if (carrierValue > 0) carrierValue else DEFAULT_MAX_MESSAGE_BYTES

    /** Gleichmäßiger Anteil je Anhang nach Abzug von Text, PDU-Kopf und Part-Headern (inkl. Textteil). */
    fun perAttachmentBudget(maxMessageBytes: Int, textBytes: Int, attachmentCount: Int): Int {
        if (attachmentCount <= 0) return 0
        val available = maxMessageBytes - PDU_OVERHEAD_BYTES - textBytes - PER_PART_OVERHEAD_BYTES * (attachmentCount + 1)
        return (available / attachmentCount).coerceAtLeast(0)
    }

    /** Größtes Zweierpotenz-Subsampling, bei dem die längere Kante noch mindestens [maxDimension] hat. */
    fun sampleSize(width: Int, height: Int, maxDimension: Int): Int {
        val longest = maxOf(width, height)
        var sample = 1
        while (longest / (sample * 2) >= maxDimension) sample *= 2
        return sample
    }

    /** Liest höchstens [limit] Bytes; null, sobald der Strom größer ist – ohne ihn ganz zu laden. */
    fun readBounded(input: InputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(limit, 64 * 1024).coerceAtLeast(0))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return out.toByteArray()
            total += read
            if (total > limit) return null
            out.write(buffer, 0, read)
        }
    }
}

fun maxMmsMessageBytes(context: Context, subscriptionId: Int): Int {
    val carrierValue = runCatching {
        smsManagerFor(context, subscriptionId).carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE)
    }.getOrDefault(0)
    return AttachmentLimits.effectiveMaxMessageBytes(carrierValue)
}

/**
 * Bereitet Anhänge für eine MMS vor: Was in das Größenlimit des Netzbetreibers passt, geht
 * unverändert raus; zu große Bilder werden verkleinert und als JPEG neu kodiert, alles andere
 * wird abgelehnt statt vom Netz still verworfen zu werden.
 */
class AttachmentPreparer(private val context: Context) {
    fun prepare(uris: List<Uri>, text: String, maxMessageBytes: Int): AttachmentPreparation {
        if (uris.isEmpty()) return AttachmentPreparation.Ready(emptyList())
        val budget = AttachmentLimits.perAttachmentBudget(maxMessageBytes, text.toByteArray(Charsets.UTF_8).size, uris.size)
        val parts = ArrayList<MmsPart>()
        for (uri in uris) {
            val name = displayName(uri)
            val type = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "application/octet-stream"
            val read = runCatching {
                context.contentResolver.openInputStream(uri)?.use { ReadResult(AttachmentLimits.readBounded(it, budget)) }
            }.getOrNull() ?: return AttachmentPreparation.Unreadable(name)

            val part = when {
                read.bytes != null -> MmsPart(type, name, read.bytes)
                // Animierte GIFs würden als JPEG nur noch ihr erstes Bild zeigen.
                type.startsWith("image/") && type != "image/gif" -> compressImage(uri, name, budget)
                else -> null
            } ?: return AttachmentPreparation.TooLarge(name)
            parts += part
        }
        return AttachmentPreparation.Ready(parts)
    }

    private class ReadResult(val bytes: ByteArray?)

    private fun compressImage(uri: Uri, name: String, budget: Int): MmsPart? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val orientation = open(uri)?.use { input ->
            runCatching { ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrNull()
        } ?: ExifInterface.ORIENTATION_NORMAL

        for (maxDimension in AttachmentLimits.MAX_DIMENSIONS) {
            val scaled = decodeScaled(uri, bounds.outWidth, bounds.outHeight, maxDimension) ?: continue
            val oriented = applyOrientation(scaled, orientation)
            try {
                for (quality in AttachmentLimits.JPEG_QUALITIES) {
                    val out = ByteArrayOutputStream()
                    oriented.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    if (out.size() <= budget) {
                        return MmsPart("image/jpeg", name.substringBeforeLast('.') + ".jpg", out.toByteArray())
                    }
                }
            } finally {
                if (oriented !== scaled) oriented.recycle()
                scaled.recycle()
            }
        }
        return null
    }

    private fun decodeScaled(uri: Uri, width: Int, height: Int, maxDimension: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inSampleSize = AttachmentLimits.sampleSize(width, height, maxDimension) }
        val decoded = open(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val longest = maxOf(decoded.width, decoded.height)
        if (longest <= maxDimension) return decoded
        val factor = maxDimension.toFloat() / longest
        val resized = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * factor).toInt().coerceAtLeast(1),
            (decoded.height * factor).toInt().coerceAtLeast(1),
            true,
        )
        if (resized !== decoded) decoded.recycle()
        return resized
    }

    /** Beim Neukodieren gehen die EXIF-Daten verloren, die Drehung muss deshalb in die Pixel. */
    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun open(uri: Uri): InputStream? = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()

    private fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "anhang"
}
