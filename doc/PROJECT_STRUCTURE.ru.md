# Структура проекта — LATextAI

## 1. Общее описание

`LATextAI` — настольное приложение на **Kotlin (JVM 21)** с использованием **Compose Multiplatform Desktop** для преобразования изображений рукописных страниц (одной или нескольких) в редактируемый код **LaTeX** и компиляции предпросмотра в **PDF**.

Репозиторий организован как многомодульный проект Gradle с двумя модулями:

- **`:core`**: библиотека без зависимостей от UI, содержащая конфигурацию, изоляцию путей в `.local/`, загрузку бинарных сборок `llama-server` и моделей GGUF/`mmproj` с Hugging Face, мультимодальный HTTP-клиент OpenAI-совместимого API, санитизацию/сборку и компиляцию LaTeX, рендеринг PDF через Apache PDFBox и логирование.
- **`:app`**: настольное приложение Compose Desktop (Material 3) с трёхпанельным интерфейсом (Рукопись, Код LaTeX, Итоговый PDF), окном настроек/поиска моделей и управлением состоянием в `AppViewModel`.

## 2. Дерево файлов

```text
LATextAI/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── gradlew / gradlew.bat
├── .gitignore
├── .gitmessage
├── .github/
│   └── pull_request_template.md
├── core/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/kotlin/latextai/
│       │   ├── config/AppConfig.kt
│       │   ├── latex/LatexAssembler.kt
│       │   ├── latex/LatexCompiler.kt
│       │   ├── llm/ImagePrep.kt
│       │   ├── llm/VisionLlmClient.kt
│       │   ├── local/HuggingFaceClient.kt
│       │   ├── local/LlamaBinaryManager.kt
│       │   ├── local/LocalLlamaServer.kt
│       │   ├── log/AppLogger.kt
│       │   └── pdf/PdfRenderer.kt
│       └── test/kotlin/latextai/
│           └── CoreSuiteTest.kt
└── app/
    ├── build.gradle.kts
    └── src/main/kotlin/latextai/ui/
        ├── AppViewModel.kt
        ├── Main.kt
        ├── MainScreen.kt
        └── SettingsDialog.kt
```

## 3. Ответственность пакетов

| Пакет | Файл(ы) | Назначение |
|---|---|---|
| `latextai.config` | `AppConfig.kt` | Пути внутри `.local/` (`LocalPaths`), провайдеры API (`ApiProvider`), подстановка `{env:}`/`{file:}` (`ConfigRefs`), каталог VLM-моделей и сохранение JSON (`ConfigStore`). |
| `latextai.local` | `LlamaBinaryManager.kt`, `HuggingFaceClient.kt`, `LocalLlamaServer.kt` | Загрузка `llama-server` из релизов `ggml-org/llama.cpp`, поиск/просмотр/докачка GGUF с Hugging Face и жизненный цикл локального мультимодального сервера (`--mmproj`). |
| `latextai.llm` | `ImagePrep.kt`, `VisionLlmClient.kt` | Масштабирование и сжатие JPEG под ограничения провайдеров, SSE-потоки к `/v1/chat/completions` (транскрипция и исправление LaTeX) и запрос `/models`. |
| `latextai.latex` | `LatexAssembler.kt`, `LatexCompiler.kt` | Санитизация Unicode и математического режима, многостраничная сборка (`% --- Página N ---`), изолированный запуск `pdflatex`/`xelatex` в `.local/work/` и извлечение ошибок из `.log`. |
| `latextai.pdf` | `PdfRenderer.kt` | Рендеринг страниц PDF в PNG-байты в памяти с помощью Apache PDFBox `3.0.3`. |
| `latextai.log` | `AppLogger.kt` | Потокобезопасная запись в `.local/logs/latextai.log` с ротацией (`latextai.log.1`) и цепочкой причин исключений. |
| `latextai.ui` | `Main.kt`, `AppViewModel.kt`, `MainScreen.kt`, `SettingsDialog.kt` | Окно приложения, очередь страниц, drag-and-drop, выбор файлов `JFileChooser`, редактор LaTeX, просмотр PDF с масштабированием, копируемая панель ошибок и настройки моделей/провайдеров. |

## 4. Каталог `.local/` (игнорируется Git)

`app/build.gradle.kts` передаёт `-Dapp.localDir=<корень>/.local` в `JavaExec`; `LocalPaths.resolveDefault()` также находит `.local/` подъёмом к корню репозитория.

- `.local/bin/llama.cpp/`: распакованные бинарники `llama-server` и `installed.json`.
- `.local/models/<presetId>/`: файлы `.gguf` и визуальные проекторы `mmproj*.gguf`.
- `.local/config/app-config.json`: сохранённые настройки и ключи провайдеров.
- `.local/logs/`: `latextai.log` и `llama-server.log`.
- `.local/work/`: временные файлы компиляции `.tex`, `.pdf`, `.aux`, `.log`.
