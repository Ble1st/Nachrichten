package de.ble1st.nachrichten.telephony

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object MmsFileProvider {
    const val AUTHORITY = "de.ble1st.nachrichten.fileprovider"

    fun pduCacheDir(context: Context): File = File(context.cacheDir, "mms_pdu").apply { mkdirs() }

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, AUTHORITY, file)
}
