package com.example.jarvistester

import android.app.Activity
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TesterActivity : Activity() {
    private val packageNameToTest = "com.example.jarvis"
    private lateinit var resultsView: TextView
    private val report = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
        }
        val title = TextView(this).apply {
            text = "JARVIS TESTER 0.1"
            textSize = 24f
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Внешняя диагностика установленного Джарвиса"
            textSize = 14f
            gravity = Gravity.CENTER
        }
        val runButton = Button(this).apply {
            text = "Запустить диагностику"
            setOnClickListener { runDiagnostics() }
        }
        val launchButton = Button(this).apply {
            text = "Открыть Джарвиса"
            setOnClickListener { launchJarvis() }
        }
        val shareButton = Button(this).apply {
            text = "Поделиться отчётом"
            setOnClickListener { shareReport() }
        }
        resultsView = TextView(this).apply {
            textSize = 14f
            movementMethod = ScrollingMovementMethod()
            text = "Нажмите «Запустить диагностику»."
        }

        root.addView(title, matchWidth())
        root.addView(subtitle, matchWidth())
        root.addView(runButton, matchWidth())
        root.addView(launchButton, matchWidth())
        root.addView(shareButton, matchWidth())
        root.addView(resultsView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun runDiagnostics() {
        report.clear()
        report.appendLine("ОТЧЁТ JARVIS TESTER 0.1")
        report.appendLine("Дата: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()))
        report.appendLine()

        val installed = try {
            packageManager.getPackageInfo(packageNameToTest, 0)
            true
        } catch (_: Exception) {
            false
        }
        addResult("Пакет com.example.jarvis установлен", installed,
            if (installed) "Версия: " + packageManager.getPackageInfo(packageNameToTest, 0).versionName
            else "Установленный пакет не найден")

        val launchIntent = packageManager.getLaunchIntentForPackage(packageNameToTest)
        addResult("Есть точка запуска приложения", launchIntent != null,
            if (launchIntent != null) "Главная Activity доступна" else "Android не предоставил Intent запуска")

        val networkManager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = networkManager.activeNetwork
        val capabilities = network?.let { networkManager.getNetworkCapabilities(it) }
        val hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        addResult("Сеть устройства", hasInternet,
            if (validated) "Подключение подтверждено Android"
            else if (hasInternet) "Сеть заявлена, доступ в интернет не подтверждён"
            else "Нет активного подключения с доступом в интернет")

        val enabledServices = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val accessibilityEnabled = enabledServices.contains(packageNameToTest, ignoreCase = true)
        addResult("Служба Accessibility Джарвиса", accessibilityEnabled,
            if (accessibilityEnabled) "Служба включена в системных настройках"
            else "Не обнаружена среди включённых служб; проверьте настройки вручную")

        report.appendLine()
        report.appendLine("НЕ ПРОВЕРЯЕТСЯ ЭТОЙ ВЕРСИЕЙ:")
        report.appendLine("• Внутренняя база Room и целостность данных")
        report.appendLine("• Реальный ответ LLM API и корректность API-ключа")
        report.appendLine("• Доступность ElevenLabs и воспроизведение звука")
        report.appendLine("• Фактическое выполнение действий внутри других приложений")
        report.appendLine("• Микрофонное разрешение Джарвиса (Android не раскрывает его другому приложению)")
        report.appendLine()
        report.appendLine("Результаты показывают внешнюю доступность, а не полную гарантию работоспособности.")

        resultsView.text = report.toString()
    }

    private fun addResult(name: String, passed: Boolean, details: String) {
        report.appendLine((if (passed) "[OK] " else "[ПРОБЛЕМА] ") + name)
        report.appendLine("    $details")
        report.appendLine()
    }

    private fun launchJarvis() {
        val intent = packageManager.getLaunchIntentForPackage(packageNameToTest)
        if (intent != null) startActivity(intent)
        else resultsView.text = "Джарвис не установлен или Android не разрешает его запуск."
    }

    private fun shareReport() {
        if (report.isEmpty()) runDiagnostics()
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Диагностика Jarvis")
            putExtra(Intent.EXTRA_TEXT, report.toString())
        }
        startActivity(Intent.createChooser(sendIntent, "Отправить отчёт"))
    }
}
