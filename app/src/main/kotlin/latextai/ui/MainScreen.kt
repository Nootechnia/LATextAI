package latextai.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import latextai.config.InferenceMode

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun MainScreen(vm: AppViewModel) {
    val clipboard = LocalClipboardManager.current

    val dropTarget = remember(vm) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val transferable = event.awtTransferable
                return runCatching {
                    if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return false
                    @Suppress("UNCHECKED_CAST")
                    val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File>
                    if (files.isEmpty()) return false
                    vm.addImages(files.map { it.toPath() })
                    true
                }.getOrDefault(false)
            }
        }
    }

    Scaffold(
        modifier = Modifier.dragAndDropTarget(
            shouldStartDragAndDrop = { true },
            target = dropTarget,
        ),
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("LATextAI", fontWeight = FontWeight.Bold)
                        val modeLabel = if (vm.config.mode == InferenceMode.LOCAL) {
                            "Local: ${vm.config.activePreset().id}"
                        } else {
                            "${vm.config.provider.label}: ${vm.config.remoteModel}"
                        }
                        AssistChip(
                            onClick = { vm.showSettings = true },
                            label = { Text(modeLabel, fontSize = 12.sp) },
                        )
                        AssistChip(
                            onClick = { vm.showSettings = true },
                            label = { Text(vm.config.layoutMode.label, fontSize = 11.sp) },
                        )
                    }
                },
                actions = {
                    OutlinedButton(
                        onClick = { vm.addImages(pickImageFiles()) },
                        enabled = !vm.isBusy,
                        modifier = Modifier.padding(end = 6.dp),
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Subir imágenes")
                    }

                    Button(
                        onClick = { vm.transcribeAndCompile() },
                        enabled = !vm.isBusy && vm.pages.isNotEmpty(),
                        modifier = Modifier.padding(end = 6.dp),
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Transcribir → LaTeX + PDF")
                    }

                    if (vm.isBusy) {
                        IconButton(onClick = { vm.cancelActiveTask() }) {
                            Icon(Icons.Default.Stop, contentDescription = "Cancelar")
                        }
                    }

                    IconButton(onClick = { vm.showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Configuración")
                    }

                    IconButton(onClick = { vm.toggleTheme() }) {
                        Icon(
                            if (vm.config.darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "Tema",
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth()) {
                    if (vm.lastError.isNotBlank()) {
                        ErrorBanner(
                            text = vm.lastError,
                            onCopy = { clipboard.setText(AnnotatedString(vm.lastError)) },
                            onOpenLog = { vm.openLog() },
                            onDismiss = { vm.dismissError() },
                        )
                    }
                    if (vm.isBusy) {
                        val frac = vm.progressFraction
                        if (frac != null) {
                            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SelectionContainer(Modifier.weight(1f)) {
                            Text(vm.statusMessage, fontSize = 12.sp, maxLines = 2)
                        }
                        Text(
                            "Almacenamiento local: .local/",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Panel 1: Imagen del manuscrito
            ManuscriptPane(
                vm = vm,
                modifier = Modifier.weight(0.95f).fillMaxHeight(),
            )

            // Panel 2: Editor de código LaTeX
            LatexCodePane(
                vm = vm,
                onCopy = { clipboard.setText(AnnotatedString(vm.latexCode)) },
                modifier = Modifier.weight(1.1f).fillMaxHeight(),
            )

            // Panel 3: Visor del PDF resultante
            PdfPreviewPane(
                vm = vm,
                modifier = Modifier.weight(1.1f).fillMaxHeight(),
            )
        }
    }

    if (vm.showSettings) {
        SettingsDialog(vm = vm, onDismiss = { vm.showSettings = false })
    }
}

@Composable
private fun ManuscriptPane(vm: AppViewModel, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        tonalElevation = 2.dp,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("1. Manuscrito (${vm.pages.size} pág.)", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (vm.pages.size > 1) {
                        TextButton(onClick = { vm.sortPagesByName() }, enabled = !vm.isBusy) {
                            Text("Orden A-Z", fontSize = 12.sp)
                        }
                    }
                    if (vm.pages.isNotEmpty()) {
                        TextButton(onClick = { vm.clearPages() }, enabled = !vm.isBusy) {
                            Text("Limpiar", fontSize = 12.sp)
                        }
                    }
                    TextButton(onClick = { vm.addImages(pickImageFiles()) }, enabled = !vm.isBusy) {
                        Text("+ Páginas", fontSize = 12.sp)
                    }
                }
            }

            if (vm.pages.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 176.dp)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small)
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    itemsIndexed(vm.pages, key = { _, p -> p.id }) { idx, page ->
                        val selected = page.id == vm.selectedPageId
                        Surface(
                            tonalElevation = if (selected) 6.dp else 1.dp,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = MaterialTheme.shapes.small,
                                )
                                .clickable { vm.selectPage(page.id) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Image(
                                    bitmap = page.bitmap,
                                    contentDescription = "Miniatura página ${idx + 1}",
                                    modifier = Modifier.size(34.dp, 42.dp),
                                    contentScale = ContentScale.Crop,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Pág. ${idx + 1} • ${page.path.fileName}",
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                    )
                                    val stateLabel = when (page.state) {
                                        PageState.PENDING -> "Pendiente"
                                        PageState.RUNNING -> "Transcribiendo…"
                                        PageState.DONE -> "Listo ✔"
                                        PageState.ERROR -> "Error"
                                    }
                                    Text(
                                        stateLabel,
                                        fontSize = 10.sp,
                                        color = if (page.state == PageState.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { vm.movePage(page.id, -1) },
                                    enabled = !vm.isBusy && idx > 0,
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Default.ArrowUpward, contentDescription = "Subir", modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { vm.movePage(page.id, +1) },
                                    enabled = !vm.isBusy && idx < vm.pages.lastIndex,
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Default.ArrowDownward, contentDescription = "Bajar", modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { vm.removePage(page.id) },
                                    enabled = !vm.isBusy,
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Quitar", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small)
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val activePage = vm.selectedPage
                if (activePage != null) {
                    val activeIndex = vm.pages.indexOfFirst { it.id == activePage.id } + 1
                    Box(Modifier.fillMaxSize()) {
                        Image(
                            bitmap = activePage.bitmap,
                            contentDescription = "Vista previa de página $activeIndex",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.88f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    "Pág. $activeIndex/${vm.pages.size} • ${activePage.path.fileName}",
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                                IconButton(
                                    onClick = { vm.rotatePage(activePage.id, -90) },
                                    enabled = !vm.isBusy,
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.RotateLeft, contentDescription = "Rotar 90° izquierda", modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { vm.rotatePage(activePage.id, +90) },
                                    enabled = !vm.isBusy,
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Rotar 90° derecha", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Default.Image,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Arrastrá una o más imágenes acá\no usá 'Subir imágenes'",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = vm.extraInstruction,
                    onValueChange = { vm.extraInstruction = it },
                    label = { Text("Indicaciones extra para la IA (opcional)") },
                    placeholder = { Text("Ej: transcribí en español y usá align*") },
                    supportingText = { Text("Se envían junto con las páginas al transcribir", fontSize = 10.sp) },
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                FilledTonalIconButton(
                    onClick = { vm.transcribeAndCompile() },
                    enabled = !vm.isBusy && vm.pages.isNotEmpty(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Enviar indicaciones y transcribir")
                }
            }
        }
    }
}

@Composable
private fun LatexCodePane(
    vm: AppViewModel,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboardManager = LocalClipboardManager.current
    Surface(
        modifier = modifier,
        tonalElevation = 2.dp,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("2. Código LaTeX", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copiar LaTeX", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { saveFile("manuscrito.tex")?.let(vm::exportTex) }) {
                        Icon(Icons.Default.Save, contentDescription = "Guardar .tex", modifier = Modifier.size(18.dp))
                    }
                    FilledTonalButton(
                        onClick = { vm.compileLatex() },
                        enabled = !vm.isBusy && vm.latexCode.isNotBlank(),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Compilar PDF")
                    }
                }
            }

            val vScroll = rememberScrollState()
            val hScroll = rememberScrollState()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small)
                    .padding(10.dp)
                    .verticalScroll(vScroll)
                    .horizontalScroll(hScroll),
            ) {
                BasicTextField(
                    value = vm.latexCode,
                    onValueChange = { vm.latexCode = it },
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxSize().defaultMinSize(minWidth = 420.dp, minHeight = 400.dp),
                )
            }

            if (vm.compileError.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp),
                ) {
                    Row(
                        Modifier.padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            Text(
                                text = vm.compileError,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        }
                        FilledTonalButton(
                            onClick = { vm.repairLatexWithAi() },
                            enabled = !vm.isBusy,
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reparar con IA", fontSize = 11.sp)
                        }
                        IconButton(onClick = { clipboardManager.setText(AnnotatedString(vm.compileError)) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copiar error", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPreviewPane(vm: AppViewModel, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        tonalElevation = 2.dp,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("3. PDF Resultante (${vm.pdfPages.size} pág.)", fontWeight = FontWeight.SemiBold)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = { vm.pdfZoom = (vm.pdfZoom - 0.15f).coerceAtLeast(0.5f) }) {
                        Icon(Icons.Default.ZoomOut, contentDescription = "Alejar", modifier = Modifier.size(18.dp))
                    }
                    Text("${(vm.pdfZoom * 100).toInt()}%", fontSize = 12.sp)
                    IconButton(onClick = { vm.pdfZoom = (vm.pdfZoom + 0.15f).coerceAtMost(2.5f) }) {
                        Icon(Icons.Default.ZoomIn, contentDescription = "Acercar", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { saveFile("manuscrito.pdf")?.let(vm::exportPdf) },
                        enabled = vm.currentPdfFile != null,
                    ) {
                        Icon(Icons.Default.Download, contentDescription = "Guardar PDF", modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { vm.openExternalPdf() },
                        enabled = vm.currentPdfFile != null,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Abrir PDF", modifier = Modifier.size(18.dp))
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                if (vm.pdfPages.isEmpty()) {
                    Text(
                        "Todavía no hay PDF compilado.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        vm.pdfPages.forEachIndexed { idx, pageBitmap ->
                            Surface(shadowElevation = 4.dp) {
                                Image(
                                    bitmap = pageBitmap,
                                    contentDescription = "Página ${idx + 1}",
                                    modifier = Modifier.width((460 * vm.pdfZoom).dp),
                                    contentScale = ContentScale.FillWidth,
                                )
                            }
                            Text(
                                "Página ${idx + 1} de ${vm.pdfPages.size}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Usa JFileChooser (Swing, L&F Metal) en vez del FileDialog nativo GTK, que falla con libfreetype. */
private fun pickImageFiles(): List<Path> {
    val chooser = JFileChooser().apply {
        dialogTitle = "Seleccionar imágenes del manuscrito"
        isMultiSelectionEnabled = true
        isAcceptAllFileFilterUsed = true
        fileFilter = FileNameExtensionFilter(
            "Imágenes (png, jpg, jpeg, webp, bmp, gif)",
            *AppViewModel.SUPPORTED_IMAGE_EXTS.toTypedArray(),
        )
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
        chooser.selectedFiles.map { it.toPath() }
    } else {
        emptyList()
    }
}

private fun saveFile(defaultName: String): Path? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Guardar archivo"
        selectedFile = File(defaultName)
    }
    return if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
        chooser.selectedFile?.toPath()
    } else {
        null
    }
}

@Composable
private fun ErrorBanner(
    text: String,
    onCopy: () -> Unit,
    onOpenLog: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Ocurrió un error (podés seleccionar y copiar el texto)",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = onCopy) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copiar error", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = onOpenLog) { Text("Abrir log", fontSize = 12.sp) }
                    TextButton(onClick = onDismiss) { Text("Cerrar", fontSize = 12.sp) }
                }
            }
            SelectionContainer(Modifier.fillMaxWidth().heightIn(max = 170.dp).verticalScroll(rememberScrollState())) {
                Text(
                    text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}
