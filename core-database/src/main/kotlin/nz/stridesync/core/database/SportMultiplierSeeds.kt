package nz.stridesync.core.database

import androidx.sqlite.db.SupportSQLiteDatabase
import nz.stridesync.core.database.entity.SportMultiplierEntity

/**
 * Default seed rows for sport_multipliers (docs/01_schemas.md §1.4).
 */
object SportMultiplierSeeds {

    val DEFAULTS: List<SportMultiplierEntity> = listOf(
        SportMultiplierEntity("ROAD_RUN", "Road Run", 1.00, 1.00, 1.00, true),
        SportMultiplierEntity("TRAIL_RUN", "Trail Run", 1.00, 1.15, 1.08, true),
        SportMultiplierEntity("TRACK", "Track", 1.00, 0.90, 0.95, true),
        SportMultiplierEntity("TREADMILL", "Treadmill", 1.00, 0.95, 0.96, true),
        SportMultiplierEntity("CYCLING", "Cycling", 0.90, 0.30, 1.00, false),
        SportMultiplierEntity("FIELD_SPORT", "Field Sport", 0.85, 0.85, 0.94, false),
        SportMultiplierEntity("GYM_LEGS", "Gym Legs", 0.55, 0.75, 1.00, false),
        SportMultiplierEntity("HIKE_WALK", "Hike / Walk", 0.75, 0.30, 1.00, false),
        SportMultiplierEntity("SWIM", "Swim", 0.80, 0.00, 1.00, false),
    )

    fun seedSynchronously(db: SupportSQLiteDatabase) {
        for (item in DEFAULTS) {
            db.execSQL(
                """
                INSERT OR IGNORE INTO sport_multipliers
                (sport_key, label, engine_weight, chassis_weight, default_surface_factor, counts_as_run_km)
                VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any>(
                    item.sportKey,
                    item.label,
                    item.engineWeight,
                    item.chassisWeight,
                    item.defaultSurfaceFactor,
                    if (item.countsAsRunKm) 1 else 0,
                ),
            )
        }
        db.execSQL(
            """
            INSERT OR IGNORE INTO sync_state (id, imported_fit_count)
            VALUES (1, 0)
            """.trimIndent(),
        )
    }
}
