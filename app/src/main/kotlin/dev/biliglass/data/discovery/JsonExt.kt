package dev.biliglass.data.discovery

import dev.biliglass.data.contract.ContractParseException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun JsonObject.obj(key: String): JsonObject? {
    val value = this[key] ?: return null
    if (value is JsonNull) return null
    return value as? JsonObject ?: throw ContractParseException("字段 $key 不是对象")
}

internal fun JsonObject.arr(key: String): List<JsonElement> {
    val value = this[key] ?: return emptyList()
    if (value is JsonNull) return emptyList()
    val array = value as? JsonArray ?: throw ContractParseException("字段 $key 不是数组")
    return array
}

internal fun JsonObject.optStr(key: String): String? {
    val value = this[key] ?: return null
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive ?: return null
    return primitive.content
}

internal fun JsonObject.optStr(key: String, fallback: String?): String? =
    optStr(key)?.takeIf { it.isNotBlank() } ?: fallback

internal fun JsonObject.optLong(key: String): Long? {
    val value = this[key] ?: return null
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive ?: return null
    if (!primitive.isString && (primitive.content.contains('.') || primitive.content.contains('e', ignoreCase = true))) {
        return null
    }
    return primitive.content.trim().toLongOrNull()
}

internal fun JsonObject.optInt(key: String): Int? {
    val value = optLong(key) ?: return null
    return value.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
}

internal fun JsonObject.optBool(key: String): Boolean? {
    val value = this[key] ?: return null
    if (value is JsonNull) return null
    val primitive = value as? JsonPrimitive ?: return null
    return when (primitive.content.trim().lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
}

internal fun JsonObject.requireObj(key: String, field: String): JsonObject =
    obj(key) ?: throw ContractParseException("缺少对象字段: $field")

internal fun JsonObject.requireLong(key: String, field: String): Long =
    optLong(key) ?: throw ContractParseException("缺少整数字段: $field")

internal fun JsonObject.requireStr(key: String, field: String): String =
    optStr(key)?.takeIf { it.isNotBlank() } ?: throw ContractParseException("缺少字符串字段: $field")

internal fun JsonObject.listAt(key: String): List<JsonObject> {
    val value = this[key] ?: return emptyList()
    if (value is JsonNull) return emptyList()
    val array = value as? JsonArray ?: throw ContractParseException("字段 $key 不是数组")
    return array.mapNotNull { element ->
        element as? JsonObject ?: throw ContractParseException("字段 $key 包含非对象元素")
    }
}

internal fun JsonElement?.asObjectOrNull(): JsonObject? =
    this?.takeIf { it !is JsonNull } as? JsonObject
