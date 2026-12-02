# Diagramas de Fluxo e Sequência — LATextAI

Fluxos principais de execução implementados nos módulos `:core` e `:app`.

Convenções:
- **Idioma**: português
- **Formato**: Mermaid (`flowchart TD`, `sequenceDiagram`)

## 1. Fluxo de transcrição multipágina e compilação em PDF

```mermaid
flowchart TD
    START(["Início: envio de imagens"]) --> ADD["MainScreen: Drag&Drop ou JFileChooser múltiplo"]
    ADD --> QUEUE["AppViewModel.addImages() ordenação natural + miniaturas"]
    QUEUE --> ORDER["Usuário reordena (↑ / ↓ / A-Z) e confere a pré-visualização"]
    ORDER --> TRIGGER["Botão Transcrever ou Enviar (instruções extras)"]
    TRIGGER --> MODE{"config.mode"}

    MODE -->|LOCAL| BIN["LlamaBinaryManager.ensureBinary() em .local/bin/llama.cpp/"]
    BIN --> MOD["HuggingFaceClient.ensureFile() modelo + mmproj em .local/models/"]
    MOD --> SRV["LocalLlamaServer.start() com --mmproj, --image-min-tokens, --repeat-penalty"]
    SRV --> CLIENT["VisionLlmClient aponta para http://127.0.0.1:port/v1"]

    MODE -->|REMOTE| VAL{"config.validateRemote()"}
    VAL -->|Erro| ERR["ErrorBanner + AppLogger (.local/logs/latextai.log)"]
    VAL -->|OK| CLIENTR["VisionLlmClient com ApiProvider + effectiveApiKey()"]

    CLIENT --> LOOP["Para cada página n de N"]
    CLIENTR --> LOOP
    LOOP --> IMG{"maxImageBytes > 0?"}
    IMG -->|Sim| PREP["ImagePrep.prepare() redimensiona/recomprime JPEG"]
    IMG -->|Não| RAW["VisionLlmClient.encodeImageAsDataUrl()"]
    PREP --> SSE["POST /v1/chat/completions (streaming SSE)"]
    RAW --> SSE
    SSE --> SAN["LatexAssembler.extractBody() + sanitizeForPdfLatex()"]
    SAN --> ASM["LatexAssembler.assemble() com % --- Página N ---"]
    ASM --> NEXT{"Há mais páginas?"}
    NEXT -->|Sim| LOOP
    NEXT -->|Não| COMP["LatexCompiler.compile() em .local/work/manuscrito/"]
    COMP --> OK{"PDF gerado?"}
    OK -->|Sim| PDF["PdfRenderer.renderAllPages() (PDFBox -> ImageBitmap)"]
    PDF --> VIEW["PdfPreviewPane exibe páginas + zoom"]
    OK -->|Não| CERR["extractErrors() no painel de erro + botão Reparar com IA"]
```

## 2. Sequência de reparo de erros LaTeX (`repairLatexWithAi`)

```mermaid
sequenceDiagram
    actor U as Usuário
    participant UI as MainScreen
    participant VM as AppViewModel
    participant ASM as LatexAssembler
    participant TEX as LatexCompiler
    participant LLM as VisionLlmClient
    participant PDF as PdfRenderer

    U->>UI: Clique em "Reparar com IA"
    UI->>VM: repairLatexWithAi()
    VM->>ASM: extractBody(original) + sanitizeForPdfLatex()
    VM->>TEX: compile(sanitizedDoc)
    alt Compila após sanitização determinística
        TEX-->>VM: LatexCompileResult(success = true)
        VM->>PDF: renderAllPages(pdfFile)
        PDF-->>UI: Atualiza pré-visualização PDF
    else Erro persiste no pdflatex
        TEX-->>VM: LatexCompileResult(success = false, errorSummary)
        VM->>LLM: repairLatexStream(original, errorSummary)
        loop Streaming SSE
            LLM-->>VM: delta
            VM-->>UI: Atualiza latexCode e progresso
        end
        VM->>ASM: extractBody(buffer)
        VM->>TEX: compile(fixedDoc)
        TEX-->>VM: Resultado final
        opt Compilação bem-sucedida
            VM->>PDF: renderAllPages(pdfFile)
            PDF-->>UI: Atualiza pré-visualização PDF
        end
    end
```

## 3. Fluxo da busca de modelos GGUF no Hugging Face

```mermaid
flowchart TD
    Q["Usuário informa consulta + ordem (downloads / likes / lastModified)"] --> SEARCH["HuggingFaceClient.searchGgufModels()"]
    SEARCH --> LIST["Lista de HfModelHit (repo, downloads, likes, gated)"]
    LIST --> PICK["Usuário seleciona um repositório"]
    PICK --> INSP["HuggingFaceClient.inspectVisionRepo()"]
    INSP --> SPLIT["splitVisionFiles(): separa modelo .gguf e mmproj*.gguf"]
    SPLIT --> CHECK{"Possui mmproj?"}
    CHECK -->|Não| WARN["Exibe aviso: mmproj é obrigatório para visão"]
    CHECK -->|Sim| SEL["Usuário escolhe quantização do modelo e mmproj"]
    SEL --> SAVE["AppConfig.withAddedModel() + ConfigStore.save()"]
    SAVE --> DL["Botão Baixar salva ambos os arquivos em .local/models/<id>/"]
```
