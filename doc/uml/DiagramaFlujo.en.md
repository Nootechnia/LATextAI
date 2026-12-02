# Flowcharts and Sequence Diagrams — LATextAI

Primary execution flows implemented across `:core` and `:app`.

Conventions:
- **Language**: English
- **Format**: Mermaid (`flowchart TD`, `sequenceDiagram`)

## 1. Multi-Page Transcription and PDF Compilation Flow

```mermaid
flowchart TD
    START(["Start: image upload"]) --> ADD["MainScreen: Drag&Drop or multi-select JFileChooser"]
    ADD --> QUEUE["AppViewModel.addImages() natural sort + thumbnails"]
    QUEUE --> ORDER["User reorders (↑ / ↓ / A-Z) and verifies preview"]
    ORDER --> TRIGGER["Transcribe or Send button (extra instructions)"]
    TRIGGER --> MODE{"config.mode"}

    MODE -->|LOCAL| BIN["LlamaBinaryManager.ensureBinary() in .local/bin/llama.cpp/"]
    BIN --> MOD["HuggingFaceClient.ensureFile() model + mmproj in .local/models/"]
    MOD --> SRV["LocalLlamaServer.start() with --mmproj, --image-min-tokens, --repeat-penalty"]
    SRV --> CLIENT["VisionLlmClient targets http://127.0.0.1:port/v1"]

    MODE -->|REMOTE| VAL{"config.validateRemote()"}
    VAL -->|Error| ERR["ErrorBanner + AppLogger (.local/logs/latextai.log)"]
    VAL -->|OK| CLIENTR["VisionLlmClient with ApiProvider + effectiveApiKey()"]

    CLIENT --> LOOP["For each page n of N"]
    CLIENTR --> LOOP
    LOOP --> IMG{"maxImageBytes > 0?"}
    IMG -->|Yes| PREP["ImagePrep.prepare() resize/recompress JPEG"]
    IMG -->|No| RAW["VisionLlmClient.encodeImageAsDataUrl()"]
    PREP --> SSE["POST /v1/chat/completions (SSE stream)"]
    RAW --> SSE
    SSE --> SAN["LatexAssembler.extractBody() + sanitizeForPdfLatex()"]
    SAN --> ASM["LatexAssembler.assemble() with % --- Página N ---"]
    ASM --> NEXT{"More pages?"}
    NEXT -->|Yes| LOOP
    NEXT -->|No| COMP["LatexCompiler.compile() in .local/work/manuscrito/"]
    COMP --> OK{"PDF produced?"}
    OK -->|Yes| PDF["PdfRenderer.renderAllPages() (PDFBox -> ImageBitmap)"]
    PDF --> VIEW["PdfPreviewPane renders pages + zoom"]
    OK -->|No| CERR["extractErrors() in error panel + Repair with AI button"]
```

## 2. LaTeX Error Repair Sequence (`repairLatexWithAi`)

```mermaid
sequenceDiagram
    actor U as User
    participant UI as MainScreen
    participant VM as AppViewModel
    participant ASM as LatexAssembler
    participant TEX as LatexCompiler
    participant LLM as VisionLlmClient
    participant PDF as PdfRenderer

    U->>UI: Click "Repair with AI"
    UI->>VM: repairLatexWithAi()
    VM->>ASM: extractBody(original) + sanitizeForPdfLatex()
    VM->>TEX: compile(sanitizedDoc)
    alt Compiles after deterministic sanitization
        TEX-->>VM: LatexCompileResult(success = true)
        VM->>PDF: renderAllPages(pdfFile)
        PDF-->>UI: Updates PDF preview
    else pdflatex error persists
        TEX-->>VM: LatexCompileResult(success = false, errorSummary)
        VM->>LLM: repairLatexStream(original, errorSummary)
        loop SSE streaming
            LLM-->>VM: delta
            VM-->>UI: Updates latexCode and progress
        end
        VM->>ASM: extractBody(buffer)
        VM->>TEX: compile(fixedDoc)
        TEX-->>VM: Final compile result
        opt Compilation succeeds
            VM->>PDF: renderAllPages(pdfFile)
            PDF-->>UI: Updates PDF preview
        end
    end
```

## 3. Hugging Face GGUF Model Search Flow

```mermaid
flowchart TD
    Q["User enters query + sort (downloads / likes / lastModified)"] --> SEARCH["HuggingFaceClient.searchGgufModels()"]
    SEARCH --> LIST["List of HfModelHit (repo, downloads, likes, gated)"]
    LIST --> PICK["User selects a repository"]
    PICK --> INSP["HuggingFaceClient.inspectVisionRepo()"]
    INSP --> SPLIT["splitVisionFiles(): separates model .gguf and mmproj*.gguf"]
    SPLIT --> CHECK{"Contains mmproj?"}
    CHECK -->|No| WARN["Shows warning: mmproj is required for vision"]
    CHECK -->|Yes| SEL["User picks model quantization and mmproj file"]
    SEL --> SAVE["AppConfig.withAddedModel() + ConfigStore.save()"]
    SAVE --> DL["Download button saves both files into .local/models/<id>/"]
```
