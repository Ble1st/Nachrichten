package de.ble1st.nachrichten.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.ble1st.nachrichten.NachrichtenApp
import de.ble1st.nachrichten.R
import de.ble1st.nachrichten.launch.LaunchRequest
import de.ble1st.nachrichten.role.DefaultSmsRoleManager
import de.ble1st.nachrichten.ui.conversation.ConversationScreen
import de.ble1st.nachrichten.ui.conversations.ConversationListScreen
import de.ble1st.nachrichten.ui.newmessage.NewMessageScreen
import de.ble1st.nachrichten.ui.onboarding.OnboardingScreen
import de.ble1st.nachrichten.ui.settings.LizenzScreen
import de.ble1st.nachrichten.ui.settings.SettingsScreen

private object Routes {
    const val ONBOARDING = "onboarding"
    const val CONVERSATIONS = "conversations"
    const val CONVERSATION = "conversation/{threadId}"
    const val NEW_MESSAGE = "new_message"
    const val SETTINGS = "settings"
    const val LIZENZEN = "lizenzen"

    fun conversation(threadId: Long) = "conversation/$threadId"
}

/** Ab dieser Fensterbreite stehen Liste und Konversation nebeneinander (Tablet, aufgeklapptes
 * Foldable, Querformat großer Geräte). Ab targetSdk 36 ignoriert Android dort jede Orientierungs-
 * oder Größenvorgabe – eine auf Handybreite gestreckte Liste wäre die Folge. 720 dp statt Materials
 * 840 dp, damit auch innere Foldable-Displays die Zweispalten-Ansicht bekommen; die Liste hat dann
 * feste 360 dp, der Konversation bleiben mindestens 360 dp. */
private val TWO_PANE_MIN_WIDTH = 720.dp
private val LIST_PANE_WIDTH = 360.dp

@Composable
fun AppNavHost(launchRequest: LaunchRequest?, onLaunchHandled: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as NachrichtenApp
    val navController = rememberNavController()
    var isReady by remember { mutableStateOf(DefaultSmsRoleManager(context).isDefault()) }

    // Nur in der Zweispalten-Ansicht genutzt: welche Konversation rechts offen ist.
    var selectedThreadId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Vorbefüllter Text aus einem SENDTO/SEND-Intent, bis die Ziel-Konversation ihn übernommen hat.
    var draftThreadId by rememberSaveable { mutableStateOf<Long?>(null) }
    var draftText by rememberSaveable { mutableStateOf("") }
    var newMessageDraft by rememberSaveable { mutableStateOf("") }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val twoPane = maxWidth >= TWO_PANE_MIN_WIDTH
        val currentTwoPane by rememberUpdatedState(twoPane)

        fun openThread(threadId: Long) {
            if (currentTwoPane) {
                navController.popBackStack(Routes.CONVERSATIONS, inclusive = false)
                selectedThreadId = threadId
            } else {
                navController.navigate(Routes.conversation(threadId)) {
                    popUpTo(Routes.CONVERSATIONS)
                    launchSingleTop = true
                }
            }
        }

        @Composable
        fun Conversation(threadId: Long, inPane: Boolean, onBack: () -> Unit) {
            ConversationScreen(
                threadId = threadId,
                onBack = onBack,
                showBackButton = !inPane,
                initialDraft = draftText.takeIf { draftThreadId == threadId && it.isNotEmpty() },
                onDraftConsumed = {
                    draftThreadId = null
                    draftText = ""
                },
            )
        }

        NavHost(navController = navController, startDestination = if (isReady) Routes.CONVERSATIONS else Routes.ONBOARDING) {
            composable(Routes.ONBOARDING) {
                OnboardingScreen(
                    onReady = {
                        isReady = true
                        navController.navigate(Routes.CONVERSATIONS) {
                            popUpTo(Routes.ONBOARDING) { inclusive = true }
                        }
                    },
                )
            }
            composable(Routes.CONVERSATIONS) {
                if (twoPane) {
                    BackHandler(enabled = selectedThreadId != null) { selectedThreadId = null }
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.width(LIST_PANE_WIDTH).fillMaxHeight()) {
                            ConversationListScreen(
                                onOpenThread = ::openThread,
                                onNewMessage = { navController.navigate(Routes.NEW_MESSAGE) },
                                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                                selectedThreadId = selectedThreadId,
                                onThreadDeleted = { id -> if (selectedThreadId == id) selectedThreadId = null },
                            )
                        }
                        VerticalDivider()
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            val selected = selectedThreadId
                            if (selected != null) {
                                Conversation(selected, inPane = true, onBack = { selectedThreadId = null })
                            } else {
                                NoConversationSelected()
                            }
                        }
                    }
                } else {
                    ConversationListScreen(
                        onOpenThread = ::openThread,
                        onNewMessage = { navController.navigate(Routes.NEW_MESSAGE) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                    )
                }
            }
            composable(
                route = Routes.CONVERSATION,
                arguments = listOf(navArgument("threadId") { type = NavType.LongType }),
            ) { entry ->
                val threadId = entry.arguments?.getLong("threadId") ?: return@composable
                Conversation(threadId, inPane = false, onBack = { navController.popBackStack() })
            }
            composable(Routes.NEW_MESSAGE) {
                NewMessageScreen(
                    onBack = { navController.popBackStack() },
                    initialBody = newMessageDraft,
                    onThreadReady = { threadId ->
                        if (newMessageDraft.isNotEmpty()) {
                            draftThreadId = threadId
                            draftText = newMessageDraft
                            newMessageDraft = ""
                        }
                        openThread(threadId)
                    },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(onBack = { navController.popBackStack() }, onOpenLizenzen = { navController.navigate(Routes.LIZENZEN) })
            }
            composable(Routes.LIZENZEN) {
                LizenzScreen(onBack = { navController.popBackStack() })
            }
        }

        // Wechsel zwischen ein- und zweispaltig (Drehen, Auf-/Zuklappen, Fenstergröße) ohne dass die
        // offene Konversation verloren geht.
        LaunchedEffect(twoPane) {
            if (twoPane) {
                moveOpenConversationIntoPane(navController)?.let { selectedThreadId = it }
            } else {
                selectedThreadId?.let { id ->
                    selectedThreadId = null
                    navController.navigate(Routes.conversation(id)) {
                        popUpTo(Routes.CONVERSATIONS)
                        launchSingleTop = true
                    }
                }
            }
        }

        // Auftrag aus Benachrichtigung/Verknüpfung/fremder App. Ohne Standard-SMS-Rolle bleibt er
        // liegen, bis das Onboarding abgeschlossen ist.
        LaunchedEffect(launchRequest, isReady) {
            val request = launchRequest ?: return@LaunchedEffect
            if (!isReady) return@LaunchedEffect
            when (request) {
                is LaunchRequest.OpenThread -> openThread(request.threadId)
                is LaunchRequest.Compose -> if (request.recipients.isEmpty()) {
                    newMessageDraft = request.body
                    navController.navigate(Routes.NEW_MESSAGE) {
                        popUpTo(Routes.CONVERSATIONS)
                        launchSingleTop = true
                    }
                } else {
                    val threadId = runCatching { app.messageRepository.getOrCreateThreadId(request.recipients) }.getOrNull()
                    if (threadId != null) {
                        if (request.body.isNotEmpty()) {
                            draftThreadId = threadId
                            draftText = request.body
                        }
                        openThread(threadId)
                    }
                }
            }
            onLaunchHandled()
        }
    }
}

/** Liegt beim Wechsel auf zweispaltig eine Konversation als eigener Bildschirm oben auf dem Stapel,
 * wird sie abgeräumt und ihre ID zurückgegeben, damit sie rechts in der Liste weiterläuft. */
private fun moveOpenConversationIntoPane(navController: NavHostController): Long? {
    val entry = navController.currentBackStackEntry ?: return null
    if (entry.destination.route != Routes.CONVERSATION) return null
    val threadId = entry.arguments?.getLong("threadId") ?: return null
    navController.popBackStack(Routes.CONVERSATIONS, inclusive = false)
    return threadId
}

@Composable
private fun NoConversationSelected() {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                stringResource(R.string.conversation_none_selected),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(32.dp),
            )
        }
    }
}
