# Архитектура UML — LATextAI

Документация по слоистой и компонентной архитектуре `LATextAI`.

Соглашения:
- **Язык**: русский
- **Формат**: Mermaid

## 1. Диаграмма слоёв и модулей

```mermaid
graph TD
    subgraph APP["Модуль :app (Compose Desktop / Material 3)"]
        direction TB
        MAIN["Main.kt (Окно + Тема)"]
        SCREEN["MainScreen (3 панели + Drag&Drop)"]
        SETTINGS["SettingsDialog (Локально / API / Поиск HF)"]
        VM["AppViewModel (Состояние + Корутины)"]
        MAIN --> SCREEN
        SCREEN --> SETTINGS
        SCREEN --> VM
        SETTINGS --> VM
    end

    subgraph CORE["Модуль :core (Ядро без UI)"]
        direction TB
        CFG["latextai.config (LocalPaths, AppConfig, ConfigStore, ApiProvider)"]
        LOC["latextai.local (LlamaBinaryManager, HuggingFaceClient, LocalLlamaServer)"]
        LLM["latextai.llm (VisionLlmClient, ImagePrep)"]
        TEX["latextai.latex (LatexAssembler, LatexCompiler)"]
        PDF["latextai.pdf (PdfRenderer)"]
        LOG["latextai.log (AppLogger)"]
    end

    subgraph RUNTIME["Внешние сервисы и каталог .local/"]
        direction TB
        DOTLOCAL[".local/ (bin, models, config, logs, work)"]
        GH["GitHub Releases (ggml-org/llama.cpp)"]
        HF["Hugging Face Hub API"]
        API["OpenAI Vision API (llama-server / Ollama / NVIDIA / Gemini / OpenAI)"]
        TEXBIN["TeX Live / MiKTeX (pdflatex / xelatex)"]
    end

    VM --> CFG
    VM --> LOC
    VM --> LLM
    VM --> TEX
    VM --> PDF
    VM --> LOG

    CFG --> DOTLOCAL
    LOC --> DOTLOCAL
    LOC --> GH
    LOC --> HF
    LLM --> API
    TEX --> DOTLOCAL
    TEX --> TEXBIN
    PDF --> DOTLOCAL
    LOG --> DOTLOCAL
```

## 2. Зависимости между пакетами

```mermaid
graph LR
    config["latextai.config"]
    local["latextai.local"]
    llm["latextai.llm"]
    latex["latextai.latex"]
    pdf["latextai.pdf"]
    log["latextai.log"]

    latex --> llm
    ui["latextai.ui (:app)"] --> config
    ui --> local
    ui --> llm
    ui --> latex
    ui --> pdf
    ui --> log
```

## 3. Изоляция хранилища `.local/`

```mermaid
graph TD
    LP["LocalPaths.resolveDefault()"] --> BIN[".local/bin/llama.cpp/"]
    LP --> MOD[".local/models/<presetId>/"]
    LP --> CFG[".local/config/app-config.json"]
    LP --> LOG[".local/logs/"]
    LP --> WRK[".local/work/manuscrito/"]

    BIN --> B1["installed.json"]
    BIN --> B2["llama-server (.so / .dll)"]
    MOD --> M1["model.gguf"]
    MOD --> M2["mmproj.gguf"]
    LOG --> L1["latextai.log"]
    LOG --> L2["llama-server.log"]
    WRK --> W1["manuscrito.tex / .pdf / .log"]
```
