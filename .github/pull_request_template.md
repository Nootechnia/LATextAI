## Resumen del cambio
<!-- Describí brevemente qué modifica este PR en el código fuente. -->

## Tipo de cambio
Marcá los tipos que correspondan según el código incluido:

- [ ] `feat` — Nueva funcionalidad
- [ ] `fix` — Corrección de bug o fallo
- [ ] `ui` — Cambios en interfaz Compose Desktop (`:app`)
- [ ] `llm` — Cliente multimodal, prompts o proveedores API (`:core/llm`)
- [ ] `local` — Gestión de `llama-server`, modelos Hugging Face o `.local/` (`:core/local`)
- [ ] `latex` — Ensamblado o compilación LaTeX (`:core/latex`)
- [ ] `pdf` — Renderizado PDF con PDFBox (`:core/pdf`)
- [ ] `config` — Configuración (`AppConfig`, `LocalPaths`, `ConfigRefs`)
- [ ] `log` — Registro de logs y reporte de errores (`AppLogger`)
- [ ] `refactor` — Refactorización interna sin cambio funcional
- [ ] `test` — Tests JUnit 5
- [ ] `build` — Gradle, dependencias o empaquetado
- [ ] `docs` — Documentación (`README.md`, plantillas)
- [ ] `chore` — Mantenimiento o `.gitignore`

## Módulos y archivos afectados
- [ ] `:core` (`core/src/main/kotlin/latextai/...`)
- [ ] `:app` (`app/src/main/kotlin/latextai/ui/...`)
- [ ] Configuración Gradle (`build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`)
- [ ] Documentación / Git (`README.md`, `.gitignore`, `.gitmessage`)

## Verificación
- [ ] `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ./gradlew clean check --no-daemon` pasa sin errores
- [ ] Si hay cambios en `:app`, se probó la interfaz ejecutando `./gradlew :app:run --no-daemon`
- [ ] `git status` no incluye archivos dentro de `.local/`, API keys ni binarios/modelos descargados
