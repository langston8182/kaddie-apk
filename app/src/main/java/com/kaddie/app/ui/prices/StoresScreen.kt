package com.kaddie.app.ui.prices

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaddie.app.domain.price.PriceStore

private fun PriceStore.subtitle(): String = listOfNotNull(
    city,
    distanceKm?.let { "%.1f km".format(java.util.Locale.FRANCE, it) },
).joinToString(" · ")

/** Choix des magasins dont on compare les prix : recherche autour de soi (OpenStreetMap), sélection conservée sur le téléphone. */
@Composable
fun StoresScreen(viewModel: StoresViewModel, onBack: () -> Unit, onSignIn: () -> Unit, onOpenReceipts: () -> Unit = {}) {
    val selected by viewModel.selectedStores.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val radius by viewModel.radiusKm.collectAsStateWithLifecycle()
    val place by viewModel.place.collectAsStateWithLifecycle()
    var city by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.searchAround() else viewModel.onPermissionDenied()
    }
    val searchAround = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (granted) viewModel.searchAround() else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    Scaffold(
        // Bord à bord : sans cela le clavier recouvre la zone de saisie (comme l'écran d'une liste).
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text("Mes magasins", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            item {
                Text(
                    "Choisissez les magasins E.Leclerc, Carrefour et Super U dont vous voulez comparer les prix. " +
                        "Votre position approximative n'est envoyée que pendant la recherche et n'est pas enregistrée.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            item {
                TextButton(onClick = onOpenReceipts, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("Mes tickets de caisse")
                }
            }
            item { SectionTitle("Mes magasins (${selected.size})") }
            if (selected.isEmpty()) {
                item {
                    Text(
                        "Aucun magasin choisi.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            } else {
                items(selected, key = { "sel-${it.id}" }) { store ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(store.displayName, style = MaterialTheme.typography.bodyLarge)
                            store.city?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        IconButton(onClick = { viewModel.remove(store.id) }) {
                            Icon(Icons.Filled.Close, contentDescription = "Retirer ${store.displayName}")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }

            item { SectionTitle("Chercher des magasins") }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Rayon de recherche", style = MaterialTheme.typography.bodyMedium)
                    // Les puces passent à la ligne si l'écran est étroit ; leur texte ne se coupe jamais.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StoresViewModel.RADIUS_CHOICES_KM.forEach { km ->
                            FilterChip(
                                selected = radius == km,
                                onClick = { viewModel.setRadius(km) },
                                label = { Text("$km km", maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = city,
                    onValueChange = { city = it.take(60) },
                    label = { Text("Ville ou code postal") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { focus.clearFocus(); viewModel.searchCity(city) }) {
                            Icon(Icons.Filled.Search, contentDescription = "Chercher cette ville")
                        }
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); viewModel.searchCity(city) }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
            when (val p = place) {
                PlaceSearchState.Idle -> Unit
                PlaceSearchState.Searching -> item {
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.padding(4.dp))
                        Text("Recherche de la commune…")
                    }
                }
                is PlaceSearchState.Failed -> item {
                    Text(p.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                }
                is PlaceSearchState.Choose -> {
                    item {
                        Text(
                            "Plusieurs communes correspondent, choisissez :",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    }
                    items(p.places, key = { "place-${it.label}" }) { candidate ->
                        Text(
                            candidate.label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { viewModel.choosePlace(candidate) }
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
            item {
                Text(
                    "ou",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            item {
                val busy = search is StoreSearchState.Locating || search is StoreSearchState.Searching
                Button(
                    onClick = searchAround,
                    enabled = !busy,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Filled.MyLocation, contentDescription = null)
                    Text("  Chercher autour de moi")
                }
            }
            when (val s = search) {
                StoreSearchState.Idle -> Unit
                StoreSearchState.Locating, StoreSearchState.Searching -> item {
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.padding(4.dp))
                        Text(if (s == StoreSearchState.Locating) "Recherche de votre position…" else "Recherche des magasins… (jusqu'à quelques secondes)")
                    }
                }
                is StoreSearchState.Failed -> item {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text(s.error.message, style = MaterialTheme.typography.bodyLarge)
                        if (s.error.needsSignIn) TextButton(onClick = onSignIn) { Text("Se connecter") }
                    }
                }
                is StoreSearchState.Found -> {
                    item(key = "around") {
                        Text(
                            "Magasins autour de " + (s.around ?: "vous"),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                    s.warnings.forEach { warning ->
                        item(key = "warn-$warning") {
                            Text(
                                warning,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (s.stores.isEmpty()) {
                        item { Text("Aucun magasin trouvé dans ce rayon.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
                    }
                    items(s.stores, key = { "found-${it.id}" }) { store ->
                        val isSelected = selected.any { it.id == store.id }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = isSelected, onCheckedChange = { viewModel.toggle(store) })
                            Column(Modifier.weight(1f)) {
                                Text(store.displayName, style = MaterialTheme.typography.bodyLarge)
                                Text(store.subtitle(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "Les prix viennent des prospectus E.Leclerc du magasin et de relevés collaboratifs (Open Prices). " +
                        "La couverture est partielle : tous les produits n'ont pas de prix.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
    )
}
