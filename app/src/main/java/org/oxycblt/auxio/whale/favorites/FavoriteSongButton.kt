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
import android.util.AttributeSet
import androidx.annotation.AttrRes
import com.google.android.material.R as MR
import org.oxycblt.auxio.R
import org.oxycblt.auxio.ui.RippleFixMaterialButton
import org.oxycblt.musikr.Song

/**
 * The heart beside a song: outlined, or a coral filled heart for a favorite. One tap adds the song
 * to the favorites or takes it out. It follows [Favorites] by itself, so lists don't need rebinding
 * when a song is added or removed anywhere else.
 */
class FavoriteSongButton
@JvmOverloads
constructor(
    context: Context,
    attrs: AttributeSet? = null,
    @AttrRes defStyleAttr: Int = MR.attr.materialButtonStyle,
) : RippleFixMaterialButton(context, attrs, defStyleAttr) {
    private val listener = ::refresh
    private var shown: Boolean? = null

    /** The song this heart belongs to. */
    var song: Song? = null
        set(value) {
            field = value
            refresh()
        }

    init {
        setOnClickListener { song?.let(Favorites::toggle) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Favorites.addListener(listener)
        refresh()
    }

    override fun onDetachedFromWindow() {
        Favorites.removeListener(listener)
        super.onDetachedFromWindow()
    }

    private fun refresh() {
        val on = song?.let(Favorites::isFavorite) == true
        if (on == shown) return
        shown = on
        HeartButton.update(
            context,
            this,
            on,
            context.getString(
                if (on) R.string.ws_lbl_favorite_remove else R.string.ws_lbl_favorite_add,
            ),
        )
    }
}
