package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.model.ChatMessage
import com.example.data.model.HealthInsight
import com.example.data.model.RiskTier
import com.example.data.model.SelfCareStep
import com.example.data.model.SeverityLevel
import com.example.data.model.SymptomCheckIn
import com.example.data.model.UserProfile
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class VitalSenseRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user operation." }
        }
        return uid
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    logStreamError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    fun observeCheckIns(userId: String): Flow<List<SymptomCheckIn>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/checkins"
        emitAll(
            db.collection("users").document(uid).collection("checkins")
                .orderBy("dateKey", Query.Direction.DESCENDING)
                .limit(14)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SymptomCheckIn::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeSelfCareSteps(userId: String): Flow<List<SelfCareStep>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/selfCare"
        emitAll(
            db.collection("users").document(uid).collection("selfCare")
                .orderBy("sortOrder", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SelfCareStep::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeChatMessages(userId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/chatMessages"
        emitAll(
            db.collection("users").document(uid).collection("chatMessages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .limit(60)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeLatestInsight(userId: String): Flow<HealthInsight?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/insights/latest"
        emitAll(
            db.collection("users").document(uid).collection("insights").document("latest")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            HealthInsight::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    logStreamError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    private fun logStreamError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        uid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }

    suspend fun ensureUserInitialized(userId: String, displayName: String): Result<Unit> {
        val safeName = displayName.trim().ifBlank { "Friend" }.take(80)
        var path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val userRef = db.collection("users").document(uid)
            val userSnap = userRef.get().await()
            if (!userSnap.exists()) {
                val profilePayload = mapOf(
                    "userId" to uid,
                    "displayName" to safeName,
                    "currentStreak" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                userRef.set(profilePayload).await()
            }

            // Initialize default self-care checklist items if none exist yet
            val selfCareCol = userRef.collection("selfCare")
            path = "users/$uid/selfCare"
            val selfCareSnap = selfCareCol.limit(1).get().await()
            if (selfCareSnap.isEmpty) {
                val defaults = listOf(
                    Triple(
                        "hydration",
                        "Hydration",
                        "Drink 2.5L of water steadily throughout the day"
                    ) to ("water_drop" to 0L),
                    Triple(
                        "rest_recovery",
                        "Rest & Recovery",
                        "Aim for 7–8 hours of uninterrupted sleep tonight"
                    ) to ("bedtime" to 1L),
                    Triple(
                        "continue_tracking",
                        "Continue Tracking",
                        "Complete your 30-sec daily check-ins to monitor trends"
                    ) to ("fact_check" to 2L)
                )
                defaults.forEach { (idTitleDesc, iconSort) ->
                    val (docId, title, desc) = idTitleDesc
                    val (iconKey, order) = iconSort
                    val payload = mapOf(
                        "userId" to uid,
                        "title" to title,
                        "description" to desc,
                        "iconKey" to iconKey,
                        "completed" to false,
                        "sortOrder" to order,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    selfCareCol.document(docId).set(payload).await()
                }
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveSymptomCheckIn(
        userId: String,
        energyScore: Int,
        symptoms: List<String>,
        severity: SeverityLevel,
        note: String?
    ): Result<SymptomCheckIn> {
        val dateKey = todayDateKey()
        var path = "users/$userId/checkins/$dateKey"
        return try {
            val uid = requireUserId(userId)
            val clampedEnergy = energyScore.coerceIn(1, 10)
            val cleanSymptoms = symptoms.map { it.trim().take(60) }.filter { it.isNotEmpty() }.take(15)
            val cleanNote = note?.trim()?.take(500)?.takeIf { it.isNotEmpty() }
            val dayLabel = todayShortLabel()

            val docRef = db.collection("users").document(uid).collection("checkins").document(dateKey)
            path = docRef.path
            val existing = docRef.get().await()

            if (existing.exists()) {
                val updateMap = mutableMapOf<String, Any>(
                    "dateKey" to dateKey,
                    "dayLabel" to dayLabel,
                    "energyScore" to clampedEnergy.toLong(),
                    "symptoms" to cleanSymptoms,
                    "severity" to severity.label,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanNote != null) {
                    updateMap["note"] = cleanNote
                }
                docRef.update(updateMap).await()
            } else {
                val createMap = mapOf(
                    "userId" to uid,
                    "dateKey" to dateKey,
                    "dayLabel" to dayLabel,
                    "energyScore" to clampedEnergy.toLong(),
                    "symptoms" to cleanSymptoms,
                    "severity" to severity.label,
                    "note" to cleanNote,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                docRef.set(createMap).await()
            }

            // Update user streak
            val userRef = db.collection("users").document(uid)
            path = userRef.path
            val userSnap = userRef.get().await()
            val lastDate = userSnap.getString("lastCheckInDate")
            val prevStreak = userSnap.getLong("currentStreak") ?: 0L
            val newStreak = when {
                lastDate == dateKey -> maxOf(1L, prevStreak)
                lastDate == yesterdayDateKey() -> prevStreak + 1L
                else -> 1L
            }
            if (userSnap.exists()) {
                userRef.update(
                    mapOf(
                        "currentStreak" to newStreak,
                        "lastCheckInDate" to dateKey,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(
                SymptomCheckIn(
                    id = dateKey,
                    userId = uid,
                    dateKey = dateKey,
                    dayLabel = dayLabel,
                    energyScore = clampedEnergy.toLong(),
                    symptoms = cleanSymptoms,
                    severity = severity.label,
                    note = cleanNote
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleSelfCareStep(
        userId: String,
        stepId: String,
        completed: Boolean
    ): Result<Unit> {
        var path = "users/$userId/selfCare/$stepId"
        return try {
            val uid = requireUserId(userId)
            require(stepId.isNotBlank()) { "Step ID cannot be blank" }
            val docRef = db.collection("users").document(uid).collection("selfCare").document(stepId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "completed" to completed,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addChatMessage(
        userId: String,
        sender: String,
        text: String,
        quickReplies: List<String> = emptyList(),
        hasAssessmentCard: Boolean = false,
        assessmentTitle: String? = null,
        assessmentSummary: String? = null
    ): Result<Unit> {
        var path = "users/$userId/chatMessages"
        return try {
            val uid = requireUserId(userId)
            val safeSender = if (sender == "user") "user" else "doctor"
            val safeText = text.trim().take(4000)
            require(safeText.isNotEmpty()) { "Message text cannot be empty" }
            val safeReplies = quickReplies.map { it.trim().take(80) }.filter { it.isNotEmpty() }.take(5)
            val safeTitle = assessmentTitle?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
            val safeSummary = assessmentSummary?.trim()?.take(500)?.takeIf { it.isNotEmpty() }

            val docRef = db.collection("users").document(uid).collection("chatMessages").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "sender" to safeSender,
                "text" to safeText,
                "quickReplies" to safeReplies.takeIf { it.isNotEmpty() },
                "hasAssessmentCard" to hasAssessmentCard,
                "assessmentTitle" to safeTitle,
                "assessmentSummary" to safeSummary,
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveLatestInsight(
        userId: String,
        insight: HealthInsight
    ): Result<Unit> {
        var path = "users/$userId/insights/latest"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid).collection("insights").document("latest")
            path = docRef.path
            val existing = docRef.get().await()

            val safeTier = RiskTier.fromRaw(insight.riskTier).wireValue
            val safeRedFlags = insight.redFlags.map { it.trim().take(160) }.filter { it.isNotEmpty() }.take(10)
            val safeScore = insight.healthScore.coerceIn(0L, 100L)

            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "riskLevel" to insight.riskLevel.trim().take(80).ifBlank { "Low Risk" },
                        "riskTier" to safeTier,
                        "summary" to insight.summary.trim().take(1000).ifBlank { "Keep monitoring daily." },
                        "confidenceLabel" to insight.confidenceLabel.trim().take(80).ifBlank { "AI Confidence: Moderate" },
                        "confidenceSubtitle" to insight.confidenceSubtitle.trim().take(120).ifBlank { "Based on recent check-ins" },
                        "healthScore" to safeScore,
                        "healthLabel" to insight.healthLabel.trim().take(40).ifBlank { "Good" },
                        "statusHeadline" to insight.statusHeadline.trim().take(160).ifBlank { "Daily check-in reviewed" },
                        "alertTitle" to insight.alertTitle.trim().take(100).ifBlank { "Pattern Overview" },
                        "alertDescription" to insight.alertDescription.trim().take(240).ifBlank { "Tap to view full insights" },
                        "redFlags" to safeRedFlags,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "riskLevel" to insight.riskLevel.trim().take(80).ifBlank { "Low Risk" },
                        "riskTier" to safeTier,
                        "summary" to insight.summary.trim().take(1000).ifBlank { "Keep monitoring daily." },
                        "confidenceLabel" to insight.confidenceLabel.trim().take(80).ifBlank { "AI Confidence: Moderate" },
                        "confidenceSubtitle" to insight.confidenceSubtitle.trim().take(120).ifBlank { "Based on recent check-ins" },
                        "healthScore" to safeScore,
                        "healthLabel" to insight.healthLabel.trim().take(40).ifBlank { "Good" },
                        "statusHeadline" to insight.statusHeadline.trim().take(160).ifBlank { "Daily check-in reviewed" },
                        "alertTitle" to insight.alertTitle.trim().take(100).ifBlank { "Pattern Overview" },
                        "alertDescription" to insight.alertDescription.trim().take(240).ifBlank { "Tap to view full insights" },
                        "redFlags" to safeRedFlags,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    companion object {
        fun todayDateKey(): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        fun yesterdayDateKey(): String {
            val cal = Calendar.getInstance()
            cal.add(Calendar.DAY_OF_YEAR, -1)
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        }

        fun todayShortLabel(): String =
            SimpleDateFormat("EEE", Locale.US).format(Date())
    }
}
