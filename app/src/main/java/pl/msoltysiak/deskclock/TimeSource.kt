package pl.msoltysiak.deskclock

/**
 * Po zimnym starcie (tablet bez baterii) zegar systemowy może pokazywać np. 1970 rok,
 * zanim zsynchronizuje się z siecią. Wtedy używamy czasu z nagłówka "Date" serwera pogody.
 */
object TimeSource {
    private const val VALID_FROM = 1704067200000L // 2024-01-01
    @Volatile var offsetMs = 0L
        private set

    /** Stały czas dla testów na emulatorze; w aplikacji zawsze null. */
    @Volatile internal var fixedNow: Long? = null

    fun systemValid() = System.currentTimeMillis() > VALID_FROM
    fun valid() = systemValid() || offsetMs != 0L
    fun now(): Long = fixedNow ?: if (systemValid()) System.currentTimeMillis() else System.currentTimeMillis() + offsetMs

    fun onServerDate(serverMs: Long) {
        if (serverMs <= VALID_FROM) return
        if (systemValid()) {
            offsetMs = 0L
        } else {
            offsetMs = serverMs - System.currentTimeMillis()
            Diag.log("Zegar systemowy niepoprawny – używam czasu z serwera")
        }
    }
}
