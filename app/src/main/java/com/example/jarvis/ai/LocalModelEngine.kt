
package com.example.jarvis.ai

interface LocalModelEngine {

    /**
     * Проверяет, доступна ли локальная модель.
     */
    suspend fun isReady(): Boolean

    /**
     * Генерирует ответ локальной моделью.
     *
     * Возвращает null, если модель недоступна
     * или не может обработать запрос.
     */
    suspend fun generate(
        prompt: String
    ): String?

    /**
     * Освобождает ресурсы локальной модели.
     */
    fun shutdown()
}

/**
 * Временная реализация.
 *
 * Позволяет запускать приложение до подключения
 * настоящей локальной модели.
 */
class UnavailableLocalModelEngine : LocalModelEngine {

    override suspend fun isReady(): Boolean {
        return false
    }

    override suspend fun generate(
        prompt: String
    ): String? {
        return null
    }

    override fun shutdown() {
        // Нет ресурсов для освобождения.
    }
}
