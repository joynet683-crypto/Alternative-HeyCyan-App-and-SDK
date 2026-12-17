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
        assertEquals(4, functions.length())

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
    fun `listen tools declare their own language argument beside the interpreter`() {
        val functions = GeminiLiveTools.declarations(GeminiLiveTools.INTERPRETER_TOOLS)!!
            .getJSONObject(0)
            .getJSONArray("functionDeclarations")

        val start = functions.getJSONObject(2)
        assertEquals(GeminiLiveTools.START_LISTEN, start.getString("name"))
        assertTrue(start.getString("description").contains("동시통역"))
        val target = start.getJSONObject("parameters").getJSONObject("properties")
            .getJSONObject(GeminiLiveTools.LISTEN_LANGUAGE_ARG)
        assertEquals(6, target.getJSONArray("enum").length())
        assertEquals(
            GeminiLiveTools.LISTEN_LANGUAGE_ARG,
            start.getJSONObject("parameters").getJSONArray("required").getString(0),
        )

        val stop = functions.getJSONObject(3)
        assertEquals(GeminiLiveTools.STOP_LISTEN, stop.getString("name"))
        assertTrue(stop.getString("description").contains("동시통역"))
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
