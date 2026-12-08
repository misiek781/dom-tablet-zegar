package pl.msoltysiak.deskclock

import android.service.notification.NotificationListenerService

/**
 * Pusta usługa nasłuchu powiadomień. Android wymaga jej, aby aplikacja mogła odczytać
 * aktywne sesje multimediów (kafelek „Teraz gra”). Treść powiadomień nie jest czytana.
 */
class NowPlayingListenerService : NotificationListenerService()
