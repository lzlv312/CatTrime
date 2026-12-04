// SPDX-FileCopyrightText: 2026 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.keyboard

import com.osfans.trime.data.theme.model.TextKeyboard
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

private fun textKeyboard(
    name: String = "",
    importPreset: String = "",
) = TextKeyboard(
    name = name,
    author = "",
    width = 0f,
    height = 0f,
    keyboardHeight = 0,
    keyboardHeightLand = 0,
    autoHeightIndex = -1,
    horizontalGap = 0,
    verticalGap = 0,
    roundCorner = -1f,
    keyBorder = -1,
    columns = 30,
    asciiMode = true,
    resetAsciiMode = false,
    labelTransform = TextKeyboard.LabelTransform.NONE,
    lock = false,
    asciiKeyboard = "",
    landscapeKeyboard = "",
    landscapeSplitPercent = 0,
    keyTextOffsetX = 0f,
    keyTextOffsetY = 0f,
    keySymbolOffsetX = 0f,
    keySymbolOffsetY = 0f,
    keyHintOffsetX = 0f,
    keyHintOffsetY = 0f,
    keyPressOffsetX = 0f,
    keyPressOffsetY = 0f,
    importPreset = importPreset,
    navbar = false,
    keys = emptyList(),
)

class KeyboardConfigResolverTest :
    StringSpec({
        "valid imports resolve while cycles fall back to the default layout" {
            val fallback = textKeyboard(name = "default")
            val layouts = mapOf(
                "default" to fallback,
                "letters" to textKeyboard(importPreset = "symbols"),
                "symbols" to textKeyboard(importPreset = "letters"),
                "numbers" to textKeyboard(importPreset = "default"),
            )
            resolveKeyboardConfig(layouts, "numbers") shouldBe fallback
            resolveKeyboardConfig(layouts, "letters") shouldBe fallback
        }
    })
