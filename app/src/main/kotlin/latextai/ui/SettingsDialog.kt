package latextai.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.launch
import latextai.config.ApiProvider
import latextai.config.InferenceMode
import latextai.config.LayoutMode
import latextai.config.VisionModelPreset
import latextai.local.HfModelHit
import latextai.local.HfRepoFile
import latextai.local.HfVisionRepoInspect

@Composable
fun SettingsDialog(
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    var draft by remember(vm.config) { mutableStateOf(vm.config) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var testResult by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    // Estado del buscador de Hugging Face (inspirado en FunshiEngineCLI)
    var hfQuery by remember { mutableStateOf("VL") }
    var hfSort by remember { mutableStateOf("downloads") }
    var hfSearching by remember { mutableStateOf(false) }
    var hfStatus by remember { mutableStateOf("") }
    var hfHits by remember { mutableStateOf<List<HfModelHit>>(emptyList()) }
    var inspectedRepo by remember { mutableStateOf<HfVisionRepoInspect?>(null) }
    var selectedModelFile by remember { mutableStateOf<HfRepoFile?>(null) }
    var selectedMmprojFile by remember { mutableStateOf<HfRepoFile?>(null) }

    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configuración de IA y almacenamiento (.local/)") },
        text = {
            Column(
                modifier = Modifier
                    .widthIn(min = 580.dp, max = 700.dp)
                    .heightIn(max = 580.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Carpeta ignorada .local/", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Raíz: ${vm.paths.root}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        Text("Binarios: ${vm.paths.binDir}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        Text("Modelos: ${vm.paths.modelsDir}", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }

                Text("Modo de inferencia", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = draft.mode == InferenceMode.LOCAL,
                        onClick = { draft = draft.copy(mode = InferenceMode.LOCAL) },
                        label = { Text("Local (llama.cpp + GGUF)") },
                    )
                    FilterChip(
                        selected = draft.mode == InferenceMode.REMOTE,
                        onClick = { draft = draft.copy(mode = InferenceMode.REMOTE) },
                        label = { Text("API Remota / Ollama") },
                    )
                }

                Text("Estructura y ubicación de la hoja", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LayoutMode.entries.forEach { lm ->
                        FilterChip(
                            selected = draft.layoutMode == lm,
                            onClick = { draft = draft.copy(layoutMode = lm) },
                            label = { Text(lm.label, fontSize = 11.sp) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Salto de página por cada imagen (\\newpage)", fontSize = 12.sp)
                    Switch(
                        checked = draft.pageBreakPerImage,
                        onCheckedChange = { draft = draft.copy(pageBreakPerImage = it) },
                    )
                }

                if (draft.mode == InferenceMode.LOCAL) {
                    val binText = vm.installedServerBinary?.toString()
                        ?: "Aún no descargado (se instalará en .local/bin/llama.cpp/)"
                    Text("Binario llama-server: $binText", fontSize = 12.sp)

                    Text("Catálogo local de modelos Vision (VLM)", fontWeight = FontWeight.SemiBold)
                    draft.modelCatalog.forEach { preset ->
                        val downloaded = vm.isModelDownloaded(preset)
                        val selected = draft.activeModelId == preset.id
                        Surface(
                            tonalElevation = if (selected) 4.dp else 1.dp,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f).clickable { draft = draft.copy(activeModelId = preset.id) },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = selected,
                                        onClick = { draft = draft.copy(activeModelId = preset.id) },
                                    )
                                    Column {
                                        Text(preset.label, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                        Text(
                                            "${preset.repo} • ~${formatGb(preset.sizeGb)} GB • " +
                                                if (downloaded) "Descargado ✔" else "Pendiente",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (preset.description.isNotBlank()) {
                                            Text(
                                                preset.description,
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                                if (draft.modelCatalog.size > 1) {
                                    IconButton(
                                        onClick = { draft = draft.withoutModel(preset.id) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Quitar del catálogo", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    // Buscador de modelos GGUF en Hugging Face (estilo FunshiEngineCLI)
                    Text("Buscar otros modelos GGUF en Hugging Face", fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = hfQuery,
                            onValueChange = { hfQuery = it },
                            label = { Text("Buscar repo GGUF (ej: Qwen3-VL, GLM-OCR, olmOCR)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        FilledTonalButton(
                            enabled = !hfSearching,
                            onClick = {
                                hfSearching = true
                                hfStatus = "Buscando modelos GGUF en Hugging Face…"
                                inspectedRepo = null
                                scope.launch {
                                    try {
                                        val res = vm.searchHuggingFace(hfQuery, hfSort, draft.hfToken)
                                        hfHits = res
                                        hfStatus = if (res.isEmpty()) "Sin resultados para '$hfQuery'." else "${res.size} repos encontrados (clic para ver variantes)."
                                    } catch (e: Exception) {
                                        hfHits = emptyList()
                                        hfStatus = "Error buscando: ${e.message}"
                                    } finally {
                                        hfSearching = false
                                    }
                                }
                            },
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Buscar")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("downloads" to "Más descargados", "likes" to "Más votados", "lastModified" to "Recientes").forEach { (key, title) ->
                            FilterChip(
                                selected = hfSort == key,
                                onClick = { hfSort = key },
                                label = { Text(title, fontSize = 11.sp) },
                            )
                        }
                    }

                    if (hfStatus.isNotBlank()) {
                        Text(hfStatus, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    if (hfHits.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 160.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                                .verticalScroll(rememberScrollState())
                                .padding(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            hfHits.forEach { hit ->
                                Surface(
                                    tonalElevation = if (inspectedRepo?.repo == hit.id) 5.dp else 1.dp,
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        if (hfSearching) return@clickable
                                        hfSearching = true
                                        hfStatus = "Listando variantes GGUF de ${hit.id}…"
                                        scope.launch {
                                            try {
                                                val info = vm.inspectHuggingFaceRepo(hit.id, draft.hfToken)
                                                inspectedRepo = info
                                                selectedModelFile = info.modelFiles.firstOrNull {
                                                    it.quantization.equals("Q4_K_M", ignoreCase = true)
                                                } ?: info.modelFiles.firstOrNull()
                                                selectedMmprojFile = info.mmprojFiles.firstOrNull {
                                                    it.quantization.equals("Q8_0", ignoreCase = true)
                                                } ?: info.mmprojFiles.firstOrNull()
                                                hfStatus = "${hit.id}: ${info.modelFiles.size} modelo(s) y ${info.mmprojFiles.size} mmproj."
                                            } catch (e: Exception) {
                                                inspectedRepo = null
                                                hfStatus = "Error leyendo ${hit.id}: ${e.message}"
                                            } finally {
                                                hfSearching = false
                                            }
                                        }
                                    },
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(hit.id, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                            val meta = buildString {
                                                append("↓ ${hit.downloads} • ♥ ${hit.likes}")
                                                if (hit.pipelineTag.isNotBlank()) append(" • ${hit.pipelineTag}")
                                                if (hit.gated) append(" • Gated (requiere token HF)")
                                            }
                                            Text(meta, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text("Ver variantes", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }

                    val inspected = inspectedRepo
                    if (inspected != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Variantes en ${inspected.repo}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)

                                if (inspected.modelFiles.isEmpty()) {
                                    Text("No se encontraron archivos .gguf de modelo.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                                } else {
                                    Text("1) Archivo del modelo (.gguf):", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    Column(
                                        Modifier.fillMaxWidth().heightIn(max = 110.dp).verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        inspected.modelFiles.forEach { file ->
                                            val isSel = selectedModelFile?.name == file.name
                                            Row(
                                                Modifier.fillMaxWidth().clickable { selectedModelFile = file }.padding(vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                RadioButton(selected = isSel, onClick = { selectedModelFile = file })
                                                val quantTag = if (file.quantization.isNotBlank()) "[${file.quantization}] " else ""
                                                Text(
                                                    "$quantTag${file.display} (${formatGb(file.sizeGb)} GB)",
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                )
                                            }
                                        }
                                    }
                                }

                                if (inspected.mmprojFiles.isEmpty()) {
                                    Text(
                                        "Este repositorio no incluye un archivo mmproj*.gguf. Para leer imágenes en llama.cpp necesitás un repo multimodal con mmproj.",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                } else {
                                    Text("2) Proyector visual (mmproj*.gguf):", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    Column(
                                        Modifier.fillMaxWidth().heightIn(max = 90.dp).verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        inspected.mmprojFiles.forEach { file ->
                                            val isSel = selectedMmprojFile?.name == file.name
                                            Row(
                                                Modifier.fillMaxWidth().clickable { selectedMmprojFile = file }.padding(vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                RadioButton(selected = isSel, onClick = { selectedMmprojFile = file })
                                                Text(
                                                    "${file.display} (${formatGb(file.sizeGb)} GB)",
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                )
                                            }
                                        }
                                    }
                                }

                                val mFile = selectedModelFile
                                val pFile = selectedMmprojFile
                                Button(
                                    enabled = mFile != null && pFile != null,
                                    onClick = {
                                        if (mFile != null && pFile != null) {
                                            val shortRepo = inspected.repo.substringAfterLast("/")
                                            val q = mFile.quantization.ifBlank { "GGUF" }
                                            val id = "${inspected.repo.lowercase().replace(Regex("[^a-z0-9]+"), "-")}-${q.lowercase()}"
                                                .trim('-')
                                            val totalGb = ((mFile.size + pFile.size) / 1_000_000_000.0).let {
                                                kotlin.math.round(it * 10.0) / 10.0
                                            }
                                            val preset = VisionModelPreset(
                                                id = id,
                                                label = "$shortRepo ($q + ${pFile.quantization.ifBlank { "mmproj" }})",
                                                repo = inspected.repo,
                                                modelFile = mFile.name,
                                                mmprojFile = pFile.name,
                                                sizeGb = totalGb,
                                                description = "Agregado desde el buscador de Hugging Face.",
                                            )
                                            draft = draft.withAddedModel(preset, activate = true)
                                            vm.updateConfig(draft)
                                            hfStatus = "Agregado y seleccionado: ${preset.label}"
                                        }
                                    },
                                ) {
                                    Text("Agregar al catálogo y seleccionar")
                                }
                            }
                        }
                    }

                    HorizontalDivider()

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = draft.gpuLayers.toString(),
                            onValueChange = { v ->
                                v.toIntOrNull()?.let { draft = draft.copy(gpuLayers = it.coerceAtLeast(0)) }
                            },
                            label = { Text("Capas GPU (-ngl)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = draft.contextSize.toString(),
                            onValueChange = { v ->
                                v.toIntOrNull()?.let { draft = draft.copy(contextSize = it.coerceAtLeast(1024)) }
                            },
                            label = { Text("Contexto (-c)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = draft.temperature.toString(),
                            onValueChange = { v ->
                                v.toDoubleOrNull()?.let { draft = draft.copy(temperature = it.coerceIn(0.0, 1.0)) }
                            },
                            label = { Text("Temp (0.0 = literal)") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    OutlinedTextField(
                        value = draft.imageMaxTokens.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { draft = draft.copy(imageMaxTokens = it.coerceIn(1024, 8192)) }
                        },
                        label = { Text("Resolución visual máx. (--image-max-tokens)") },
                        supportingText = { Text("Mayor valor preserva mejor alineación y letra pequeña (por defecto 2048)", fontSize = 10.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    OutlinedTextField(
                        value = draft.hfToken,
                        onValueChange = { draft = draft.copy(hfToken = it) },
                        label = { Text("HuggingFace Token (opcional, acepta {env:HF_TOKEN})") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    Button(
                        onClick = {
                            vm.updateConfig(draft)
                            vm.prepareLocalRuntime()
                        },
                        enabled = !vm.isBusy,
                    ) {
                        Text("Descargar binario + modelo activo a .local/")
                    }
                } else {
                    Text("Proveedor de API", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ApiProvider.entries.forEach { p ->
                            FilterChip(
                                selected = draft.provider == p,
                                onClick = { draft = draft.withProvider(p); models = emptyList(); testResult = "" },
                                label = { Text(p.label, fontSize = 11.sp) },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = draft.remoteBaseUrl,
                        onValueChange = { draft = draft.copy(remoteBaseUrl = it) },
                        label = { Text("Base URL (/v1)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = draft.provider == ApiProvider.CUSTOM || draft.provider == ApiProvider.OLLAMA,
                    )

                    OutlinedTextField(
                        value = draft.providerKeys[draft.provider.id].orEmpty(),
                        onValueChange = { draft = draft.withKey(draft.provider, it) },
                        label = {
                            Text(
                                if (draft.provider.needsKey) "API key de ${draft.provider.label}"
                                else "API key (opcional)"
                            )
                        },
                        placeholder = { Text("pegá la key, {env:VAR} o {file:~/ruta}") },
                        supportingText = {
                            val env = draft.provider.envVar
                            Text(
                                "Se guarda en .local/config/ (ignorado por Git)" +
                                    if (env.isNotBlank()) " • fallback: variable $env" else "",
                                fontSize = 11.sp,
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    OutlinedTextField(
                        value = draft.remoteModel,
                        onValueChange = { draft = draft.copy(remoteModel = it) },
                        label = { Text("Modelo con visión") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            enabled = !testing,
                            onClick = {
                                testing = true
                                testResult = "Consultando /models…"
                                scope.launch {
                                    testResult = try {
                                        val ids = vm.testRemote(draft)
                                        models = ids
                                        "Conexión OK ✔ (${ids.size} modelos)"
                                    } catch (e: Exception) {
                                        models = emptyList()
                                        "Error: ${e.message}"
                                    } finally {
                                        testing = false
                                    }
                                }
                            },
                        ) { Text("Probar conexión / listar modelos") }
                        Text(testResult, fontSize = 12.sp)
                    }

                    if (models.isNotEmpty()) {
                        Text("Modelos disponibles (clic para usar):", fontSize = 12.sp)
                        Column(
                            Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState()),
                        ) {
                            models.forEach { id ->
                                TextButton(onClick = { draft = draft.copy(remoteModel = id) }) {
                                    Text(id, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }

                    draft.validateRemote().forEach {
                        Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                vm.updateConfig(draft)
                onDismiss()
            }) {
                Text("Guardar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar")
            }
        },
    )
}

private fun formatGb(gb: Double): String = String.format(Locale.US, "%.2f", gb)
