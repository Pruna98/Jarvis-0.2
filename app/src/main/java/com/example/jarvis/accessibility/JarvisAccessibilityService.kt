
package com.example.jarvis

import android.accessibilityservice.AccessibilityService
import com.example.jarvis.accessibility.BankGuard
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    private val bankGuard by lazy { BankGuard(applicationContext) }

    fun bankGuard(): BankGuard = bankGuard

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Сервис не выполняет автоматических действий
        // при изменении экранов или окон. Пакет лишь запоминается для гейта.
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) currentPackage = pkg
    }

    @Volatile
    private var currentPackage: String? = null

    fun isBankBlocked(): Boolean = bankGuard.isBlocked(currentPackage)

    override fun onInterrupt() {
        // Прерывание обслуживания не вызывает действий.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun openApp(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        if (bankGuard.isBlocked(packageName)) return false

        return try {
            val launchIntent = packageManager
                .getLaunchIntentForPackage(packageName)
                ?: return false

            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun tapText(text: String): Boolean {
        if (text.isBlank()) return false
        if (bankGuard.isBlocked(currentPackage)) return false

        val root = rootInActiveWindow ?: return false
        val node = findTextNode(root, text) ?: return false

        return clickNodeOrParent(node)
    }

    fun inputText(text: String): Boolean {
        if (text.isEmpty()) return false
        if (bankGuard.isBlocked(currentPackage)) return false

        val root = rootInActiveWindow ?: return false
        val node = findFocusedEditableNode(root) ?: return false

        return try {
            val arguments = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    text
                )
            }

            node.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                arguments
            )
        } catch (_: Exception) {
            false
        }
    }

    fun performBack(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun performHome(): Boolean {
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun findTextNode(
        node: AccessibilityNodeInfo,
        target: String
    ): AccessibilityNodeInfo? {

        val currentText = node.text?.toString().orEmpty()
        val contentDescription = node.contentDescription?.toString().orEmpty()

        if (
            currentText.equals(target, ignoreCase = true) ||
            contentDescription.equals(target, ignoreCase = true)
        ) {
            return node
        }

        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val result = findTextNode(child, target)

            if (result != null) {
                return result
            }
        }

        return null
    }

    private fun findFocusedEditableNode(
        node: AccessibilityNodeInfo
    ): AccessibilityNodeInfo? {

        if (
            node.isEditable &&
            node.isEnabled &&
            node.isFocused
        ) {
            return node
        }

        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val result = findFocusedEditableNode(child)

            if (result != null) {
                return result
            }
        }

        return null
    }

    private fun clickNodeOrParent(
        node: AccessibilityNodeInfo
    ): Boolean {

        if (node.isClickable && node.isEnabled) {
            return node.performAction(
                AccessibilityNodeInfo.ACTION_CLICK
            )
        }

        val parent = node.parent ?: return false

        return if (parent.isClickable && parent.isEnabled) {
            parent.performAction(
                AccessibilityNodeInfo.ACTION_CLICK
            )
        } else {
            false
        }
    }
}
