package com.example.jarvis.archive

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import androidx.core.content.ContextCompat
import com.example.jarvis.database.JarvisRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Импортирует только системные метаданные звонков в локальный архив.
 * Аудиозаписи телефонных разговоров не читаются и не создаются.
 * Позиция синхронизации сохраняется после каждой строки, чтобы повторный запуск
 * после прерывания не создавал дубликаты и не терял уже обработанные записи.
 */
class CallLogArchiveSync(
    private val context: Context,
    private val repository: JarvisRepository
) {
    private val preferences = context.getSharedPreferences("jarvis_call_log_sync", Context.MODE_PRIVATE)

    suspend fun sync(): Int = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) !=
            PackageManager.PERMISSION_GRANTED
        ) return@withContext 0

        val lastDate = preferences.getLong(KEY_DATE, 0L)
        val lastId = preferences.getLong(KEY_ID, 0L)
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.TYPE
        )
        val selection = "${CallLog.Calls.DATE} > ? OR (${CallLog.Calls.DATE} = ? AND ${CallLog.Calls._ID} > ?)"
        val selectionArgs = arrayOf(lastDate.toString(), lastDate.toString(), lastId.toString())
        var imported = 0

        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${CallLog.Calls.DATE} ASC, ${CallLog.Calls._ID} ASC"
        ) ?: return@withContext 0

        cursor.use { rows ->
            val idColumn = rows.getColumnIndexOrThrow(CallLog.Calls._ID)
            val numberColumn = rows.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
            val nameColumn = rows.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
            val dateColumn = rows.getColumnIndexOrThrow(CallLog.Calls.DATE)
            val durationColumn = rows.getColumnIndexOrThrow(CallLog.Calls.DURATION)
            val typeColumn = rows.getColumnIndexOrThrow(CallLog.Calls.TYPE)

            while (rows.moveToNext()) {
                val id = rows.getLong(idColumn)
                val number = rows.getString(numberColumn).orEmpty()
                val cachedName = rows.getString(nameColumn)?.takeIf { it.isNotBlank() }
                val date = rows.getLong(dateColumn)
                val durationSeconds = rows.getLong(durationColumn)
                val type = rows.getInt(typeColumn)
                val contact = cachedName ?: number.takeIf { it.isNotBlank() } ?: "Неизвестный номер"
                val direction = when (type) {
                    CallLog.Calls.INCOMING_TYPE -> "Входящий"
                    CallLog.Calls.OUTGOING_TYPE -> "Исходящий"
                    CallLog.Calls.MISSED_TYPE -> "Пропущенный"
                    CallLog.Calls.REJECTED_TYPE -> "Отклонённый"
                    CallLog.Calls.BLOCKED_TYPE -> "Заблокированный"
                    CallLog.Calls.VOICEMAIL_TYPE -> "Голосовая почта"
                    else -> "Другой тип"
                }
                val duration = if (type == CallLog.Calls.MISSED_TYPE) {
                    "Длительность: нет разговора"
                } else {
                    "Длительность: ${durationSeconds / 60} мин ${durationSeconds % 60} сек"
                }
                val details = buildString {
                    appendLine("Тип: $direction")
                    appendLine("Дата: $date")
                    appendLine(duration)
                    if (cachedName.isNullOrBlank() && number.isNotBlank()) appendLine("Номер: $number")
                    append("Источник: системный журнал вызовов Android")
                }

                repository.addArchiveEntry(
                    category = "CALL",
                    title = "$direction · $contact",
                    content = details,
                    contactName = contact,
                    createdAt = date
                )
                preferences.edit()
                    .putLong(KEY_DATE, date)
                    .putLong(KEY_ID, id)
                    .apply()
                imported++
            }
        }

        if (imported > 0) {
            repository.recordAuditEvent(
                taskId = "call-log-sync-${System.currentTimeMillis()}",
                eventType = "CALL_LOG_IMPORTED",
                actor = "Jarvis",
                detail = "В локальный архив импортировано записей системного журнала звонков: $imported",
                success = true
            )
        }
        imported
    }

    companion object {
        private const val KEY_DATE = "last_imported_call_date"
        private const val KEY_ID = "last_imported_call_id"
    }
}
