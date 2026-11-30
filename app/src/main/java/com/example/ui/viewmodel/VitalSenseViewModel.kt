package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.VirtualDoctorAiService
import com.example.data.model.ChatMessage
import com.example.data.model.HealthInsight
import com.example.data.model.RiskTier
import com.example.data.model.SelfCareStep
import com.example.data.model.SeverityLevel
import com.example.data.model.SymptomCheckIn
import com.example.data.model.TimelineDayItem
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.repository.VitalSenseRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class CheckInFormState(
    val energyScore: Int = 6,
    val selectedSymptoms: Set<String> = emptySet(),
    val severity: SeverityLevel = SeverityLevel.MILD,
    val note: String = "",
    val isSubmitting: Boolean = false
)

class VitalSenseViewModel(
    private val repository: VitalSenseRepository,
    private val aiService: VirtualDoctorAiService,
    val currentUserId: String,
    private val initialDisplayName: String
) : ViewModel() {

    val availableSymptoms = listOf(
        "Headache",
        "Fatigue",
        "Sore Throat",
        "Cough",
        "Mild Fever",
        "Stomachache",
        "Body Ache"
    )

    val userProfileState: StateFlow<UiState<UserProfile?>> =
        repository.observeUserProfile(currentUserId)
            .toUiStateFlow("Failed to load user profile")

    val checkInsState: StateFlow<UiState<List<SymptomCheckIn>>> =
        repository.observeCheckIns(currentUserId)
            .toUiStateFlow("Failed to load symptom check-ins")

    val selfCareStepsState: StateFlow<UiState<List<SelfCareStep>>> =
        repository.observeSelfCareSteps(currentUserId)
            .toUiStateFlow("Failed to load self-care steps")

    val chatMessagesState: StateFlow<UiState<List<ChatMessage>>> =
        repository.observeChatMessages(currentUserId)
            .toUiStateFlow("Failed to load chat history")

    val insightState: StateFlow<UiState<HealthInsight?>> =
        repository.observeLatestInsight(currentUserId)
            .toUiStateFlow("Failed to load health insights")

    val weekTimeline: StateFlow<List<TimelineDayItem>> =
        checkInsState.map { state ->
            val checkIns = (state as? UiState.Success)?.data.orEmpty()
            buildCurrentWeekTimeline(checkIns)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = buildCurrentWeekTimeline(emptyList())
        )

    private val _selectedTimelineDayIndex = MutableStateFlow(todayWeekdayIndex())
    val selectedTimelineDayIndex: StateFlow<Int> = _selectedTimelineDayIndex.asStateFlow()

    private val _checkInForm = MutableStateFlow(CheckInFormState())
    val checkInForm: StateFlow<CheckInFormState> = _checkInForm.asStateFlow()

    private val _streamingDoctorText = MutableStateFlow<String?>(null)
    val streamingDoctorText: StateFlow<String?> = _streamingDoctorText.asStateFlow()

    private val _isDoctorThinking = MutableStateFlow(false)
    val isDoctorThinking: StateFlow<Boolean> = _isDoctorThinking.asStateFlow()

    private val _transientError = MutableStateFlow<String?>(null)
    val transientError: StateFlow<String?> = _transientError.asStateFlow()

    private val _hasUnreadNotification = MutableStateFlow(true)
    val hasUnreadNotification: StateFlow<Boolean> = _hasUnreadNotification.asStateFlow()

    init {
        viewModelScope.launch {
            val result = repository.ensureUserInitialized(currentUserId, initialDisplayName)
            result.onFailure { error ->
                _transientError.value = error.localizedMessage ?: "Failed to initialize profile"
            }
        }
        // Automatically select the most recent logged day in the timeline when check-ins load
        viewModelScope.launch {
            weekTimeline.collect { days ->
                val currentSelection = _selectedTimelineDayIndex.value
                if (currentSelection !in days.indices || !days[currentSelection].isLogged) {
                    val lastLogged = days.indexOfLast { it.isLogged }
                    if (lastLogged >= 0) {
                        _selectedTimelineDayIndex.value = lastLogged
                    }
                }
            }
        }
    }

    private fun <T> Flow<T>.toUiStateFlow(fallbackMessage: String): StateFlow<UiState<T>> =
        this.map<T, UiState<T>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, fallbackMessage, rootError)
                emit(UiState.Error(rootError.message ?: fallbackMessage))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    fun clearTransientError() {
        _transientError.value = null
    }

    fun markNotificationsRead() {
        _hasUnreadNotification.value = false
    }

    fun selectTimelineDay(index: Int) {
        if (index in 0..6) {
            _selectedTimelineDayIndex.value = index
        }
    }

    fun updateEnergyScore(score: Int) {
        _checkInForm.value = _checkInForm.value.copy(energyScore = score.coerceIn(1, 10))
    }

    fun toggleSymptom(symptom: String) {
        val current = _checkInForm.value.selectedSymptoms
        val next = if (symptom in current) current - symptom else current + symptom
        _checkInForm.value = _checkInForm.value.copy(selectedSymptoms = next)
    }

    fun selectSeverity(severity: SeverityLevel) {
        _checkInForm.value = _checkInForm.value.copy(severity = severity)
    }

    fun updateNote(note: String) {
        _checkInForm.value = _checkInForm.value.copy(note = note.take(500))
    }

    fun appendVoiceNote(transcript: String) {
        val clean = transcript.trim()
        if (clean.isEmpty()) return
        val existing = _checkInForm.value.note.trim()
        val combined = if (existing.isEmpty()) clean else "$existing $clean"
        _checkInForm.value = _checkInForm.value.copy(note = combined.take(500))
    }

    fun submitCheckInAndAnalyze(onNavigateToDoctor: () -> Unit) {
        val form = _checkInForm.value
        if (form.isSubmitting) return

        viewModelScope.launch {
            _checkInForm.value = form.copy(isSubmitting = true)
            try {
                val saveResult = repository.saveSymptomCheckIn(
                    userId = currentUserId,
                    energyScore = form.energyScore,
                    symptoms = form.selectedSymptoms.toList(),
                    severity = form.severity,
                    note = form.note
                )

                val savedCheckIn = saveResult.getOrElse { error ->
                    _transientError.value = error.localizedMessage ?: "Could not save check-in."
                    return@launch
                }

                // Append the user's check-in summary into Virtual Doctor chat
                val symptomDesc = if (savedCheckIn.symptoms.isEmpty()) {
                    "no specific symptoms"
                } else {
                    savedCheckIn.symptoms.joinToString(", ").lowercase()
                }
                val noteSuffix = if (!savedCheckIn.note.isNullOrBlank()) " Note: \"${savedCheckIn.note}\"" else ""
                val userSummaryText =
                    "Today's check-in: Energy ${savedCheckIn.energyScore}/10, ${savedCheckIn.severity.lowercase()} severity, reporting $symptomDesc.$noteSuffix"

                repository.addChatMessage(
                    userId = currentUserId,
                    sender = "user",
                    text = userSummaryText
                )

                // Navigate smoothly to Virtual Doc while AI processes
                onNavigateToDoctor()
                _isDoctorThinking.value = true

                val recentList = (checkInsState.value as? UiState.Success)?.data.orEmpty()
                val userName = (userProfileState.value as? UiState.Success)?.data?.displayName
                    ?: initialDisplayName

                val analysis = aiService.analyzeCheckIn(
                    userId = currentUserId,
                    userName = userName,
                    latestCheckIn = savedCheckIn,
                    recentCheckIns = (listOf(savedCheckIn) + recentList).distinctBy { it.dateKey }
                )

                repository.saveLatestInsight(currentUserId, analysis.insight).onFailure { error ->
                    _transientError.value = error.localizedMessage ?: "Failed to save insights."
                }

                repository.addChatMessage(
                    userId = currentUserId,
                    sender = "doctor",
                    text = analysis.doctorOpeningMessage,
                    quickReplies = analysis.quickReplies,
                    hasAssessmentCard = true,
                    assessmentTitle = analysis.assessmentTitle,
                    assessmentSummary = analysis.assessmentSummary
                ).onFailure { error ->
                    _transientError.value = error.localizedMessage ?: "Failed to save AI response."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Check-in analysis failed", e)
                _transientError.value = e.localizedMessage ?: "AI analysis failed. Please try again."
            } finally {
                _checkInForm.value = _checkInForm.value.copy(isSubmitting = false)
                _isDoctorThinking.value = false
            }
        }
    }

    fun sendDoctorMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _isDoctorThinking.value) return

        viewModelScope.launch {
            _isDoctorThinking.value = true
            _streamingDoctorText.value = ""
            try {
                val history = (chatMessagesState.value as? UiState.Success)?.data.orEmpty()
                val recentCheckIns = (checkInsState.value as? UiState.Success)?.data.orEmpty()

                val saveUserResult = repository.addChatMessage(
                    userId = currentUserId,
                    sender = "user",
                    text = trimmed
                )
                saveUserResult.onFailure { error ->
                    _transientError.value = error.localizedMessage ?: "Failed to send message."
                    return@launch
                }

                val aiResult = aiService.streamDoctorReply(
                    historyMessages = history,
                    userMessage = trimmed,
                    recentCheckIns = recentCheckIns,
                    onChunkAccumulated = { partial ->
                        _streamingDoctorText.value = partial
                    }
                )

                _streamingDoctorText.value = null
                repository.addChatMessage(
                    userId = currentUserId,
                    sender = "doctor",
                    text = aiResult.replyText,
                    quickReplies = aiResult.quickReplies,
                    hasAssessmentCard = aiResult.includeAssessmentCard,
                    assessmentTitle = aiResult.assessmentTitle,
                    assessmentSummary = aiResult.assessmentSummary
                ).onFailure { error ->
                    _transientError.value = error.localizedMessage ?: "Failed to store AI reply."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send doctor chat message", e)
                _transientError.value = e.localizedMessage ?: "Virtual Doctor could not respond."
            } finally {
                _streamingDoctorText.value = null
                _isDoctorThinking.value = false
            }
        }
    }

    fun toggleSelfCareStep(step: SelfCareStep) {
        viewModelScope.launch {
            repository.toggleSelfCareStep(
                userId = currentUserId,
                stepId = step.id,
                completed = !step.completed
            ).onFailure { error ->
                _transientError.value = error.localizedMessage ?: "Could not update self-care item."
            }
        }
    }

    fun buildDoctorVisitSummary(): String {
        val profile = (userProfileState.value as? UiState.Success)?.data
        val insight = (insightState.value as? UiState.Success)?.data ?: HealthInsight(userId = currentUserId)
        val checkIns = (checkInsState.value as? UiState.Success)?.data.orEmpty().take(7)
        val name = profile?.displayName ?: initialDisplayName

        return buildString {
            appendLine("VitalSense Health Summary — $name")
            appendLine("Generated: ${SimpleDateFormat("MMM d, yyyy h:mm a", Locale.US).format(Calendar.getInstance().time)}")
            appendLine()
            appendLine("Risk Level: ${insight.riskLevel}")
            appendLine("Daily Health Score: ${insight.healthScore}% (${insight.healthLabel})")
            appendLine("Summary: ${insight.summary}")
            appendLine()
            appendLine("Recent Check-ins:")
            if (checkIns.isEmpty()) {
                appendLine("- No check-ins recorded yet.")
            } else {
                checkIns.forEach { item ->
                    val syms = if (item.symptoms.isEmpty()) "None" else item.symptoms.joinToString(", ")
                    appendLine("- ${item.dateKey} (${item.dayLabel}): Energy ${item.energyScore}/10 | Severity: ${item.severity} | Symptoms: $syms")
                    if (!item.note.isNullOrBlank()) {
                        appendLine("  Note: ${item.note}")
                    }
                }
            }
            appendLine()
            appendLine("Note: Preliminary guidance only. Please review with a licensed healthcare professional.")
        }
    }

    private fun buildCurrentWeekTimeline(checkIns: List<SymptomCheckIn>): List<TimelineDayItem> {
        val byDate = checkIns.associateBy { it.dateKey }
        val cal = Calendar.getInstance()
        cal.firstDayOfWeek = Calendar.MONDAY
        // Rewind to Monday of the current week
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val diffFromMonday = (dayOfWeek - Calendar.MONDAY + 7) % 7
        cal.add(Calendar.DAY_OF_YEAR, -diffFromMonday)

        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dayFmt = SimpleDateFormat("EEE", Locale.US)
        val todayKey = VitalSenseRepository.todayDateKey()

        return (0 until 7).map { offset ->
            val dayDate = cal.time
            val key = dateFmt.format(dayDate)
            val label = dayFmt.format(dayDate)
            val entry = byDate[key]
            cal.add(Calendar.DAY_OF_YEAR, 1)

            if (entry != null) {
                val tier = when {
                    entry.severity.equals("Severe", ignoreCase = true) || entry.energyScore <= 3 -> RiskTier.ELEVATED
                    entry.symptoms.isNotEmpty() || entry.energyScore <= 5 -> RiskTier.MODERATE
                    else -> RiskTier.LOW
                }
                val intensity = when (tier) {
                    RiskTier.ELEVATED -> 0.92f
                    RiskTier.MODERATE -> if (entry.symptoms.size >= 2) 0.72f else 0.52f
                    RiskTier.LOW -> 0.25f
                }
                val statusTitle = if (entry.symptoms.isEmpty()) {
                    "Clear"
                } else {
                    entry.symptoms.take(2).joinToString(" + ")
                }
                val note = entry.note?.takeIf { it.isNotBlank() }
                    ?: "Energy ${entry.energyScore}/10 • ${entry.severity} overall"

                TimelineDayItem(
                    dayLabel = label,
                    dateKey = key,
                    statusTitle = statusTitle,
                    note = note,
                    intensityFraction = intensity,
                    tier = tier,
                    isLogged = true
                )
            } else {
                val isUpcoming = key > todayKey
                TimelineDayItem(
                    dayLabel = label,
                    dateKey = key,
                    statusTitle = if (isUpcoming) "Upcoming" else "Not Logged",
                    note = if (isUpcoming) "Scheduled daily check-in." else "No check-in logged for this day.",
                    intensityFraction = 0.16f,
                    tier = RiskTier.LOW,
                    isLogged = false
                )
            }
        }
    }

    private fun todayWeekdayIndex(): Int {
        val cal = Calendar.getInstance()
        return (cal.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
    }

    private companion object {
        const val TAG = "VitalSenseVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
