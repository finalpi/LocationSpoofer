package com.vincenthzr.locationspoofer.data.db

import org.junit.Assert.assertTrue
import org.junit.Test

class AppDatabaseMigrationConfigTest {

    @Test
    fun migrationsAndDestructiveFallbackVersionsAreDisjoint() {
        val fallbackSet = AppDatabase.DESTRUCTIVE_FALLBACK_VERSIONS.toSet()
        for (migration in AppDatabase.MIGRATIONS) {
            assertTrue(
                "Migration startVersion ${migration.startVersion} must not appear in destructive fallback set",
                migration.startVersion !in fallbackSet
            )
            assertTrue(
                "Migration endVersion ${migration.endVersion} must not appear in destructive fallback set",
                migration.endVersion !in fallbackSet
            )
        }
    }
}
