package com.example.jarvis.selfdev

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.jarvis.JarvisRoomBackdrop

private val HubInk = Color(0xFFEAF8FB)
private val HubMuted = Color(0xFF8BAAB3)
private val HubCyan = Color(0xFF55E6F2)
private val HubAmber = Color(0xFFF0B85A)
private val HubRed = Color(0xFFF07A7A)
private val HubGreen = Color(0xFF6FE3A8)
private val HubGlass = Color(0xB3071820)

/**
 * Стартовый экран 0.5: саморазвитие как основная задача приложения.
 * Ничего не пишет на диск сам: только собирает намерение владельца и показывает состояние.
 */
@Composable
internal fun SelfDevelopmentHub(
    taskText: String,
    onTaskTextChange: (String) -> Unit,
    state: SelfDevelopmentUiState,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    onApprovePlan: () -> Unit,
    onApplyPatch: () -> Unit,
    onRunChecks: () -> Unit,
    onBuild: () -> Unit,
    onInstall: () -> Unit,
    onToggleCloud: () -> Unit,
    onGrantCloudConsent: () -> Unit,
    onSelectWorkspace: () -> Unit,
    onNavigate: (Int) -> Unit = {},
    onOpenArchive: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize()) {
        JarvisRoomBackdrop(Modifier.fillMaxSize())
        HubStageLight(Modifier.fillMaxSize())

        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Саморазвитие",
                        color = HubInk,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Задача → план → патч → проверки → APK → «Внести изменения»",
                        color = HubMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            StageRail(state.task.stage, Modifier.fillMaxWidth())

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HubButton("Чат", true, false) { onNavigate(2) }
                HubButton("Система", true, false) { onNavigate(1) }
                HubButton("Архив", true, false) { onOpenArchive() }
                HubButton("Аналитика", true, false) { onNavigate(3) }
            }

            HubCard(title = "Задача") {
                BasicTextField(
                    value = taskText,
                    onValueChange = onTaskTextChange,
                    textStyle = TextStyle(color = HubInk, fontSize = 14.sp),
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x33000000))
                        .border(1.dp, HubCyan.copy(alpha = .35f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    decorationBox = { inner ->
                        Box {
                            if (taskText.isBlank()) {
                                Text("Что добавить или исправить в Джарвисе?", color = HubMuted, fontSize = 14.sp)
                            }
                            inner()
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HubButton(
                        label = if (state.running) "Джарвис работает…" else "Разобрать задачу",
                        enabled = taskText.isNotBlank() && !state.running,
                        primary = true,
                        onClick = onSubmit
                    )
                    HubButton(label = "Отмена", enabled = state.running, onClick = onCancel)
                }
            }

            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    HubCard(title = "Рабочая копия проекта") {
                        Text(
                            state.workspaceLabel ?: "Папка проекта не выбрана",
                            color = if (state.workspaceLabel == null) HubAmber else HubInk,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        HubButton(
                            label = if (state.workspaceLabel == null) "Выбрать папку проекта" else "Сменить папку",
                            enabled = true,
                            primary = state.workspaceLabel == null,
                            onClick = onSelectWorkspace
                        )
                    }
                }

                if (state.task.plan.isNotEmpty()) {
                    item {
                        HubCard(title = "План изменений") {
                            ListLines(state.task.plan)
                            Spacer(Modifier.height(8.dp))
                            HubButton(
                                label = "Согласовать план",
                                enabled = !state.approved && state.task.stage == SelfDevelopmentStage.PLAN,
                                primary = true,
                                onClick = onApprovePlan
                            )
                        }
                    }
                }

                if (state.task.changedFiles.isNotEmpty()) {
                    item {
                        HubCard(title = "Подготовленные изменения") {
                            Text(
                                "Файлов: ${state.task.changedFiles.size}",
                                color = HubMuted,
                                fontSize = 11.sp
                            )
                            Spacer(Modifier.height(6.dp))
                            state.task.changedFiles.keys.sorted().forEach { path ->
                                Text(
                                    "• $path",
                                    color = HubInk,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            HubButton(
                                label = if (state.applied) "Изменения применены" else "Применить изменения в рабочей копии",
                                enabled = state.approved && !state.applied,
                                primary = true,
                                onClick = onApplyPatch
                            )
                        }
                    }
                }

                item {
                    HubCard(title = "Проверки") {
                        CheckLine("Статическая проверка патча", state.staticCheck)
                        CheckLine("Независимая перепроверка", state.independentReview)
                        CheckLine("Тесты", state.tests)
                        CheckLine("Сборка APK", state.build)
                        CheckLine("Проверка APK и подписи", state.apkVerification)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HubButton("Запустить проверки", state.applied && !state.running, false, onRunChecks)
                            HubButton("Собрать APK", state.tests == CheckState.PASSED, true, onBuild)
                        }
                    }
                }

                item {
                    HubCard(title = "Обновление") {
                        val apk = state.task.apk
                        if (apk == null) {
                            Text(
                                "APK ещё не подготовлен. Установка недоступна.",
                                color = HubMuted,
                                fontSize = 12.sp
                            )
                        } else {
                            Text(
                                "versionCode ${apk.versionCode} · ${apk.versionName}",
                                color = HubInk,
                                fontSize = 13.sp
                            )
                            Text(
                                "SHA-256: ${apk.sha256.take(16)}…",
                                color = HubMuted,
                                fontSize = 10.sp
                            )
                            val blocker = state.task.copy(ownerConfirmed = true).installBlocker()
                            Text(
                                blocker ?: "APK проверен, подпись совпадает, версия выше установленной.",
                                color = if (blocker == null) HubGreen else HubAmber,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            HubButton(
                                label = "Внести изменения",
                                enabled = state.task.copy(ownerConfirmed = true).installBlocker() == null,
                                primary = true,
                                onClick = onInstall
                            )
                        }
                    }
                }

                item {
                    HubCard(title = "Маршрут модели") {
                        Text(
                            if (!state.task.requiresCloudEscalation())
                                "Задача простая: выполняется локальной моделью."
                            else if (!state.task.cloudEnabled)
                                "Задача сложная, но облако отключено. Локальная модель продолжит сама."
                            else "Задача сложная: требуется облачная модель.",
                            color = HubInk,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HubButton(
                                if (state.task.cloudEnabled) "Облако: включено" else "Облако: выключено",
                                true, false, onToggleCloud
                            )
                            if (state.task.requiresCloudEscalation() && state.task.cloudEnabled && !state.task.cloudConsentGiven) {
                                HubButton("Согласие на отправку", true, true, onGrantCloudConsent)
                            }
                        }
                        state.task.cloudBlocker()?.let {
                            Text(it, color = HubAmber, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }

                state.message?.let { message ->
                    item {
                        HubCard(title = "Журнал") {
                            Text(message, color = HubInk, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HubStageLight(modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black))
}

@Composable
private fun StageRail(stage: SelfDevelopmentStage, modifier: Modifier = Modifier) {
    val stages = SelfDevelopmentTask.orderedStages
    val activeIndex = stages.indexOf(stage).let { if (it < 0) stages.size else it }
    val progress by animateFloatAsState(
        targetValue = if (stage == SelfDevelopmentStage.READY || stage == SelfDevelopmentStage.FAILED ||
            stage == SelfDevelopmentStage.CANCELLED
        ) 1f else (activeIndex + 1f) / stages.size,
        animationSpec = tween(420),
        label = "stageProgress"
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                .background(Color(0x334B7A8C))
        ) {
            Box(
                Modifier.fillMaxWidth(progress.coerceIn(0.01f, 1f)).height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        if (stage == SelfDevelopmentStage.FAILED) Brush.horizontalGradient(listOf(HubRed, HubRed))
                        else Brush.horizontalGradient(listOf(HubCyan, HubGreen))
                    )
            )
        }
        Text(
            stageLabelText(stage),
            color = when (stage) {
                SelfDevelopmentStage.FAILED -> HubRed
                SelfDevelopmentStage.READY -> HubGreen
                SelfDevelopmentStage.CANCELLED -> HubAmber
                else -> HubMuted
            },
            fontSize = 11.sp
        )
    }
}

private fun stageLabelText(stage: SelfDevelopmentStage): String = when (stage) {
    SelfDevelopmentStage.IDLE -> "Готов принять задачу"
    SelfDevelopmentStage.ANALYZE -> "Этап: анализ запроса и проекта"
    SelfDevelopmentStage.PLAN -> "Этап: план изменений"
    SelfDevelopmentStage.DRAFT -> "Этап: подготовка патча"
    SelfDevelopmentStage.REVIEW -> "Этап: независимая проверка"
    SelfDevelopmentStage.APPLY -> "Этап: применение в рабочей копии"
    SelfDevelopmentStage.TEST -> "Этап: тесты"
    SelfDevelopmentStage.BUILD -> "Этап: сборка APK"
    SelfDevelopmentStage.VERIFY -> "Этап: проверка APK"
    SelfDevelopmentStage.READY -> "Готово: обновление проверено"
    SelfDevelopmentStage.FAILED -> "Остановлено: ошибка"
    SelfDevelopmentStage.CANCELLED -> "Отменено владельцем"
}

@Composable
private fun HubCard(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            
            .clip(RoundedCornerShape(14.dp))
            .background(HubGlass)
            .border(1.dp, HubCyan.copy(alpha = .22f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title.uppercase(), color = HubCyan.copy(alpha = .85f), fontSize = 10.sp, fontWeight = FontWeight.Medium)
        content()
    }
}

@Composable
private fun ListLines(lines: List<String>) {
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 160.dp)) {
        items(lines) { line ->
            Text("• $line", color = HubInk, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun CheckLine(title: String, state: CheckState) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(
                when (state) {
                    CheckState.PASSED -> HubGreen
                    CheckState.FAILED -> HubRed
                    CheckState.RUNNING -> HubAmber
                    CheckState.PENDING -> Color(0x556F8A93)
                }
            )
        )
        Spacer(Modifier.width(8.dp))
        Text(title, color = HubInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            when (state) {
                CheckState.PASSED -> "пройдено"
                CheckState.FAILED -> "ошибка"
                CheckState.RUNNING -> "идёт"
                CheckState.PENDING -> "не запускалось"
            },
            color = HubMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun HubButton(
    label: String,
    enabled: Boolean,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .clip(shape)
            .background(
                when {
                    !enabled -> Color(0x22000000)
                    primary -> HubCyan.copy(alpha = .18f)
                    else -> Color(0x33000000)
                }
            )
            .border(1.dp, if (enabled) HubCyan.copy(alpha = if (primary) .75f else .35f) else Color(0x33FFFFFF), shape)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (enabled) HubInk else HubMuted.copy(alpha = .6f),
            fontSize = 12.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal
        )
    }
}

enum class CheckState { PENDING, RUNNING, PASSED, FAILED }

/** Состояние хаба, которое готовит MainActivity из coordinator. */
data class SelfDevelopmentUiState(
    val task: SelfDevelopmentTask = SelfDevelopmentTask(taskText = ""),
    val workspaceLabel: String? = null,
    val approved: Boolean = false,
    val applied: Boolean = false,
    val running: Boolean = false,
    val staticCheck: CheckState = CheckState.PENDING,
    val independentReview: CheckState = CheckState.PENDING,
    val tests: CheckState = CheckState.PENDING,
    val build: CheckState = CheckState.PENDING,
    val apkVerification: CheckState = CheckState.PENDING,
    val message: String? = null
)
