package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.example.data.local.converters.RoomConverters
import com.example.data.local.dao.*
import com.example.data.local.entity.*

@Database(
    entities = [
        LinkEntity::class,
        ActorEntity::class,
        StudioEntity::class,
        SettingsEntity::class,
        NotificationEntity::class,
        SavedCatalogBaselineEntity::class,
        PendingUpcomingReleaseEntity::class,
        DownloadEntity::class
    ],
    version = 45,
    exportSchema = false
)
@TypeConverters(RoomConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun linkDao(): LinkDao
    abstract fun actorDao(): ActorDao
    abstract fun studioDao(): StudioDao
    abstract fun settingsDao(): SettingsDao
    abstract fun notificationDao(): NotificationDao
    abstract fun savedCatalogBaselineDao(): SavedCatalogBaselineDao
    abstract fun pendingUpcomingReleaseDao(): PendingUpcomingReleaseDao
    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN enableVideoPlayerGestures INTEGER NOT NULL DEFAULT 1")
            }
        }

        private val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN navBarHeightDp INTEGER NOT NULL DEFAULT 64")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN navBarTransparency REAL NOT NULL DEFAULT 0.65")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN navBarBlurDp INTEGER NOT NULL DEFAULT 24")
            }
        }

        private val MIGRATION_13_14 = object : androidx.room.migration.Migration(13, 14) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN isPasscodeEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN passcodeHash TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_14_15 = object : androidx.room.migration.Migration(14, 15) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN navBarActiveTabBlurDp INTEGER NOT NULL DEFAULT 16")
                db.execSQL("UPDATE app_settings SET navBarHeightDp = 70 WHERE navBarHeightDp = 64")
            }
        }

        private val MIGRATION_15_16 = object : androidx.room.migration.Migration(15, 16) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN navBarActiveTabIntensity REAL NOT NULL DEFAULT 0.6")
            }
        }

        private val MIGRATION_16_17 = object : androidx.room.migration.Migration(16, 17) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN blockMalePerformers INTEGER NOT NULL DEFAULT 1")
            }
        }

        private val MIGRATION_17_18 = object : androidx.room.migration.Migration(17, 18) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN enableGlassTophead INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN topheadGlassIntensity REAL NOT NULL DEFAULT 0.65")
            }
        }

        private val MIGRATION_18_19 = object : androidx.room.migration.Migration(18, 19) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS app_settings_temp")
                db.execSQL("""
                    CREATE TABLE app_settings_temp (
                        `id` INTEGER NOT NULL,
                        `currentTheme` TEXT NOT NULL,
                        `accentColorHex` TEXT NOT NULL,
                        `torboxApiKey` TEXT NOT NULL,
                        `realDebridApiKey` TEXT NOT NULL,
                        `stashDbApiKey` TEXT NOT NULL,
                        `geminiApiKey` TEXT NOT NULL,
                        `blurCovers` INTEGER NOT NULL,
                        `betaTestPrivacy` INTEGER NOT NULL,
                        `defaultAspectRatio` TEXT NOT NULL,
                        `showManagementCards` INTEGER NOT NULL,
                        `enableVideoPlayerGestures` INTEGER NOT NULL,
                        `transitionStyle` INTEGER NOT NULL,
                        `lastSyncTime` INTEGER NOT NULL,
                        `defaultKeysSeeded` INTEGER NOT NULL,
                        `debridOrder` TEXT NOT NULL,
                        `enableStudioFilter` INTEGER NOT NULL,
                        `blockMalePerformers` INTEGER NOT NULL,
                        `blockedStudioNames` TEXT NOT NULL,
                        `blockedStudioIds` TEXT NOT NULL,
                        `navBarHeightDp` INTEGER NOT NULL,
                        `navBarTransparency` REAL NOT NULL,
                        `navBarBlurDp` INTEGER NOT NULL,
                        `navBarActiveTabBlurDp` INTEGER NOT NULL,
                        `navBarActiveTabIntensity` REAL NOT NULL,
                        `isPasscodeEnabled` INTEGER NOT NULL,
                        `passcodeHash` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO app_settings_temp (
                        `id`, `currentTheme`, `accentColorHex`, `torboxApiKey`, `realDebridApiKey`,
                        `stashDbApiKey`, `geminiApiKey`, `blurCovers`, `betaTestPrivacy`,
                        `defaultAspectRatio`, `showManagementCards`, `enableVideoPlayerGestures`,
                        `transitionStyle`, `lastSyncTime`, `defaultKeysSeeded`, `debridOrder`,
                        `enableStudioFilter`, `blockMalePerformers`, `blockedStudioNames`,
                        `blockedStudioIds`, `navBarHeightDp`, `navBarTransparency`,
                        `navBarBlurDp`, `navBarActiveTabBlurDp`, `navBarActiveTabIntensity`,
                        `isPasscodeEnabled`, `passcodeHash`
                    )
                    SELECT
                        `id`, `currentTheme`, `accentColorHex`, `torboxApiKey`, `realDebridApiKey`,
                        `stashDbApiKey`, `geminiApiKey`, `blurCovers`, `betaTestPrivacy`,
                        `defaultAspectRatio`, `showManagementCards`, `enableVideoPlayerGestures`,
                        `transitionStyle`, `lastSyncTime`, `defaultKeysSeeded`, `debridOrder`,
                        `enableStudioFilter`, `blockMalePerformers`, `blockedStudioNames`,
                        `blockedStudioIds`, `navBarHeightDp`, `navBarTransparency`,
                        `navBarBlurDp`, `navBarActiveTabBlurDp`, `navBarActiveTabIntensity`,
                        `isPasscodeEnabled`, `passcodeHash`
                    FROM app_settings
                """.trimIndent())
                db.execSQL("DROP TABLE app_settings")
                db.execSQL("ALTER TABLE app_settings_temp RENAME TO app_settings")
            }
        }

        private val MIGRATION_19_20 = object : androidx.room.migration.Migration(19, 20) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE links ADD COLUMN urlVR TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE links ADD COLUMN magnetVR TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE links ADD COLUMN torrentUrlVR TEXT DEFAULT NULL")
            }
        }

        private val MIGRATION_20_21 = object : androidx.room.migration.Migration(20, 21) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN adaptiveCoverAspectRatio INTEGER NOT NULL DEFAULT 1")
            }
        }

        private val MIGRATION_21_22 = object : androidx.room.migration.Migration(21, 22) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN lockInlinePlayerPortrait INTEGER NOT NULL DEFAULT 1")
            }
        }

        private val MIGRATION_22_23 = object : androidx.room.migration.Migration(22, 23) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN catalogOrder TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_23_24 = object : androidx.room.migration.Migration(23, 24) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN disabledCatalogIds TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_24_25 = object : androidx.room.migration.Migration(24, 25) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN logoOnLandscape INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN studioLogoConfigsJson TEXT NOT NULL DEFAULT '{}'")
            }
        }

        private val MIGRATION_25_26 = object : androidx.room.migration.Migration(25, 26) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN logoOnDetails INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_26_27 = object : androidx.room.migration.Migration(26, 27) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN javstashApiKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE actors ADD COLUMN isJavStash INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE studios ADD COLUMN isJavStash INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_27_28 = object : androidx.room.migration.Migration(27, 28) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notifications` (
                        `id` TEXT NOT NULL,
                        `sceneId` TEXT NOT NULL,
                        `sceneTitle` TEXT NOT NULL,
                        `sceneCode` TEXT,
                        `sceneCoverUrl` TEXT NOT NULL DEFAULT '',
                        `sceneDate` TEXT,
                        `studioId` TEXT,
                        `studioName` TEXT,
                        `studioLogo` TEXT,
                        `durationSeconds` INTEGER,
                        `sourceType` TEXT NOT NULL,
                        `sourceId` TEXT NOT NULL,
                        `sourceName` TEXT NOT NULL,
                        `sourceImageUrl` TEXT NOT NULL DEFAULT '',
                        `isJavStash` INTEGER NOT NULL DEFAULT 0,
                        `isRead` INTEGER NOT NULL DEFAULT 0,
                        `createdAt` INTEGER NOT NULL,
                        `sceneJson` TEXT NOT NULL DEFAULT '',
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `saved_catalog_baselines` (
                        `sourceKey` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `sourceName` TEXT NOT NULL,
                        `knownSceneIds` TEXT NOT NULL DEFAULT '[]',
                        `isBaselineInitialized` INTEGER NOT NULL DEFAULT 1,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`sourceKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_28_29 = object : androidx.room.migration.Migration(28, 29) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN cardDepthConfigJson TEXT NOT NULL DEFAULT '{}'")
            }
        }

        private val MIGRATION_29_30 = object : androidx.room.migration.Migration(29, 30) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN edgeEffectEnabled INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_30_31 = object : androidx.room.migration.Migration(30, 31) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN iconStyle TEXT NOT NULL DEFAULT 'OUTLINE'")
            }
        }

        private val MIGRATION_31_32 = object : androidx.room.migration.Migration(31, 32) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN enableSubtitleCat INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN preferredCaptionLang TEXT NOT NULL DEFAULT 'en'")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN enableAiCaptionFallback INTEGER NOT NULL DEFAULT 1")
                db.execSQL("UPDATE app_settings SET accentColorHex = 'solarized_dark' WHERE accentColorHex = 'tokyo_night'")
                db.execSQL("UPDATE app_settings SET logoOnDetails = 0")
            }
        }

        private val MIGRATION_32_33 = object : androidx.room.migration.Migration(32, 33) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN translateDescriptions INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN descriptionTargetLang TEXT NOT NULL DEFAULT 'ar'")
            }
        }

        private val MIGRATION_33_34 = object : androidx.room.migration.Migration(33, 34) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN hideUpcomingJavScenes INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_upcoming_releases` (
                        `id` TEXT NOT NULL,
                        `sourceKey` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `sourceId` TEXT NOT NULL,
                        `sourceName` TEXT NOT NULL,
                        `sourceImageUrl` TEXT NOT NULL DEFAULT '',
                        `sceneId` TEXT NOT NULL,
                        `sceneTitle` TEXT NOT NULL,
                        `sceneCode` TEXT,
                        `sceneCoverUrl` TEXT NOT NULL DEFAULT '',
                        `sceneDate` TEXT,
                        `releaseDateKey` INTEGER NOT NULL,
                        `studioId` TEXT,
                        `studioName` TEXT,
                        `studioLogo` TEXT,
                        `durationSeconds` INTEGER,
                        `isJavStash` INTEGER NOT NULL DEFAULT 0,
                        `actorPositionX` REAL NOT NULL DEFAULT 50.0,
                        `actorPositionY` REAL NOT NULL DEFAULT 0.0,
                        `actorZoom` REAL NOT NULL DEFAULT 1.0,
                        `studioBgColorHex` TEXT,
                        `discoveredAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `sceneJson` TEXT NOT NULL DEFAULT '',
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_34_35 = object : androidx.room.migration.Migration(34, 35) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `scene_downloads` (
                        `id` TEXT NOT NULL,
                        `sceneId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `javCode` TEXT,
                        `studioName` TEXT,
                        `performersSummary` TEXT NOT NULL DEFAULT '',
                        `coverUrl` TEXT NOT NULL DEFAULT '',
                        `fallbackCoverUrl` TEXT NOT NULL DEFAULT '',
                        `isJavStash` INTEGER NOT NULL DEFAULT 0,
                        `durationSeconds` INTEGER,
                        `releaseDate` TEXT,
                        `sceneJson` TEXT NOT NULL DEFAULT '',
                        `sourceType` TEXT NOT NULL DEFAULT 'STASH_AUTO_TORRENT',
                        `durableSourceUri` TEXT NOT NULL DEFAULT '',
                        `backupSourceUri` TEXT NOT NULL DEFAULT '',
                        `preferredQuality` TEXT NOT NULL DEFAULT 'AUTO',
                        `resolvedQualityLabel` TEXT NOT NULL DEFAULT '',
                        `status` TEXT NOT NULL DEFAULT 'QUEUED',
                        `statusDetail` TEXT NOT NULL DEFAULT '',
                        `queueOrder` INTEGER NOT NULL DEFAULT 0,
                        `downloadedBytes` INTEGER NOT NULL DEFAULT 0,
                        `totalBytes` INTEGER NOT NULL DEFAULT 0,
                        `progressPercent` INTEGER NOT NULL DEFAULT 0,
                        `speedBytesPerSec` INTEGER NOT NULL DEFAULT 0,
                        `localFilePath` TEXT NOT NULL DEFAULT '',
                        `tempFilePath` TEXT NOT NULL DEFAULT '',
                        `mimeType` TEXT NOT NULL DEFAULT 'video/mp4',
                        `errorMessage` TEXT,
                        `retryCount` INTEGER NOT NULL DEFAULT 0,
                        `createdAt` INTEGER NOT NULL DEFAULT 0,
                        `updatedAt` INTEGER NOT NULL DEFAULT 0,
                        `completedAt` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_35_36 = object : androidx.room.migration.Migration(35, 36) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN highQualityJavPhotoset INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_36_37 = object : androidx.room.migration.Migration(36, 37) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN showKanimeCatalogIcons INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_37_38 = object : androidx.room.migration.Migration(37, 38) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN showSavedPerformerHeartBadge INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN animationDurationMs INTEGER NOT NULL DEFAULT 380")
            }
        }

        private val MIGRATION_38_39 = object : androidx.room.migration.Migration(38, 39) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN showHeaderIconCircles INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE app_settings SET animationDurationMs = 500 WHERE animationDurationMs = 380")
            }
        }

        private val MIGRATION_39_40 = object : androidx.room.migration.Migration(39, 40) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_links_createdAt` ON `links` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_links_stashDbId` ON `links` (`stashDbId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_actors_name` ON `actors` (`name`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_actors_isJavStash` ON `actors` (`isJavStash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_studios_name` ON `studios` (`name`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_studios_isJavStash` ON `studios` (`isJavStash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_notifications_createdAt` ON `notifications` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_notifications_isRead` ON `notifications` (`isRead`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_notifications_sceneId_createdAt` ON `notifications` (`sceneId`, `createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_pending_releases_sourceKey` ON `pending_upcoming_releases` (`sourceKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_pending_releases_date_discovered` ON `pending_upcoming_releases` (`releaseDateKey`, `discoveredAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_downloads_createdAt` ON `scene_downloads` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_downloads_sceneId` ON `scene_downloads` (`sceneId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_downloads_status_queue_created` ON `scene_downloads` (`status`, `queueOrder`, `createdAt`)")
            }
        }

        private val MIGRATION_40_41 = object : androidx.room.migration.Migration(40, 41) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN hideHomeCatalogSortLabels INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN customCatalogNamesJson TEXT NOT NULL DEFAULT '{}'")
            }
        }

        private val MIGRATION_41_42 = object : androidx.room.migration.Migration(41, 42) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN hideStashCompilations INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_42_43 = object : androidx.room.migration.Migration(42, 43) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN javstashLogoOnLandscape INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_43_44 = object : androidx.room.migration.Migration(43, 44) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("UPDATE app_settings SET logoOnLandscape = 1 WHERE logoOnLandscape = 0")
            }
        }

        private val MIGRATION_44_45 = object : androidx.room.migration.Migration(44, 45) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN manhwaTranslationTargetLang TEXT NOT NULL DEFAULT 'ar'")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN manhwaTranslationProvider TEXT NOT NULL DEFAULT 'GOOGLE'")
            }
        }

        private const val INTEGRITY_PREFS_NAME = "db_integrity_prefs"
        private const val KEY_DB_EPOCH_ID = "db_epoch_id"
        private const val KEY_DB_DESTRUCTIVE_MIGRATION_COUNT = "db_destructive_migration_count"

        fun getCurrentDbEpochId(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(INTEGRITY_PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_DB_EPOCH_ID, "").orEmpty().trim()
            if (existing.isNotEmpty()) return existing
            val created = java.util.UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DB_EPOCH_ID, created).commit()
            return created
        }

        private fun rotateDbEpochId(context: Context, isDestructiveMigration: Boolean) {
            val prefs = context.applicationContext.getSharedPreferences(INTEGRITY_PREFS_NAME, Context.MODE_PRIVATE)
            val nextEpoch = java.util.UUID.randomUUID().toString()
            val editor = prefs.edit().putString(KEY_DB_EPOCH_ID, nextEpoch)
            if (isDestructiveMigration) {
                val prevCount = prefs.getInt(KEY_DB_DESTRUCTIVE_MIGRATION_COUNT, 0)
                editor.putInt(KEY_DB_DESTRUCTIVE_MIGRATION_COUNT, prevCount + 1)
            }
            editor.commit()
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val appContext = context.applicationContext
                val instance = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    "goony_database"
                )
                    .addMigrations(
                        MIGRATION_6_7,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18,
                        MIGRATION_18_19,
                        MIGRATION_19_20,
                        MIGRATION_20_21,
                        MIGRATION_21_22,
                        MIGRATION_22_23,
                        MIGRATION_23_24,
                        MIGRATION_24_25,
                        MIGRATION_25_26,
                        MIGRATION_26_27,
                        MIGRATION_27_28,
                        MIGRATION_28_29,
                        MIGRATION_29_30,
                        MIGRATION_30_31,
                        MIGRATION_31_32,
                        MIGRATION_32_33,
                        MIGRATION_33_34,
                        MIGRATION_34_35,
                        MIGRATION_35_36,
                        MIGRATION_36_37,
                        MIGRATION_37_38,
                        MIGRATION_38_39,
                        MIGRATION_39_40,
                        MIGRATION_40_41,
                        MIGRATION_41_42,
                        MIGRATION_42_43,
                        MIGRATION_43_44,
                        MIGRATION_44_45
                    )
                    .addCallback(object : RoomDatabase.Callback() {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            super.onCreate(db)
                            rotateDbEpochId(appContext, isDestructiveMigration = false)
                        }

                        override fun onDestructiveMigration(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            super.onDestructiveMigration(db)
                            rotateDbEpochId(appContext, isDestructiveMigration = true)
                        }
                    })
                    .fallbackToDestructiveMigration(true)
                    .build()
                // Ensure an epoch exists for pre-existing databases upgrading to this build
                getCurrentDbEpochId(appContext)
                INSTANCE = instance
                instance
            }
        }
    }
}
