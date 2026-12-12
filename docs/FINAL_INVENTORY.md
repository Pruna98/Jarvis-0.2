# Джарвис 0.5 — финальная инвентаризация (2026-12-12)

Рабочая копия: `Jarvis-0.2/`, ветка `main`, HEAD `c86694e`.
BASELINE: `/storage/emulated/0/AndroidHarness/BASELINE/` (снимок HEAD `c86694e`,
APK SHA-256 `a1bba2c2…e1ce`, копия в `BASELINE/apk/`, архив `BASELINE.tar`).
BASELINE не изменяется. Все изменения — только в рабочей копии.

Статусы: Реализовано / Частично / Не реализовано / Не проверено / Требует уточнения.
Наличие класса не считается доказательством работы.

## A. Визуальный интерфейс

Эталоны: файлы в `.harness/attachments/` (5 png от 2026-12-10, 4 jpg от 2026-12-11 —
скриншоты устройства, не отдельные утверждённые макеты). Текстового описания эталонов
в проекте нет («эталон» в md/kt/xml не найден). Пиксельное сравнение не выполнялось:
нет инструмента скриншотов устройства (см. T-D05). Ниже — несоответствия требованиям
AGENTS.md по коду.

| # | Экран/элемент | Несоответствие | Доказательство |
|---|---|---|---|
| V1 | MainPage: плоская подача | Частично решено: список сообщений получил `graphicsLayer` rotationX=-1.4, cameraDistance=36 (как ввод и панели); полная проверка по эталону требует screenshot | `MainActivity.kt:711`; ввод `MainActivity.kt:793` |
| V2 | Горизонты расходились (.68/.79/.83) | **Решено (T-V02)**: теперь общий `RoomHorizonFraction = .68f` в `JarvisRoomBackdrop.kt:15`, применён в `ArchivePassage.kt:64` и `ArchiveBrowserDialog.kt:193`. Остальные геометрии расходятся (см. V3). | `JarvisRoomBackdrop.kt:15,22`; `ArchivePassage.kt:64`; `ArchiveBrowserDialog.kt:193` |
| V3 | ArchivePassage: сфера расширяется и панорамится вправо, а не «пролетает вперёд сквозь центральную сферу» | Требование перехода в архив | `ArchivePassage.kt:40`, Animatable progress |
| V4 | Панель ArchiveSettingsPanel: кнопка «Выполнить архивацию сейчас» (compactArchive) | Требование: запуск только голосом/через чат | Реализовано открытие архива только по чату (`MainActivity.isArchiveCommand`, `MainActivity.kt:518`) и голосу (`JarvisVoiceService.ACTION_OPEN_ARCHIVE`); нет кнопки запуска архива; compactArchive — операция сжатия, не запуск. | `MainActivity.kt:518`; `MainActivity.kt:129` |
| V5 | ArchiveSettingsPanel: нет UI шифрования/ключей архива | Шифрование архива — в требованиях | **Решено (T-V05)**: блок «ШИФРОВАНИЕ АРХИВА», статус ключа через координатор, значения не показываются | `ArchiveSettingsPanel.kt:62`; `CoordinatorAuthority.kt:43` (archiveKeyStatus) |
| V6 | Нет превью для ArchivePassage, ArchiveBrowserDialog, ArchiveSettingsPanel, JarvisRoomBackdrop | Частично: превью JarvisRoomBackdrop добавлено (5-е); ArchivePassage/ArchiveBrowserDialog/ArchiveSettingsPanel отсутствуют | `app/src/screenshotTest/.../JarvisVisualPreviews.kt` — 5 превью после добавления |
| V7 | Шаг screenshot-тестов в CI не блокирует сборку (`continue-on-error: true`) | Нарушает правило «скриншотная проверка не должна быть необязательной» | `.github/workflows/android.yml:64,69` |
| V8 | Единой 3D-модели нет: весь объём — ручная отрисовка 2D Canvas | AGENTS.md §9: модель не подтверждена | JarvisRoomBackdrop.kt, ArchivePassage.kt |

Реализовано: 6 экранов/панелей, `JarvisRoomBackdrop` на MainPage/StatusPage/AnalyticsPage,
пролёт ArchivePassage с рецессивной панелью справа (x .915w), вкладки ☼ДЕНЬ/☾НОЧЬ, ▦♙☆.

## B. Техническая реализация (по разделам AGENTS.md)

| § | Требование | Статус | Доказательство |
|---|---|---|---|
| 1 | Local Coordinator: выбор модели, маршрутизация, контроль | Частично | `core/CoordinatorAuthority.kt`, `core/TaskOrchestrator.kt`, `core/JarvisEngine.kt:34` — есть; авто-выбор/ресурсы не проверены на устройстве |
| 2 | Gemma E2B/E4B через LiteRT-LM, отдельная загрузка | Частично | `ai/GemmaModelStore.kt` (URL huggingface litert-community gemma-4-E2B/E4B), `ai/GemmaLocalModelEngine.kt`, `liblitertlm_jni.so` в APK; загрузка/запуск на устройстве не проверены |
| 2 | Облако GPT/Gemini/Groq, без OpenRouter | Реализовано (код) | `ai/LlmClient.kt` — api.openai.com, api.groq.com, generativelanguage.googleapis.com; OpenRouter в grep отсутствует |
| 2 | Qwen3 8B | Требует уточнения | В коде не подключён; решение владельца не принято |
| 3 | Постоянное прослушивание, wake-word «Джарвис», sticky restart | Частично | `voice/JarvisVoiceService.kt:106` START_STICKY, `:146` createOnDeviceSpeechRecognizer, `:241` handleVoiceMessage; `core/WakeWordParserTest.kt`; распознавание владельца не найдено |
| 3 | Голос в облако не уходит | Реализовано | `core/JarvisEngine.kt:51` handleVoiceMessage → allowCloudModels=false |
| 4 | Архив: Room, день/ночь, GZIP-сегменты, шифрование Keystore AES/GCM | Частично | `database/*`, `core/CoordinatorAuthority.kt:97–141`, `archive/JarvisDayNightStore.kt`; непрерывная запись и транскрипция не подтверждены |
| 4 | Срок хранения архива | Требует уточнения | `database/ArchiveSettingsStore.kt` — периоды есть, точный срок владельцем не утверждён |
| 5 | Управление Android через AccessibilityService | Частично | `accessibility/JarvisAccessibilityService.kt`, `apps/AppAccessRepository.kt`, `core/JarvisAction.kt`; список разрешённых действий не проверен на Android 16 |
| 6 | SelfUpgrade: prompt-skills в Room, patch-цикл | Частично (T-S01 проверен): создать в Room с валидацией структуры (`SelfUpgradeManager.createSkill`, `JarvisEngine.kt` CreateSkill), новый навык отключён по умолчанию, включённые навыки попадают в контекст ИИ (`JarvisEngine.generateAiResponse`, `getEnabledSkills`); путь включения — `repository.setSkillEnabled`, команды включения в JarvisAction нет | `SkillEntity` (`JarvisEntities.kt:16`); `SelfUpgradeManager.kt:28-51`; `JarvisEngine.kt:122-127`; `JarvisRepository.kt:282-286` |
| 7 | Трёхэтапная проверка кода | Частично | Документирована в BUILD_CHECKPOINT.md; автоматизация отсутствует |
| 8 | News Intelligence: отдельная подсистема | Частично | `news-core/` — 9 файлов, 37 тестов; **приложение не зависит от news-core** (grep пуст), нет Room DB новостей, Worker, AlarmManager, NewsReportActivity; WorkManager в проекте отсутствует |
| 9 | 3D-интерфейс | Частично | См. раздел A |
| 10 | Аудит безопасности сети | Частично | BUILD_CHECKPOINT.md: секретов 0, ключи в Keystore (`ai/ModelSettingsStore.kt`), только HTTPS; независимый аудит не завершён |
| 11 | Сборка GitHub Actions, обновление APK | Реализовано (CI) | `.github/workflows/android.yml`; Run 619 success на `1ba2f4a` |
| 12 | Инвентаризация моделей/ключей | Частично | Настоящий документ; фактический запуск моделей не проверен |
| 13 | Восстановление контекста/задач | Частично | `Room`-сущности, `NightArchiveAnalyzer` (контрольные суммы, `:15`); полного механизма восстановления нет |
| 14 | Устройство OnePlus Nord 6, Android 16 | Не проверено | Установка/запуск не выполнялись: Shizuku нет (BUILD_CHECKPOINT.md:51–55). compile/targetSdk 35 |

TODO/FIXME/NotImplemented в исходниках: не найдены. Пустые тела — только catch-блоки
и RecognitionListener-колбэки (`JarvisVoiceService.kt:149–165`).

Манифест: RECORD_AUDIO, FOREGROUND_SERVICE_MICROPHONE, RECEIVE_BOOT_COMPLETED,
READ_CALL_LOG, POST_NOTIFICATIONS и др.; экспортированы MainActivity и AccessibilityService.

## C. Что блокирует «финальную» приёмку

1. Нет проверки на устройстве (Android 16): установка, микрофон, сервисы, Accessibility.
2. Скриншотная проверка отключена в CI (V7) и неполна (V6).
3. News Intelligence не подключена к приложению (нет DB/Worker/UI).
4. Решения владельца: Qwen3, срок хранения архива, финальный набор облачных моделей.
5. Эталоны интерфейса утверждены владельцем 2026-12-12 (`docs/REFERENCE_ETALONS.md`). Pixel-сравнение заблокировано T-D05 (screenshot-рендер).
