package com.kaddie.app.ui.receipts

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.alpha
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.ui.prices.formatPrice
import java.io.File

private const val SUM_TOLERANCE = 0.05

private fun receiptCacheDir(context: android.content.Context) = File(context.cacheDir, "receipts")

/** Photographier ou importer un ticket : lecture par l'API, vérification ligne par ligne, puis enregistrement privé. */
@Composable
fun ReceiptScanScreen(viewModel: ReceiptScanViewModel, onBack: () -> Unit, onSaved: () -> Unit, onSignIn: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val stores by viewModel.stores.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingPhoto by rememberSaveable { mutableStateOf<Uri?>(null) }

    // Les photos prises avec l'appareil n'ont aucune raison de rester sur le téléphone.
    DisposableEffect(Unit) { onDispose { receiptCacheDir(context).listFiles()?.forEach { it.delete() } } }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        viewModel.onDocumentChosen(if (taken) pendingPhoto?.toString() else null)
    }
    val pickDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.onDocumentChosen(uri?.toString())
    }
    val photograph = {
        val dir = receiptCacheDir(context).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "ticket-${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingPhoto = uri
        takePicture.launch(uri)
    }

    LaunchedEffect(state) { if (state is ScanState.Saved) onSaved() }

    Scaffold(
        // Bord à bord : sans cela le clavier recouvre les champs en cours de saisie.
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text("Ajouter un ticket", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") }
                },
            )
        },
    ) { padding ->
        when (val s = state) {
            ScanState.Idle -> Column(Modifier.padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    "Photographiez ou importez un ticket de caisse (ou partagez-le vers Kaddie depuis l'application de l'enseigne) : les lignes sont lues automatiquement, vous les vérifiez, " +
                        "puis les prix payés alimentent vos comparaisons pour ce magasin.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(onClick = photograph, modifier = Modifier.fillMaxWidth()) { Text("Photographier le ticket") }
                OutlinedButton(onClick = { pickDocument.launch(arrayOf("image/*", "application/pdf")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Importer une photo ou un PDF")
                }
                Text(
                    "Le document est envoyé à un service d'analyse d'images (Amazon Bedrock, Europe) pour lire les lignes, puis n'est pas conservé. " +
                        "Seules les lignes que vous validez sont enregistrées, et elles restent privées.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is ScanState.Working -> Column(
                Modifier.padding(padding).padding(20.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                CircularProgressIndicator()
                Text(s.message, style = MaterialTheme.typography.bodyLarge)
            }
            is ScanState.Failed -> Column(Modifier.padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(s.error.message, style = MaterialTheme.typography.bodyLarge)
                if (s.error.needsSignIn) OutlinedButton(onClick = onSignIn) { Text("Se connecter") }
                Button(onClick = viewModel::retry) { Text("Réessayer") }
                OutlinedButton(onClick = viewModel::reset) { Text("Choisir un autre document") }
            }
            is ScanState.Review -> ReviewContent(s.value, stores, viewModel, onCancel = onBack, modifier = Modifier.padding(padding))
            ScanState.Saved -> Unit
        }
    }
}

@Composable
private fun ReviewContent(review: ReviewState, stores: List<PriceStore>, vm: ReceiptScanViewModel, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val sum = sumOfIncluded(review.lines)
    val ticketTotal = parseDecimal(review.ticketTotal)
    val mismatch = ticketTotal != null && kotlin.math.abs(sum - ticketTotal) > SUM_TOLERANCE
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    review.lines.firstOrNull { it.id == editing }?.let { line ->
        LineEditorDialog(line, vm, onClose = { editing = null })
    }

    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Vérifiez chaque ligne avant d'enregistrer : la lecture automatique peut se tromper.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val lineCount = review.lines.size
            Text(
                listOf("$lineCount ${if (lineCount > 1) "lignes lues" else "ligne lue"}", review.documentInfo).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        review.warnings.forEach { warning ->
            item(key = "warning-$warning") { Text(warning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        }
        item {
            Text("Magasin", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            if (stores.isEmpty()) {
                Text(
                    "Choisissez d'abord vos magasins (écran « Mes magasins ») : sans magasin, ce ticket ne sert à aucune comparaison.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                review.merchant?.let { Text("Ticket lu : $it", style = MaterialTheme.typography.bodySmall) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stores.forEach { store ->
                        FilterChip(
                            selected = review.storeId == store.id,
                            onClick = { vm.setStore(if (review.storeId == store.id) null else store.id) },
                            label = { Text(store.displayName) },
                        )
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = review.date,
                    onValueChange = vm::setDate,
                    label = { Text("Date (JJ/MM/AAAA)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = review.ticketTotal,
                    onValueChange = vm::setTicketTotal,
                    label = { Text("Total (€)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(0.7f),
                )
            }
        }
        item { HorizontalDivider() }
        items(review.lines, key = { it.id }) { line ->
            val summary = lineSummary(line)
            val dim = if (line.included) 1f else 0.45f
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { editing = line.id },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = line.included, onCheckedChange = { vm.setIncluded(line.id, it) })
                Column(Modifier.weight(1f).alpha(dim)) {
                    Text(line.label.ifBlank { "Produit sans nom" }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    summary.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Text(
                    summary.price?.let(::formatPrice) ?: "— €",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (summary.price == null && line.included) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 8.dp).alpha(dim),
                )
                IconButton(onClick = { editing = line.id }) { Icon(Icons.Filled.Edit, contentDescription = "Modifier la ligne") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
        item {
            TextButton(onClick = { vm.addLine()?.let { editing = it } }) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text("  Ajouter une ligne")
            }
        }
        item {
            Text(
                buildString {
                    append("Somme des lignes cochées : ${formatPrice(sum)}")
                    if (ticketTotal != null) append(" · total du ticket : ${formatPrice(ticketTotal)}")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (mismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (mismatch) Text("Les deux montants diffèrent : une ligne manque ou est fausse.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        item {
            review.formError?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            Button(onClick = vm::save, enabled = !review.saving, modifier = Modifier.fillMaxWidth()) {
                Text(if (review.saving) "Enregistrement…" else "Enregistrer le ticket")
            }
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Annuler") }
        }
    }
}

/** Édition d'une ligne dans une fenêtre dédiée : plus lisible qu'une rangée de champs serrés sur un petit écran. */
@Composable
private fun LineEditorDialog(line: EditableLine, vm: ReceiptScanViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Modifier la ligne") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = line.label,
                    onValueChange = { vm.setLabel(line.id, it) },
                    label = { Text("Produit") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = line.total,
                    onValueChange = { vm.setLineTotal(line.id, it) },
                    label = { Text("Montant payé (€)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = line.quantity,
                        onValueChange = { vm.setQuantity(line.id, it) },
                        label = { Text("Quantité") },
                        singleLine = true,
                        enabled = line.weight.isBlank(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = line.weight,
                        onValueChange = { vm.setWeight(line.id, it) },
                        label = { Text("Poids (kg)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "Le poids ne sert qu'aux produits vendus au poids (fruits, viande…). Le montant est celui payé pour toute la ligne.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
        dismissButton = {
            TextButton(onClick = { vm.removeLine(line.id); onClose() }) { Text("Supprimer la ligne", color = MaterialTheme.colorScheme.error) }
        },
    )
}
