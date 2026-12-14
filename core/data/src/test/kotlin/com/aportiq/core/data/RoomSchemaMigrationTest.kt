package com.aportiq.core.data

import android.content.Context
import androidx.room.migration.Migration
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * #229: every exported schema of every database migrates to the latest one through the single
 * migration list the app uses, and Room validates the result against the latest exported schema.
 */
@RunWith(RobolectricTestRunner::class)
class RoomSchemaMigrationTest {
    private val schemaRoot = File("schemas")

    @get:Rule val portfolio = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), PortfolioDatabase::class.java
    )
    @get:Rule val prices = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), MarketPriceObservationDatabase::class.java
    )

    private fun exportedVersions(database: Class<*>): List<Int> =
        File(schemaRoot, database.name).listFiles { f -> f.extension == "json" }.orEmpty()
            .map { it.nameWithoutExtension.toInt() }.sorted()

    private fun migrate(
        helper: MigrationTestHelper, database: Class<*>, migrations: Array<Migration>, skipped: Set<Int> = emptySet()
    ) {
        val versions = exportedVersions(database)
        val latest = versions.last()
        assertTrue("no schemas exported for ${database.name}", versions.size > 1)
        (versions - latest).forEach { from ->
            // Room's driver wrapper compares the name with the opened path, so use the absolute path.
            val name = ApplicationProvider.getApplicationContext<Context>()
                .getDatabasePath("migrate-${database.simpleName}-$from").absolutePath
            helper.createDatabase(name, from).close()
            helper.runMigrationsAndValidate(name, latest, true, *migrations).close()
        }
        assertEquals(skipped, (1..latest).toSet() - versions.toSet())
    }

    @Test fun everyExportedPortfolioSchemaMigratesToTheLatest() {
        // v8 only ever existed inside the commit that went 7 -> 9, so it was never exported.
        migrate(portfolio, PortfolioDatabase::class.java, PORTFOLIO_DATABASE_MIGRATIONS, skipped = setOf(8))
    }

    @Test fun everyExportedMarketPriceSchemaMigratesToTheLatest() {
        migrate(prices, MarketPriceObservationDatabase::class.java, MARKET_PRICE_DATABASE_MIGRATIONS)
    }
}
