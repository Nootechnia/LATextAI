# Estructura del proyecto — LATextAI

## 1. Descripción general

`LATextAI` es una aplicación de escritorio escrita en **Kotlin (JVM 21)** con **Compose Multiplatform Desktop** que convierte imágenes de manuscritos (una o varias páginas) en código **LaTeX** editable y compila su vista previa en **PDF**.

El repositorio utiliza Gradle multiproyecto con dos módulos:

- **`:core`**: biblioteca sin dependencias de interfaz gráfica que concentra configuración, gestión de `.local/`, descarga de binarios `llama-server` y modelos GGUF/`mmproj` desde Hugging Face, cliente HTTP multimodal OpenAI-compatible, sanitización/ensamblado y compilación LaTeX, renderizado PDF con Apache PDFBox y registro de logs.
- **`:app`**: aplicación de escritorio Compose Desktop (Material 3) con vista de tres paneles (Manuscrito, Código LaTeX y PDF Resultante), diálogo de configuración/búsqueda de modelos y coordinación de estado en `AppViewModel`.

## 2. Árbol de archivos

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

## 3. Responsabilidades por paquete

| Paquete | Archivo(s) | Responsabilidad |
|---|---|---|
| `latextai.config` | `AppConfig.kt` | Rutas confinadas en `.local/` (`LocalPaths`), proveedores API (`ApiProvider`), expansión `{env:}`/`{file:}` (`ConfigRefs`), catálogo de modelos VLM y persistencia JSON (`ConfigStore`). |
| `latextai.local` | `LlamaBinaryManager.kt`, `HuggingFaceClient.kt`, `LocalLlamaServer.kt` | Descarga de `llama-server` desde releases de `ggml-org/llama.cpp`, búsqueda/inspección/descarga reanudable en Hugging Face y ciclo de vida del servidor local multimodal (`--mmproj`). |
| `latextai.llm` | `ImagePrep.kt`, `VisionLlmClient.kt` | Ajuste de tamaño/calidad JPEG para límites inline, peticiones SSE a `/v1/chat/completions` (transcripción y reparación LaTeX) y consulta `/models`. |
| `latextai.latex` | `LatexAssembler.kt`, `LatexCompiler.kt` | Normalización Unicode/modo matemático, ensamblado multipágina (`% --- Página N ---`), invocación de `pdflatex`/`xelatex` en `.local/work/` y extracción de errores desde `.log`. |
| `latextai.pdf` | `PdfRenderer.kt` | Renderizado de páginas PDF a bytes PNG en memoria mediante Apache PDFBox `3.0.3`. |
| `latextai.log` | `AppLogger.kt` | Escritura concurrente en `.local/logs/latextai.log` con rotación simple (`latextai.log.1`) y trazas con cadena de causas. |
| `latextai.ui` | `Main.kt`, `AppViewModel.kt`, `MainScreen.kt`, `SettingsDialog.kt` | Ventana Desktop, cola multipágina, drag & drop, selector `JFileChooser`, editor LaTeX, visor PDF con zoom, banner de errores copiables y ajustes de proveedores/modelos. |

## 4. Directorio `.local/` (no versionado)

`app/build.gradle.kts` pasa `-Dapp.localDir=<raíz>/.local` a `JavaExec`; `LocalPaths.resolveDefault()` también resuelve `.local/` buscando la raíz del repositorio hacia arriba.

- `.local/bin/llama.cpp/`: binarios extraídos de `llama-server` e `installed.json`.
- `.local/models/<presetId>/`: archivos `.gguf` y proyectores `mmproj*.gguf`.
- `.local/config/app-config.json`: configuración persistida y claves por proveedor.
- `.local/logs/`: `latextai.log` y `llama-server.log`.
- `.local/work/`: directorios temporales de compilación `.tex`, `.pdf`, `.aux`, `.log`.
