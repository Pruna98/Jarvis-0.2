
package com.example.jarvis.core

sealed class JarvisAction {

    data class OpenApp(
        val packageName: String
    ) : JarvisAction()

    data class TapText(
        val text: String
    ) : JarvisAction()

    data class InputText(
        val text: String
    ) : JarvisAction()

    object Back : JarvisAction()

    object Home : JarvisAction()

    data class SendToDevice(
        val deviceId: String,
        val message: String
    ) : JarvisAction()

    data class CreateSkill(
        val name: String,
        val description: String,
        val prompt: String
    ) : JarvisAction()

    data class PrepareUpgrade(
        val title: String,
        val description: String,
        val patchFilesJson: String
    ) : JarvisAction()
}
