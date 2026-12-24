/*
 * Copyright 2026 Andrew Aylett
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package uk.aylett.packslip

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Reads a JSON object as strictly as Packslip's reference implementation does.
 *
 * Generated deserialisers will not do, as they take `"false"` for a boolean and `"5"` for a number.
 * Fields that we do not know are ignored, because the specification may add more.
 */
internal class JsonFields(
  element: JsonElement,
  private val path: String = "",
) {
  private val fields =
    element as? JsonObject ?: invalid("${path.ifEmpty { "the statement" }} must be an object")

  fun has(key: String): Boolean = key in fields

  fun isNull(key: String): Boolean = fields[key] is JsonNull

  fun string(key: String): String = optionalString(key) ?: missing(key)

  fun optionalString(key: String): String? = optional(key)?.asString(at(key))

  fun boolean(key: String): Boolean = optionalBoolean(key) ?: missing(key)

  fun optionalBoolean(key: String): Boolean? =
    optional(key)?.let {
      (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.booleanOrNull
        ?: invalid("${at(key)} must be a boolean")
    }

  fun size(key: String): Long =
    (fields[key] ?: missing(key)).let {
      (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull?.takeIf { n ->
        n >= 0
      }
        ?: invalid("${at(key)} must be a non-negative integer")
    }

  fun fields(key: String): JsonFields = optionalFields(key) ?: missing(key)

  fun optionalFields(key: String): JsonFields? = optional(key)?.let { JsonFields(it, at(key)) }

  /** Unlike other optional fields, a list may be left out but may not be null. */
  fun <T> list(
    key: String,
    read: (JsonElement, String) -> T,
  ): List<T> {
    val value = fields[key] ?: return emptyList()
    if (value !is JsonArray) invalid("${at(key)} must be an array")
    return value.mapIndexed { index, item -> read(item, "${at(key)}[$index]") }
  }

  fun <T> requiredList(
    key: String,
    read: (JsonElement, String) -> T,
  ): List<T> = if (has(key)) list(key, read) else missing(key)

  fun strings(key: String): List<String> = list(key) { item, path -> item.asString(path) }

  fun map(key: String): Map<String, JsonElement> {
    val value = fields[key] ?: return emptyMap()
    return value as? JsonObject ?: invalid("${at(key)} must be an object")
  }

  fun stringMap(key: String): Map<String, String> =
    map(key).mapValues { (name, value) -> value.asString("${at(key)}.$name") }

  private fun optional(key: String): JsonElement? = fields[key].takeUnless { it is JsonNull }

  private fun missing(key: String): Nothing = invalid("${at(key)} is required")

  private fun at(key: String) = if (path.isEmpty()) key else "$path.$key"
}

internal fun JsonElement.asString(path: String): String =
  (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid("$path must be a string")

internal fun invalid(message: String): Nothing = throw InvalidStatementException(message)

internal inline fun checkThat(
  condition: Boolean,
  message: () -> String,
) {
  if (!condition) invalid(message())
}
