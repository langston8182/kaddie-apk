package com.kaddie.app.ui.receipts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaddie.app.domain.receipt.SavedReceipt
import com.kaddie.app.ui.prices.formatDay
import com.kaddie.app.ui.prices.formatPrice

private fun SavedReceipt.title(storeNames: Map<String, String>): String =
    storeId?.let(storeNames::get) ?: merchant ?: "Ticket de caisse"

/** Tickets enregistrés : privés, servent uniquement à vos comparaisons. */
@Composable
fun ReceiptsScreen(viewModel: ReceiptsViewModel, onBack: () -> Unit, onAdd: () -> Unit, onSignIn: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val stores by viewModel.stores.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var toDelete by remember { mutableStateOf<SavedReceipt?>(null) }
    val storeNames = remember(stores) { stores.associate { it.id to it.displayName } }

    LaunchedEffect(viewModel) { viewModel.refresh() }
    LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }

    toDelete?.let { receipt ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Supprimer ce ticket ?") },
            text = { Text("${receipt.title(storeNames)} du ${formatDay(receipt.purchasedOn) ?: receipt.purchasedOn} ne servira plus à vos comparaisons.") },
            confirmButton = { TextButton(onClick = { viewModel.delete(receipt.id); toDelete = null }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Annuler") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mes tickets", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Les prix payés sur vos tickets apparaissent dans vos comparaisons, pour le magasin concerné. Ils sont visibles de vous seul.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Ajouter un ticket") }
                }
            }
            when (val s = state) {
                ReceiptsState.Loading -> item {
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.padding(4.dp))
                        Text("Chargement…")
                    }
                }
                is ReceiptsState.Failed -> item {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text(s.error.message, style = MaterialTheme.typography.bodyLarge)
                        if (s.error.needsSignIn) TextButton(onClick = onSignIn) { Text("Se connecter") }
                        else TextButton(onClick = viewModel::refresh) { Text("Réessayer") }
                    }
                }
                is ReceiptsState.Loaded -> {
                    if (s.receipts.isEmpty()) {
                        item { Text("Aucun ticket enregistré.", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge) }
                    }
                    items(s.receipts, key = { it.id }) { receipt ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(receipt.title(storeNames), style = MaterialTheme.typography.bodyLarge)
                                val count = receipt.lines.size
                                Text(
                                    listOfNotNull(
                                        formatDay(receipt.purchasedOn) ?: receipt.purchasedOn,
                                        "$count ${if (count > 1) "lignes" else "ligne"}",
                                        receipt.total?.let(::formatPrice),
                                        if (receipt.storeId == null) "sans magasin" else null,
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { toDelete = receipt }) { Icon(Icons.Filled.Delete, contentDescription = "Supprimer ce ticket") }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
}
