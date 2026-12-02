# LATextAI

Aplicación de escritorio en **Kotlin** y **Compose Multiplatform Desktop** para transcribir imágenes de manuscritos (una o múltiples páginas) a código **LaTeX**, editarlo y visualizar el **PDF** compilado en tiempo real.

## Arquitectura del código

El proyecto está organizado como un build multiproyecto de Gradle con dos módulos:

### `:core` (`core/src/main/kotlin/latextai/`)
- **`config/AppConfig.kt`**:
  - `LocalPaths`: resuelve `.local/` en la raíz del repositorio (o mediante `-Dapp.localDir=...`) y define los subdirectorios `bin/llama.cpp/`, `models/`, `logs/`, `work/` y `config/app-config.json`.
  - `ApiProvider` y `ConfigRefs`: soporte para proveedores `Ollama`, `NVIDIA NIM`, `Google Gemini`, `OpenAI` y `Custom`, con API keys por proveedor (`providerKeys`), expansión de referencias `{env:VAR}` / `{file:ruta}` y respaldo por variables de entorno (`NVIDIA_API_KEY`, `GEMINI_API_KEY`, `OPENAI_API_KEY`).
  - `ConfigStore`: carga y persistencia de `AppConfig` en JSON.
- **`local/LlamaBinaryManager.kt`**: detección de plataforma/arquitectura, consulta a releases de `ggml-org/llama.cpp`, descarga y extracción de `llama-server` en `.local/bin/llama.cpp/` con registro en `installed.json`.
- **`local/HuggingFaceClient.kt`**: buscador de repositorios GGUF (`/api/models`), detección de cuantizaciones, inspección de variantes `modelo + mmproj` y descarga por chunks de 64 KB con reanudación (`.part` + cabecera HTTP `Range`) hacia `.local/models/`.
- **`local/LocalLlamaServer.kt`**: gestión del ciclo de vida de `llama-server` (`-m` y `--mmproj`), escaneo de puertos libres en `127.0.0.1`, comprobación de `/health` y `/v1/models`, y redirección de salida a `.local/logs/llama-server.log`.
- **`llm/ImagePrep.kt` & `llm/VisionLlmClient.kt`**: rotación de imágenes (90°/180°/270° en `.local/work/images/`), escalado/compresión JPEG para límites de payload inline, codificación `data:image/...;base64,...`, streaming SSE sobre `/v1/chat/completions` con `LayoutMode` (`LITERAL_SIMPLE`, `PRESERVE_LAYOUT`, `SPATIAL_BBOX`), listado de modelos (`/models`) y reparación de sintaxis LaTeX.
- **`layout/SpatialLayoutEngine.kt`**: reconstrucción determinista de ubicación espacial desde coordenadas normalizadas `bbox` (`0..1000`), generando centrados, alineación derecha, sangrías, columnas paralelas con `minipage`, recuadros `tcolorbox` y subrayados `\uline`/`\uwave`.
- **`latex/LatexAssembler.kt` & `latex/LatexCompiler.kt`**: ensamblado multipágina con preámbulo unificado (`amsmath`, `amssymb`, `amsthm`, `mathtools`, `tcolorbox`, `enumitem`, `tikz`, `ulem`), saltos `\newpage` opcionales por imagen, marcas `% --- Página N ---`, compilación con `pdflatex`/`xelatex` dentro de `.local/work/` y extracción de errores desde el `.log`.
- **`pdf/PdfRenderer.kt`**: renderizado de todas las páginas del PDF compilado a imágenes PNG en memoria mediante Apache PDFBox.
- **`log/AppLogger.kt`**: registro de eventos y errores con cadena de causas y stack trace en `.local/logs/latextai.log` con rotación automática.

### `:app` (`app/src/main/kotlin/latextai/ui/`)
- **`Main.kt`**: ventana principal de Compose Desktop (`1360x840`) con tema claro/oscuro y cierre ordenado del servidor local.
- **`AppViewModel.kt`**: estado reactivo de la cola de páginas (`PageItem`, ordenamiento natural, reordenamiento, eliminación), flujo de transcripción secuencial página por página con streaming, compilación LaTeX, exportación `.tex`/`.pdf`, prueba de conexión remota y reporte de errores copiables.
- **`MainScreen.kt`**: interfaz de tres paneles:
  1. **Manuscrito**: carga múltiple por arrastrar y soltar (`dragAndDropTarget`) o selector `JFileChooser`, lista ordenable de páginas con miniaturas y estado, vista previa ampliada y campo de indicaciones extra con botón de envío.
  2. **Código LaTeX**: editor monoespaciado editable, copia al portapapeles, guardado `.tex`, botón de compilación y panel seleccionable de errores.
  3. **PDF Resultante**: visor multipágina con zoom (`50%`–`250%`), exportación `.pdf` y apertura en visor externo.
- **`SettingsDialog.kt`**: configuración del modo **Local** (`llama.cpp`, catálogo con `Qwen3-VL-8B` / `Qwen3-VL-4B` / `Qwen2.5-VL-3B` / `Qwen2.5-VL-7B`, buscador interactivo de repos GGUF + `mmproj` en Hugging Face, `-ngl`, `-c`, token HF) o **Remoto** (selector de proveedor, API key oculta, consulta de `/models` y validación).

## Almacenamiento local (`.local/`)

La carpeta `.local/` está ignorada en `.gitignore` y concentra todos los datos de ejecución:

- `.local/bin/llama.cpp/` — binarios descargados de `llama-server` y `installed.json`
- `.local/models/` — modelos GGUF y proyectores visuales `mmproj`
- `.local/config/app-config.json` — configuración y claves guardadas
- `.local/logs/` — `latextai.log` y `llama-server.log`
- `.local/work/` — archivos temporales `.tex`, `.pdf`, `.aux` y `.log`

## Requisitos

- **JDK 21** (`JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`)
- **TeX Live** o **MiKTeX** (`pdflatex` o `xelatex` en el `PATH`) para compilar a PDF

## Compilación, pruebas y ejecución

```bash
# Compilar y ejecutar los tests unitarios (:core y :app)
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew check --no-daemon

# Iniciar la aplicación de escritorio
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew :app:run --no-daemon
```

## Documentación (`doc/`)

| Documento | Español | English | Português | Русский |
|---|---|---|---|---|
| Estructura del proyecto | [PROJECT_STRUCTURE.es.md](doc/PROJECT_STRUCTURE.es.md) | [PROJECT_STRUCTURE.en.md](doc/PROJECT_STRUCTURE.en.md) | [PROJECT_STRUCTURE.pt.md](doc/PROJECT_STRUCTURE.pt.md) | [PROJECT_STRUCTURE.ru.md](doc/PROJECT_STRUCTURE.ru.md) |
| Arquitectura UML | [ArquitecturaUML.es.md](doc/uml/ArquitecturaUML.es.md) | [ArquitecturaUML.en.md](doc/uml/ArquitecturaUML.en.md) | [ArquitecturaUML.pt.md](doc/uml/ArquitecturaUML.pt.md) | [ArquitecturaUML.ru.md](doc/uml/ArquitecturaUML.ru.md) |
| Diagrama de Clases | [DiagramaClases.es.md](doc/uml/DiagramaClases.es.md) | [DiagramaClases.en.md](doc/uml/DiagramaClases.en.md) | [DiagramaClases.pt.md](doc/uml/DiagramaClases.pt.md) | [DiagramaClases.ru.md](doc/uml/DiagramaClases.ru.md) |
| Diagramas de Flujo | [DiagramaFlujo.es.md](doc/uml/DiagramaFlujo.es.md) | [DiagramaFlujo.en.md](doc/uml/DiagramaFlujo.en.md) | [DiagramaFlujo.pt.md](doc/uml/DiagramaFlujo.pt.md) | [DiagramaFlujo.ru.md](doc/uml/DiagramaFlujo.ru.md) |

## Plantillas de Git

- Plantilla de commit: [`.gitmessage`](.gitmessage) (se puede activar con `git config commit.template .gitmessage`)
- Plantilla de Pull Request: [`.github/pull_request_template.md`](.github/pull_request_template.md)
