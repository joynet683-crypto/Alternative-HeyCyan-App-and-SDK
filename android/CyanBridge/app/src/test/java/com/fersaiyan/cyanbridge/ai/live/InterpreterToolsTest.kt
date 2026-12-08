package com.fersaiyan.cyanbridge.ai.live

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The `start_interpreter_mode` declaration Gemini reads (org.json needs Robolectric). */
@RunWith(RobolectricTestRunner::class)
class InterpreterToolsTest {
    @Test
    fun `start tool declares the six target languages and needs one`() {
        val declarations = GeminiLiveTools.declarations(GeminiLiveTools.INTERPRETER_TOOLS)!!
        val functions = declarations.getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(2, functions.length())

        val start = functions.getJSONObject(0)
        assertEquals(GeminiLiveTools.START_INTERPRETER, start.getString("name"))
        assertTrue(start.getString("description").contains("통역 시작"))

        val parameters = start.getJSONObject("parameters")
        val target = parameters.getJSONObject("properties").getJSONObject(GeminiLiveTools.INTERPRETER_LANGUAGE_ARG)
        val languages = target.getJSONArray("enum")
        assertEquals(6, languages.length())
        assertEquals("ENGLISH", languages.getString(0))
        assertEquals("THAI", languages.getString(5))
        assertEquals(GeminiLiveTools.INTERPRETER_LANGUAGE_ARG, parameters.getJSONArray("required").getString(0))

        assertEquals(GeminiLiveTools.STOP_INTERPRETER, functions.getJSONObject(1).getString("name"))
        assertTrue(functions.getJSONObject(1).getString("description").contains("통역 종료"))
    }

    @Test
    fun `interpreter tools are declared beside the secretary tools`() {
        val names = listOf(
            GeminiLiveTools.END_SESSION,
            GeminiLiveTools.START_INTERPRETER,
            GeminiLiveTools.STOP_INTERPRETER,
            GeminiLiveTools.SAVE_MEMORY_LOG,
        )
        val declarations: JSONObject? = GeminiLiveTools.declarations(names)
            ?.getJSONObject(0)
        val functions = declarations!!.getJSONArray("functionDeclarations")
        assertEquals(4, functions.length())
    }
}
