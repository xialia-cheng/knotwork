package app.knotwork.android.data.local.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import app.knotwork.android.domain.models.AppUpdateChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Unit tests for [AppUpdatePreferencesStore] backed by a real file DataStore.
 */
class AppUpdatePreferencesStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var storeScope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var store: AppUpdatePreferencesStore

    @Before
    fun setUp() {
        storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = tempFolder.newFile("app_update_prefs.preferences_pb")
        dataStore = PreferenceDataStoreFactory.create(scope = storeScope) { file }
        store = AppUpdatePreferencesStore(dataStore)
    }

    @After
    fun tearDown() {
        storeScope.cancel()
    }

    @Test
    fun `persists update preferences and reset preserves local timestamp and dismissal`() = runTest {
        val initial = store.preferences.first()
        assertTrue(initial.autoCheckEnabled)

        store.setAutoCheckEnabled(false)
        store.setChannel(AppUpdateChannel.NIGHTLY)
        store.setLastCheckedAtEpochMs(9_999L)
        store.setDismissedVersionKey("nightly:0.14.0:21:abc1234")

        val updated = store.preferences.first()
        assertFalse(updated.autoCheckEnabled)
        assertEquals(AppUpdateChannel.NIGHTLY, updated.channel)
        assertEquals(9_999L, updated.lastCheckedAtEpochMs)
        assertEquals("nightly:0.14.0:21:abc1234", updated.dismissedVersionKey)

        dataStore.edit { prefs -> AppUpdatePreferencesStore.reset(prefs) }
        val afterReset = store.preferences.first()
        assertTrue(afterReset.autoCheckEnabled)
        assertEquals(9_999L, afterReset.lastCheckedAtEpochMs)
        assertEquals("nightly:0.14.0:21:abc1234", afterReset.dismissedVersionKey)

        store.setDismissedVersionKey(null)
        assertNull(store.preferences.first().dismissedVersionKey)
    }
}
