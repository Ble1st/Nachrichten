package de.ble1st.nachrichten.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.ble1st.nachrichten.role.DefaultSmsRoleManager
import de.ble1st.nachrichten.ui.conversation.ConversationScreen
import de.ble1st.nachrichten.ui.conversations.ConversationListScreen
import de.ble1st.nachrichten.ui.newmessage.NewMessageScreen
import de.ble1st.nachrichten.ui.onboarding.OnboardingScreen
import de.ble1st.nachrichten.ui.settings.SettingsScreen

private object Routes {
    const val ONBOARDING = "onboarding"
    const val CONVERSATIONS = "conversations"
    const val CONVERSATION = "conversation/{threadId}"
    const val NEW_MESSAGE = "new_message"
    const val SETTINGS = "settings"

    fun conversation(threadId: Long) = "conversation/$threadId"
}

@Composable
fun AppNavHost(initialThreadId: Long?) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val isReady = remember { DefaultSmsRoleManager(context).isDefault() }

    NavHost(navController = navController, startDestination = if (isReady) Routes.CONVERSATIONS else Routes.ONBOARDING) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                onReady = {
                    navController.navigate(Routes.CONVERSATIONS) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                },
            )
        }
        composable(Routes.CONVERSATIONS) {
            ConversationListScreen(
                onOpenThread = { id -> navController.navigate(Routes.conversation(id)) },
                onNewMessage = { navController.navigate(Routes.NEW_MESSAGE) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(
            route = Routes.CONVERSATION,
            arguments = listOf(navArgument("threadId") { type = NavType.LongType }),
        ) { entry ->
            val threadId = entry.arguments?.getLong("threadId") ?: return@composable
            ConversationScreen(threadId = threadId, onBack = { navController.popBackStack() })
        }
        composable(Routes.NEW_MESSAGE) {
            NewMessageScreen(
                onBack = { navController.popBackStack() },
                onThreadReady = { threadId ->
                    navController.navigate(Routes.conversation(threadId)) {
                        popUpTo(Routes.CONVERSATIONS)
                    }
                },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }

    LaunchedEffect(initialThreadId) {
        if (initialThreadId != null && isReady) {
            navController.navigate(Routes.conversation(initialThreadId))
        }
    }
}
