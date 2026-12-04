/*
 * Copyright (c) 2026 crunchbank (WhaleSong).
 *
 * This file is part of WhaleSong, a modified version of Auxio.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.oxycblt.auxio.whale.favorites

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.oxycblt.auxio.R
import org.oxycblt.musikr.Album
import org.oxycblt.musikr.Song
import timber.log.Timber as L

/**
 * The user's favorite albums and songs, keyed by each one's [org.oxycblt.musikr.Music.UID] (the
 * identity playlists use, which survives rescans and moving the files), kept in memory and saved to
 * a small private database. Nothing is written to the music files. [FavoritesBackup] keeps a copy
 * in the Music folder so favorites survive reinstalling WhaleSong.
 *
 * Also holds the Albums and Songs tabs' "favorites only" filters.
 */
object Favorites {
    private val uids: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val songUids: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "WhaleSongFavorites") }
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private var store: Store? = null

    private val _changes = MutableStateFlow(0L)

    /** Changes whenever a favorite is added or removed, or the saved favorites finish loading. */
    val changes: StateFlow<Long> = _changes

    @Volatile
    var loaded = false
        private set

    private val onlyState = MutableStateFlow(false)
    private val onlySongsState = MutableStateFlow(false)

    fun init(context: Context) {
        if (store != null) return
        val s = Store(context.applicationContext)
        store = s
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        onlyState.value = prefs.getBoolean(context.getString(R.string.ws_key_favorites_only), false)
        onlySongsState.value =
            prefs.getBoolean(context.getString(R.string.ws_key_favorite_songs_only), false)
        writer.execute {
            try {
                uids += s.readAll(ALBUMS)
                songUids += s.readAll(SONGS)
                L.d("Loaded ${uids.size} favorite albums and ${songUids.size} favorite songs")
            } catch (e: Exception) {
                L.e("Can't load favorites: $e")
            }
            loaded = true
            changed()
        }
    }

    fun isFavorite(album: Album) = album.uid.toString() in uids

    /** Every favorite album's UID, including albums not in the library right now. */
    fun all(): Set<String> = uids.toSet()

    fun set(album: Album, favorite: Boolean) =
        setUids(uids, ALBUMS, listOf(album.uid.toString()), favorite)

    fun toggle(album: Album): Boolean {
        val now = !isFavorite(album)
        set(album, now)
        return now
    }

    /** Adds favorite albums restored from a backup. */
    internal fun restore(restored: Collection<String>) = setUids(uids, ALBUMS, restored, true)

    fun isFavorite(song: Song) = song.uid.toString() in songUids

    /** Every favorite song's UID, including songs not in the library right now. */
    fun allSongs(): Set<String> = songUids.toSet()

    fun set(song: Song, favorite: Boolean) =
        setUids(songUids, SONGS, listOf(song.uid.toString()), favorite)

    fun toggle(song: Song): Boolean {
        val now = !isFavorite(song)
        set(song, now)
        return now
    }

    /** Adds favorite songs restored from a backup. */
    internal fun restoreSongs(restored: Collection<String>) =
        setUids(songUids, SONGS, restored, true)

    private fun setUids(
        set: MutableSet<String>,
        table: String,
        changes: Collection<String>,
        favorite: Boolean,
    ) {
        val changed = changes.filter { if (favorite) set.add(it) else set.remove(it) }
        if (changed.isEmpty()) return
        changed()
        writer.execute {
            try {
                store?.write(table, changed, favorite)
            } catch (e: Exception) {
                L.e("Can't save favorites: $e")
            }
        }
    }

    /** Calls [listener] on the main thread whenever favorites change. */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun changed() {
        _changes.value++
        main.post { listeners.forEach { it() } }
    }

    /** Whether the Albums tab shows only favorites. */
    val onlyFavorites: StateFlow<Boolean>
        get() = onlyState

    fun toggleOnlyFavorites(context: Context) {
        onlyState.value = !onlyState.value
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit {
            putBoolean(context.getString(R.string.ws_key_favorites_only), onlyState.value)
        }
    }

    /** Whether the Songs tab shows only favorites. */
    val onlyFavoriteSongs: StateFlow<Boolean>
        get() = onlySongsState

    fun toggleOnlyFavoriteSongs(context: Context) {
        onlySongsState.value = !onlySongsState.value
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit {
            putBoolean(context.getString(R.string.ws_key_favorite_songs_only), onlySongsState.value)
        }
    }

    private const val ALBUMS = "albums"
    private const val SONGS = "songs"

    /** Version 1 held albums only; version 2 (WhaleSong 1.7) adds songs. */
    private class Store(context: Context) :
        SQLiteOpenHelper(context, "whalesong_favorites.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE $ALBUMS (uid TEXT PRIMARY KEY, added INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE $SONGS (uid TEXT PRIMARY KEY, added INTEGER NOT NULL)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS $SONGS (uid TEXT PRIMARY KEY, added INTEGER NOT NULL)",
                )
            }
        }

        fun readAll(table: String): Set<String> =
            readableDatabase.query(table, arrayOf("uid"), null, null, null, null, null).use { c ->
                val out = HashSet<String>(c.count)
                while (c.moveToNext()) out += c.getString(0)
                out
            }

        fun write(table: String, changed: Collection<String>, favorite: Boolean) {
            val db = writableDatabase
            db.beginTransaction()
            try {
                val now = System.currentTimeMillis()
                for (uid in changed) {
                    if (favorite) {
                        db.execSQL(
                            "INSERT OR IGNORE INTO $table (uid, added) VALUES (?, ?)",
                            arrayOf<Any>(uid, now),
                        )
                    } else {
                        db.delete(table, "uid = ?", arrayOf(uid))
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
