# Qwen3-8B GGUF: нативная сборка llama.cpp для Jarvis 0.5

Дата: 2026-12-14. Лицензии: llama.cpp — MIT (ggml-org/llama.cpp), Qwen3 — Apache-2.0.

## Что сделано

- Модель: официальный `Qwen/Qwen3-8B-GGUF`, файл `Qwen3-8B-Q4_K_M.gguf`,
  5 027 783 488 байт, SHA-256 `d98cdcbd03e17ce47681435b5150e34c1417f50b5c0019dd560e4882c5745785`.
- Загрузка: системный DownloadManager (переживает закрытие приложения) в
  `getExternalFilesDir("models")`, затем проверка размера + SHA-256 и установка в
  внутреннюю папку `files/models` с маркером `.verified`
  (`QwenModelStore.verifyAndInstall`, защищена файловой блокировкой).
- Фоновая проверка без открытого приложения: `QwenDownloadReceiver`
  (ACTION_DOWNLOAD_COMPLETE) ставит `QwenVerifyWorker` (WorkManager);
  проверка также запускается при открытии панели моделей и после старта загрузки.
- Инференс: один `libllama-android.so` (arm64-v8a) = llama.cpp b6099 + ggml CPU +
  `app/src/main/cpp/llama_jni.cpp`. Это НЕ LiteRT-LM: тот открывает только
  `.litertlm`/`.tflite`, GGUF — только llama.cpp.
- `QwenLocalModelEngine.generate()` зовёт JNI; если `.so` нет в сборке или файл
  GGUF не проверен, возвращает null и пишет диагностику. Подмены нет.
- Порядок шлюза (`QwenPreferredGateway`): проверенный Qwen → Gemma (пока Qwen не
  установлен) → облако только с согласия владельца.

## Сборка .so

```bash
# нужен host clang (в AndroidHarness уже таргетится в Android bionic)
LLAMA_DIR=/path/to/llama.cpp-b6099 OUT=/path/to/out \
  bash app/src/main/cpp/build-llama-android.sh
cp /path/to/out/libllama-android.so app/src/main/jniLibs/arm64-v8a/
```

Скрипт компилирует все `src/*.cpp` llama.cpp, ggml (CPU, arm) и
`llama_jni.cpp` в одну общую библиотеку: `-target aarch64-linux-android26
-march=armv8.2-a+dotprod`, линкует `libc++_shared.so -llog -ldl -lm`.
`libc++_shared.so` кладётся рядом в `jniLibs/arm64-v8a/` (статика libc++ в
окружении отсутствует). Проверка 2026-12-14: `nm -D` видит три JNI-экспорта,
JVM на устройстве делает `System.loadLibrary("llama-android")` успешно.

## Не проверено на устройстве

Реальная генерация Qwen3-8B на телефоне в этой сессии не запускалась:
нужны установленный APK с `.so` и скачанный файл модели (5,0 ГБ).
Проверять: Панель моделей → Qwen карточка «Установлена», затем задача
саморазвития с локальной моделью; в логе — отсутствие «llama.cpp не смог загрузить».
