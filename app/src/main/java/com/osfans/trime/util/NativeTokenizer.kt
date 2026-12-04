/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.util

import android.os.Build
import timber.log.Timber

object NativeTokenizer {
    /**
     * Utilize Android native ICU engine to tokenize text
     * API 24+ uses android.icu.text, otherwise uses java.text
     *
     * @param text original text
     * @param filterBlank filter the whitespace characters
     */
    fun tokenize(text: String, filterBlank: Boolean = true): List<String> {
        if (text.isEmpty()) return emptyList()
        return try {
            tokenizeWithIcu(text, filterBlank)
        } catch (e: Throwable) {
            if (e is VirtualMachineError) throw e
            Timber.e(e, "Failed to tokenize ${text.length} characters, splitting on whitespace")
            splitOnWhitespace(text, filterBlank)
        }
    }

    private fun tokenizeWithIcu(text: String, filterBlank: Boolean): List<String> {
        val words = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val iterator = android.icu.text.BreakIterator.getWordInstance().apply { setText(text) }
            var start = iterator.first()
            var end = iterator.next()
            while (end != android.icu.text.BreakIterator.DONE) {
                // A boundary outside the text throws in substring, one that does not advance spins forever.
                if (end <= start || end > text.length) {
                    error("Invalid word boundary $start..$end for ${text.length} characters")
                }
                val word = text.substring(start, end)
                if (!filterBlank || word.isNotBlank()) words.add(word)
                start = end
                end = iterator.next()
            }
        } else {
            val iterator = java.text.BreakIterator.getWordInstance().apply { setText(text) }
            var start = iterator.first()
            var end = iterator.next()
            while (end != java.text.BreakIterator.DONE) {
                if (end <= start || end > text.length) {
                    error("Invalid word boundary $start..$end for ${text.length} characters")
                }
                val word = text.substring(start, end)
                if (!filterBlank || word.isNotBlank()) words.add(word)
                start = end
                end = iterator.next()
            }
        }
        return words
    }

    private fun splitOnWhitespace(text: String, filterBlank: Boolean): List<String> {
        val words = mutableListOf<String>()
        var index = 0
        while (index < text.length) {
            val blank = text[index].isWhitespace()
            var end = index + 1
            while (end < text.length && text[end].isWhitespace() == blank) end++
            if (!blank || !filterBlank) words.add(text.substring(index, end))
            index = end
        }
        return words
    }
}
