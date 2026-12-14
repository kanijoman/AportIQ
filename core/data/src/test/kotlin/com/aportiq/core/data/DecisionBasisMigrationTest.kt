package com.aportiq.core.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #246: decisions taken before the quote basis existed keep their rows, with no basis (so they cannot send orders). */
@RunWith(RobolectricTestRunner::class)
class DecisionBasisMigrationTest {
    @Test
    fun existingDecisionsSurviveWithoutABasisAndTheNewColumnsAcceptOne() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ApplicationProvider.getApplicationContext())
                .name("migration-15-${UUID.randomUUID()}.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE pre_trade_decisions (" +
                                "sequence INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                "proposalId TEXT NOT NULL, proposalPayloadDigest TEXT NOT NULL, " +
                                "origin TEXT NOT NULL, status TEXT NOT NULL, reasons TEXT NOT NULL, " +
                                "profileId TEXT, profileVersion INTEGER, policyVersion TEXT NOT NULL, " +
                                "evaluatedAtEpochMillis INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "INSERT INTO pre_trade_decisions " +
                                "VALUES(1, 'p1', 'digest', 'MANUAL', 'APPROVED', '', 'prof', 1, 'v', 10)"
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlite = helper.writableDatabase

        MIGRATION_14_15.migrate(sqlite)

        val columns = "proposalId, status, basisBidPrice, basisCostsFixedFee"
        sqlite.query("SELECT $columns FROM pre_trade_decisions").use {
            assertTrue(it.moveToFirst())
            assertEquals("p1", it.getString(0))
            assertEquals("APPROVED", it.getString(1))
            assertNull(it.getString(2))
            assertNull(it.getString(3))
        }
        assertTrue(PORTFOLIO_DATABASE_MIGRATIONS.contains(MIGRATION_14_15))
        sqlite.close()
    }
}
