package com.kaddie.app.ui.prices

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kaddie.app.domain.price.MatchLevel
import com.kaddie.app.domain.price.OfferPromotion
import com.kaddie.app.domain.price.PriceOffer
import com.kaddie.app.domain.price.SourceReport
import com.kaddie.app.domain.price.SourceStatus

/** Ouvre la page qui permet de vérifier un prix (prospectus, relevé Open Prices). */
fun openSource(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Aucun navigateur disponible", Toast.LENGTH_LONG).show()
    }
}

@Composable
fun Tag(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(8.dp), modifier = modifier) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

@Composable
private fun PromotionLine(promotion: OfferPromotion) {
    if (promotion.applied) {
        Text(
            "✓ Remise incluse dans le prix : ${promotion.label}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    } else {
        val why = promotion.reason?.explanation
        Text(
            "Non incluse : ${promotion.label}" + (why?.let { " — $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Une offre : prix payé (après les seules remises immédiates), prix au kilo/litre/unité, promotions non incluses
 * et surtout sa source avec sa date ou sa période de validité.
 */
@Composable
fun OfferCard(
    offer: PriceOffer,
    storeLabel: String,
    isCheapest: Boolean,
    estimate: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isCheapest) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (isCheapest) {
                Text("Le moins cher", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            Text(offer.name, style = MaterialTheme.typography.titleMedium)
            val detail = listOfNotNull(offer.brand, formatOfferQuantity(offer)).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(storeLabel, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(formatPrice(offer.effectivePrice), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                if (offer.hasDiscount) {
                    Text(
                        formatPrice(offer.regularPrice),
                        style = MaterialTheme.typography.bodyMedium,
                        textDecoration = TextDecoration.LineThrough,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    offer.normalized?.let { Text(formatNormalized(it), style = MaterialTheme.typography.titleMedium) }
                }
            }
            estimate?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (offer.match != MatchLevel.EQUIVALENT && offer.match != MatchLevel.IDENTICAL) {
                    Tag(offer.match.label, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                }
                if (offer.isStale) Tag("Relevé ancien", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                if (offer.isDoubtful) {
                    Tag("Prix douteux : quantité probablement erronée", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                }
            }
            offer.promotions.forEach { PromotionLine(it) }
            Text(sourceLine(offer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            offer.sourceUrl?.let { url ->
                TextButton(onClick = { openSource(context, url) }) { Text("Voir la source") }
            }
        }
    }
}

/** Les sources qui n'ont pas répondu : un prix manquant n'est jamais présenté comme un prix absent. */
@Composable
fun SourcesNote(sources: List<SourceReport>, modifier: Modifier = Modifier) {
    val unavailable = sources.filter { it.status == SourceStatus.UNAVAILABLE || it.status == SourceStatus.TIMEOUT || it.status == SourceStatus.ERROR }
        .map { it.label }.distinct()
    val empty = sources.filter { it.status == SourceStatus.EMPTY }.map { it.label }.distinct()
    if (unavailable.isEmpty() && empty.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (unavailable.isNotEmpty()) {
            Text(
                "Non consultées ou indisponibles : ${unavailable.joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (empty.isNotEmpty()) {
            Text(
                "Sans résultat pour ce produit : ${empty.joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

const val PRICE_DISCLAIMER =
    "Prix indicatifs issus des prospectus des enseignes et de relevés collaboratifs : vérifiez-les en magasin."
