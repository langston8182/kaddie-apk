package com.kaddie.app.ui.prices

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaddie.app.domain.price.CompareListUseCase
import com.kaddie.app.domain.price.ItemPriceOutcome
import com.kaddie.app.domain.price.OfferSelection
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.ui.components.formatQuantityWithUnit

/**
 * « Comparer ma liste » : pour chaque produit restant à acheter, le moins cher de chaque magasin choisi. Pas de total :
 * la couverture des prix est partielle, un total de produits manquants serait trompeur.
 */
@Composable
fun ListPricesScreen(
    viewModel: ListPricesViewModel,
    onBack: () -> Unit,
    onOpenStores: () -> Unit,
    onOpenItem: (ListPriceRow) -> Unit,
    onSignIn: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val stores by viewModel.selectedStores.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Prix de ma liste", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") }
                },
                actions = {
                    IconButton(onClick = { viewModel.start(force = true) }, enabled = !state.running) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Relire les sources")
                    }
                    IconButton(onClick = onOpenStores) { Icon(Icons.Filled.Store, contentDescription = "Mes magasins") }
                },
            )
        },
    ) { padding ->
        when {
            state.noStores -> Column(Modifier.fillMaxSize().padding(padding).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Choisissez d'abord les magasins dont vous voulez comparer les prix.", style = MaterialTheme.typography.bodyLarge)
                Button(onClick = onOpenStores) { Text("Choisir mes magasins") }
            }
            state.loadingItems -> Column(Modifier.fillMaxSize().padding(padding), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
            }
            state.rows.isEmpty() -> Text(
                "Tout est déjà dans le panier : aucun produit à comparer.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(padding).padding(24.dp),
            )
            else -> LazyColumn(
                Modifier.padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Summary(state, stores, onSignIn) }
                items(state.rows, key = { it.item.id }) { row ->
                    ItemCard(row, stores, onClick = { onOpenItem(row) })
                }
                item {
                    Text(PRICE_DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Summary(state: ListPricesState, stores: List<PriceStore>, onSignIn: () -> Unit) {
    val done = state.rows.count { it.outcome != null }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.running) {
            Text("Comparaison en cours… $done / ${state.rows.size}", style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(progress = { if (state.rows.isEmpty()) 0f else done.toFloat() / state.rows.size }, modifier = Modifier.fillMaxWidth())
        } else {
            Text("Couverture des prix", style = MaterialTheme.typography.titleMedium)
        }
        stores.forEach { store ->
            val found = state.rows.count { row ->
                val offers = (row.outcome as? ItemPriceOutcome.Done)?.comparison?.offers.orEmpty()
                OfferSelection.cheapestByStore(offers).containsKey(store.id)
            }
            Text(
                "${store.displayName} : $found produit(s) sur ${state.rows.size} avec un prix équivalent",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (state.notCompared > 0) {
            Text(
                "${state.notCompared} produit(s) non comparés (limite de ${CompareListUseCase.MAX_ITEMS} par comparaison) : comparez-les un par un.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.needsSignIn) {
            Text("Connectez-vous pour comparer les prix.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Button(onClick = onSignIn) { Text("Se connecter") }
        }
    }
}

@Composable
private fun ItemCard(row: ListPriceRow, stores: List<PriceStore>, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.item.name, style = MaterialTheme.typography.titleMedium)
            Text(
                formatQuantityWithUnit(row.item.quantity, row.item.unit),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (val outcome = row.outcome) {
                null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp)
                    Text("En attente…", style = MaterialTheme.typography.bodyMedium)
                }
                ItemPriceOutcome.Skipped -> Text("Non interrogé", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                is ItemPriceOutcome.Failed -> Text(describePriceError(outcome.error).message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                is ItemPriceOutcome.Done -> {
                    val offers = outcome.comparison.offers
                    val byStore = OfferSelection.cheapestByStore(offers)
                    val best = OfferSelection.cheapest(offers)
                    stores.forEachIndexed { index, store ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        val offer = byStore[store.id]
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(store.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                if (offer != null) {
                                    Text(
                                        formatPrice(offer.effectivePrice),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (offer.id == best?.id) FontWeight.Bold else FontWeight.Normal,
                                        color = if (offer.id == best?.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            if (offer == null) {
                                val similar = OfferSelection.similarCount(offers, store.id)
                                Text(
                                    if (similar > 0) "Pas d'équivalent exact ($similar produit(s) similaire(s))" else "Aucun prix trouvé",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                val lot = formatOfferQuantity(offer)?.takeIf { it.startsWith("lot") }
                                Text(
                                    if (lot != null) "${offer.name} ($lot)" else offer.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                )
                                val detail = listOfNotNull(
                                    formatOfferQuantity(offer)?.takeIf { lot == null },
                                    offer.normalized?.let { formatNormalized(it) },
                                    estimateLabel(offer, row.item.quantity, row.item.unit, formatQuantityWithUnit(row.item.quantity, row.item.unit)),
                                    if (offer.id == best?.id) "le moins cher" else null,
                                    if (offer.isStale) "relevé ancien" else null,
                                ).joinToString(" · ")
                                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
                                Text(sourceLine(offer), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            TextButton(onClick = onClick) { Text("Voir le détail") }
        }
    }
}
