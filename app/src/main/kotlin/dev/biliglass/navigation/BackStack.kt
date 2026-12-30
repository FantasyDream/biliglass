package dev.biliglass.navigation

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import java.util.UUID

/** One saved page on a back stack; [id] keeps two visits to the same destination apart. */
@Serializable
data class NavPage(val key: Destination, val id: String = UUID.randomUUID().toString()) : NavKey

val BackStackConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) { subclass(NavPage::class, NavPage.serializer()) }
    }
}

@Composable
fun rememberRootBackStack(root: Destination): NavBackStack<NavKey> =
    rememberNavBackStack(BackStackConfiguration, NavPage(root))

val NavKey.destination: Destination
    get() = (this as NavPage).key

val NavKey.pageId: String
    get() = (this as NavPage).id
