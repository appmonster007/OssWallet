package com.osscabinet.ossWallet.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.osscabinet.ossWallet.data.local.AppDatabase
import com.osscabinet.ossWallet.data.local.SettingsDataStore
import com.osscabinet.ossWallet.domain.repository.BackupScope
import com.osscabinet.ossWallet.domain.repository.BackupType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BackupRepositorySettingsRoundtripTest {

    private lateinit var db: AppDatabase
    private lateinit var settingsDataStore: SettingsDataStore
    private lateinit var repository: BackupRepositoryImpl
    private lateinit var tempDir: File

    @Before
    fun setup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        settingsDataStore = SettingsDataStore(context)

        repository = BackupRepositoryImpl(
            profileDao = db.profileDao(),
            accountDao = db.accountDao(),
            transactionDao = db.transactionDao(),
            categoryDao = db.categoryDao(),
            tagDao = db.tagDao(),
            templateDao = db.templateDao(),
            transactionLinkDao = db.transactionLinkDao(),
            budgetDao = db.budgetDao(),
            loanDao = db.loanDao(),
            loanPaymentDao = db.loanPaymentDao(),
            plannedPaymentDao = db.plannedPaymentDao(),
            plannedPaymentOccurrenceDao = db.plannedPaymentOccurrenceDao(),
            filterDao = db.filterDao(),
            currencyDao = db.currencyDao(),
            goalDao = db.goalDao(),
            attachmentDao = db.attachmentDao(),
            attachmentStore = com.osscabinet.ossWallet.data.local.AttachmentStore(context),
            backupKeyVault = com.osscabinet.ossWallet.data.local.BackupKeyVault(context),
            database = db,
            settingsDataStore = settingsDataStore,
            dispatcherProvider = com.osscabinet.ossWallet.core.util.RealDispatcherProvider(),
            json = Json,
            context = context
        )

        tempDir = File(context.cacheDir, "settings_roundtrip_test_dir").apply { mkdirs() }
    }

    @After
    fun teardown() = runBlocking {
        settingsDataStore.clearAll()
        tempDir.deleteRecursively()
        db.close()
    }

    @Test
    fun exportThenImport_roundtripsAppSettings() = runBlocking {
        settingsDataStore.saveTheme("Dark")
        settingsDataStore.saveCurrency("EUR")
        settingsDataStore.saveUserName("Ada Lovelace")
        settingsDataStore.saveDecimalPrecision(4)
        settingsDataStore.saveDynamicAccent(true)
        settingsDataStore.saveNumberingSystem("INDIAN")
        settingsDataStore.saveCardListGap(20)
        settingsDataStore.saveCardListEdgeSpacing(30)
        settingsDataStore.saveAnalyticsCommonFilterEnabled(false)
        settingsDataStore.saveShortlistedCurrencies(setOf("EUR", "GBP"))
        settingsDataStore.saveDashboardCardsConfig("""{"cards":["net_worth"]}""")

        val zipFile = File(tempDir, "backup.zip")
        val exportResult = repository.exportData(
            zipFile.toURI().toString(),
            BackupType.CSV_ZIP,
            BackupScope.ALL_PROFILES,
            null
        )
        assertTrue(exportResult.isSuccess)

        // Simulate a fresh install: settings reset to defaults before restoring.
        settingsDataStore.saveTheme("System")
        settingsDataStore.saveCurrency("USD")
        settingsDataStore.saveUserName("")
        settingsDataStore.saveDecimalPrecision(2)
        settingsDataStore.saveDynamicAccent(false)
        settingsDataStore.saveNumberingSystem("WESTERN")
        settingsDataStore.saveCardListGap(12)
        settingsDataStore.saveCardListEdgeSpacing(14)
        settingsDataStore.saveAnalyticsCommonFilterEnabled(true)
        settingsDataStore.saveShortlistedCurrencies(emptySet())
        settingsDataStore.saveDashboardCardsConfig("")

        val importResult = repository.importData(zipFile.toURI().toString(), BackupType.CSV_ZIP, null)
        assertTrue(importResult.isSuccess)

        assertEquals("Dark", settingsDataStore.theme.first())
        assertEquals("EUR", settingsDataStore.currency.first())
        assertEquals("Ada Lovelace", settingsDataStore.userName.first())
        assertEquals(4, settingsDataStore.decimalPrecision.first())
        assertEquals(true, settingsDataStore.dynamicAccent.first())
        assertEquals("INDIAN", settingsDataStore.numberingSystem.first())
        assertEquals(20, settingsDataStore.cardListGap.first())
        assertEquals(30, settingsDataStore.cardListEdgeSpacing.first())
        assertEquals(false, settingsDataStore.analyticsCommonFilterEnabled.first())
        assertEquals(setOf("EUR", "GBP"), settingsDataStore.shortlistedCurrencies.first())
        assertEquals("""{"cards":["net_worth"]}""", settingsDataStore.dashboardCardsConfig.first())
    }

    @Test
    fun exportWithoutSettingsJson_import_leavesExistingSettingsUntouched() = runBlocking {
        // A pre-existing (older) backup zip with no settings.json entry at all.
        val zipFile = File(tempDir, "legacy_backup.zip")
        java.util.zip.ZipOutputStream(zipFile.outputStream()).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("accounts.csv"))
            zos.write(
                "id,name,currencyCode,structureType,colorHex,icon,allowedCurrencies,profileId,isArchived,displayOrder\n"
                    .toByteArray()
            )
            zos.closeEntry()
        }

        settingsDataStore.saveTheme("Dark")

        val importResult = repository.importData(zipFile.toURI().toString(), BackupType.CSV_ZIP, null)
        assertTrue(importResult.isSuccess)

        // No settings.json in the zip, so the pre-restore theme value is preserved rather than reset.
        assertEquals("Dark", settingsDataStore.theme.first())
    }
}
