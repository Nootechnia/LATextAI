# Estrutura do Projeto — LATextAI

## 1. Visão geral

`LATextAI` é uma aplicação desktop escrita em **Kotlin (JVM 21)** com **Compose Multiplatform Desktop** que transcreve imagens de manuscritos (uma ou várias páginas) para código **LaTeX** editável e compila sua pré-visualização em **PDF**.

O repositório usa um build multiproyecto Gradle dividido em dois módulos:

- **`:core`**: biblioteca desacoplada da interface gráfica que concentra configuração, isolamento de caminhos em `.local/`, download de binários `llama-server` e modelos GGUF/`mmproj` no Hugging Face, cliente HTTP multimodal compatível com OpenAI, sanitização/montagem e compilação LaTeX, renderização de PDF com Apache PDFBox e registro em log.
- **`:app`**: aplicação desktop Compose Desktop (Material 3) com layout de três painéis (Manuscrito, Código LaTeX e PDF Resultante), diálogo de configuração/busca de modelos e gestão de estado em `AppViewModel`.

## 2. Árvore de arquivos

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

## 3. Responsabilidades por pacote

| Pacote | Arquivo(s) | Responsabilidade |
|---|---|---|
| `latextai.config` | `AppConfig.kt` | Caminhos confinados em `.local/` (`LocalPaths`), provedores de API (`ApiProvider`), expansão `{env:}`/`{file:}` (`ConfigRefs`), catálogo VLM e persistência JSON (`ConfigStore`). |
| `latextai.local` | `LlamaBinaryManager.kt`, `HuggingFaceClient.kt`, `LocalLlamaServer.kt` | Download de `llama-server` a partir das releases de `ggml-org/llama.cpp`, busca/inspeção/download retomável no Hugging Face e ciclo de vida do servidor local multimodal (`--mmproj`). |
| `latextai.llm` | `ImagePrep.kt`, `VisionLlmClient.kt` | Redimensionamento/compressão JPEG para limites inline, streaming SSE em `/v1/chat/completions` (transcrição e reparo LaTeX) e listagem `/models`. |
| `latextai.latex` | `LatexAssembler.kt`, `LatexCompiler.kt` | Sanitização Unicode e de modo matemático, montagem multipágina (`% --- Página N ---`), execução isolada de `pdflatex`/`xelatex` em `.local/work/` e extração de erros do `.log`. |
| `latextai.pdf` | `PdfRenderer.kt` | Renderização de páginas PDF para bytes PNG em memória via Apache PDFBox `3.0.3`. |
| `latextai.log` | `AppLogger.kt` | Escrita thread-safe em `.local/logs/latextai.log` com rotação (`latextai.log.1`) e cadeia de causas. |
| `latextai.ui` | `Main.kt`, `AppViewModel.kt`, `MainScreen.kt`, `SettingsDialog.kt` | Janela desktop, fila multipágina, drag-and-drop, seletor `JFileChooser`, editor LaTeX, visualizador PDF com zoom, banner de erro copiável e configurações de provedores/modelos. |

## 4. Diretório `.local/` (ignorado pelo Git)

`app/build.gradle.kts` define `-Dapp.localDir=<raiz>/.local` em `JavaExec`; `LocalPaths.resolveDefault()` também localiza `.local/` subindo até a raiz do repositório.

- `.local/bin/llama.cpp/`: binários extraídos de `llama-server` e `installed.json`.
- `.local/models/<presetId>/`: pesos `.gguf` e projetores visuais `mmproj*.gguf`.
- `.local/config/app-config.json`: configurações persistidas e chaves por provedor.
- `.local/logs/`: `latextai.log` e `llama-server.log`.
- `.local/work/`: artefatos temporários `.tex`, `.pdf`, `.aux` e `.log`.
