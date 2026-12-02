package latextai.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.launch
import latextai.config.ApiProvider
import latextai.config.InferenceMode

@Composable
fun SettingsDialog(
    vm: AppViewModel,
    onDismiss: () -> Unit,
) {
    var draft by remember(vm.config) { mutableStateOf(vm.config) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var testResult by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configuración de IA y almacenamiento (.local/)") },
        text = {
            Column(
                modifier = Modifier
                    .widthIn(min = 520.dp, max = 640.dp)
                    .heightIn(max = 520.dp)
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

                if (draft.mode == InferenceMode.LOCAL) {
                    val binText = vm.installedServerBinary?.toString()
                        ?: "Aún no descargado (se instalará en .local/bin/llama.cpp/)"
                    Text("Binario llama-server: $binText", fontSize = 12.sp)

                    Text("Modelo Vision (VLM) para manuscritos", fontWeight = FontWeight.SemiBold)
                    draft.modelCatalog.forEach { preset ->
                        val downloaded = vm.isModelDownloaded(preset)
                        val selected = draft.activeModelId == preset.id
                        Surface(
                            tonalElevation = if (selected) 4.dp else 1.dp,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = selected,
                                        onClick = { draft = draft.copy(activeModelId = preset.id) },
                                    )
                                    Column {
                                        Text(preset.label, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                        Text(
                                            "${preset.repo} • ~${preset.sizeGb} GB • " +
                                                if (downloaded) "Descargado ✔" else "Pendiente",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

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
                    }

                    OutlinedTextField(
                        value = draft.hfToken,
                        onValueChange = { draft = draft.copy(hfToken = it) },
                        label = { Text("HuggingFace Token (opcional)") },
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
