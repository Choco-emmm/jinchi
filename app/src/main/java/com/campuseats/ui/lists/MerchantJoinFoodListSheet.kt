package com.campuseats.ui.lists

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.campuseats.campus.containsFavorite
import com.campuseats.core.AppContainer
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.backup.displayTitle
import com.campuseats.ui.settings.FavoriteTargets
import com.campuseats.ui.settings.localFavorite

private fun merchantFavoriteItem(
    merchantId: String,
    merchantName: String,
    supplyMode: SupplyMode?,
    groupBuyInfo: String = "",
) = localFavorite(
    "merchant", merchantId, merchantName,
    supplyMode = supplyMode?.code.orEmpty(),
    groupBuyInfo = groupBuyInfo,
)

@Composable
internal fun MerchantFoodListMemberships(
    container: AppContainer,
    merchantId: String,
    merchantName: String,
    editing: Boolean,
    supplyMode: SupplyMode? = null,
) {
    if (editing) return
    val author by container.authorAccount.author.collectAsState()
    val owner = author?.id
    val memberships by produceState(emptyList<String>(), container, merchantId, owner) {
        val item = merchantFavoriteItem(merchantId, merchantName, supplyMode)
        value = container.campusListDraftStore.list().filter {
            (it.owner == null || it.owner == owner) && it.containsFavorite(item)
        }.map { it.displayTitle() }
    }
    if (memberships.isNotEmpty()) {
        Text("已加入 · ${memberships.joinToString("、")}", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun MerchantJoinFoodListSheet(
    container: AppContainer,
    merchantId: String,
    merchantName: String,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
    supplyMode: SupplyMode? = null,
    groupBuyInfo: String = "",
) {
    val author by container.authorAccount.author.collectAsState()
    FavoriteTargets(
        container, merchantFavoriteItem(merchantId, merchantName, supplyMode, groupBuyInfo),
        author?.id, onMessage, onDismiss,
    )
}
