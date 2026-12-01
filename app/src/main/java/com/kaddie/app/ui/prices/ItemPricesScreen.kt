package com.kaddie.app.ui.prices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaddie.app.domain.price.OfferSelection
import com.kaddie.app.domain.price.PriceComparison

/** Prix d'un produit dans les magasins choisis : les équivalents d'abord, les produits seulement similaires à la demande. */
@Composable
fun ItemPricesScreen(
    viewModel: ItemPricesViewModel,
    onBack: () -> Unit,
    onOpenStores: () -> Unit,
    onSignIn: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val stores by viewModel.selectedStores.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var showSimilar by remember { mutableStateOf(false) }

    Scaffold(
        // Bord à bord : sans cela le clavier recouvre la zone de saisie (comme l'écran d'une liste).
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text("Comparer les prix", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") }
                },
                actions = {
                    IconButton(onClick = { viewModel.search(force = true) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Relire les sources")
                    }
                    IconButton(onClick = onOpenStores) { Icon(Icons.Filled.Store, contentDescription = "Mes magasins") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::onQueryChange,
                label = { Text("Produit (ex. steak haché 5%)") },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { focus.clearFocus(); viewModel.search() }) {
                        Icon(Icons.Filled.Search, contentDescription = "Rechercher")
                    }
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); viewModel.search() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (stores.isEmpty()) "Aucun magasin choisi" else stores.joinToString(", ") { it.displayName },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
                TextButton(onClick = onOpenStores) { Text("Modifier") }
            }

            when (val s = state) {
                ItemPricesState.Loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text("Interrogation des sources…", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
                ItemPricesState.NoStores -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Choisissez d'abord les magasins dont vous voulez comparer les prix.", style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = onOpenStores) { Text("Choisir mes magasins") }
                }
                is ItemPricesState.Failed -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.error.message, style = MaterialTheme.typography.bodyLarge)
                    if (s.error.needsSignIn) Button(onClick = onSignIn) { Text("Se connecter") } else TextButton(onClick = { viewModel.search() }) { Text("Réessayer") }
                }
                is ItemPricesState.Loaded -> Results(s.comparison, viewModel, showSimilar, onToggleSimilar = { showSimilar = !showSimilar })
            }
        }
    }
}

@Composable
private fun Results(comparison: PriceComparison, viewModel: ItemPricesViewModel, showSimilar: Boolean, onToggleSimilar: () -> Unit) {
    val stores by viewModel.selectedStores.collectAsStateWithLifecycle()
    val storeName = { id: String -> stores.firstOrNull { it.id == id }?.displayName ?: id }
    val (comparable, others) = comparison.offers.partition { it.match.isComparable }
    val cheapest = OfferSelection.cheapest(comparison.offers)

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        comparable.isNotEmpty() -> "${comparable.size} résultat(s) équivalent(s)" + (comparison.categoryLabel?.let { " · $it" } ?: "")
                        others.isNotEmpty() -> "Aucun produit équivalent, seulement des produits similaires"
                        else -> "Aucun prix trouvé pour « ${comparison.query} »"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                if (comparison.partial) {
                    Text(
                        "Résultat incomplet : certaines sources n'ont pas pu être consultées.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                comparison.cheapestExplanation?.takeIf { cheapest != null }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(comparable, key = { it.id }) { offer ->
            OfferCard(
                offer = offer,
                storeLabel = storeName(offer.storeId),
                isCheapest = offer.id == cheapest?.id,
                estimate = estimateFor(offer, viewModel),
            )
        }
        if (others.isNotEmpty()) {
            item {
                TextButton(onClick = onToggleSimilar) {
                    Text(if (showSimilar) "Masquer les produits similaires" else "Voir les produits similaires (${others.size})")
                }
            }
            if (showSimilar) {
                items(others, key = { "sim-${it.id}" }) { offer ->
                    OfferCard(offer = offer, storeLabel = storeName(offer.storeId), isCheapest = false, estimate = null)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SourcesNote(comparison.sources)
                Text(PRICE_DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun estimateFor(offer: com.kaddie.app.domain.price.PriceOffer, viewModel: ItemPricesViewModel): String? {
    val quantity = viewModel.quantity ?: return null
    val unit = viewModel.unit ?: return null
    return estimateLabel(offer, quantity, unit, wanted = "votre quantité")
}
