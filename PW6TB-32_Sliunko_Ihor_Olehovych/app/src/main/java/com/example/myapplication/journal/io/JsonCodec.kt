package com.example.myapplication.journal.io

import com.example.myapplication.journal.OutageRecord
import java.time.format.DateTimeParseException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Документ JSON журналу: на відміну від плоского CSV містить метадані (формат, версію, об'єкт,
 * час експорту) і вкладений масив записів.
 */
@Serializable
data class JournalDocument(
    val format: String = JsonCodec.FORMAT,
    val version: Int = JsonCodec.VERSION,
    @SerialName("object") val objectName: String,
    @SerialName("exported_at") val exportedAt: String,
    val records: List<OutageRecord>,
)

/**
 * Серіалізація журналу через kotlinx.serialization: код (де)серіалізаторів генерує плагін компілятора,
 * тому рефлексія не потрібна і R8 не ламає імена полів у release-збірці.
 * Під час читання кожен запис декодується окремо: один пошкоджений запис не скасовує весь імпорт.
 */
object JsonCodec {
    const val FORMAT = "emergency-power-journal"
    const val VERSION = 1

    val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        ignoreUnknownKeys = true // нові поля з наступних версій формату не заважають читанню
        encodeDefaults = true
    }

    fun encode(records: List<OutageRecord>, objectName: String, exportedAt: String): String =
        json.encodeToString(JournalDocument.serializer(), JournalDocument(objectName = objectName, exportedAt = exportedAt, records = records))

    fun decode(text: String): ParseResult {
        val root = try {
            json.parseToJsonElement(text.removePrefix("﻿"))
        } catch (e: SerializationException) {
            return ParseResult(emptyList(), listOf(ParseIssue(1, "синтаксична помилка JSON: ${shortMessage(e)}")), 0)
        }
        val (items, issues) = when (root) {
            // Простий масив записів (наприклад, експорт з іншої системи) теж приймається
            is JsonArray -> root to mutableListOf<ParseIssue>()
            is JsonObject -> {
                val headerIssues = mutableListOf<ParseIssue>()
                val format = (root["format"])?.jsonPrimitive?.content
                if (format != null && format != FORMAT) headerIssues += ParseIssue(0, "невідомий формат «$format», спроба прочитати записи")
                val version = root["version"]?.jsonPrimitive?.content?.toIntOrNull()
                if (version != null && version > VERSION) headerIssues += ParseIssue(0, "версія $version новіша за підтримувану $VERSION")
                val records = root["records"] as? JsonArray
                    ?: return ParseResult(emptyList(), headerIssues + ParseIssue(1, "немає масиву «records»"), 0)
                records to headerIssues
            }
            else -> return ParseResult(emptyList(), listOf(ParseIssue(1, "очікується об'єкт або масив")), 0)
        }
        val records = mutableListOf<OutageRecord>()
        items.forEachIndexed { i, element ->
            val number = i + 1
            try {
                val record = json.decodeFromJsonElement(OutageRecord.serializer(), element)
                val problems = record.problems()
                if (problems.isEmpty()) records += record else issues += ParseIssue(number, problems.joinToString("; "))
            } catch (e: SerializationException) {
                issues += ParseIssue(number, shortMessage(e))
            } catch (e: DateTimeParseException) {
                issues += ParseIssue(number, "некоректна дата або час «${e.parsedString}»")
            } catch (e: IllegalArgumentException) {
                issues += ParseIssue(number, e.message ?: "некоректне значення")
            }
        }
        return ParseResult(records, issues, items.size)
    }

    /** Перший рядок повідомлення kotlinx.serialization без службового JSON-фрагмента. */
    private fun shortMessage(e: Exception): String =
        (e.message ?: e.javaClass.simpleName).lineSequence().first().substringBefore(" JSON input:").take(160)

    /** Записи без обгортки — для перегляду першого запису у вигляді JSON. */
    fun encodeRecord(record: OutageRecord): String = json.encodeToString(OutageRecord.serializer(), record)
}
