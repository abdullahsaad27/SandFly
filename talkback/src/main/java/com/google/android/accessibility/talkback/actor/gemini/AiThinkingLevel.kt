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
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.google.android.accessibility.talkback.R
import com.google.android.accessibility.talkback.actor.gemini.local.LocalModel
import org.json.JSONObject

/** The same model capabilities govern the settings list and the request. */
enum class AiThinkingLevel(val id: String, @StringRes val label: Int, val localTokenBudget: Int = -1) {
  AUTO("auto", R.string.gemini_model_automatic),
  OFF("off", R.string.script_state_off, 0),
  ON("on", R.string.script_state_on),
  MINIMAL("minimal", R.string.ai_thinking_minimal),
  LOW("low", R.string.ai_thinking_low, 128),
  MEDIUM("medium", R.string.ai_thinking_medium, 512),
  HIGH("high", R.string.ai_thinking_high, 1024),
  XHIGH("xhigh", R.string.ai_thinking_xhigh),
  MAX("max", R.string.ai_thinking_max);

  /** Gemini's generateContent API. Null leaves the model's settings alone. */
  fun geminiConfig(model: String): JSONObject? {
    if (this !in geminiLevels(model)) return null
    if (model.startsWith("gemini-2.5")) {
      val budget = when (this) {
        OFF -> 0
        LOW -> 512
        MEDIUM -> 2048
        HIGH -> 8192
        else -> return null
      }
      return JSONObject().put("thinkingBudget", budget)
    }
    return JSONObject().put("thinkingLevel", id)
  }

  /** Adds provider-specific fields only when the selected model actually offers the choice. */
  internal fun applyToChat(
    body: JSONObject,
    provider: AiProvider?,
    model: String,
    routerLevels: Collection<AiThinkingLevel> = emptyList(),
  ) {
    if (this !in cloudLevels(provider, model, routerLevels)) return
    val effort = if (this == OFF) "none" else id
    when (provider) {
      AiProvider.OPENROUTER -> body.put("reasoning", JSONObject().put("effort", effort))
      AiProvider.OPENAI, AiProvider.OLLAMA, AiProvider.GROQ ->
        body.put("reasoning_effort", effort)
      AiProvider.MISTRAL ->
        body.put("reasoning_effort", if (this == MINIMAL) "none" else effort)
      AiProvider.CLAUDE -> {
        val config = JSONObject().put("type", if (this == OFF) "disabled" else "enabled")
        if (this != OFF) {
          val budget = localTokenBudget * 8
          config.put("budget_tokens", budget)
          body.put("max_tokens", budget + 2048)
        }
        body.put("thinking", config)
      }
      AiProvider.KIMI -> body.put("thinking", JSONObject().put("type", "disabled"))
      AiProvider.DEEPSEEK -> {
        body.put("thinking", JSONObject().put("type", if (this == OFF) "disabled" else "enabled"))
        if (this != OFF) body.put("reasoning_effort", id)
      }
      AiProvider.QWEN -> {
        body.put("enable_thinking", this != OFF)
        if (this != OFF) body.put("thinking_budget", localTokenBudget)
      }
      else -> Unit
    }
  }

  companion object {
    const val PREF_KEY = "pref_ai_thinking_level"
    private const val ROUTER_MODEL = "pref_ai_openrouter_thinking_model"
    private const val ROUTER_LEVELS = "pref_ai_openrouter_thinking_levels"

    private val LEVELS = listOf(LOW, MEDIUM, HIGH)
    private val MINIMUM_LEVELS = listOf(MINIMAL) + LEVELS
    private val OPTIONAL_LEVELS = listOf(OFF) + LEVELS
    private val ROUTER_EFFORTS = MINIMUM_LEVELS + XHIGH
    private val GEMINI_4_EXTRA_HIGH = setOf("gemini-4-neon", "gemini-4-hydrogen")
    private val OPENAI_OPTIONAL_THINKING =
      Regex("""gpt-5[.]([124]|4-mini|4-nano)(-\d{4}-\d{2}-\d{2})?""")
    private val OPENAI_BASE_GPT5 = Regex("""gpt-5(-mini|-nano)?(-\d{4}-\d{2}-\d{2})?""")
    private val OPENAI_REQUIRED_THINKING =
      Regex("""(o3(-mini)?|o4-mini)(-\d{4}-\d{2}-\d{2})?""")
    private val CLAUDE_MANUAL_THINKING =
      Regex("""claude-(haiku|sonnet|opus)-4-5(-\d{8})?|claude-sonnet-4-6""")
    private val DEEPSEEK_THINKING_MODELS =
      setOf("deepseek-v4-pro", "deepseek-flash", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp")
    private val QWEN_THINKING_MODELS =
      setOf("qwen3.5-plus", "qwen3.5-flash", "qwen3.5-omni-plus", "qwen3-vl-plus", "qwen3-vl-flash")

    internal fun localLevels(model: LocalModel?): List<AiThinkingLevel> =
      when {
        model?.supportsThinking != true -> emptyList()
        model.supportsThinkingBudget -> OPTIONAL_LEVELS
        else -> listOf(OFF, ON)
      }

    internal fun cloudLevels(
      provider: AiProvider?,
      model: String,
      routerLevels: Collection<AiThinkingLevel> = emptyList(),
    ): List<AiThinkingLevel> =
      when (provider) {
        AiProvider.GEMINI -> geminiLevels(model)
        AiProvider.OPENROUTER -> entries.filter { it in routerLevels }
        AiProvider.OPENAI -> when {
          OPENAI_OPTIONAL_THINKING.matches(model) -> OPTIONAL_LEVELS
          OPENAI_BASE_GPT5.matches(model) -> MINIMUM_LEVELS
          OPENAI_REQUIRED_THINKING.matches(model) -> LEVELS
          else -> emptyList()
        }
        AiProvider.OLLAMA ->
          if (model.substringBefore(':') == "gpt-oss") LEVELS else emptyList()
        AiProvider.MISTRAL -> when (model) {
          "mistral-large-4", "mistral-large-4-0" -> LEVELS
          "mistral-small-2603", "mistral-medium-3-5" -> listOf(MINIMAL, HIGH)
          "zai-glm-5-3", "zai-glm-5-3-flash" -> listOf(LOW, HIGH, MAX)
          else -> emptyList()
        }
        AiProvider.CLAUDE ->
          if (CLAUDE_MANUAL_THINKING.matches(model)) OPTIONAL_LEVELS else emptyList()
        AiProvider.KIMI -> if (model == "kimi-k2.5") listOf(OFF) else emptyList()
        AiProvider.GROQ ->
          if (model in setOf("openai/gpt-oss-20b", "openai/gpt-oss-120b")) LEVELS else emptyList()
        AiProvider.DEEPSEEK ->
          if (model in DEEPSEEK_THINKING_MODELS) listOf(OFF, LOW, HIGH, MAX) else emptyList()
        AiProvider.QWEN ->
          if (model in QWEN_THINKING_MODELS) OPTIONAL_LEVELS else emptyList()
        else -> emptyList()
      }

    private fun geminiLevels(model: String): List<AiThinkingLevel> =
      when {
        model.startsWith("gemini-2.5-flash-image") -> emptyList()
        model.startsWith("gemini-2.5-pro") -> LEVELS
        model.startsWith("gemini-2.5-flash") -> OPTIONAL_LEVELS
        model.startsWith("gemini-3.1-flash-lite-image") -> listOf(MINIMAL, HIGH)
        model.startsWith("gemini-3-pro") || model == "gemini-pro-latest" -> listOf(LOW, HIGH)
        model in GEMINI_4_EXTRA_HIGH -> LEVELS + XHIGH
        model.startsWith("gemini-3.1-pro") || model.startsWith("gemini-3.8-flash") ||
          model in setOf("gemini-flash-latest", "gemini-4-carbon", "gemini-4-argon") -> LEVELS
        model.startsWith("gemini-3-flash") || model.startsWith("gemini-3.1-flash-lite") ||
          model.startsWith("gemini-3.5-flash-lite") || model.startsWith("gemini-3.6-flash") ||
          model.startsWith("gemini-robotics-er-2") || model == GeminiModel.FALLBACK ->
          MINIMUM_LEVELS
        else -> emptyList()
      }

    /**
     * Keeps SandFly's quick automatic settings on models that accept them. Models requiring
     * thinking use their own default if they have no minimal setting.
     */
    @JvmStatic
    fun automaticGeminiConfig(model: String): JSONObject? {
      val levels = geminiLevels(model)
      return when {
        OFF in levels -> OFF.geminiConfig(model)
        MINIMAL in levels -> MINIMAL.geminiConfig(model)
        else -> null
      }
    }

    /** OpenRouter advertises which levels its route accepts in the model list. */
    internal fun routerLevels(reasoning: JSONObject?): List<AiThinkingLevel> {
      if (reasoning == null) return emptyList()
      val efforts = reasoning.optJSONArray("supported_efforts")
      val supported = when {
        efforts != null -> (0 until efforts.length()).map { efforts.optString(it) }.toSet()
        reasoning.has("supported_efforts") && reasoning.isNull("supported_efforts") ->
          ROUTER_EFFORTS.map { it.id }.toSet()
        else -> emptySet()
      }
      val hasSwitch = reasoning.opt("mandatory") == false
      return listOfNotNull(OFF.takeIf { hasSwitch }) + ROUTER_EFFORTS.filter { it.id in supported }
    }

    internal fun rememberRouterLevels(prefs: SharedPreferences, model: GeminiModel.Choice) {
      prefs.edit {
        putString(ROUTER_MODEL, model.id)
        putStringSet(ROUTER_LEVELS, model.thinkingLevels.map { it.id }.toSet())
      }
    }

    internal fun routerLevels(prefs: SharedPreferences, model: String): List<AiThinkingLevel> =
      if (prefs.getString(ROUTER_MODEL, null) == model) {
        val ids = prefs.getStringSet(ROUTER_LEVELS, emptySet()).orEmpty()
        entries.filter { it.id in ids && it != AUTO }
      } else {
        emptyList()
      }

    fun fromId(id: String?): AiThinkingLevel = entries.firstOrNull { it.id == id } ?: AUTO

    @JvmStatic
    fun read(prefs: SharedPreferences): AiThinkingLevel = fromId(prefs.getString(PREF_KEY, null))
  }
}
