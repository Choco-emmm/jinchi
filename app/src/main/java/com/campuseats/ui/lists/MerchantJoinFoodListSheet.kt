package com.campuseats.ui.lists

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.campuseats.campus.containsFavorite
import com.campuseats.core.AppContainer
import com.campuseats.storage.backup.displayTitle
import com.campuseats.ui.settings.FavoriteTargets
import com.campuseats.ui.settings.localFavorite

@Composable
internal fun MerchantFoodListMemberships(
    container: AppContainer,
    merchantId: String,
    merchantName: String,
    editing: Boolean,
) {
    if (editing) return
    val author by container.authorAccount.author.collectAsState()
    val owner = author?.id
    val memberships by produceState(emptyList<String>(), container, merchantId, owner) {
        val item = localFavorite("merchant", merchantId, merchantName)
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
) {
    val author by container.authorAccount.author.collectAsState()
    FavoriteTargets(
        container, localFavorite("merchant", merchantId, merchantName),
        author?.id, onMessage, onDismiss,
    )
}
