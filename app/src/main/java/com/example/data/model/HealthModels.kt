package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class SeverityLevel(val label: String) {
    MILD("Mild"),
    MODERATE("Moderate"),
    SEVERE("Severe");

    companion object {
        fun fromRaw(raw: String?): SeverityLevel =
            entries.firstOrNull { it.label.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: MILD
    }
}

enum class RiskTier(val wireValue: String) {
    LOW("low"),
    MODERATE("moderate"),
    ELEVATED("elevated");

    companion object {
        fun fromRaw(raw: String?): RiskTier =
            entries.firstOrNull { it.wireValue.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: LOW
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "Friend",
    val currentStreak: Long = 0L,
    val lastCheckInDate: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SymptomCheckIn(
    @DocumentId val id: String = "",
    val userId: String = "",
    val dateKey: String = "",
    val dayLabel: String = "",
    val energyScore: Long = 6L,
    val symptoms: List<String> = emptyList(),
    val severity: String = SeverityLevel.MILD.label,
    val note: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SelfCareStep(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val iconKey: String = "water_drop",
    val completed: Boolean = false,
    val sortOrder: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sender: String = "doctor",
    val text: String = "",
    val quickReplies: List<String> = emptyList(),
    val hasAssessmentCard: Boolean = false,
    val assessmentTitle: String? = null,
    val assessmentSummary: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class HealthInsight(
    @DocumentId val id: String = "",
    val userId: String = "",
    val riskLevel: String = "Low Risk — Baseline Healthy",
    val riskTier: String = RiskTier.LOW.wireValue,
    val summary: String = "Log your first quick daily check-in so VitalSense can analyze symptom patterns and provide personalized early insights.",
    val confidenceLabel: String = "AI Ready",
    val confidenceSubtitle: String = "Complete a 30-sec check-in to begin tracking",
    val healthScore: Long = 100L,
    val healthLabel: String = "Ready",
    val statusHeadline: String = "Complete your quick daily check-in for today's review",
    val alertTitle: String = "Early Pattern Monitoring",
    val alertDescription: String = "Daily check-ins help spot subtle fatigue or symptom patterns early.",
    val redFlags: List<String> = listOf(
        "Fever rising above 101°F (38.3°C)",
        "Severe, sudden headache or neck stiffness",
        "Symptoms persisting or worsening beyond 7 days"
    ),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class TimelineDayItem(
    val dayLabel: String,
    val dateKey: String,
    val statusTitle: String,
    val note: String,
    val intensityFraction: Float,
    val tier: RiskTier,
    val isLogged: Boolean
)
