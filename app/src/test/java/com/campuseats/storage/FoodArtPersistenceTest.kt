package com.campuseats.storage

import com.campuseats.foodart.*
import com.campuseats.storage.backup.PersonalPreferencesBackupStore
import com.campuseats.testutil.TestFixtures
import kotlinx.coroutines.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FoodArtPersistenceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun restartPrivateBatchIsolationIndependentResetAndUnknownBackupKey() = runBlocking {
        val item = FoodArtInput(item = "吐司", merchantId = "a")
        val shop = FoodArtInput(merchantId = "a", merchantView = true)
        val gift = item.copy(merchantId = null, pantryId = "gift")
        suspend fun open(block: suspend (UserPreferencesRepository) -> Unit) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                block(UserPreferencesRepository(TestFixtures.newTestDataStore(folder.root, scope)))
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
            }
        }
        open { repo ->
            for (input in listOf(item, shop, gift)) {
                repo.setFoodArtChoice(requireNotNull(input.artTarget()), "food_g02_bowl")
            }
        }
        open { repo ->
            val backup: PersonalPreferencesBackupStore = repo
            val saved = backup.readFoodArtChoices()
            val choices = FoodArtChoices(saved)
            assertEquals("itemChoice", choices.resolve(gift).source)
            assertEquals("item", choices.resolve(gift.copy(pantryId = "another")).source)
            assertEquals("item", choices.resolve(gift.copy(pantryId = null)).source)
            repo.setFoodArtChoice(requireNotNull(shop.artTarget()), null)
            val reset = FoodArtChoices(backup.readFoodArtChoices())
            assertEquals("fallback", reset.resolve(shop).source)
            assertEquals("itemChoice", reset.resolve(item).source)
            backup.writeFoodArtChoices(saved)
            repo.setFoodArtChoice(requireNotNull(item.artTarget()), null)
            val other = FoodArtChoices(backup.readFoodArtChoices())
            assertEquals("merchantChoice", other.resolve(shop).source)
            assertEquals("item", other.resolve(item).source)
            backup.writeFoodArtChoices(saved.map { it.copy(pictureKey = "missing") })
            assertEquals("item", FoodArtChoices(backup.readFoodArtChoices()).resolve(item).source)
        }
    }
}
