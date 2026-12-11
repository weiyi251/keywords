// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [DatabaseBean::class], version = 6)
@TypeConverters(DatabaseBean.Converters::class)
abstract class Database : RoomDatabase() {
    abstract fun databaseDao(): DatabaseDao

    companion object {
        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(database: SupportSQLiteDatabase) {
                    if (database.needUpgrade(4)) {
                        database.execSQL("ALTER TABLE ${DatabaseBean.TABLE_NAME} RENAME TO _t_data")
                        database.execSQL("ALTER TABLE _t_data ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
                        database.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS ${DatabaseBean.TABLE_NAME} (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                text TEXT,
                                html TEXT,
                                type INTEGER NOT NULL,
                                time INTEGER NOT NULL,
                                pinned INTEGER NOT NULL
                            )
                            """.trimIndent(),
                        )
                        database.execSQL(
                            """
                            INSERT INTO ${DatabaseBean.TABLE_NAME} (id, text, html, type, time, pinned)
                            SELECT id, text, html, type, time, pinned FROM _t_data
                            """.trimIndent(),
                        )
                        database.execSQL("DROP TABLE _t_data")
                    }
                }
            }

        /** 用户自定义分类（剪贴板与常用语共用一套分类名）；NULL = 未分类。 */
        val MIGRATION_4_5 =
            object : Migration(4, 5) {
                override fun migrate(database: SupportSQLiteDatabase) {
                    if (database.needUpgrade(5)) {
                        database.execSQL("ALTER TABLE ${DatabaseBean.TABLE_NAME} ADD COLUMN category TEXT")
                    }
                }
            }

        /**
         * 常用语自定义标签（2026-10-15）；NULL = 无标签。
         *
         * 注意：两个库共用本类，所以这里的 SQL 会同时作用于 clipboard.db 与 collection.db。
         * 剪贴板那一列建了但不用（剪贴板不分标签），这是刻意的——按库分支就得拆出两套 Database 类。
         */
        val MIGRATION_5_6 =
            object : Migration(5, 6) {
                override fun migrate(database: SupportSQLiteDatabase) {
                    if (database.needUpgrade(6)) {
                        database.execSQL("ALTER TABLE ${DatabaseBean.TABLE_NAME} ADD COLUMN tag TEXT")
                    }
                }
            }

        /** 新建库与升级库共用的迁移清单，两个 Helper 都要引这一份。 */
        val ALL_MIGRATIONS = arrayOf(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
    }
}
