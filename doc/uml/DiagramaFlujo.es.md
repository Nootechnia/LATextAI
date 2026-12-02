# Diagramas de Flujo y Secuencia — LATextAI

Flujos de ejecución principales implementados en `:core` y `:app`.

Convenciones:
- **Idioma**: español
- **Formato**: Mermaid (`flowchart TD`, `sequenceDiagram`)

## 1. Flujo de transcripción multipágina y compilación a PDF

```mermaid
flowchart TD
    START(["Inicio: carga de imágenes"]) --> ADD["MainScreen: Drag&Drop o JFileChooser múltiple"]
    ADD --> QUEUE["AppViewModel.addImages() orden natural + miniaturas"]
    QUEUE --> ORDER["Usuario reordena (↑ / ↓ / A-Z) y verifica vista previa"]
    ORDER --> TRIGGER["Botón Transcribir o Send (indicaciones extra)"]
    TRIGGER --> MODE{"config.mode"}

    MODE -->|LOCAL| BIN["LlamaBinaryManager.ensureBinary() en .local/bin/llama.cpp/"]
    BIN --> MOD["HuggingFaceClient.ensureFile() modelo + mmproj en .local/models/"]
    MOD --> SRV["LocalLlamaServer.start() con --mmproj, --image-min-tokens, --repeat-penalty"]
    SRV --> CLIENT["VisionLlmClient apunta a http://127.0.0.1:port/v1"]

    MODE -->|REMOTE| VAL{"config.validateRemote()"}
    VAL -->|Error| ERR["ErrorBanner + AppLogger (.local/logs/latextai.log)"]
    VAL -->|OK| CLIENTR["VisionLlmClient con ApiProvider + effectiveApiKey()"]

    CLIENT --> LOOP["Para cada página n de N"]
    CLIENTR --> LOOP
    LOOP --> IMG{"maxImageBytes > 0?"}
    IMG -->|Sí| PREP["ImagePrep.prepare() reescala/recomprime JPEG"]
    IMG -->|No| RAW["VisionLlmClient.encodeImageAsDataUrl()"]
    PREP --> SSE["POST /v1/chat/completions (stream SSE)"]
    RAW --> SSE
    SSE --> SAN["LatexAssembler.extractBody() + sanitizeForPdfLatex()"]
    SAN --> ASM["LatexAssembler.assemble() con % --- Página N ---"]
    ASM --> NEXT{"¿Quedan páginas?"}
    NEXT -->|Sí| LOOP
    NEXT -->|No| COMP["LatexCompiler.compile() en .local/work/manuscrito/"]
    COMP --> OK{"¿PDF generado?"}
    OK -->|Sí| PDF["PdfRenderer.renderAllPages() (PDFBox -> ImageBitmap)"]
    PDF --> VIEW["PdfPreviewPane muestra páginas + zoom"]
    OK -->|No| CERR["extractErrors() en panel rojo + botón Reparar con IA"]
```

## 2. Secuencia de reparación de errores LaTeX (`repairLatexWithAi`)

```mermaid
sequenceDiagram
    actor U as Usuario
    participant UI as MainScreen
    participant VM as AppViewModel
    participant ASM as LatexAssembler
    participant TEX as LatexCompiler
    participant LLM as VisionLlmClient
    participant PDF as PdfRenderer

    U->>UI: Clic en "Reparar con IA"
    UI->>VM: repairLatexWithAi()
    VM->>ASM: extractBody(original) + sanitizeForPdfLatex()
    VM->>TEX: compile(sanitizedDoc)
    alt Compila tras sanitización determinista
        TEX-->>VM: LatexCompileResult(success = true)
        VM->>PDF: renderAllPages(pdfFile)
        PDF-->>UI: Actualiza vista PDF
    else Persiste error en pdflatex
        TEX-->>VM: LatexCompileResult(success = false, errorSummary)
        VM->>LLM: repairLatexStream(original, errorSummary)
        loop Streaming SSE
            LLM-->>VM: delta
            VM-->>UI: Actualiza latexCode y progreso
        end
        VM->>ASM: extractBody(buffer)
        VM->>TEX: compile(fixedDoc)
        TEX-->>VM: Resultado final
        opt Compilación exitosa
            VM->>PDF: renderAllPages(pdfFile)
            PDF-->>UI: Actualiza vista PDF
        end
    end
```

## 3. Flujo del buscador de modelos GGUF en Hugging Face

```mermaid
flowchart TD
    Q["Usuario escribe query + orden (downloads / likes / lastModified)"] --> SEARCH["HuggingFaceClient.searchGgufModels()"]
    SEARCH --> LIST["Lista de HfModelHit (repo, descargas, likes, gated)"]
    LIST --> PICK["Usuario selecciona un repositorio"]
    PICK --> INSP["HuggingFaceClient.inspectVisionRepo()"]
    INSP --> SPLIT["splitVisionFiles(): separa modelo .gguf y mmproj*.gguf"]
    SPLIT --> CHECK{"¿Contiene mmproj?"}
    CHECK -->|No| WARN["Muestra aviso: se requiere mmproj para visión"]
    CHECK -->|Sí| SEL["Usuario elige cuantización del modelo y mmproj"]
    SEL --> SAVE["AppConfig.withAddedModel() + ConfigStore.save()"]
    SAVE --> DL["Botón Descargar guarda ambos archivos en .local/models/<id>/"]
```
