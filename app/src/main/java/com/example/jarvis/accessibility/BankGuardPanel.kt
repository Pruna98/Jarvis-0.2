package com.example.jarvis.accessibility

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.jarvis.StatsPanel

/** Текстовый модуль банковской защиты на странице состояния. */
@Composable
internal fun BankGuardPanel(guard: BankGuard) {
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf(guard.stateText()) }
    StatsPanel("Банковская защита") {
        Text(message, color = Color(0xFFB9CBD6), fontSize = 10.sp)
        Text(
            "Автодействия в банковских приложениях блокируются до ввода PIN владельца. PIN не передаётся модели.",
            color = Color(0xFF8FA6B5), fontSize = 9.sp
        )
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it },
            label = { Text("PIN (минимум 4 символа)", fontSize = 10.sp) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = {
                message = if (guard.setPin(pin)) {
                    pin = ""
                    "PIN задан, сессия разблокирована."
                } else "PIN отклонён: минимум 4 символа."
            }) { Text("Задать PIN", fontSize = 10.sp) }
            Button(onClick = {
                message = if (guard.unlock(pin)) {
                    pin = ""
                    "Разблокировано."
                } else "Неверный PIN."
            }) { Text("Разблокировать", fontSize = 10.sp) }
            Button(onClick = {
                guard.lock()
                message = guard.stateText()
            }) { Text("Заблокировать", fontSize = 10.sp) }
        }
    }
}
