package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.ai.VirtualDoctorAiService
import com.example.data.model.UiState
import com.example.data.repository.VitalSenseRepository
import com.example.firebase.configureAppCheck
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.attemptAutoSignIn
import com.example.ui.auth.signOut
import com.example.ui.components.HealthRemindersDialog
import com.example.ui.components.VitalBottomBar
import com.example.ui.components.VitalNavigationRail
import com.example.ui.components.VitalTab
import com.example.ui.components.VitalTopBar
import com.example.ui.screens.HealthInsightsScreen
import com.example.ui.screens.HomeDashboardScreen
import com.example.ui.screens.SymptomCheckInScreen
import com.example.ui.screens.VirtualDoctorChatScreen
import com.example.ui.theme.VitalSenseTheme
import com.example.ui.viewmodel.VitalSenseViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure App Check with launch intent before any UI, ViewModel, or Firebase operations
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            VitalSenseTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var isCheckingAutoSignIn by remember { mutableStateOf(Firebase.auth.currentUser == null) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    LaunchedEffect(Unit) {
        if (currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {
                    currentUser = Firebase.auth.currentUser
                    isCheckingAutoSignIn = false
                },
                onUnauthenticated = {
                    isCheckingAutoSignIn = false
                },
                scope = scope
            )
        } else {
            isCheckingAutoSignIn = false
        }
    }

    val activeUser = currentUser
    if (isCheckingAutoSignIn) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
    } else if (activeUser == null) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = Firebase.auth.currentUser
            }
        )
    } else {
        val uid = activeUser.uid
        val displayName = activeUser.displayName
            ?: activeUser.email?.substringBefore("@")
            ?: "Friend"

        key(uid) {
            VitalSenseShell(
                currentUserId = uid,
                displayName = displayName,
                onSignOut = {
                    signOut(
                        credentialManager = credentialManager,
                        scope = scope,
                        onSignOutComplete = {
                            currentUser = null
                        }
                    )
                }
            )
        }
    }
}

@Composable
fun VitalSenseShell(
    currentUserId: String,
    displayName: String,
    onSignOut: () -> Unit
) {
    val viewModel: VitalSenseViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                VitalSenseViewModel(
                    repository = VitalSenseRepository(db),
                    aiService = VirtualDoctorAiService(),
                    currentUserId = currentUserId,
                    initialDisplayName = displayName
                )
            }
        }
    )

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: VitalTab.HOME.route
    val currentTab = VitalTab.entries.firstOrNull { it.route == currentRoute } ?: VitalTab.HOME

    val userProfileState by viewModel.userProfileState.collectAsStateWithLifecycle()
    val checkInsState by viewModel.checkInsState.collectAsStateWithLifecycle()
    val selfCareState by viewModel.selfCareStepsState.collectAsStateWithLifecycle()
    val chatMessagesState by viewModel.chatMessagesState.collectAsStateWithLifecycle()
    val insightState by viewModel.insightState.collectAsStateWithLifecycle()
    val weekTimeline by viewModel.weekTimeline.collectAsStateWithLifecycle()
    val selectedTimelineDayIndex by viewModel.selectedTimelineDayIndex.collectAsStateWithLifecycle()
    val checkInForm by viewModel.checkInForm.collectAsStateWithLifecycle()
    val streamingDoctorText by viewModel.streamingDoctorText.collectAsStateWithLifecycle()
    val isDoctorThinking by viewModel.isDoctorThinking.collectAsStateWithLifecycle()
    val transientError by viewModel.transientError.collectAsStateWithLifecycle()
    val hasUnreadNotification by viewModel.hasUnreadNotification.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showNotifDialog by remember { mutableStateOf(false) }

    LaunchedEffect(transientError) {
        val message = transientError
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearTransientError()
        }
    }

    // Surface Firestore stream errors cleanly via snackbar without crashing
    val streamError = listOfNotNull(
        (userProfileState as? UiState.Error)?.message,
        (checkInsState as? UiState.Error)?.message,
        (selfCareState as? UiState.Error)?.message,
        (chatMessagesState as? UiState.Error)?.message,
        (insightState as? UiState.Error)?.message
    ).firstOrNull()

    LaunchedEffect(streamError) {
        if (!streamError.isNullOrBlank()) {
            snackbarHostState.showSnackbar(streamError)
        }
    }

    fun navigateToTab(tab: VitalTab) {
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val activeProfile = (userProfileState as? UiState.Success)?.data
    val activeInsight = (insightState as? UiState.Success)?.data
    val activeSelfCare = (selfCareState as? UiState.Success)?.data.orEmpty()
    val activeMessages = (chatMessagesState as? UiState.Success)?.data.orEmpty()
    val effectiveName = activeProfile?.displayName?.takeIf { it.isNotBlank() } ?: displayName
    val firstName = effectiveName.trim().substringBefore(" ").ifBlank { "Friend" }

    if (showNotifDialog) {
        HealthRemindersDialog(
            alertTitle = activeInsight?.alertTitle ?: "Daily Health Check-In",
            alertDescription = activeInsight?.alertDescription
                ?: "Complete your quick 30-sec daily check-in to keep your insights up to date.",
            onDismiss = { showNotifDialog = false },
            onGoToInsights = {
                showNotifDialog = false
                navigateToTab(VitalTab.INSIGHTS)
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (isWideScreen) {
                VitalNavigationRail(
                    currentTab = currentTab,
                    onSelectTab = ::navigateToTab
                )
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    VitalTopBar(
                        currentTab = currentTab,
                        userName = effectiveName,
                        hasUnreadNotification = hasUnreadNotification,
                        onNotificationClick = {
                            viewModel.markNotificationsRead()
                            showNotifDialog = true
                        },
                        onSignOutClick = onSignOut
                    )
                },
                bottomBar = {
                    if (!isWideScreen) {
                        VitalBottomBar(
                            currentTab = currentTab,
                            onSelectTab = ::navigateToTab
                        )
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = VitalTab.HOME.route,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    composable(VitalTab.HOME.route) {
                        HomeDashboardScreen(
                            userProfile = activeProfile,
                            fallbackDisplayName = displayName,
                            insight = activeInsight,
                            weekTimeline = weekTimeline,
                            hasUnreadNotification = hasUnreadNotification,
                            onNotificationClick = {
                                viewModel.markNotificationsRead()
                                showNotifDialog = true
                            },
                            onQuickCheckClick = { navigateToTab(VitalTab.CHECK_IN) },
                            onAssessRiskClick = { navigateToTab(VitalTab.INSIGHTS) }
                        )
                    }

                    composable(VitalTab.CHECK_IN.route) {
                        val scope = rememberCoroutineScope()
                        SymptomCheckInScreen(
                            formState = checkInForm,
                            availableSymptoms = viewModel.availableSymptoms,
                            onEnergyChange = viewModel::updateEnergyScore,
                            onToggleSymptom = viewModel::toggleSymptom,
                            onSelectSeverity = viewModel::selectSeverity,
                            onNoteChange = viewModel::updateNote,
                            onVoiceNoteResult = viewModel::appendVoiceNote,
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                            onSubmitAnalyze = {
                                viewModel.submitCheckInAndAnalyze {
                                    navigateToTab(VitalTab.VIRTUAL_DOC)
                                }
                            }
                        )
                    }

                    composable(VitalTab.VIRTUAL_DOC.route) {
                        val scope = rememberCoroutineScope()
                        VirtualDoctorChatScreen(
                            messages = activeMessages,
                            streamingDoctorText = streamingDoctorText,
                            isDoctorThinking = isDoctorThinking,
                            userFirstName = firstName,
                            onSendMessage = viewModel::sendDoctorMessage,
                            onViewRiskReportClick = { navigateToTab(VitalTab.INSIGHTS) },
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }

                    composable(VitalTab.INSIGHTS.route) {
                        HealthInsightsScreen(
                            insight = activeInsight,
                            weekTimeline = weekTimeline,
                            selectedDayIndex = selectedTimelineDayIndex,
                            selfCareSteps = activeSelfCare,
                            onSelectTimelineDay = viewModel::selectTimelineDay,
                            onToggleSelfCareStep = viewModel::toggleSelfCareStep,
                            onBuildSummaryText = viewModel::buildDoctorVisitSummary,
                            onNavigateToCheckIn = { navigateToTab(VitalTab.CHECK_IN) }
                        )
                    }
                }
            }
        }
    }
}
