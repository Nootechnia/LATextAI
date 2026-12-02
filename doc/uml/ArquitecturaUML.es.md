# Arquitectura UML — LATextAI

Documentación de arquitectura por capas y componentes de `LATextAI`.

Convenciones:
- **Idioma**: español
- **Formato**: Mermaid

## 1. Diagrama de capas y módulos

```mermaid
graph TD
    subgraph APP["Módulo :app (Compose Desktop / Material 3)"]
        direction TB
        MAIN["Main.kt (Window + Tema)"]
        SCREEN["MainScreen (3 paneles + Drag&Drop)"]
        SETTINGS["SettingsDialog (Local / Remoto / Buscador HF)"]
        VM["AppViewModel (Estado + Corrutinas)"]
        MAIN --> SCREEN
        SCREEN --> SETTINGS
        SCREEN --> VM
        SETTINGS --> VM
    end

    subgraph CORE["Módulo :core (Lógica de negocio sin UI)"]
        direction TB
        CFG["latextai.config (LocalPaths, AppConfig, ConfigStore, ApiProvider)"]
        LOC["latextai.local (LlamaBinaryManager, HuggingFaceClient, LocalLlamaServer)"]
        LLM["latextai.llm (VisionLlmClient, ImagePrep)"]
        TEX["latextai.latex (LatexAssembler, LatexCompiler)"]
        PDF["latextai.pdf (PdfRenderer)"]
        LOG["latextai.log (AppLogger)"]
    end

    subgraph RUNTIME["Entorno externo y almacenamiento .local/"]
        direction TB
        DOTLOCAL[".local/ (bin, models, config, logs, work)"]
        GH["GitHub Releases (ggml-org/llama.cpp)"]
        HF["Hugging Face Hub API"]
        API["Endpoints OpenAI Vision (llama-server / Ollama / NVIDIA / Gemini / OpenAI)"]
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

## 2. Dependencias entre paquetes de `:core`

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

## 3. Aislamiento del almacenamiento `.local/`

```mermaid
graph TD
    LP["LocalPaths.resolveDefault()"] --> BIN[".local/bin/llama.cpp/"]
    LP --> MOD[".local/models/<presetId>/"]
    LP --> CFG[".local/config/app-config.json"]
    LP --> LOG[".local/logs/"]
    LP --> WRK[".local/work/manuscrito/"]

    BIN --> B1["installed.json"]
    BIN --> B2["llama-server (.so / .dll)"]
    MOD --> M1["modelo.gguf"]
    MOD --> M2["mmproj.gguf"]
    LOG --> L1["latextai.log"]
    LOG --> L2["llama-server.log"]
    WRK --> W1["manuscrito.tex / .pdf / .log"]
```
