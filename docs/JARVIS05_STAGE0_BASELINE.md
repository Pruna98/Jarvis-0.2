# Jarvis 0.5 — Stage 0 baseline (read-only)

Зафиксировано перед началом реализации саморазвития. Значения получены командами в AndroidHarness 2026-12-13.

## Репозиторий

| Поле | Значение |
|---|---|
| Путь | `/storage/emulated/0/AndroidHarness/Jarvis-0.2` |
| Ветка | `feature/jarvis05-self-development` |
| HEAD | `a7dfe400b495f47ef88c704070f23af8d491e753` |
| Незакоммиченное | `docs/JARVIS05_SELF_DEVELOPMENT_DESIGN.md`, `docs/superpowers/` |

## Идентичность сборки

| Поле | Значение |
|---|---|
| namespace / applicationId | `com.example.jarvis` |
| versionCode / versionName | `600` / `0.5 (сборка 600)` |
| compileSdk / minSdk / targetSdk | `35` / `26` / `35` |
| platformBuildVersion | API 35 (Android 15) |

## APK debug

| Поле | Значение |
|---|---|
| Путь | `app/build/outputs/apk/debug/app-debug.apk` |
| Размер | 64 369 006 байт |
| SHA-256 | `080cc4bc30f1290476a1bc929744949c1d48048eef02b4d8ec6625ed6ebf0398` |
| Подпись | `CN=Android Debug` (debug keystore) |
| Certificate SHA-256 | `8177735c9554a3cbbaed797c29bd7b63fbf0afba2c488b343ccb55800207b5f4` |

## Проверки

Команда:

```
ANDROID_HOME=$HOME/android-sdk JAVA_TOOL_OPTIONS="-Duser.home=$HOME -Djava.io.tmpdir=$HARNESS_SCRATCH" \
$HARNESS_SCRATCH/gradle-8.13/bin/gradle :app:assembleDebug :app:testDebugUnitTest :news-core:test \
  -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" --no-daemon -Dorg.gradle.workers.max=2
```

Результат: `BUILD SUCCESSFUL in 30s`, 51 задач (все up-to-date, исходники не менялись).

Юнит-тесты: 10 наборов, все `failures="0" errors="0"`:

- `app`: 8, 6, 4, 4, 3, 7
- `news-core`: 10, 2, 4, 3

## Ограничения Stage 0

- Release keystore отсутствует: подпись только debug. Установка поверх release-сборки 0.5 невозможна.
- Shizuku недоступен: `pm install`, `monkey`, запуск приложения из shell не выполняются.
- Локальная сборка внутри установленного приложения не доказана; Stage 5 требует отдельного спайка.
- compileSdk/targetSdk 35; проверка на API 36 требует отдельной подготовки SDK.

## Рабочая команда Gradle

Gradle запускается только с явными `-Duser.home` и `-Djava.io.tmpdir`. Без них падает
`Could not initialize native services / libnative-platform.so`. Причина — несовпадение
`user.home` процесса и фактического каталога `~/.gradle/native`.
