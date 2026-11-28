// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.metallic.chiaki.stream

import android.content.Context

/** How head movement is used. */
enum class HeadMode {
    /** The head turns the game camera through right-stick input (games with a right-stick camera). */
    HEAD_AIM,
    /** The game picture is a big screen fixed in space; the head looks around it (racing, menus, 2D, anything). */
    SCREEN
}

/**
 * A HUD element copied out of the picture and pinned in front of you, so it stays put while the head turns.
 * [src]: x, y, width, height in the frame (0..1, top-left origin).
 * [at]: left edge yaw, top edge pitch, width, height in radians from straight ahead (left/up positive).
 */
class HudPin(val src: FloatArray, val at: FloatArray)

/**
 * What differs between games. Adding a game = adding an entry to [ALL]; it then shows up in the phone's
 * Align panel ("Game: ...").
 */
class GameProfile(
    val id: String,
    val name: String,
    val headMode: HeadMode,
    /** Holding L2 hands aiming to the right stick (the head lets go) */
    val aimWithL2: Boolean,
    /** Right-stick click turns around 180 degrees (and isn't passed to the game while not aiming) */
    val lookBehindR3: Boolean,
    /** A HUD element to pin, e.g. a minimap in a corner; null for none */
    val pin: HudPin?
) {
    companion object {
        val ALL = listOf(
            GameProfile("gta6", "GTA VI (first person)", HeadMode.HEAD_AIM, aimWithL2 = true, lookBehindR3 = true,
                // minimap: the frame's bottom-left (x 0-25%, y 74-100%), 30 x 17.5 degrees, 25 left / 28 down
                pin = HudPin(floatArrayOf(0f, 0.74f, 0.25f, 0.26f), floatArrayOf(0.698f, -0.336f, 0.524f, 0.305f))),
            GameProfile("camera", "Any game with a right-stick camera", HeadMode.HEAD_AIM,
                aimWithL2 = true, lookBehindR3 = false, pin = null),
            GameProfile("screen", "Big screen (no head-aim)", HeadMode.SCREEN,
                aimWithL2 = false, lookBehindR3 = false, pin = null)
        )

        private fun prefs(context: Context) = context.getSharedPreferences("psvr_live", Context.MODE_PRIVATE)

        fun load(context: Context): GameProfile {
            val id = prefs(context).getString("game", ALL[0].id)
            return ALL.firstOrNull { it.id == id } ?: ALL[0]
        }

        /** Switches to the next profile and returns it */
        fun next(context: Context): GameProfile {
            val i = ALL.indexOf(load(context))
            val g = ALL[(i + 1) % ALL.size]
            prefs(context).edit().putString("game", g.id).apply()
            return g
        }
    }
}
