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
    assertFalse(lfm.supportsThinkingBudget)
    val gemma = checkNotNull(LocalModel.fromId("e2b"))
    assertEquals("A literal </think> tag", gemma.finalAnswer("A literal </think> tag"))
  }

  @Test
  fun geminiOffUsesZeroBudgetOrTheSupportedMinimum() {
    val off = AiThinkingLevel.OFF
    assertEquals(0, off.geminiConfig("gemini-2.5-flash")?.getInt("thinkingBudget"))
    assertEquals(128, off.geminiConfig("gemini-2.5-pro")?.getInt("thinkingBudget"))
    assertEquals("low", off.geminiConfig("gemini-3.1-pro-preview")?.getString("thinkingLevel"))
    assertEquals("minimal", off.geminiConfig("gemini-3-flash-preview")?.getString("thinkingLevel"))
    assertEquals("minimal", off.geminiConfig(GeminiModel.FALLBACK)?.getString("thinkingLevel"))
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
    off.applyToChat(openAi, AiProvider.OPENAI, "gpt-5")
    assertEquals("low", openAi.getString("reasoning_effort"))

    val deepSeek = JSONObject()
    off.applyToChat(deepSeek, AiProvider.DEEPSEEK, "deepseek-flash")
    assertEquals("disabled", deepSeek.getJSONObject("thinking").getString("type"))
    assertFalse(deepSeek.has("reasoning_effort"))

    val qwen = JSONObject()
    off.applyToChat(qwen, AiProvider.QWEN, "qwen3.5-plus")
    assertFalse(qwen.getBoolean("enable_thinking"))
    assertFalse(qwen.has("thinking_budget"))

    val router = JSONObject()
    AiThinkingLevel.MEDIUM.applyToChat(router, AiProvider.OPENROUTER, "provider/model")
    assertEquals("medium", router.getJSONObject("reasoning").getString("effort"))
  }
}
