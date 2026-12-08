package eu.corvusstudio.unscroll

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val FILE = "unscroll"
    private const val WATCHED = "watched"
    private const val PAUSE_UNTIL = "pause_until"
    private const val FIRST_RUN = "first_run_done"
    const val DEFAULT_MINUTES = 5
    const val INSTAGRAM = "com.instagram.android"

    fun get(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** On first launch, Instagram is switched on by default. */
    fun ensureDefaults(ctx: Context) {
        val p = get(ctx)
        if (!p.getBoolean(FIRST_RUN, false)) {
            p.edit()
                .putStringSet(WATCHED, setOf(INSTAGRAM))
                .putBoolean(FIRST_RUN, true)
                .apply()
        }
    }

    fun watched(ctx: Context): Set<String> =
        get(ctx).getStringSet(WATCHED, emptySet())?.toSet() ?: emptySet()

    fun isWatched(ctx: Context, pkg: String) = pkg in watched(ctx)

    fun setWatched(ctx: Context, pkg: String, on: Boolean) {
        val now = watched(ctx).toMutableSet()
        if (on) now.add(pkg) else now.remove(pkg)
        get(ctx).edit().putStringSet(WATCHED, now).apply()
    }

    fun minutes(ctx: Context, pkg: String) =
        get(ctx).getInt("minutes_$pkg", DEFAULT_MINUTES)

    fun setMinutes(ctx: Context, pkg: String, m: Int) =
        get(ctx).edit().putInt("minutes_$pkg", m.coerceIn(1, 120)).apply()

    fun pauseUntil(ctx: Context) = get(ctx).getLong(PAUSE_UNTIL, 0L)

    fun isPaused(ctx: Context) = pauseUntil(ctx) > System.currentTimeMillis()

    fun pauseFor(ctx: Context, minutes: Int): Long {
        val until = System.currentTimeMillis() + minutes * 60_000L
        get(ctx).edit().putLong(PAUSE_UNTIL, until).apply()
        return until
    }

    fun resume(ctx: Context) = get(ctx).edit().putLong(PAUSE_UNTIL, 0L).apply()
}
