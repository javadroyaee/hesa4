package ir.jrweb.accounting

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.util.UUID

enum class EntryType {
    INCOME,
    EXPENSE
}

data class LedgerEntry(
    val id: String = UUID.randomUUID().toString(),
    val date: String = "",
    val type: EntryType = EntryType.INCOME,
    val title: String = "",
    val amount: Long = 0L,
    val profit: Long = 0L,
    val paymentMethod: String = "نقد",
    val customerName: String = "",
    val customerPhone: String = "",
    val isSettled: Boolean = true,
    val settledDate: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class BackupPayload(
    val app: String = "JRwebAccounting",
    val version: Int = 4,
    val exportedAt: String = "",
    val entries: List<LedgerEntry> = emptyList()
)

object LedgerRepository {
    private const val FILE_NAME = "jrweb_ledger_data.json"
    private const val AUTO_BACKUP_NAME = "JRweb_AutoBackup.json"
    private val gson = Gson()

    fun loadEntries(context: Context): List<LedgerEntry> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        return try {
            val json = file.readText(Charsets.UTF_8)
            val type = object : TypeToken<List<LedgerEntry>>() {}.type
            val rawList = gson.fromJson<List<LedgerEntry>>(json, type) ?: emptyList()
            rawList.map { item ->
                val cleanDate = JalaliDate.parse(item.date)?.format() ?: item.date.trim()
                val settled = if (item.paymentMethod == "نسیه") item.isSettled else true
                item.copy(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    date = cleanDate,
                    title = item.title,
                    paymentMethod = item.paymentMethod.ifBlank { "نقد" },
                    isSettled = settled
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveEntries(context: Context, entries: List<LedgerEntry>) {
        try {
            val file = File(context.filesDir, FILE_NAME)
            file.writeText(gson.toJson(entries), Charsets.UTF_8)
            // Also save a silent mirror backup in public Documents/JRweb-Hesabdari
            saveMirrorToPublicDocuments(context, entries)
        } catch (_: Exception) {
        }
    }

    private fun saveMirrorToPublicDocuments(context: Context, entries: List<LedgerEntry>) {
        try {
            val jsonStr = exportToJsonString(entries)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val collection = MediaStore.Files.getContentUri("external")
                val selection = "=? AND =?"
                val relPath = "/JRweb-Hesabdari/"
                val selectionArgs = arrayOf(AUTO_BACKUP_NAME, relPath)

                var existingUri = resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    selection,
                    selectionArgs,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getLong(0)
                        android.content.ContentUris.withAppendedId(collection, id)
                    } else null
                }

                if (existingUri == null) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, AUTO_BACKUP_NAME)
                        put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    }
                    existingUri = resolver.insert(collection, values)
                }

                existingUri?.let { uri ->
                    resolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(jsonStr.toByteArray(Charsets.UTF_8))
                    }
                }
            }
        } catch (_: Exception) {
            // Silent fallback: never crash if storage permission/scope restricts mirror write
        }
    }

    fun exportToJsonString(entries: List<LedgerEntry>): String {
        val payload = BackupPayload(
            exportedAt = JalaliCalendarUtil.today().format(),
            entries = entries
        )
        return gson.toJson(payload)
    }

    fun exportToCsvString(entries: List<LedgerEntry>): String {
        val sb = StringBuilder()
        sb.append("\uFEFF")
        sb.append("تاریخ,نوع تراکنش,بابت / نام,مبلغ (تومان),سود (تومان),روش پرداخت,نام مشتری,شماره تماس,وضعیت تسویه\n")
        for (item in entries.sortedByDescending { it.date }) {
            val typeLabel = if (item.type == EntryType.INCOME) "ورودی پول" else "پرداختی"
            val safeTitle = item.title.replace(",", " ")
            val safeCust = item.customerName.replace(",", " ")
            val statusStr = if (item.isSettled) "تسویه شده" else "بدهکار (نسیه)"
            sb.append(",,,,,,,,\n")
        }
        return sb.toString()
    }

    fun importFromJsonString(jsonStr: String): List<LedgerEntry>? {
        return try {
            val trimmed = jsonStr.trim()
            val list = if (trimmed.startsWith("{")) {
                val payload = gson.fromJson(trimmed, BackupPayload::class.java)
                payload?.entries
            } else {
                val type = object : TypeToken<List<LedgerEntry>>() {}.type
                gson.fromJson<List<LedgerEntry>>(trimmed, type)
            }
            list?.map { item ->
                item.copy(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    date = JalaliDate.parse(item.date)?.format() ?: item.date.trim()
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}
