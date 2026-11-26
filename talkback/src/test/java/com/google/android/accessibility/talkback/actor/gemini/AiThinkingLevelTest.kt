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

import com.google.android.accessibility.talkback.actor.gemini.local.LocalModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiThinkingLevelTest {
  @Test
  fun onlyKnownLevelIdsOverrideDefaults() {
    assertEquals(AiThinkingLevel.AUTO, AiThinkingLevel.fromId(null))
    assertEquals(AiThinkingLevel.AUTO, AiThinkingLevel.fromId("future"))
    assertEquals(AiThinkingLevel.OFF, AiThinkingLevel.fromId("off"))
    assertEquals(0, AiThinkingLevel.OFF.localTokenBudget)
    assertTrue(LocalModel.entries.any { it.id == "lfm3-vl-2b" && it.supportsThinking })
  }

  @Test
  fun lfm3SeparatesAPrefilledThoughtFromItsAnswer() {
    val lfm = checkNotNull(LocalModel.fromId("lfm3-vl-2b"))
    assertEquals("Red", lfm.finalAnswer("The circle is red.</think> Red"))
    assertEquals("Red", lfm.finalAnswer("Red"))
    assertEquals(listOf(AiThinkingLevel.OFF, AiThinkingLevel.ON), AiThinkingLevel.localLevels(lfm))
    assertFalse(lfm.supportsThinkingBudget)
    val gemma = checkNotNull(LocalModel.fromId("e2b"))
    assertEquals("A literal </think> tag", gemma.finalAnswer("A literal </think> tag"))
  }

  @Test
  fun geminiOffRequiresARealOffSetting() {
    val off = AiThinkingLevel.OFF
    assertEquals(0, off.geminiConfig("gemini-2.5-flash")?.getInt("thinkingBudget"))
    assertNull(off.geminiConfig("gemini-2.5-pro"))
    assertNull(off.geminiConfig("gemini-3.1-pro-preview"))
    assertNull(off.geminiConfig("gemini-3-flash-preview"))
    assertEquals("minimal",
      AiThinkingLevel.MINIMAL.geminiConfig(GeminiModel.FALLBACK)?.getString("thinkingLevel"))
    assertNull(AiThinkingLevel.MEDIUM.geminiConfig("gemini-3-pro-preview"))
    assertNull(off.geminiConfig("gemini-2.0-flash"))
  }

  @Test
  fun automaticAndAnUnknownProviderLeaveRequestsAlone() {
    val body = JSONObject().put("model", "gpt-5.4")
    AiThinkingLevel.AUTO.applyToChat(body, AiProvider.OPENAI, "gpt-5.4")
    AiThinkingLevel.OFF.applyToChat(body, AiProvider.OTHER, "gpt-5.4")
    assertEquals(1, body.length())
  }

  @Test
  fun sendsOffOnlyWhereTheProviderCanDisableThinking() {
    val off = AiThinkingLevel.OFF
    val openAi = JSONObject()
    off.applyToChat(openAi, AiProvider.OPENAI, "gpt-5.4")
    assertEquals("none", openAi.getString("reasoning_effort"))
    val mandatory = JSONObject()
    off.applyToChat(mandatory, AiProvider.OPENAI, "gpt-5")
    assertEquals(0, mandatory.length())
    assertFalse(AiThinkingLevel.OFF in AiThinkingLevel.cloudLevels(AiProvider.OPENAI, "gpt-5"))

    val deepSeek = JSONObject()
    off.applyToChat(deepSeek, AiProvider.DEEPSEEK, "deepseek-flash")
    assertEquals("disabled", deepSeek.getJSONObject("thinking").getString("type"))
    assertFalse(deepSeek.has("reasoning_effort"))

    val qwen = JSONObject()
    off.applyToChat(qwen, AiProvider.QWEN, "qwen3.5-plus")
    assertFalse(qwen.getBoolean("enable_thinking"))
    assertFalse(qwen.has("thinking_budget"))

    val deepSeekMedium = JSONObject()
    AiThinkingLevel.MEDIUM.applyToChat(deepSeekMedium, AiProvider.DEEPSEEK, "deepseek-flash")
    assertEquals(0, deepSeekMedium.length())
  }

  @Test
  fun routerUsesTheModelListAndHidesOffForMandatoryThinking() {
    val model = AiModels.parse(
      """{"data":[{"id":"google/gemini-3.5-flash","reasoning":{
        "supported_efforts":["high","minimal"],"mandatory":true
      }}]}""",
      AiProvider.OPENROUTER,
    ).single()
    val levels = model.thinkingLevels
    assertEquals(listOf(AiThinkingLevel.MINIMAL, AiThinkingLevel.HIGH), levels)
    val body = JSONObject()
    AiThinkingLevel.OFF.applyToChat(body, AiProvider.OPENROUTER, model.id, levels)
    AiThinkingLevel.MEDIUM.applyToChat(body, AiProvider.OPENROUTER, model.id, levels)
    assertEquals(0, body.length())
    AiThinkingLevel.HIGH.applyToChat(body, AiProvider.OPENROUTER, model.id, levels)
    assertEquals("high", body.getJSONObject("reasoning").getString("effort"))
    assertEquals(emptyList<AiThinkingLevel>(), AiThinkingLevel.cloudLevels(AiProvider.OPENROUTER, model.id))
  }
}
