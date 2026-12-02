# Diagrama de Clases — LATextAI

Diagrama UML de clases generado a partir del código fuente en `core/src/main/kotlin/latextai/` y `app/src/main/kotlin/latextai/ui/`.

Convenciones:
- **Idioma**: español
- **Formato**: Mermaid (`classDiagram`)
- **Relaciones**: `*--` composición, `o--` agregación, `-->` asociación/dependencia

## 1. Configuración y rutas locales (`latextai.config`)

```mermaid
classDiagram
    class LocalPaths {
        +root: Path
        +binDir: Path
        +modelsDir: Path
        +logsDir: Path
        +workDir: Path
        +configFile: Path
        +modelDirFor(presetId: String): Path
        +ensureDirs()
        +resolveDefault()$ LocalPaths
    }
    class InferenceMode {
        <<enumeration>>
        LOCAL
        REMOTE
    }
    class ApiProvider {
        <<enumeration>>
        OLLAMA
        NVIDIA
        GOOGLE
        OPENAI
        CUSTOM
        +id: String
        +label: String
        +baseUrl: String
        +defaultModel: String
        +needsKey: Boolean
        +envVar: String
        +maxImageBytes: Int
    }
    class VisionModelPreset {
        +id: String
        +label: String
        +repo: String
        +modelFile: String
        +mmprojFile: String
        +sizeGb: Double
        +description: String
    }
    class ConfigRefs {
        <<object>>
        +resolve(value: String): String
    }
    class AppConfig {
        +mode: InferenceMode
        +activeModelId: String
        +modelCatalog: List~VisionModelPreset~
        +provider: ApiProvider
        +remoteBaseUrl: String
        +remoteModel: String
        +providerKeys: Map~String, String~
        +effectiveApiKey(): String
        +isLocalhostUrl(): Boolean
        +validateRemote(): List~String~
        +withProvider(p: ApiProvider): AppConfig
        +withKey(p: ApiProvider, key: String): AppConfig
        +withAddedModel(preset: VisionModelPreset, activate: Boolean): AppConfig
        +withoutModel(id: String): AppConfig
        +activePreset(): VisionModelPreset
    }
    class ConfigStore {
        -paths: LocalPaths
        +load(): AppConfig
        +save(config: AppConfig)
    }

    ConfigStore --> LocalPaths
    ConfigStore --> AppConfig
    AppConfig *-- VisionModelPreset
    AppConfig --> InferenceMode
    AppConfig --> ApiProvider
    AppConfig ..> ConfigRefs
```

## 2. Entorno local y Hugging Face (`latextai.local`)

```mermaid
classDiagram
    class LlamaBinaryManager {
        -binDir: Path
        +registryFile(): Path
        +serverBinaryName(): String
        +currentPlatformSuffix(): String
        +findInstalledBinary(explicitPath: String): Path?
        +readRegistry(): InstalledLlamaRelease?
        +ensureBinary(explicitPath: String): Path
        +platformSuffix(osName: String, arch: String)$ String
        +parseLatestRelease(jsonText: String, suffix: String)$ LlamaReleaseCandidate?
    }
    class InstalledLlamaRelease {
        +tag: String
        +asset: String
        +serverPath: String
        +platform: String
    }
    class LlamaReleaseCandidate {
        +tag: String
        +asset: String
        +url: String
        +sizeBytes: Long
    }
    class HuggingFaceClient {
        -token: String
        +searchGgufModels(query: String, sort: String, limit: Int): List~HfModelHit~
        +listRepoFiles(repo: String, extensions: Set~String~): List~HfRepoFile~
        +inspectVisionRepo(repo: String): HfVisionRepoInspect
        +ensureFile(repo: String, remoteFile: String, targetFile: Path): Path
        +detectQuantization(filename: String)$ String
        +parseSearchResponse(jsonText: String)$ List~HfModelHit~
        +splitVisionFiles(repo: String, files: List~HfRepoFile~)$ HfVisionRepoInspect
    }
    class HfModelHit {
        +id: String
        +downloads: Long
        +likes: Long
        +pipelineTag: String
        +gated: Boolean
    }
    class HfRepoFile {
        +name: String
        +size: Long
        +display: String
        +sizeGb: Double
        +quantization: String
        +isMmproj: Boolean
    }
    class HfVisionRepoInspect {
        +repo: String
        +modelFiles: List~HfRepoFile~
        +mmprojFiles: List~HfRepoFile~
    }
    class LocalLlamaServer {
        -logDir: Path
        +boundPort: Int
        +baseUrl: String
        +isRunning(): Boolean
        +start(binary: Path, modelFile: Path, mmprojFile: Path)
        +stop()
        +buildCommand(...)$ List~String~
        +findFreePort(startPort: Int, span: Int)$ Int?
    }

    LlamaBinaryManager --> InstalledLlamaRelease
    LlamaBinaryManager --> LlamaReleaseCandidate
    HuggingFaceClient --> HfModelHit
    HuggingFaceClient --> HfVisionRepoInspect
    HfVisionRepoInspect *-- HfRepoFile
```

## 3. Inferencia multimodal, LaTeX, PDF y Logs (`latextai.llm`, `latextai.latex`, `latextai.pdf`, `latextai.log`)

```mermaid
classDiagram
    class ImagePrep {
        <<object>>
        +prepare(path: Path, maxBytes: Int, startMaxSide: Int): Prepared?
        +scale(src: BufferedImage, maxSide: Int): BufferedImage
    }
    class VisionLlmClient {
        -baseUrl: String
        -apiKey: String
        -model: String
        -maxImageBytes: Int
        +transcribeStream(imagePath: Path, extraInstruction: String, pageNumber: Int, totalPages: Int, previousTail: String): Flow~String~
        +repairLatexStream(brokenLatex: String, compilerError: String): Flow~String~
        +listModels(): List~String~
        +close()
        +encodeImageAsDataUrl(imagePath: Path)$ String
        +extractLatex(raw: String)$ String
    }
    class LatexAssembler {
        <<object>>
        +PREAMBLE: String
        +normalizeUnicodeScripts(input: String): String
        +sanitizeForPdfLatex(rawInput: String): String
        +extractBody(raw: String): String
        +assemble(bodies: List~String~): String
    }
    class LatexCompiler {
        -workDir: Path
        +resolveEngine(): String?
        +compile(source: String, jobName: String): LatexCompileResult
        +withPreamble(document: String)$ String
        +extractErrors(log: String)$ String
        +readUtf8Lossy(file: Path)$ String
    }
    class LatexCompileResult {
        +success: Boolean
        +texFile: Path
        +pdfFile: Path?
        +logText: String
        +errorSummary: String
    }
    class PdfRenderer {
        <<object>>
        +renderAllPages(pdfFile: Path, dpi: Float): List~RenderedPdfPage~
    }
    class RenderedPdfPage {
        +pageNumber: Int
        +width: Int
        +height: Int
        +pngBytes: ByteArray
    }
    class AppLogger {
        -file: Path
        +path: Path
        +info(message: String)
        +warn(message: String)
        +error(context: String, throwable: Throwable?, extra: String): String
        +describe(t: Throwable)$ String
    }

    VisionLlmClient ..> ImagePrep
    LatexAssembler ..> VisionLlmClient
    LatexCompiler --> LatexCompileResult
    PdfRenderer --> RenderedPdfPage
```

## 4. Capa de interfaz de escritorio (`latextai.ui`)

```mermaid
classDiagram
    class PageState {
        <<enumeration>>
        PENDING
        RUNNING
        DONE
        ERROR
    }
    class PageItem {
        +id: Long
        +path: Path
        +bitmap: ImageBitmap
        +state: PageState
    }
    class AppViewModel {
        +paths: LocalPaths
        +logger: AppLogger
        +config: AppConfig
        +pages: SnapshotStateList~PageItem~
        +selectedPageId: Long?
        +extraInstruction: String
        +latexCode: String
        +lastError: String
        +compileError: String
        +pdfPages: List~ImageBitmap~
        +currentPdfFile: Path?
        +addImages(files: List~Path~)
        +movePage(id: Long, delta: Int)
        +sortPagesByName()
        +removePage(id: Long)
        +transcribeAndCompile()
        +repairLatexWithAi()
        +compileLatex(silent: Boolean)
        +prepareLocalRuntime()
        +testRemote(cfg: AppConfig): List~String~
        +searchHuggingFace(query: String, sort: String, hfTokenRaw: String): List~HfModelHit~
        +inspectHuggingFaceRepo(repo: String, hfTokenRaw: String): HfVisionRepoInspect
        +exportTex(target: Path)
        +exportPdf(target: Path)
        +shutdown()
    }

    AppViewModel *-- PageItem
    PageItem --> PageState
```
