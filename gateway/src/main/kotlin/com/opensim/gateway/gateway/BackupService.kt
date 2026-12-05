package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.database.AutomationRuleEntity
import com.opensim.gateway.core.database.GatewayDao
import com.opensim.gateway.core.database.MessageTemplateEntity
import com.opensim.gateway.core.database.SettingEntity
import com.opensim.gateway.core.database.SettingsDao
import com.opensim.gateway.core.database.TemplateDao
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Encrypted export/import of gateway configuration.
 *
 * What is included: settings, message templates and automation rules, plus the
 * URL/event filter of webhooks so the owner can recreate them.
 *
 * What is deliberately excluded: API keys and their digests, webhook signing
 * secrets, SIP passwords, message bodies, message history, audit records and
 * call history. A backup file therefore cannot be replayed to authenticate, and
 * leaking it does not leak conversations.
 */
class BackupService(
    private val settings: SettingsDao,
    private val templates: TemplateDao,
    private val gateway: GatewayDao,
    private val clock: GatewayClock,
) {

    data class RestoreSummary(
        val settings: Int,
        val templates: Int,
        val rules: Int,
        val skippedWebhooks: Int,
        val schema: Int,
    )

    suspend fun export(passphrase: CharArray): ApiResult<ByteArray> {
        if (passphrase.size < MIN_PASSPHRASE) {
            return ApiResult.Failure(
                ApiError.validation("The backup passphrase must be at least $MIN_PASSPHRASE characters.", "passphrase"),
            )
        }
        val payload = buildJsonObject {
            put("schema", SCHEMA)
            put("app", "OpenSim Gateway")
            put("exported_at", clock.now())
            put("settings", buildJsonArray {
                settings.all()
                    .filterNot { it.key.contains("secret", ignoreCase = true) }
                    .forEach { setting ->
                        add(buildJsonObject {
                            put("key", setting.key)
                            put("value", setting.value)
                        })
                    }
            })
            put("templates", buildJsonArray {
                templates.all().forEach { template -> add(template.toBackupJson()) }
            })
            put("automation_rules", buildJsonArray {
                gateway.rules().forEach { rule -> add(rule.toBackupJson()) }
            })
            put("webhooks", buildJsonArray {
                gateway.webhooks().forEach { hook ->
                    add(buildJsonObject {
                        put("url", hook.url)
                        put("events", hook.events)
                    })
                }
            })
        }
        val bytes = BackupCodec.encrypt(payload.toString().toByteArray(Charsets.UTF_8), passphrase)
        return ApiResult.Success(bytes)
    }

    suspend fun restore(envelope: ByteArray, passphrase: CharArray): ApiResult<RestoreSummary> {
        val plaintext = BackupCodec.decrypt(envelope, passphrase)
            ?: return ApiResult.Failure(
                ApiError(
                    code = "backup_unreadable",
                    message = "The backup could not be decrypted. Check the passphrase and that the file is unmodified.",
                    httpStatus = 422,
                ),
            )
        val root = parseJsonObject(String(plaintext, Charsets.UTF_8))
            ?: return ApiResult.Failure(ApiError.validation("The backup payload is not valid JSON."))
        val schema = root.int("schema") ?: 0
        if (schema != SCHEMA) {
            return ApiResult.Failure(
                ApiError(
                    code = "backup_schema_unsupported",
                    message = "This backup was written by an incompatible version (schema $schema).",
                    httpStatus = 422,
                ),
            )
        }
        var restoredSettings = 0
        var restoredTemplates = 0
        var restoredRules = 0

        root.array("settings")?.forEach { element ->
            val item = runCatching { element as JsonObject }.getOrNull() ?: return@forEach
            val key = item.string("key") ?: return@forEach
            val value = item.string("value") ?: return@forEach
            if (key.contains("secret", ignoreCase = true)) return@forEach
            settings.put(SettingEntity(key, value, clock.now()))
            restoredSettings += 1
        }

        root.array("templates")?.forEach { element ->
            val item = runCatching { element as JsonObject }.getOrNull() ?: return@forEach
            val name = item.string("name") ?: return@forEach
            val body = item.string("body") ?: return@forEach
            val now = clock.now()
            templates.upsert(
                MessageTemplateEntity(
                    id = item.string("id")?.takeIf { it.isNotBlank() } ?: Ids.newId("tpl"),
                    name = name,
                    body = body,
                    category = item.string("category"),
                    usageCount = item.int("usage_count") ?: 0,
                    createdAt = item.long("created_at") ?: now,
                    updatedAt = now,
                ),
            )
            restoredTemplates += 1
        }

        root.array("automation_rules")?.forEach { element ->
            val item = runCatching { element as JsonObject }.getOrNull() ?: return@forEach
            val name = item.string("name") ?: return@forEach
            gateway.upsertRule(
                AutomationRuleEntity(
                    id = item.string("id")?.takeIf { it.isNotBlank() } ?: Ids.newId("rule"),
                    name = name,
                    triggerType = item.string("trigger") ?: "sms.received",
                    conditionJson = (item.obj("conditions") ?: JsonObject(emptyMap())).toString(),
                    actionJson = (item.obj("actions") ?: JsonObject(emptyMap())).toString(),
                    isEnabled = item.bool("enabled") ?: false,
                    priority = item.int("priority") ?: 100,
                    rateLimitPerHour = item.int("rate_limit_per_hour") ?: 30,
                    createdAt = clock.now(),
                ),
            )
            restoredRules += 1
        }

        // Webhooks need their signing secret, which is never exported. Report
        // them instead of silently creating hooks that cannot be signed.
        val skippedWebhooks = root.array("webhooks")?.size ?: 0

        return ApiResult.Success(
            RestoreSummary(
                settings = restoredSettings,
                templates = restoredTemplates,
                rules = restoredRules,
                skippedWebhooks = skippedWebhooks,
                schema = schema,
            ),
        )
    }

    fun summaryJson(summary: RestoreSummary): JsonObject = buildJsonObject {
        put("settings", summary.settings)
        put("templates", summary.templates)
        put("rules", summary.rules)
        put("skipped_webhooks", summary.skippedWebhooks)
        put("note", "Webhooks were not restored because their signing secrets are never exported. Recreate them to get a new secret.")
    }

    companion object {
        const val SCHEMA = 1
        const val MIN_PASSPHRASE = 8
        const val MAX_BACKUP_BYTES = 4 * 1024 * 1024
    }
}

private fun MessageTemplateEntity.toBackupJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("name", name)
    put("body", body)
    put("category", category)
    put("usage_count", usageCount)
    put("created_at", createdAt)
}

private fun AutomationRuleEntity.toBackupJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("name", name)
    put("trigger", triggerType)
    put("conditions", parseJsonObject(conditionJson) ?: JsonObject(emptyMap()))
    put("actions", parseJsonObject(actionJson) ?: JsonObject(emptyMap()))
    put("enabled", isEnabled)
    put("priority", priority)
    put("rate_limit_per_hour", rateLimitPerHour)
}

/** Convenience for route handlers that need a JSON array of primitives. */
fun jsonStrings(values: Collection<String>): JsonArray = JsonArray(values.map { JsonPrimitive(it) })
