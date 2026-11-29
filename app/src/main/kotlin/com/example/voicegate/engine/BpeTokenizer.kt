package com.example.voicegate.engine

import java.io.File

/**
 * Greedy SentencePiece-style subword tokenizer using sherpa-onnx tokens.txt.
 * Generates hotwords.txt lines for OnlineRecognizer (lowercase tokens, no @label).
 */
class BpeTokenizer(tokensFile: File, private val lowercase: Boolean = true) {

    private val vocab: Set<String>
    private val maxTokenLen: Int

    init {
        val set = HashSet<String>(1024)
        var maxLen = 1
        tokensFile.forEachLine { line ->
            val token = line.substringBefore(' ').trim()
            if (token.isNotEmpty() && !token.startsWith("<")) {
                set.add(token)
                if (token.length > maxLen) maxLen = token.length
            }
        }
        vocab = set
        maxTokenLen = maxLen
    }

    fun tokenizePhrase(phrase: String): String? {
        val cased = if (lowercase) phrase.trim().lowercase() else phrase.trim().uppercase()
        val words = cased.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null

        val outTokens = mutableListOf<String>()
        for (word in words) {
            val cleaned = word.replace(Regex(if (lowercase) "[^a-z']" else "[^A-Z']"), "")
            if (cleaned.isEmpty()) continue
            val prefixed = "\u2581$cleaned" // SentencePiece '▁'
            var i = 0
            while (i < prefixed.length) {
                var matched: String? = null
                val endMax = minOf(prefixed.length, i + maxTokenLen)
                for (end in endMax downTo i + 1) {
                    val sub = prefixed.substring(i, end)
                    if (sub in vocab) {
                        matched = sub
                        break
                    }
                }
                if (matched != null) {
                    outTokens.add(matched)
                    i += matched.length
                } else {
                    i += 1
                }
            }
        }
        if (outTokens.isEmpty()) return null
        return outTokens.joinToString(" ")
    }

    fun buildHotwordsFile(phrases: List<String>, outFile: File): File {
        val lines = phrases.mapNotNull { tokenizePhrase(it) }.distinct()
        outFile.writeText(if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n")
        return outFile
    }
}
