# План: саморазвитие в Jarvis 0.5

## Утверждённое направление

`SelfDevelopmentHub` становится стартовым экраном. Голос, архив, статус, статистика, аналитика и настройки 0.5 остаются доступны из отдельных разделов. APK для этой разработки собирается локально; in-app GitHub runner — только дополнительный fallback по отдельному согласию владельца.

Существующий `applicationId`/package ID и база пользователя не меняются. Нельзя удалять или переписывать текущие разделы ради нового хаба.

## Текущее основание

- `app/src/main/java/com/example/jarvis/MainActivity.kt`: `JarvisDashboard` + pager (система, чат, аналитика); точки входа архива и панели настроек уже существуют.
- `app/src/main/java/com/example/jarvis/core/JarvisEngine.kt`: текущая обработка задач и маршрутизация инструментов.
- `app/src/main/java/com/example/jarvis/ai/LocalModelEngine.kt`, `GemmaLocalModelEngine.kt`, `LlmClient.kt`: существующий локальный/облачный слой; точная модель не переутверждается.
- `app/src/main/java/com/example/jarvis/updater/SelfUpgradeManager.kt`: валидация/сохранение метаданных патча; нет безопасного применения исходников и полного build pipeline.
- `app/src/main/java/com/example/jarvis/updater/UpdateVerifier.kt`, `ApkInstaller.kt`: базовые APK-verification и системная установка.
- `app/src/main/java/com/example/jarvis/JarvisApplication.kt`: место композиции новых сервисов.
- `app/src/main/java/com/example/jarvis/database/JarvisRepository.kt`, `JarvisDao.kt`, `JarvisEntities.kt`, `JarvisDatabase.kt`: Room-история; миграция потребуется для журналов задач/проверок.
- `app/build.gradle.kts`: проект 0.5, SDK 35 и versionCode 600; релизный signing key отсутствует в текущей локальной среде.

## Границы и безопасность

- Облачная отправка выключена по умолчанию. Перед отправкой задачи/фрагментов кода требовать отдельное согласие; передавать только минимальный контекст, никогда весь архив/проект автоматически.
- Никакой записи патча до показа diff и явного подтверждения владельца.
- Рабочую копию выбирать через SAF; доступ только к выбранному владельцем дереву.
- До изменения файла сохранять backup и исходный hash. При ошибке записи/сборки вернуть исходные файлы или оставить понятный restore action.
- Секреты, signing keys, `local.properties`, `.git`, бинарники и build outputs не принимать в сгенерированный патч.
- Релизный keystore не встраивать и не коммитить. Без совпадающей подписи и возрастающего versionCode кнопка установки выключена.
- Ни один неуспешный тест/сборка/проверка не может дать статус «готово».
- Локальная сборка APK здесь выполняется AndroidHarness; это не доказывает наличие JDK/Gradle/SDK внутри APK. Встроенный phone build начинается с feasibility spike.

## Порядок реализации

### Этап 0 — baseline и локальный build spike

1. Зафиксировать `git status`, HEAD, package/version/SDK, тесты, APK SHA-256 и подпись до изменений.
2. Проверить, может ли обычный Android app-процесс безопасно запустить требуемые ARM64 JDK/Gradle/aapt2 из закрытого app storage; проверить SDK API 35/36, память, storage, timeout/kill recovery. Не считать host-toolchain AndroidHarness доказательством.
3. Если spike блокируется Android execution model или объёмом toolchain, оставить in-app LocalBuildRunner в статусе unavailable с диагностикой; не заявлять цель достигнутой и использовать только опциональный GitHub fallback после согласия.

Проверки: существующие unit/news-core tests, lint, compile screenshot tests, `assembleDebug`, `apksigner verify`, baseline package/version/SHA.

### Этап 1 — SelfDevelopmentHub и навигация

Изменить `MainActivity.kt`:
- начальный pager page заменить на `SelfDevelopmentHub`;
- сохранить текущие `StatusPage`, чат `MainPage`, `AnalyticsPage`, архив/настройки;
- добавить переходы в отдельные разделы, не менять callback-логику старых функций;
- показывать пустое состояние, текущую задачу, stage progress и историю.

Тесты: UI/state tests для начального раздела и перехода к каждому сохранённому разделу; screenshot/compile test для главного экрана; существующий UI smoke/static compile.

### Этап 2 — единый task coordinator и история

Добавить `SelfDevelopmentCoordinator` с явным состоянием: `IDLE → ANALYZE → PLAN → DRAFT → REVIEW → APPLY → TEST → BUILD → VERIFY → READY`, ошибкой/отменой и persisted task ID.
- подключить `JarvisEngine` и имеющиеся локальный/облачный providers;
- простой запрос отправлять локальной модели первым;
- сложный запрос эскалировать только после согласия на облако;
- сохранять задачи, план, маршрут модели, события, diff и результаты.

Изменить Room entities/DAO/database version и добавить migration (без destructive fallback), Repository методы. Новые unit tests: state transition, cancel/error, cloud-consent gate, восстановление незаконченной задачи. Тест migration на базе предыдущей версии.

### Этап 3 — рабочая копия и проверяемый patch

Добавить `ProjectWorkspace` SAF service: выбрать дерево, persistable URI, перечислить/прочитать разрешённые source/build files; ограничить symlink/path traversal и секретные файлы.
Добавить чистые тестируемые компоненты `ProjectPathPolicy`, `PatchValidator`, `PatchTransaction`:
- не более 30 файлов и 20 000 символов на файл (пределы `SelfUpgradeManager`);
- относительные пути только внутри выбранного корня;
- denylist секретов/подписей/бинарных файлов;
- исходный hash для предотвращения stale patch;
- preview diff обязателен;
- backup перед заменой; transaction rollback при частичном отказе; никакой авто-delete.

Сначала написать unit tests (TDD red/green) для traversal, denylist, stale hash, backup/rollback, invalid UTF-8/size, неполной записи. Затем SAF integration tests/ручной сценарий с выбранным test project tree.

### Этап 4 — исследование, план, независимый review

Добавить source/documentation evidence к плану задачи: URL/название, лицензия, версия и совместимость. Не отправлять весь проект в сеть. Вторая проверка должна использовать отдельный валидатор/тестовый прогон, не повторять тот же LLM ответ. Отсутствие источников/независимого review показывать как `не проверено`.

Тесты: облако выключено/нет согласия — ноль сетевых вызовов; consent — только заданные whitelisted snippets; запрет секретов в telemetry/history.

### Этап 5 — локальная/облачная сборка

Ввести `BuildRunner` interface, `OnDeviceBuildRunner`, `GitHubBuildRunner` (GitHub только явно включённый fallback). Оба возвращают общий `BuildEvidence`: runner, command/job, exit/conclusion, test counts, output path, version, SHA-256, signer fingerprint. READY разрешать только при success всех обязательных проверок.

`OnDeviceBuildRunner` строить только на результатах этапа 0. Ограничить разрешённые Gradle tasks, cwd выбранным project root, timeout, output quota; не запускать shell-команды, предложенные моделью. В случае toolchain отсутствует сообщать, какие SDK/JDK components отсутствуют; не подменять Android build текстовым template.

Тесты: fake runner (успех, timeout, non-zero, missing APK), разрешённые/запрещённые Gradle tasks, запуск вне workspace запрещён, output artifact/hash.

### Этап 6 — APK verification и установка

Расширить существующий `UpdateVerifier`/`ApkInstaller` через малые изменения:
- APK package ID совпадает с установленным Jarvis 0.5;
- versionCode строго выше current;
- целостность SHA-256, certificate fingerprint равен owner-approved release certificate;
- проверка APK signature средствами доступного Android SDK/PackageManager;
- установка только PackageInstaller/Android system UI после отдельной кнопки;
- persist install status, update history, migration/backup reference.

Тесты verifier: пустой/повреждённый APK, неверный package, downgrade/equal version, signer mismatch, hash mismatch блокируют install. Проверить System PackageInstaller consent на Android 16 устройстве. Без owner release key или device access оставить соответствующие критерии заблокированными, не выдавать зелёный статус.

### Этап 7 — полный цикл и контрольная сборка

Сценарий на тестовом изменении без риска для production data: задача → локальный анализ/согласованный cloud → diff → backup/apply → тесты → локальная сборка без GitHub Actions → APK verifier → user-confirmed system install → запуск новой версии → проверка функции и сохранности Room/data.

Выполнить `:app:clean :app:assembleDebug :app:compileDebugScreenshotTestKotlin :app:testDebugUnitTest :news-core:test :app:lintDebug`, APK `apksigner verify -v`, manifest version/package, SHA-256. Скопировать APK только после фактического результата; обновить checkpoint и docs.

## Критерий остановки/релиза

Сборку без GitHub считать подтверждённой только после запуска локального runner внутри установленного приложения на целевом Android; сборка в AndroidHarness shell не считается. Установку поверх текущей 0.5 считать подтверждённой только при совпадении реального release certificate, успешном system install и старте приложения. Любые unresolved keystore/toolchain/device ограничения явно перечислить.
