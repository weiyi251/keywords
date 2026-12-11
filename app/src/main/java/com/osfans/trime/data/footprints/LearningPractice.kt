package com.osfans.trime.data.footprints

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable internal enum class WeaknessKind { FORGOTTEN, SPELLING }

@Serializable internal enum class SpellingOutcome { CORRECT, WRONG, REVEALED }
internal data class WeakWord(val word: SavedWordEntity, val failures: Int, val lastFailure: Long)

internal fun weakWords(words: List<SavedWordEntity>, events: List<LearningReviewEvent>, kind: WeaknessKind, now: Long): List<WeakWord> {
    val history = events.filter { !it.undone && it.kind != "repeat" && it.occurredAt in (now - 30 * LEARNING_DAY_MS)..now }
        .distinctBy { it.token }.groupBy { it.chinese to it.english }
    return words.filter { it.learning }.mapNotNull { word ->
        val relevant = history[word.chinese to word.english].orEmpty().filter {
            kind != WeaknessKind.SPELLING || it.spellingOutcome != null
        }.sortedWith(compareBy({ it.occurredAt }, { it.token }))
        fun failed(e: LearningReviewEvent) = if (kind == WeaknessKind.FORGOTTEN) e.rating == RecallRating.FORGOTTEN.name else e.spellingOutcome == SpellingOutcome.WRONG.name
        fun succeeded(e: LearningReviewEvent) = if (kind == WeaknessKind.FORGOTTEN) e.rating == RecallRating.REMEMBERED.name else e.spellingOutcome == SpellingOutcome.CORRECT.name
        val failures = relevant.filter(::failed)
        if (failures.size < 2 || (relevant.size >= 2 && relevant.takeLast(2).all(::succeeded))) {
            null
        } else {
            WeakWord(word, failures.size, failures.last().occurredAt)
        }
    }.sortedWith(compareByDescending<WeakWord> { it.failures }.thenByDescending { it.lastFailure }.thenBy { it.word.english }.thenBy { it.word.chinese })
}

@Entity(tableName = "learning_practice_state")
@Serializable
internal data class LearningPracticeState(@PrimaryKey val id: Int = 1, val sessionJson: String? = null, val undoJson: String? = null)

@Entity(tableName = "learning_practice_events")
@Serializable
internal data class LearningPracticeEvent(@PrimaryKey val token: String, val eventJson: String) {
    fun event(): LearningReviewEvent = Json.decodeFromString(eventJson)
}

@Dao
internal interface LearningExtraDao {
    @Query("SELECT * FROM learning_practice_state WHERE id = 1")
    suspend fun state(): LearningPracticeState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun state(value: LearningPracticeState)

    @Query("SELECT * FROM learning_practice_events")
    suspend fun practiceEvents(): List<LearningPracticeEvent>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun record(value: LearningPracticeEvent)

    @Query("DELETE FROM learning_practice_events WHERE token = :token")
    suspend fun undo(token: String)

    @Query("DELETE FROM learning_practice_events")
    suspend fun clearEvents()

    @Query("DELETE FROM learning_practice_state")
    suspend fun clearState()

    @Query("SELECT * FROM learning_events")
    suspend fun allEvents(): List<LearningReviewEvent>

    @Query("SELECT * FROM word_review_days")
    suspend fun allDays(): List<WordReviewDayEntity>

    @Query("SELECT * FROM saved_sentences")
    suspend fun allSentences(): List<SavedSentenceEntity>
}
