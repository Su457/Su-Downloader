package com.su.downloader.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks only: native AGSL compilation still needs an Android device. */
class GlassShaderSourceTest {
    @Test
    fun shaderDeclarationsDoNotUseLanguageKeywords() {
        val keywords = setOf(
            "flat", "noperspective", "uniform", "const", "in", "out", "inout",
            "layout", "struct", "if", "else", "for", "while", "do", "switch",
            "case", "default", "return", "break", "continue", "discard",
            "inline", "noinline", "highp", "mediump", "lowp", "attribute",
            "varying", "precision", "invariant", "class", "enum", "typedef",
            "namespace", "using", "sizeof", "public", "static", "extern",
        )
        val declarations = Regex("\\b(?:float|half|int|bool)(?:[234](?:x[234])?)?\\s+(\\w+)")
        val invalidNames = declarations.findAll(LIQUID_GLASS_SHADER)
            .map { it.groupValues[1] }.filter { it in keywords }.toList()
        assertTrue("AGSL declarations use keywords: $invalidNames", invalidNames.isEmpty())
    }

    @Test
    fun shaderStillDeclaresBackdropAndColourUniform() {
        assertTrue(LIQUID_GLASS_SHADER.contains("uniform shader backdrop;"))
        assertTrue(LIQUID_GLASS_SHADER.contains("layout(color) uniform half4 tintColor;"))
    }

    @Test
    fun shaderUniformNamesAreUnique() {
        val names = Regex("uniform\\s+\\w+\\s+(\\w+)\\s*;")
            .findAll(LIQUID_GLASS_SHADER).map { it.groupValues[1] }.toList()
        assertEquals(names.size, names.toSet().size)
    }
}
