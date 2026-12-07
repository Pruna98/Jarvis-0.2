package com.example.jarvistester

import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.IntentFilter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private const val JARVIS_PACKAGE = "com.example.jarvis"
private val DIAGNOSTICS_URI: Uri = Uri.parse("content://com.example.jarvis.diagnostics/status")

private enum class TestState { PASS, FAIL, BLOCKED }
private data class TestResult(val title: String, val state: TestState, val detail: String)

class TesterActivity : ComponentActivity() {
    private val results = mutableStateListOf<TestResult>()
    private var running by mutableStateOf(false)
    private var summary by mutableStateOf("Ожидание установки и запуска Джарвиса")
    private var eventLog by mutableStateOf("")
    private val eventRefreshHandler = Handler(Looper.getMainLooper())
    private val eventRefreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            eventRefreshHandler.postDelayed({
                eventLog = DiagnosticEventReceiver.readLog(this@TesterActivity)
            }, 150)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        eventLog = DiagnosticEventReceiver.readLog(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF55E6F2),
                background = Color(0xFF03090D),
                surface = Color(0xFF0A1921),
                onBackground = Color(0xFFE7F8FA),
                onSurface = Color(0xFFE7F8FA)
            )) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF03090D)) {
                    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("ДЖАРВИС / ТЕСТЕР", color = Color(0xFF55E6F2), fontSize = 23.sp)
                        Text("Независимая проверка установленного приложения", color = Color(0xFF9AB4BD), fontSize = 13.sp)
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0A1921)), shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                Text(summary, color = Color.White, fontSize = 14.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пройдено: ${results.count { it.state == TestState.PASS }} · Ошибки: ${results.count { it.state == TestState.FAIL }} · Не проверено: ${results.count { it.state == TestState.BLOCKED }}", color = Color(0xFF9AB4BD), fontSize = 12.sp)
                            }
                        }
                        Button(onClick = { runChecks() }, enabled = !running, modifier = Modifier.fillMaxWidth()) {
                            Text(if (running) "ПРОВЕРКА…" else "ЗАПУСТИТЬ ПОЛНУЮ ПРОВЕРКУ")
                        }
                        Button(onClick = { shareReport() }, modifier = Modifier.fillMaxWidth()) { Text("ПОДЕЛИТЬСЯ ОТЧЁТОМ") }
                        Text("Хронология запуска и событий", color = Color(0xFF55E6F2), fontSize = 14.sp)
                        Text(eventLog.ifBlank { "События появятся после установки и запуска Джарвиса. Тестер должен быть запущен до установки APK." }, color = Color(0xFF9AB4BD), fontSize = 11.sp)
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(results) { item ->
                                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0A1921))) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(when (item.state) { TestState.PASS -> "PASS"; TestState.FAIL -> "FAIL"; TestState.BLOCKED -> "BLOCKED" }, color = when (item.state) { TestState.PASS -> Color(0xFF72D6A0); TestState.FAIL -> Color(0xFFFF7777); TestState.BLOCKED -> Color(0xFFFFC56B) }, fontSize = 11.sp)
                                            Text("  ${item.title}", color = Color.White, fontSize = 14.sp)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(item.detail, color = Color(0xFF9AB4BD), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter("com.example.jarvistester.DIAGNOSTIC_EVENT")
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(eventRefreshReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(eventRefreshReceiver, filter)
        }
        eventLog = DiagnosticEventReceiver.readLog(this)
    }

    override fun onStop() {
        runCatching { unregisterReceiver(eventRefreshReceiver) }
        super.onStop()
    }

    private fun shareReport() {
        val report = buildString {
            appendLine("ДЖАРВИС ТЕСТЕР")
            appendLine(summary)
            appendLine("События:")
            appendLine(eventLog)
            appendLine("Результаты тестов:")
            results.forEach { appendLine("${it.state} | ${it.title} | ${it.detail}") }
        }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Отчёт диагностики Джарвиса").putExtra(Intent.EXTRA_TEXT, report)
        startActivity(Intent.createChooser(send, "Передать диагностический отчёт"))
    }

    private fun runChecks() {
        if (running) return
        running = true
        results.clear()
        summary = "Выполняется проверка…"
        lifecycleScope.launch {
            val collected = withContext(Dispatchers.IO) { executeChecks(contentResolver) }
            results.addAll(collected)
            eventLog = DiagnosticEventReceiver.readLog(this@TesterActivity)
            val passed = collected.count { it.state == TestState.PASS }
            val failed = collected.count { it.state == TestState.FAIL }
            val blocked = collected.count { it.state == TestState.BLOCKED }
            summary = "Проверка завершена · ${collected.size} тестов · PASS $passed / FAIL $failed / BLOCKED $blocked"
            running = false
        }
    }

    private fun executeChecks(resolver: ContentResolver): List<TestResult> {
        val output = mutableListOf<TestResult>()
        output += TestResult("Версия Android", if (Build.VERSION.SDK_INT >= 26) TestState.PASS else TestState.FAIL, "SDK ${Build.VERSION.SDK_INT}; минимально поддерживаемый SDK — 26")

        val jarvisInfo = try {
            packageManager.getPackageInfo(JARVIS_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        output += if (jarvisInfo == null) {
            TestResult("Установка Джарвиса", TestState.FAIL, "Пакет $JARVIS_PACKAGE не найден. Установите основной APK.")
        } else {
            val version = if (Build.VERSION.SDK_INT >= 28) jarvisInfo.longVersionCode.toString() else jarvisInfo.versionCode.toString()
            TestResult("Установка Джарвиса", TestState.PASS, "Пакет найден; versionName=${jarvisInfo.versionName}, versionCode=$version")
        }

        val launchIntent: Intent? = packageManager.getLaunchIntentForPackage(JARVIS_PACKAGE)
        output += if (launchIntent != null) {
            TestResult("Запуск основного приложения", TestState.PASS, "Launcher Activity обнаружена")
        } else {
            TestResult("Запуск основного приложения", if (jarvisInfo == null) TestState.BLOCKED else TestState.FAIL, "Launcher Activity не обнаружена")
        }

        if (jarvisInfo == null) {
            output += TestResult("Внутренняя диагностика движка", TestState.BLOCKED, "Основное приложение не установлено")
        } else {
            output += queryJarvisDiagnostics(resolver)
        }
        return output
    }

    private fun queryJarvisDiagnostics(resolver: ContentResolver): TestResult = try {
        resolver.query(DIAGNOSTICS_URI, null, null, null, null).use { cursor ->
            if (cursor == null) {
                TestResult("Внутренняя диагностика движка", TestState.BLOCKED, "Диагностический интерфейс Джарвиса ещё не подключён")
            } else {
                val required = listOf("protocol_version", "jarvis_version", "engine_ready", "coordinator_ready", "database_ready")
                val missing = required.filterNot { name -> (0 until cursor.columnCount).any { cursor.getColumnName(it) == name } }
                if (missing.isNotEmpty()) {
                    TestResult("Внутренняя диагностика движка", TestState.FAIL, "Нарушен контракт диагностики; отсутствуют поля: ${missing.joinToString()}")
                } else if (!cursor.moveToFirst()) {
                    TestResult("Внутренняя диагностика движка", TestState.FAIL, "Диагностический интерфейс вернул пустой ответ")
                } else {
                    val version = cursor.getString(cursor.getColumnIndexOrThrow("jarvis_version"))
                    val engine = cursor.getInt(cursor.getColumnIndexOrThrow("engine_ready")) == 1
                    val coordinator = cursor.getInt(cursor.getColumnIndexOrThrow("coordinator_ready")) == 1
                    val database = cursor.getInt(cursor.getColumnIndexOrThrow("database_ready")) == 1
                    val ok = engine && coordinator && database
                    TestResult("Внутренняя диагностика движка", if (ok) TestState.PASS else TestState.FAIL, "Джарвис $version · Engine=$engine · Coordinator=$coordinator · Room=$database")
                }
            }
        }
    } catch (error: SecurityException) {
        TestResult("Внутренняя диагностика движка", TestState.BLOCKED, "Доступ запрещён: ${error.message ?: "требуется разрешение диагностического интерфейса"}")
    } catch (error: Exception) {
        TestResult("Внутренняя диагностика движка", TestState.BLOCKED, "Интерфейс недоступен: ${error.message ?: error.javaClass.simpleName}")
    }
}
