package com.kaddie.app.data.price

import android.content.Context
import com.kaddie.app.data.remote.KaddieApiFactory
import com.kaddie.app.domain.price.PriceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Stockage d'une chaîne (SharedPreferences en production, mémoire dans les tests). */
interface StringPreference {
    fun read(): String?
    fun write(value: String)
}

class SharedPrefsStringPreference(context: Context, private val key: String) : StringPreference {
    private val prefs = context.getSharedPreferences("kaddie_prices", Context.MODE_PRIVATE)
    override fun read(): String? = prefs.getString(key, null)
    override fun write(value: String) = prefs.edit().putString(key, value).apply()
}

@Serializable
private data class StoredStore(val id: String, val chainLabel: String, val name: String, val city: String? = null)

/**
 * Magasins dont l'utilisateur veut comparer les prix. Conservés sur le téléphone : l'API Komparo n'a pas besoin de
 * les connaître, et la liste fonctionne hors connexion. Au plus [MAX_STORES] (limite d'une comparaison côté API).
 */
class SelectedStoresRepository(private val storage: StringPreference) {
    private val serializer = ListSerializer(StoredStore.serializer())
    private val _stores = MutableStateFlow(load())
    val stores: StateFlow<List<PriceStore>> = _stores.asStateFlow()

    fun isSelected(id: String): Boolean = _stores.value.any { it.id == id }

    /** Ajoute ou retire le magasin. Renvoie faux si la limite est atteinte (le magasin n'est alors pas ajouté). */
    fun toggle(store: PriceStore): Boolean {
        val current = _stores.value
        val updated = if (current.any { it.id == store.id }) {
            current.filterNot { it.id == store.id }
        } else {
            if (current.size >= MAX_STORES) return false
            current + store.copy(distanceKm = null)
        }
        save(updated)
        return true
    }

    fun remove(id: String) = save(_stores.value.filterNot { it.id == id })

    private fun save(list: List<PriceStore>) {
        _stores.value = list
        storage.write(KaddieApiFactory.json.encodeToString(serializer, list.map { StoredStore(it.id, it.chainLabel, it.name, it.city) }))
    }

    private fun load(): List<PriceStore> {
        val raw = storage.read() ?: return emptyList()
        return runCatching { KaddieApiFactory.json.decodeFromString(serializer, raw) }
            .getOrDefault(emptyList())
            .map { PriceStore(it.id, it.chainLabel, it.name, it.city) }
            .take(MAX_STORES)
    }

    companion object {
        const val MAX_STORES = 10
    }
}
