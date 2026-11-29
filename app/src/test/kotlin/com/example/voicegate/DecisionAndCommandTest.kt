package com.example.voicegate

import com.example.voicegate.db.CommandAliasEntity
import com.example.voicegate.engine.*
import org.junit.Assert.*
import org.junit.Test

class DecisionAndCommandTest {

    @Test
    fun `owner passes and stranger is rejected fail-closed`() {
        val ownerVec = DecisionEngine.l2Normalize(floatArrayOf(1f, 0.2f, 0f, 0f))
        val strangerVec = DecisionEngine.l2Normalize(floatArrayOf(0f, 0f, 1f, 0.5f))

        val centroids = mapOf(1 to ownerVec)
        val speakers = mapOf(1 to SpeakerInfo("Ankush", isOwner = true, priority = 1))

        val ownerRes = DecisionEngine.decide(ownerVec, centroids, speakers)
        assertEquals(DecisionEngine.Decision.OWNER, ownerRes.decision)
        assertEquals("Ankush", ownerRes.displayName)

        val strangerRes = DecisionEngine.decide(strangerVec, centroids, speakers)
        assertEquals(DecisionEngine.Decision.UNKNOWN, strangerRes.decision)
        assertEquals("Unknown", strangerRes.displayName)
        assertNull(strangerRes.matchedSpeaker)
    }

    @Test
    fun `hierarchy tie-breaker prioritizes higher priority user within margin`() {
        val v1 = DecisionEngine.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val v2 = DecisionEngine.l2Normalize(floatArrayOf(0.99f, 0.14f, 0f))
        val testEmb = DecisionEngine.l2Normalize(floatArrayOf(0.995f, 0.10f, 0f))

        val centroids = mapOf(1 to v1, 2 to v2)
        val speakers = mapOf(
            1 to SpeakerInfo("Primary", isOwner = true, priority = 1),
            2 to SpeakerInfo("Guest", isOwner = false, priority = 2, canUnlock = false)
        )

        val res = DecisionEngine.decide(testEmb, centroids, speakers)
        assertEquals(DecisionEngine.Decision.OWNER, res.decision)
        assertEquals("Primary", res.displayName)
        assertTrue(res.matchedSpeaker!!.canUnlock)
    }

    @Test
    fun `per-user permissions enforce command restrictions`() {
        val guest = SpeakerInfo(
            name = "Guest",
            isOwner = false,
            priority = 2,
            canUnlock = false,
            canOpenApps = false,
            canCall = false,
            canControlDevice = true
        )
        assertFalse(guest.canExecute(VoiceCommand.Unlock))
        assertFalse(guest.canExecute(VoiceCommand.OpenApp("YouTube")))
        assertFalse(guest.canExecute(VoiceCommand.CallContact("Mom")))
        assertTrue(guest.canExecute(VoiceCommand.Flashlight(true)))
        assertTrue(guest.canExecute(VoiceCommand.MediaPlayPause))
    }

    @Test
    fun `command parser handles wake prefix, filler words, and longest custom alias`() {
        val wakes = listOf("Arise", "Alpha", "Arise Alpha")
        val aliases = listOf(
            CommandAliasEntity(id = 1, triggerPhrase = "open notes", actionType = ActionTypes.OPEN_APP, actionPayload = "Keep"),
            CommandAliasEntity(id = 2, triggerPhrase = "open my secret notes", actionType = ActionTypes.OPEN_APP, actionPayload = "Obsidian")
        )

        val cmd1 = CommandParser.parse("Arise Alpha please open the YouTube", wakes, aliases)
        assertTrue(cmd1 is VoiceCommand.OpenApp)
        assertEquals("youtube", (cmd1 as VoiceCommand.OpenApp).appQuery)

        val cmd2 = CommandParser.parse("Alpha open my secret notes", wakes, aliases)
        assertTrue(cmd2 is VoiceCommand.OpenApp)
        assertEquals("Obsidian", (cmd2 as VoiceCommand.OpenApp).appQuery)

        val cmd3 = CommandParser.parse("Arise", wakes, aliases)
        assertTrue(cmd3 is VoiceCommand.Unlock)

        val cmd4 = CommandParser.parse("send message to Rahul saying I am on my way", wakes, aliases)
        assertTrue(cmd4 is VoiceCommand.SendWhatsApp)
        assertEquals("rahul", (cmd4 as VoiceCommand.SendWhatsApp).target)
        assertEquals("i am on way", cmd4.message)
    }

    @Test
    fun `version comparison detects newer releases accurately`() {
        assertTrue(AppUpdater.isNewerVersion("1.0.4", "1.0.3"))
        assertTrue(AppUpdater.isNewerVersion("1.1.0", "1.0.9"))
        assertFalse(AppUpdater.isNewerVersion("1.0.3", "1.0.3"))
        assertFalse(AppUpdater.isNewerVersion("1.0.2", "1.0.3"))
    }

    @Test
    fun `multi-prototype and multi-window fusion boosts genuine tone cluster while rejecting impostor`() {
        // Owner has two distinct enrollment tone clusters (normal vs firm)
        val normalProto = DecisionEngine.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f))
        val firmProto = DecisionEngine.l2Normalize(floatArrayOf(0.55f, 0.835f, 0f, 0f))
        val centroid = DecisionEngine.l2Normalize(floatArrayOf(
            (normalProto[0] + firmProto[0]) / 2f,
            (normalProto[1] + firmProto[1]) / 2f,
            0f,
            0f
        ))

        val centroids = mapOf(1 to centroid)
        val prototypes = mapOf(1 to listOf(normalProto, firmProto))
        val speakers = mapOf(1 to SpeakerInfo("Ankush", isOwner = true, priority = 1))

        // Test utterance in firm tone + one noisy trailing window
        val cleanFirmWin = DecisionEngine.l2Normalize(floatArrayOf(0.50f, 0.86f, 0.1f, 0f))
        val noisyWin = DecisionEngine.l2Normalize(floatArrayOf(0.3f, 0.4f, 0.86f, 0f))
        val meanEmb = DecisionEngine.l2Normalize(floatArrayOf(
            cleanFirmWin[0] * 0.7f + noisyWin[0] * 0.3f,
            cleanFirmWin[1] * 0.7f + noisyWin[1] * 0.3f,
            cleanFirmWin[2] * 0.7f + noisyWin[2] * 0.3f,
            0f
        ))

        val ownerRes = DecisionEngine.decideAdvanced(
            meanEmbedding = meanEmb,
            windowEmbeddings = listOf(cleanFirmWin, noisyWin),
            centroids = centroids,
            prototypes = prototypes,
            speakers = speakers
        )
        assertEquals(DecisionEngine.Decision.OWNER, ownerRes.decision)
        assertTrue(ownerRes.score >= 0.62f)

        // Impostor remains rejected
        val impostor = DecisionEngine.l2Normalize(floatArrayOf(0f, 0f, 0.7f, 0.7f))
        val impRes = DecisionEngine.decideAdvanced(
            meanEmbedding = impostor,
            windowEmbeddings = listOf(impostor),
            centroids = centroids,
            prototypes = prototypes,
            speakers = speakers
        )
        assertEquals(DecisionEngine.Decision.UNKNOWN, impRes.decision)
    }
}
