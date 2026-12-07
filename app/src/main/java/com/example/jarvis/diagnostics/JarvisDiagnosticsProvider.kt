package com.example.jarvis.diagnostics

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.example.jarvis.BuildConfig
import com.example.jarvis.JarvisApplication

/**
 * Read-only, non-sensitive readiness endpoint for the separately installed tester.
 * It exposes initialization booleans and app version only; never archive data,
 * credentials, transcripts, contacts, or model contents.
 */
class JarvisDiagnosticsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val columns = arrayOf(
            "protocol_version",
            "jarvis_version",
            "engine_ready",
            "coordinator_ready",
            "database_ready"
        )
        val cursor = MatrixCursor(columns)
        val app = context?.applicationContext as? JarvisApplication
        val state: Map<String, Boolean> = app?.diagnosticInitializationState() ?: emptyMap<String, Boolean>()
        cursor.addRow(arrayOf<Any?>(
            1,
            BuildConfig.VERSION_NAME,
            if (state["engine_ready"] == true) 1 else 0,
            if (state["coordinator_ready"] == true) 1 else 0,
            if (state["database_ready"] == true) 1 else 0
        ))
        return cursor
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.com.example.jarvis.diagnostics.status"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
