package com.example.gps

import android.content.Context
import androidx.room.*
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "routes")
data class TrackedRoute(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routeName: String? = null,
    val startTime: Long,
    val endTime: Long,
    val avgSpeed: Double,
    val maxSpeed: Double = 0.0,
    val distance: Double = 0.0,
    val coordinatesJson: String // Salvează lista de coordonate ca șir text JSON
)

@Entity(tableName = "points_of_interest",
    foreignKeys = [ForeignKey(
        entity = TrackedRoute::class,
        parentColumns = ["id"],
        childColumns = ["routeId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class POI(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routeId: Long,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val timestamp: Long
)

@Dao
interface RouteDao {
    @Insert
    suspend fun insertRoute(route: TrackedRoute): Long

    @Query("SELECT * FROM routes ORDER BY id DESC")
    suspend fun getAllRoutes(): List<TrackedRoute>

    @Query("DELETE FROM routes WHERE id = :routeId")
    suspend fun deleteRoute(routeId: Long)
}

@Dao
interface PoiDao {
    @Insert
    suspend fun insertPoi(poi: POI)

    @Query("SELECT * FROM points_of_interest WHERE routeId = :routeId")
    suspend fun getPoisForRoute(routeId: Long): List<POI>
}

@Database(entities = [TrackedRoute::class, POI::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun routeDao(): RouteDao
    abstract fun poiDao(): PoiDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "gps_db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}