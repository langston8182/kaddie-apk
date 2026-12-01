package com.kaddie.app.ui.receipts

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
                    "Photographiez ou importez un ticket de caisse : les lignes sont lues automatiquement, vous les vérifiez, " +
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
                if (s.error.needsSignIn) Button(onClick = onSignIn) { Text("Se connecter") }
                OutlinedButton(onClick = viewModel::reset) { Text("Réessayer") }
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

    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Vérifiez chaque ligne avant d'enregistrer : la lecture automatique peut se tromper.",
                style = MaterialTheme.typography.bodyMedium,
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = line.included, onCheckedChange = { vm.setIncluded(line.id, it) })
                    OutlinedTextField(
                        value = line.label,
                        onValueChange = { vm.setLabel(line.id, it) },
                        label = { Text("Produit") },
                        enabled = line.included,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(Modifier.padding(start = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = line.quantity,
                        onValueChange = { vm.setQuantity(line.id, it) },
                        label = { Text("Qté") },
                        singleLine = true,
                        enabled = line.included && line.weight.isBlank(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(72.dp),
                    )
                    OutlinedTextField(
                        value = line.weight,
                        onValueChange = { vm.setWeight(line.id, it) },
                        label = { Text("Poids kg") },
                        singleLine = true,
                        enabled = line.included,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = line.total,
                        onValueChange = { vm.setLineTotal(line.id, it) },
                        label = { Text("Payé €") },
                        singleLine = true,
                        enabled = line.included,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        item { TextButton(onClick = vm::addLine) { Text("Ajouter une ligne") } }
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
