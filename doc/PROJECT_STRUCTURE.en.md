# Project Structure — LATextAI

## 1. Overview

`LATextAI` is a desktop application written in **Kotlin (JVM 21)** with **Compose Multiplatform Desktop** that transcribes handwritten manuscript images (single or multi-page) into editable **LaTeX** code and compiles a live **PDF** preview.

The repository is structured as a multi-project Gradle build with two modules:

- **`:core`**: UI-independent library handling configuration, `.local/` path isolation, `llama-server` binary downloads and Hugging Face GGUF/`mmproj` search/downloads, an OpenAI-compatible multimodal HTTP client, LaTeX sanitization/assembly and compilation, Apache PDFBox page rendering, and file logging.
- **`:app`**: Compose Desktop (Material 3) desktop application providing a three-pane layout (Manuscript, LaTeX Code, Resulting PDF), settings/model-search dialog, and reactive state management in `AppViewModel`.

## 2. File Tree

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

## 3. Package Responsibilities

| Package | File(s) | Responsibility |
|---|---|---|
| `latextai.config` | `AppConfig.kt` | Paths isolated inside `.local/` (`LocalPaths`), API providers (`ApiProvider`), `{env:}`/`{file:}` expansion (`ConfigRefs`), VLM preset catalog, and JSON persistence (`ConfigStore`). |
| `latextai.local` | `LlamaBinaryManager.kt`, `HuggingFaceClient.kt`, `LocalLlamaServer.kt` | `llama-server` release downloads from `ggml-org/llama.cpp`, Hugging Face GGUF search/inspection/resumable downloads, and local multimodal server lifecycle (`--mmproj`). |
| `latextai.llm` | `ImagePrep.kt`, `VisionLlmClient.kt` | JPEG resizing/recompression for inline payload caps, SSE streaming against `/v1/chat/completions` (transcription and LaTeX repair), and `/models` listing. |
| `latextai.latex` | `LatexAssembler.kt`, `LatexCompiler.kt` | Unicode and math-mode sanitization, multi-page assembly (`% --- Página N ---`), isolated `pdflatex`/`xelatex` execution under `.local/work/`, and `.log` error extraction. |
| `latextai.pdf` | `PdfRenderer.kt` | In-memory PDF page rendering to PNG bytes via Apache PDFBox `3.0.3`. |
| `latextai.log` | `AppLogger.kt` | Thread-safe logging to `.local/logs/latextai.log` with rotation (`latextai.log.1`) and cause-chain formatting. |
| `latextai.ui` | `Main.kt`, `AppViewModel.kt`, `MainScreen.kt`, `SettingsDialog.kt` | Desktop window, multi-page queue, drag-and-drop, `JFileChooser` picker, LaTeX editor, zoomable PDF preview, copyable error banner, and provider/model settings. |

## 4. `.local/` Runtime Directory (Git-ignored)

`app/build.gradle.kts` injects `-Dapp.localDir=<root>/.local` into `JavaExec`; `LocalPaths.resolveDefault()` also resolves `.local/` by walking upward to the repository root.

- `.local/bin/llama.cpp/`: extracted `llama-server` binaries and `installed.json`.
- `.local/models/<presetId>/`: `.gguf` weights and `mmproj*.gguf` vision projectors.
- `.local/config/app-config.json`: persisted settings and per-provider keys.
- `.local/logs/`: `latextai.log` and `llama-server.log`.
- `.local/work/`: temporary `.tex`, `.pdf`, `.aux`, and `.log` compilation artifacts.
