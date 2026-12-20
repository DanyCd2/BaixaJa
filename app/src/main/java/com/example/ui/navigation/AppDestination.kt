package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object SavedRoute

@Serializable
data object QueueRoute

@Serializable
data object HistoryRoute

@Serializable
data object SettingsRoute

@Serializable
data class MetadataRoute(val url: String)

@Serializable
data class PlayerRoute(val mediaUri: String, val title: String)

@Serializable
data object WhatsAppStatusRoute

@Serializable
data object BrowserRoute

@Serializable
data object AnalysesRoute
