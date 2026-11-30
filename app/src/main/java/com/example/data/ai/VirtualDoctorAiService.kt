package com.example.data.ai

import android.util.Log
import com.example.data.model.ChatMessage
import com.example.data.model.HealthInsight
import com.example.data.model.SymptomCheckIn
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class CheckInAiAnalysis(
    val doctorOpeningMessage: String,
    val quickReplies: List<String>,
    val assessmentTitle: String,
    val assessmentSummary: String,
    val insight: HealthInsight
)

data class DoctorFollowUpResult(
    val replyText: String,
    val quickReplies: List<String>,
    val includeAssessmentCard: Boolean,
    val assessmentTitle: String?,
    val assessmentSummary: String?
)

class VirtualDoctorAiService {
    private val chatSystemInstruction = content {
        text(
            "You are VitalSense AI Virtual Doctor, a warm, clinically careful health companion. " +
                "Provide preliminary wellness guidance only—never diagnose definitively or prescribe medication. " +
                "Keep replies concise (2-4 sentences), empathetic, and practical. Ask at most 1 clear clarifying follow-up question when helpful, " +
                "and remind the user to seek in-person medical care if severe or worsening symptoms occur."
        )
    }

    private val streamingModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            systemInstruction = chatSystemInstruction
        )
    }

    private val checkInSchema = Schema.obj(
        properties = mapOf(
            "doctorOpeningMessage" to Schema.string(description = "Empathetic 2-3 sentence preliminary doctor message addressing the user's symptoms and asking one clarifying question."),
            "quickReplies" to Schema.array(items = Schema.string(), description = "2 to 3 short tap-to-answer quick replies (e.g., Yes, No, Not sure)."),
            "assessmentTitle" to Schema.string(description = "Short title like Preliminary Assessment Ready"),
            "assessmentSummary" to Schema.string(description = "1-2 sentence summary for the inline chat card."),
            "riskLevel" to Schema.string(description = "Risk badge label e.g. Low Risk — Looking Good or Low-to-Moderate Risk — Monitor Closely"),
            "riskTier" to Schema.enumeration(values = listOf("low", "moderate", "elevated"), description = "Risk tier classification"),
            "summary" to Schema.string(description = "2-3 sentence overall risk insight explanation."),
            "confidenceLabel" to Schema.string(description = "e.g. AI Confidence: High"),
            "confidenceSubtitle" to Schema.string(description = "e.g. Based on your recent daily check-ins"),
            "healthScore" to Schema.integer(description = "Overall daily health status score from 0 to 100"),
            "healthLabel" to Schema.string(description = "Short status label: Great, Good, Fair, or Monitor"),
            "statusHeadline" to Schema.string(description = "Short 6-10 word status line for the Home card"),
            "alertTitle" to Schema.string(description = "Alert card title, e.g. Early Pattern Alert or Daily Wellness Status"),
            "alertDescription" to Schema.string(description = "1 sentence alert card description"),
            "redFlags" to Schema.array(items = Schema.string(), description = "3 specific red-flag warning signs to see a real doctor")
        )
    )

    private val structuredAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = checkInSchema
            }
        )
    }

    suspend fun analyzeCheckIn(
        userId: String,
        userName: String,
        latestCheckIn: SymptomCheckIn,
        recentCheckIns: List<SymptomCheckIn>
    ): CheckInAiAnalysis {
        val recentSummary = recentCheckIns.take(7).joinToString("\n") { entry ->
            val syms = if (entry.symptoms.isEmpty()) "None" else entry.symptoms.joinToString(", ")
            "- ${entry.dayLabel} (${entry.dateKey}): energy ${entry.energyScore}/10, severity=${entry.severity}, symptoms=[$syms], note=${entry.note.orEmpty()}"
        }

        val prompt = """
            Analyze this daily symptom check-in for $userName and generate a preliminary clinical guidance response plus updated risk insights.
            
            Today's Check-in:
            - Energy/Wellness: ${latestCheckIn.energyScore}/10
            - Symptoms: ${if (latestCheckIn.symptoms.isEmpty()) "None reported" else latestCheckIn.symptoms.joinToString(", ")}
            - Overall Severity: ${latestCheckIn.severity}
            - Optional Note: ${latestCheckIn.note ?: "None"}
            
            Recent 7-Day History (${recentCheckIns.size} check-ins):
            $recentSummary
            
            Remember: Preliminary guidance only, never diagnose definitively, keep all fields concise and practical.
        """.trimIndent()

        try {
            val response = withTimeout(60_000L) {
                structuredAnalysisModel.generateContent(prompt)
            }
            val jsonStr = response.text ?: throw IllegalStateException("AI returned empty analysis.")
            val json = JSONObject(jsonStr)

            val quickRepliesArr = json.getJSONArray("quickReplies")
            val quickReplies = (0 until quickRepliesArr.length()).mapNotNull {
                quickRepliesArr.optString(it).takeIf { s -> s.isNotBlank() }
            }.take(3).ifEmpty { listOf("Yes", "No", "Not sure") }

            val redFlagsArr = json.getJSONArray("redFlags")
            val redFlags = (0 until redFlagsArr.length()).mapNotNull {
                redFlagsArr.optString(it).takeIf { s -> s.isNotBlank() }
            }.take(5)

            val insight = HealthInsight(
                userId = userId,
                riskLevel = json.optString("riskLevel", "Low-to-Moderate Risk — Monitor Closely"),
                riskTier = json.optString("riskTier", "low"),
                summary = json.optString("summary", "Keep monitoring your daily symptoms and rest well."),
                confidenceLabel = json.optString("confidenceLabel", "AI Confidence: High"),
                confidenceSubtitle = json.optString("confidenceSubtitle", "Based on ${recentCheckIns.size} daily check-ins"),
                healthScore = json.optInt("healthScore", 82).toLong().coerceIn(0L, 100L),
                healthLabel = json.optString("healthLabel", "Good"),
                statusHeadline = json.optString("statusHeadline", "Check-in reviewed by VitalSense AI"),
                alertTitle = json.optString("alertTitle", "Early Pattern Alert"),
                alertDescription = json.optString("alertDescription", "Tap to view your updated risk insights"),
                redFlags = redFlags
            )

            return CheckInAiAnalysis(
                doctorOpeningMessage = json.optString(
                    "doctorOpeningMessage",
                    "Thanks for logging today's check-in, $userName. How long have these symptoms been noticeable?"
                ),
                quickReplies = quickReplies,
                assessmentTitle = json.optString("assessmentTitle", "Preliminary Assessment Ready"),
                assessmentSummary = json.optString("assessmentSummary", insight.summary),
                insight = insight
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Check-in analysis timed out", e)
            throw IllegalStateException("AI analysis timed out after 60 seconds. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to analyze check-in with Gemini", e)
            throw e
        }
    }

    suspend fun streamDoctorReply(
        historyMessages: List<ChatMessage>,
        userMessage: String,
        recentCheckIns: List<SymptomCheckIn>,
        onChunkAccumulated: (String) -> Unit
    ): DoctorFollowUpResult {
        val contextPrefix = if (recentCheckIns.isNotEmpty()) {
            val latest = recentCheckIns.first()
            "Context — user's latest check-in (${latest.dateKey}): energy ${latest.energyScore}/10, severity ${latest.severity}, symptoms: ${latest.symptoms.joinToString(", ").ifBlank { "none" }}. "
        } else {
            ""
        }

        val chatHistory = historyMessages.takeLast(12).map { msg ->
            val role = if (msg.sender == "user") "user" else "model"
            content(role) { text(msg.text) }
        }

        val chat = streamingModel.startChat(history = chatHistory)
        val accumulated = StringBuilder()

        try {
            withTimeout(60_000L) {
                chat.sendMessageStream(contextPrefix + userMessage).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        accumulated.append(piece)
                        onChunkAccumulated(accumulated.toString())
                    }
                }
            }
            val finalText = accumulated.toString().trim()
            if (finalText.isBlank()) {
                throw IllegalStateException("Virtual Doctor returned an empty response.")
            }

            val lower = finalText.lowercase()
            val showAssessment = lower.contains("insight") || lower.contains("monitor") ||
                lower.contains("hydration") || lower.contains("rest") || historyMessages.size >= 2

            val replies = when {
                finalText.contains("?") -> listOf("Yes, that applies", "No, not really", "Tell me self-care steps")
                else -> listOf("What should I watch for?", "Any self-care tips?", "View risk summary")
            }

            return DoctorFollowUpResult(
                replyText = finalText,
                quickReplies = replies,
                includeAssessmentCard = showAssessment,
                assessmentTitle = if (showAssessment) "Preliminary Assessment Ready" else null,
                assessmentSummary = if (showAssessment) {
                    "Based on your recent symptoms and conversation, review your personalized care steps and red-flag guidance."
                } else {
                    null
                }
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Streaming chat reply timed out", e)
            throw IllegalStateException("Virtual Doctor response timed out after 60 seconds. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Streaming chat reply failed", e)
            throw e
        }
    }

    private companion object {
        const val TAG = "VirtualDoctorAi"
    }
}
