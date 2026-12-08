package com.techhurts.librisinfernem.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookEntity::class,
        SourceEntity::class,
        BookFileEntity::class,
        ProgressEntity::class,
        PositionHistoryEntity::class,
        BookmarkEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class LibrisDatabase : RoomDatabase() {
    abstract fun books(): BookDao
    abstract fun sources(): SourceDao
    abstract fun files(): BookFileDao
    abstract fun progress(): ProgressDao
    abstract fun bookmarks(): BookmarkDao

    companion object {
        fun build(context: Context): LibrisDatabase =
            Room.databaseBuilder(context, LibrisDatabase::class.java, "libris.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
