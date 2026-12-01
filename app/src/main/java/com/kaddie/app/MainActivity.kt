package com.kaddie.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.kaddie.app.data.auth.SignInCancelledException
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.runtime.LaunchedEffect
import com.kaddie.app.domain.receipt.isShareableReceiptType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import android.net.Uri
import com.kaddie.app.domain.model.MeasureUnit
import com.kaddie.app.ui.detail.ListDetailScreen
import com.kaddie.app.ui.detail.ListDetailViewModel
import com.kaddie.app.ui.prices.ItemPricesScreen
import com.kaddie.app.ui.prices.ItemPricesViewModel
import com.kaddie.app.ui.prices.ListPricesScreen
import com.kaddie.app.ui.prices.ListPricesViewModel
import com.kaddie.app.ui.prices.StoresScreen
import com.kaddie.app.ui.receipts.ReceiptScanScreen
import com.kaddie.app.ui.receipts.ReceiptScanViewModel
import com.kaddie.app.ui.receipts.ReceiptsScreen
import com.kaddie.app.ui.receipts.ReceiptsViewModel
import com.kaddie.app.ui.prices.StoresViewModel
import com.kaddie.app.ui.templates.TemplatesScreen
import com.kaddie.app.ui.templates.TemplatesViewModel
import com.kaddie.app.ui.lists.ListsScreen
import com.kaddie.app.ui.lists.ListsViewModel
import com.kaddie.app.ui.theme.KaddieTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as KaddieApplication).container
        // Après une rotation, l'intent d'origine est rejoué : le document n'a déjà plus à être traité.
        if (savedInstanceState == null) offerSharedReceipt(intent)
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            KaddieTheme(settings) {
                KaddieNavHost(container)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        offerSharedReceipt(intent)
    }

    /** Ticket partagé depuis une autre application (PDF ou image) : transmis à l'écran d'ajout de ticket. */
    private fun offerSharedReceipt(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || !isShareableReceiptType(intent.type)) return
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (uri != null) (application as KaddieApplication).container.incomingDocuments.offer(uri.toString())
    }
}

@Composable
private fun KaddieNavHost(container: AppContainer) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val syncState by container.syncManager.uiState.collectAsStateWithLifecycle()
    val user by container.authRepository.currentUser.collectAsStateWithLifecycle()

    val signInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        scope.launch {
            container.authRepository.completeSignIn(result.data)
                .onSuccess { container.syncManager.syncNow() }
                .onFailure {
                    if (it !is SignInCancelledException) {
                        Toast.makeText(context, it.message ?: "Connexion impossible", Toast.LENGTH_LONG).show()
                    }
                }
        }
    }
    val signIn = {
        try {
            signInLauncher.launch(container.authRepository.createSignInIntent())
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Aucun navigateur disponible pour se connecter", Toast.LENGTH_LONG).show()
        }
    }
    val signOut = {
        scope.launch {
            container.authRepository.signOut()
            try {
                context.startActivity(container.authRepository.createSignOutIntent())
            } catch (e: ActivityNotFoundException) {
                // Signed out locally anyway; only the hosted-UI session cookie remains.
            }
        }
        Unit
    }
    // Un ticket partagé depuis une autre application ouvre directement l'écran d'ajout.
    val sharedReceipt by container.incomingDocuments.pending.collectAsStateWithLifecycle()
    LaunchedEffect(sharedReceipt) {
        if (sharedReceipt != null) navController.navigate("receipt-scan") { launchSingleTop = true }
    }
    // While signed out, the indicator doubles as a sign-in shortcut.
    val syncNow = { if (user == null) signIn() else container.syncManager.syncNow() }

    NavHost(navController = navController, startDestination = "lists") {
        composable("lists") {
            val vm: ListsViewModel = viewModel(
                factory = viewModelFactory { initializer { ListsViewModel(container.shoppingLists, container.templates) } },
            )
            ListsScreen(
                viewModel = vm,
                settings = settings,
                syncState = syncState,
                onSyncNow = syncNow,
                user = user,
                onSignIn = signIn,
                onSignOut = signOut,
                onThemeMode = container.settings::setThemeMode,
                onDynamicColor = container.settings::setDynamicColor,
                onOpenList = { id -> navController.navigate("list/$id") },
                onOpenTemplates = { navController.navigate("templates") },
                onOpenStores = { navController.navigate("stores") },
            )
        }
        composable("templates") {
            val vm: TemplatesViewModel = viewModel(
                factory = viewModelFactory { initializer { TemplatesViewModel(container.templates, container.matching) } },
            )
            TemplatesScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
        composable(
            route = "list/{listId}",
            arguments = listOf(navArgument("listId") { type = NavType.StringType }),
        ) { entry ->
            val listId = requireNotNull(entry.arguments?.getString("listId"))
            val vm: ListDetailViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ListDetailViewModel(listId, container.shoppingLists, container.matching, container.addItem, container.templates)
                    }
                },
            )
            ListDetailScreen(
                viewModel = vm,
                syncState = syncState,
                onSyncNow = syncNow,
                groupByCategory = settings.groupByCategory,
                onGroupByCategory = container.settings::setGroupByCategory,
                onBack = { navController.popBackStack() },
                onComparePrices = { navController.navigate("list-prices/$listId") },
                onCompareItem = { item -> navController.navigate(itemPricesRoute(item.name, item.remainingQuantity, item.unit)) },
            )
        }
        composable("stores") {
            val vm: StoresViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { StoresViewModel(container.selectedStores, container.priceRemote, container.locationProvider, container.placeGeocoder) }
                },
            )
            StoresScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onSignIn = { signIn() },
                onOpenReceipts = { navController.navigate("receipts") },
            )
        }
        composable("receipts") {
            val vm: ReceiptsViewModel = viewModel(
                factory = viewModelFactory { initializer { ReceiptsViewModel(container.receiptRemote, container.selectedStores) } },
            )
            ReceiptsScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onAdd = { navController.navigate("receipt-scan") },
                onSignIn = { signIn() },
            )
        }
        composable("receipt-scan") {
            val vm: ReceiptScanViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { ReceiptScanViewModel(container.receiptRemote, container.receiptDocuments, container.selectedStores) }
                },
            )
            val sharedDocument by container.incomingDocuments.pending.collectAsStateWithLifecycle()
            LaunchedEffect(sharedDocument) {
                container.incomingDocuments.take()?.let(vm::onDocumentChosen)
            }
            ReceiptScanScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onSaved = { navController.popBackStack() },
                onSignIn = { signIn() },
            )
        }
        composable(
            route = "price/{query}?qty={qty}&unit={unit}",
            arguments = listOf(
                navArgument("query") { type = NavType.StringType },
                navArgument("qty") { type = NavType.StringType; defaultValue = "" },
                navArgument("unit") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            val query = entry.arguments?.getString("query").orEmpty()
            val quantity = entry.arguments?.getString("qty")?.toDoubleOrNull()
            val unit = entry.arguments?.getString("unit")?.takeIf { it.isNotEmpty() }?.let(MeasureUnit::fromCode)
            val vm: ItemPricesViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { ItemPricesViewModel(query, quantity, unit, container.selectedStores, container.priceRemote) }
                },
            )
            ItemPricesScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onOpenStores = { navController.navigate("stores") },
                onSignIn = { signIn() },
            )
        }
        composable(
            route = "list-prices/{listId}",
            arguments = listOf(navArgument("listId") { type = NavType.StringType }),
        ) { entry ->
            val listId = requireNotNull(entry.arguments?.getString("listId"))
            val vm: ListPricesViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { ListPricesViewModel(listId, container.shoppingLists, container.selectedStores, container.compareList) }
                },
            )
            ListPricesScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onOpenStores = { navController.navigate("stores") },
                onOpenItem = { row -> navController.navigate(itemPricesRoute(row.item.name, row.item.quantity, row.item.unit)) },
                onSignIn = { signIn() },
            )
        }
    }
}

/** Route de la comparaison d'un produit ; la quantité et l'unité servent à estimer le coût. */
private fun itemPricesRoute(name: String, quantity: Double, unit: MeasureUnit): String =
    "price/${Uri.encode(name)}?qty=${quantity}&unit=${unit.name}"
