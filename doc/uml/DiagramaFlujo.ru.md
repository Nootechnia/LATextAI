# Блок-схемы и диаграммы последовательности — LATextAI

Основные потоки выполнения, реализованные в модулях `:core` и `:app`.

Соглашения:
- **Язык**: русский
- **Формат**: Mermaid (`flowchart TD`, `sequenceDiagram`)

## 1. Поток многостраничной транскрипции и компиляции в PDF

```mermaid
flowchart TD
    START(["Старт: загрузка изображений"]) --> ADD["MainScreen: Drag&Drop или множественный JFileChooser"]
    ADD --> QUEUE["AppViewModel.addImages() естественная сортировка + миниатюры"]
    QUEUE --> ORDER["Пользователь меняет порядок (↑ / ↓ / A-Z) и проверяет превью"]
    ORDER --> TRIGGER["Кнопка Транскрипции или Отправки (доп. инструкции)"]
    TRIGGER --> MODE{"config.mode"}

    MODE -->|LOCAL| BIN["LlamaBinaryManager.ensureBinary() в .local/bin/llama.cpp/"]
    BIN --> MOD["HuggingFaceClient.ensureFile() модель + mmproj в .local/models/"]
    MOD --> SRV["LocalLlamaServer.start() с --mmproj, --image-min-tokens, --repeat-penalty"]
    SRV --> CLIENT["VisionLlmClient обращается к http://127.0.0.1:port/v1"]

    MODE -->|REMOTE| VAL{"config.validateRemote()"}
    VAL -->|Ошибка| ERR["ErrorBanner + AppLogger (.local/logs/latextai.log)"]
    VAL -->|OK| CLIENTR["VisionLlmClient с ApiProvider + effectiveApiKey()"]

    CLIENT --> LOOP["Для каждой страницы n из N"]
    CLIENTR --> LOOP
    LOOP --> IMG{"maxImageBytes > 0?"}
    IMG -->|Да| PREP["ImagePrep.prepare() сжатие и масштабирование JPEG"]
    IMG -->|Нет| RAW["VisionLlmClient.encodeImageAsDataUrl()"]
    PREP --> SSE["POST /v1/chat/completions (поток SSE)"]
    RAW --> SSE
    SSE --> SAN["LatexAssembler.extractBody() + sanitizeForPdfLatex()"]
    SAN --> ASM["LatexAssembler.assemble() с меткой % --- Página N ---"]
    ASM --> NEXT{"Остались страницы?"}
    NEXT -->|Да| LOOP
    NEXT -->|Нет| COMP["LatexCompiler.compile() в .local/work/manuscrito/"]
    COMP --> OK{"PDF создан?"}
    OK -->|Да| PDF["PdfRenderer.renderAllPages() (PDFBox -> ImageBitmap)"]
    PDF --> VIEW["PdfPreviewPane отображает страницы + масштаб"]
    OK -->|Нет| CERR["extractErrors() в панели ошибок + кнопка Исправить с ИИ"]
```

## 2. Последовательность исправления ошибок LaTeX (`repairLatexWithAi`)

```mermaid
sequenceDiagram
    actor U as Пользователь
    participant UI as MainScreen
    participant VM as AppViewModel
    participant ASM as LatexAssembler
    participant TEX as LatexCompiler
    participant LLM as VisionLlmClient
    participant PDF as PdfRenderer

    U->>UI: Нажатие "Исправить с ИИ"
    UI->>VM: repairLatexWithAi()
    VM->>ASM: extractBody(original) + sanitizeForPdfLatex()
    VM->>TEX: compile(sanitizedDoc)
    alt Компилируется после детерминированной санитизации
        TEX-->>VM: LatexCompileResult(success = true)
        VM->>PDF: renderAllPages(pdfFile)
        PDF-->>UI: Обновляет превью PDF
    else Ошибка pdflatex сохраняется
        TEX-->>VM: LatexCompileResult(success = false, errorSummary)
        VM->>LLM: repairLatexStream(original, errorSummary)
        loop Поток SSE
            LLM-->>VM: delta
            VM-->>UI: Обновляет latexCode и прогресс
        end
        VM->>ASM: extractBody(buffer)
        VM->>TEX: compile(fixedDoc)
        TEX-->>VM: Итоговый результат
        opt Успешная компиляция
            VM->>PDF: renderAllPages(pdfFile)
            PDF-->>UI: Обновляет превью PDF
        end
    end
```

## 3. Поток поиска GGUF-моделей на Hugging Face

```mermaid
flowchart TD
    Q["Пользователь вводит запрос + сортировку (downloads / likes / lastModified)"] --> SEARCH["HuggingFaceClient.searchGgufModels()"]
    SEARCH --> LIST["Список HfModelHit (репозиторий, загрузки, лайки, gated)"]
    LIST --> PICK["Пользователь выбирает репозиторий"]
    PICK --> INSP["HuggingFaceClient.inspectVisionRepo()"]
    INSP --> SPLIT["splitVisionFiles(): разделяет .gguf модели и mmproj*.gguf"]
    SPLIT --> CHECK{"Есть ли mmproj?"}
    CHECK -->|Нет| WARN["Предупреждение: для зрения требуется mmproj"]
    CHECK -->|Да| SEL["Пользователь выбирает квантизацию модели и mmproj"]
    SEL --> SAVE["AppConfig.withAddedModel() + ConfigStore.save()"]
    SAVE --> DL["Кнопка загрузки сохраняет оба файла в .local/models/<id>/"]
```
