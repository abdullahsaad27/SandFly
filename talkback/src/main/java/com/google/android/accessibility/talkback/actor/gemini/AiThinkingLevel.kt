/*
 * Copyright 2026 SandFly contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy of
 * the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 */

package com.google.android.accessibility.talkback.actor.gemini

import android.content.SharedPreferences
import org.json.JSONObject

/** A shared preference. Each model receives only the controls its API supports. */
enum class AiThinkingLevel(val id: String, val localTokenBudget: Int) {
  AUTO("auto", -1),
  OFF("off", 0),
  LOW("low", 128),
  MEDIUM("medium", 512),
  HIGH("high", 1024);

  /** Gemini's generateContent API. Null means there is no known setting for this model. */
  fun geminiConfig(model: String): JSONObject? {
    if (this == AUTO) return null
    val budget =
      when (this) {
        OFF -> if (model.startsWith("gemini-2.5-pro")) 128 else 0
        LOW -> 512
        MEDIUM -> 2048
        HIGH -> 8192
        AUTO -> return null
      }
    val level =
      when {
        model.startsWith("gemini-2.5-flash-image") -> return null
        model.startsWith("gemini-2.5-pro") || model.startsWith("gemini-2.5-flash") ->
          return JSONObject().put("thinkingBudget", budget)
        model.startsWith("gemini-3.1-flash-lite-image") -> if (this == HIGH) "high" else "minimal"
        model.startsWith("gemini-3-pro") || model == "gemini-pro-latest" -> if (this == HIGH) "high" else "low"
        model.startsWith("gemini-3.1-pro") || model.startsWith("gemini-3.8-flash") ||
          model == "gemini-flash-latest" || model in GEMINI_4_MODELS -> if (this == OFF) "low" else id
        model.startsWith("gemini-3-flash") || model.startsWith("gemini-3.1-flash-lite") ||
          model.startsWith("gemini-3.5-flash-lite") || model.startsWith("gemini-3.6-flash") ||
          model.startsWith("gemini-robotics-er-2") || model == "gemini-flash-lite-latest" ->
          if (this == OFF) "minimal" else id
        else -> return null
      }
    return JSONObject().put("thinkingLevel", level)
  }

  /** Adds provider-specific fields to an OpenAI-compatible chat request. */
  internal fun applyToChat(body: JSONObject, provider: AiProvider?, model: String) {
    if (this == AUTO) return
    when (provider) {
      AiProvider.OPENROUTER ->
        body.put("reasoning", JSONObject().put("effort", if (this == OFF) "none" else id))
      AiProvider.OPENAI -> openAiEffort(model)?.let { body.put("reasoning_effort", it) }
      AiProvider.OLLAMA -> body.put("reasoning_effort", if (this == OFF) "none" else id)
      AiProvider.MISTRAL ->
        when (model) {
          "mistral-large-4", "mistral-large-4-0" ->
            body.put("reasoning_effort", if (this == OFF) "low" else id)
          "mistral-small-2603", "mistral-medium-3-5" ->
            body.put("reasoning_effort", if (this == OFF || this == LOW) "none" else "high")
          else -> Unit
        }
      AiProvider.CLAUDE ->
        if (CLAUDE_MANUAL_THINKING.matches(model)) {
          val config = JSONObject().put("type", if (this == OFF) "disabled" else "enabled")
          if (this != OFF) {
            val budget = localTokenBudget * 8
            config.put("budget_tokens", budget)
            body.put("max_tokens", budget + 2048)
          }
          body.put("thinking", config)
        }
      AiProvider.KIMI ->
        if (model == "kimi-k2.5" && this == OFF) {
          body.put("thinking", JSONObject().put("type", "disabled"))
        }
      AiProvider.GROQ ->
        when (model) {
          "openai/gpt-oss-20b", "openai/gpt-oss-120b" ->
            body.put("reasoning_effort", if (this == OFF) "low" else id)
          else -> Unit
        }
      AiProvider.DEEPSEEK ->
        if (model in DEEPSEEK_THINKING_MODELS) {
          body.put("thinking", JSONObject().put("type", if (this == OFF) "disabled" else "enabled"))
          if (this != OFF) {
            val effort = when (this) {
              LOW -> "low"
              HIGH -> "max"
              else -> "high"
            }
            body.put("reasoning_effort", effort)
          }
        }
      AiProvider.QWEN ->
        if (model in QWEN_THINKING_MODELS) {
          body.put("enable_thinking", this != OFF)
          if (this != OFF) body.put("thinking_budget", localTokenBudget)
        }
      else -> Unit
    }
  }

  private fun openAiEffort(model: String): String? =
    when {
      OPENAI_OPTIONAL_THINKING.matches(model) -> if (this == OFF) "none" else id
      OPENAI_REQUIRED_THINKING.matches(model) -> if (this == OFF) "low" else id
      else -> null
    }

  companion object {
    const val PREF_KEY = "pref_ai_thinking_level"

    private val GEMINI_4_MODELS =
      setOf("gemini-4-carbon", "gemini-4-argon", "gemini-4-neon", "gemini-4-hydrogen")
    private val OPENAI_OPTIONAL_THINKING =
      Regex("""gpt-5[.]([124]|4-mini|4-nano)(-\d{4}-\d{2}-\d{2})?""")
    private val OPENAI_REQUIRED_THINKING =
      Regex("""(gpt-5(-mini|-nano)?|o3(-mini)?|o4-mini)(-\d{4}-\d{2}-\d{2})?""")
    private val CLAUDE_MANUAL_THINKING =
      Regex("""claude-(haiku|sonnet|opus)-4-5(-\d{8})?|claude-sonnet-4-6""")
    private val DEEPSEEK_THINKING_MODELS =
      setOf("deepseek-v4-pro", "deepseek-flash", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp")
    private val QWEN_THINKING_MODELS =
      setOf("qwen3.5-plus", "qwen3.5-flash", "qwen3.5-omni-plus", "qwen3-vl-plus", "qwen3-vl-flash")

    fun fromId(id: String?): AiThinkingLevel = entries.firstOrNull { it.id == id } ?: AUTO

    @JvmStatic
    fun read(prefs: SharedPreferences): AiThinkingLevel = fromId(prefs.getString(PREF_KEY, null))
  }
}
