package moe.antimony.hoshi.features.display

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EInkDeviceDetectorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectsSupernoteNomadAndMajorEInkReaders() {
        assertTrue(EInkDeviceDetector.isEInkDevice("Supernote", "Supernote", "Supernote Nomad", "Supernote"))
        assertTrue(EInkDeviceDetector.isEInkDevice("Ratta", "Supernote", "A6X2", "nomad"))
        assertTrue(EInkDeviceDetector.isEInkDevice("ONYX", "BOOX", "Palma", "palma"))
        assertTrue(EInkDeviceDetector.isEInkDevice("Meebook", "Meebook", "M7", "m7"))
        assertTrue(EInkDeviceDetector.isEInkDevice("Bigme", "Bigme", "B751C", "b751c"))
        assertTrue(EInkDeviceDetector.isEInkDevice("Hisense", "Hisense", "A9", "HLTE556N"))
    }

    @Test
    fun doesNotFlagOrdinaryAndroidPhonesOrTablets() {
        assertFalse(EInkDeviceDetector.isEInkDevice("Google", "google", "Pixel 9 Pro", "caiman"))
        assertFalse(EInkDeviceDetector.isEInkDevice("samsung", "samsung", "SM-S928U", "e3q"))
        assertFalse(EInkDeviceDetector.isEInkDevice("Hisense", "Hisense", "U50", "u50"))
        assertFalse(EInkDeviceDetector.isEInkDevice(null, null, null, null))
    }

    @Test
    fun freshInstallOnEInkDeviceDefaultsEInkModeOn() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { tempFolder.newFile("eink-fresh.preferences_pb") },
        )
        try {
            val repo = AppDisplaySettingsRepository(dataStore, isEInkDevice = { true })
            val settings = repo.settings.first()
            assertTrue(settings.eInkMode)
            assertEquals(AppDisplaySettingsRepository.CurrentMigrationVersion, settings.migrationVersion)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun existingStockV1InstallOnEInkDeviceAutoEnablesOnceAndRespectsOptOut() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { tempFolder.newFile("eink-v1.preferences_pb") },
        )
        val key = stringPreferencesKey("settings")
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        try {
            // Simulate stock v1 install before E-Ink auto-detection shipped.
            dataStore.edit { prefs ->
                prefs[key] = json.encodeToString(AppDisplaySettings(eInkMode = false, migrationVersion = 1))
            }

            val repo = AppDisplaySettingsRepository(dataStore, isEInkDevice = { true })
            val migrated = repo.settings.first()
            assertTrue(migrated.eInkMode)
            assertEquals(AppDisplaySettingsRepository.CurrentMigrationVersion, migrated.migrationVersion)

            // If user explicitly turns E-Ink mode off later, subsequent launches respect their choice.
            repo.update { it.copy(eInkMode = false) }
            val relaunched = AppDisplaySettingsRepository(dataStore, isEInkDevice = { true })
            assertFalse(relaunched.settings.first().eInkMode)
        } finally {
            scope.cancel()
        }
    }
}
