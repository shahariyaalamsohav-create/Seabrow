package tech.xvanturing.freeproxy.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.json.Json
import tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseCommand
import tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseParser
import tech.xvanturing.freeproxy.data.model.AutoClickerPreset
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetTransfer
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile
import tech.xvanturing.freeproxy.data.model.AutoClickerProfileMatcher
import tech.xvanturing.freeproxy.data.model.SavedClickTarget

class AutoClickerProfileTest {

    private val profiles = listOf(
        AutoClickerProfile(
            id = "profile1",
            number = 1,
            name = "Profile 1",
            targets = listOf(SavedClickTarget(id = 1, x = 200f, y = 400f, delayValue = 300L)),
        ),
        AutoClickerProfile(
            id = "profile2",
            number = 2,
            name = "Profile 2",
            targets = listOf(
                SavedClickTarget(id = 1, x = 350f, y = 700f, delayValue = 2L, delayUnitName = "SECONDS"),
            ),
        ),
    )

    @Test
    fun matchesProfilesByIdNameNumberAndAliases() {
        assertEquals("profile1", AutoClickerProfileMatcher.match(profiles, "profile1")?.id)
        assertEquals("profile1", AutoClickerProfileMatcher.match(profiles, "Profile 1")?.id)
        assertEquals("profile2", AutoClickerProfileMatcher.match(profiles, "profile_2")?.id)
        assertEquals("profile2", AutoClickerProfileMatcher.match(profiles, "p2")?.id)
        assertEquals("profile2", AutoClickerProfileMatcher.match(profiles, "2")?.id)
        assertEquals("profile2", AutoClickerProfileMatcher.match(profiles, "start_profile_2")?.id)
        assertNull(AutoClickerProfileMatcher.match(profiles, "profile99"))
    }

    @Test
    fun parsesFirebaseAutoClickerCommandsWithProfiles() {
        val cmd1 = AutoClickerFirebaseParser.parse(
            actionRaw = "start_click",
            profileRaw = "profile2",
            delayRaw = 500L,
            rawValue = null,
        )
        assertTrue(cmd1 is AutoClickerFirebaseCommand.StartClick)
        cmd1 as AutoClickerFirebaseCommand.StartClick
        assertEquals("profile2", cmd1.profileQuery)
        assertEquals(500L, cmd1.customDelayMs)

        val cmd2 = AutoClickerFirebaseParser.parse(
            actionRaw = "profile1",
            profileRaw = null,
            delayRaw = null,
            rawValue = null,
        )
        assertTrue(cmd2 is AutoClickerFirebaseCommand.StartClick)
        assertEquals("profile1", (cmd2 as AutoClickerFirebaseCommand.StartClick).profileQuery)

        val cmd3 = AutoClickerFirebaseParser.parse(
            actionRaw = null,
            profileRaw = "Profile 2",
            delayRaw = "750",
            rawValue = null,
        )
        assertTrue(cmd3 is AutoClickerFirebaseCommand.StartClick)
        cmd3 as AutoClickerFirebaseCommand.StartClick
        assertEquals("Profile 2", cmd3.profileQuery)
        assertEquals(750L, cmd3.customDelayMs)

        val cmdPlain = AutoClickerFirebaseParser.parse(
            actionRaw = null,
            profileRaw = null,
            delayRaw = null,
            rawValue = "profile_2",
        )
        assertTrue(cmdPlain is AutoClickerFirebaseCommand.StartClick)
        assertEquals("profile_2", (cmdPlain as AutoClickerFirebaseCommand.StartClick).profileQuery)

        val cmdStop = AutoClickerFirebaseParser.parse(
            actionRaw = "stop_click",
            profileRaw = "profile2",
            delayRaw = null,
            rawValue = null,
        )
        assertEquals(AutoClickerFirebaseCommand.StopClick(profileQuery = "profile2"), cmdStop)

        val cmdStopAll = AutoClickerFirebaseParser.parse(
            actionRaw = "stop_click",
            profileRaw = null,
            delayRaw = null,
            rawValue = null,
        )
        assertEquals(AutoClickerFirebaseCommand.StopClick(profileQuery = null), cmdStopAll)

        val cmdStopP1 = AutoClickerFirebaseParser.parse(
            actionRaw = "stop_profile1",
            profileRaw = null,
            delayRaw = null,
            rawValue = null,
        )
        assertEquals(AutoClickerFirebaseCommand.StopClick(profileQuery = "stop_profile1"), cmdStopP1)
        assertEquals("profile1", AutoClickerProfileMatcher.match(profiles, "stop_profile1")?.id)

        val cmdAll = AutoClickerFirebaseParser.parse(
            actionRaw = "p1p2",
            profileRaw = null,
            delayRaw = 250L,
            rawValue = null,
        )
        assertEquals(AutoClickerFirebaseCommand.StartAll(customDelayMs = 250L), cmdAll)
    }

    @Test
    fun parsesPerProfileChildNodesForConcurrentP1AndP2Control() {
        val startP1 = AutoClickerFirebaseParser.parseProfileNode(
            profileKey = "profile1",
            actionRaw = "start_click",
            delayRaw = 300L,
            rawValue = null,
        )
        assertEquals(
            AutoClickerFirebaseCommand.StartClick(profileQuery = "profile1", customDelayMs = 300L),
            startP1,
        )

        val startP2Bool = AutoClickerFirebaseParser.parseProfileNode(
            profileKey = "profile2",
            actionRaw = null,
            delayRaw = null,
            rawValue = true,
        )
        assertEquals(
            AutoClickerFirebaseCommand.StartClick(profileQuery = "profile2", customDelayMs = null),
            startP2Bool,
        )

        val stopP2Bool = AutoClickerFirebaseParser.parseProfileNode(
            profileKey = "profile2",
            actionRaw = null,
            delayRaw = null,
            rawValue = false,
        )
        assertEquals(
            AutoClickerFirebaseCommand.StopClick(profileQuery = "profile2"),
            stopP2Bool,
        )

        val stopP1Str = AutoClickerFirebaseParser.parseProfileNode(
            profileKey = "p1",
            actionRaw = null,
            delayRaw = null,
            rawValue = "stop_click",
        )
        assertEquals(
            AutoClickerFirebaseCommand.StopClick(profileQuery = "p1"),
            stopP1Str,
        )

        assertEquals("auto_clicker_p1", profiles[0].firebaseNodeName)
        assertEquals("auto_clicker_p2", profiles[1].firebaseNodeName)
        assertEquals("profile1", AutoClickerProfileMatcher.match(profiles, "auto_clicker_p1")?.id)
        assertEquals("profile2", AutoClickerProfileMatcher.match(profiles, "auto_clicker_p2")?.id)
        assertEquals(
            AutoClickerFirebaseCommand.StartClick(profileQuery = "profile1", customDelayMs = null),
            AutoClickerFirebaseParser.parseProfileNode("profile1", "click", null, null),
        )
        assertEquals(
            AutoClickerFirebaseCommand.StopClick(profileQuery = "profile2"),
            AutoClickerFirebaseParser.parseProfileNode("profile2", "off", null, null),
        )
    }

    @Test
    fun convertsSavedClickTargetDelayUnitsAccurately() {
        val msTarget = SavedClickTarget(id = 1, x = 10f, y = 20f, delayValue = 150L, delayUnitName = "MILLISECONDS")
        val secTarget = SavedClickTarget(id = 2, x = 30f, y = 40f, delayValue = 2L, delayUnitName = "SECONDS")
        val minTarget = SavedClickTarget(id = 3, x = 50f, y = 60f, delayValue = 1L, delayUnitName = "MINUTES")

        assertEquals(150L, msTarget.toClickTargetPoint().delayMs)
        assertEquals(2_000L, secTarget.toClickTargetPoint().delayMs)
        assertEquals(60_000L, minTarget.toClickTargetPoint().delayMs)
        assertNotNull(AutoClickerProfileMatcher.match(profiles, "P1"))
    }

    @Test
    fun supportsProfile3AndArbitraryDynamicProfilesForFirebaseNodes() {
        val dynamicProfiles = profiles + listOf(
            AutoClickerProfile(id = "profile3", number = 3, name = "Profile 3"),
            AutoClickerProfile(id = "profile4", number = 4, name = "Profile 4"),
            AutoClickerProfile(id = "profile10", number = 10, name = "Profile 10"),
        )

        assertEquals("auto_clicker_p3", dynamicProfiles[2].firebaseNodeName)
        assertEquals("auto_clicker_p4", dynamicProfiles[3].firebaseNodeName)
        assertEquals("auto_clicker_p10", dynamicProfiles[4].firebaseNodeName)

        assertEquals("profile3", AutoClickerProfileMatcher.match(dynamicProfiles, "auto_clicker_p3")?.id)
        assertEquals("profile4", AutoClickerProfileMatcher.match(dynamicProfiles, "auto_clicker_p4")?.id)
        assertEquals("profile10", AutoClickerProfileMatcher.match(dynamicProfiles, "auto_clicker_p10")?.id)
        assertEquals("profile3", AutoClickerProfileMatcher.match(dynamicProfiles, "p3")?.id)

        val startP3 = AutoClickerFirebaseParser.parseProfileNode(
            profileKey = "profile3",
            actionRaw = "start_click",
            delayRaw = 200L,
            rawValue = null,
        )
        assertEquals(
            AutoClickerFirebaseCommand.StartClick(profileQuery = "profile3", customDelayMs = 200L),
            startP3,
        )

        val stopP4 = AutoClickerFirebaseParser.parseProfileNode(
            profileKey = "profile4",
            actionRaw = "stop",
            delayRaw = null,
            rawValue = null,
        )
        assertEquals(AutoClickerFirebaseCommand.StopClick(profileQuery = "profile4"), stopP4)

        val startAllThree = AutoClickerFirebaseParser.parse(
            actionRaw = "p1p2p3",
            profileRaw = null,
            delayRaw = null,
            rawValue = null,
        )
        assertEquals(AutoClickerFirebaseCommand.StartAll(customDelayMs = null), startAllThree)

        // Verify dynamic listener attach/detach diff when profiles are added or removed
        val diffAdd = ProxySignalManager.computeListenerDiff(
            currentlyAttachedNodes = setOf("auto_clicker_p1", "auto_clicker_p2"),
            profiles = dynamicProfiles,
        )
        assertEquals(
            mapOf(
                "auto_clicker_p3" to "profile3",
                "auto_clicker_p4" to "profile4",
                "auto_clicker_p10" to "profile10",
            ),
            diffAdd.toAttach,
        )
        assertTrue(diffAdd.toDetach.isEmpty())

        val diffRemove = ProxySignalManager.computeListenerDiff(
            currentlyAttachedNodes = setOf("auto_clicker_p1", "auto_clicker_p2", "auto_clicker_p3", "auto_clicker_p4"),
            profiles = dynamicProfiles.take(3),
        )
        assertTrue(diffRemove.toAttach.isEmpty())
        assertEquals(setOf("auto_clicker_p4"), diffRemove.toDetach)
    }

    @Test
    fun serializesAndCountsAutoClickerPresetsCorrectly() {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val preset = AutoClickerPreset(
            id = "preset-1",
            name = "Fast FB Setup",
            createdAtMillis = 1_700_000_000_000L,
            profiles = profiles,
            activeProfileId = "profile2",
            leadBeforeConnectSeconds = 3,
            durationSeconds = 20,
            nextLoopShiftSeconds = -2,
            autoLoopEnabled = false,
        )
        assertEquals(2, preset.totalTargets)

        val encoded = json.encodeToString(listOf(preset))
        val decoded = json.decodeFromString<List<AutoClickerPreset>>(encoded)
        assertEquals(1, decoded.size)
        assertEquals(preset, decoded.first())
        assertEquals(2, decoded.first().totalTargets)
    }

    @Test
    fun exportsImportsAndDeduplicatesPresetsAcrossDevices() {
        val presetA = AutoClickerPreset(
            id = "preset-a",
            name = "Device 1 Setup",
            createdAtMillis = 1_700_000_000_000L,
            profiles = profiles,
            activeProfileId = "profile1",
            leadBeforeConnectSeconds = 4,
            durationSeconds = 18,
            nextLoopShiftSeconds = 1,
            autoLoopEnabled = true,
        )
        val presetB = AutoClickerPreset(
            id = "preset-b",
            name = "Alt Setup",
            createdAtMillis = 1_700_000_100_000L,
            profiles = listOf(
                AutoClickerProfile(
                    id = "profile1",
                    number = 1,
                    name = "Profile 1",
                    targets = listOf(SavedClickTarget(id = 1, x = 500f, y = 900f, delayValue = 1L, delayUnitName = "SECONDS")),
                ),
            ),
            activeProfileId = "profile1",
            leadBeforeConnectSeconds = 0,
            durationSeconds = 10,
            nextLoopShiftSeconds = 0,
            autoLoopEnabled = false,
        )

        // Versioned bundle round-trip
        val bundleJson = AutoClickerPresetTransfer.exportToJson(listOf(presetA, presetB))
        val parsedBundle = AutoClickerPresetTransfer.parseImport(bundleJson)
        assertEquals(2, parsedBundle.size)
        assertEquals("Device 1 Setup", parsedBundle[0].name)
        assertEquals("Alt Setup", parsedBundle[1].name)

        // Single preset export round-trip
        val singleJson = AutoClickerPresetTransfer.exportSingleToJson(presetB)
        val parsedSingle = AutoClickerPresetTransfer.parseImport(singleJson)
        assertEquals(1, parsedSingle.size)
        assertEquals("Alt Setup", parsedSingle.first().name)

        // Duplicate skip + unique ID assignment on merge
        var counter = 0
        val (merged, result) = AutoClickerPresetTransfer.mergePresets(
            existing = listOf(presetA),
            incoming = listOf(presetA.copy(id = "different-id-same-data"), presetB.copy(id = "preset-a")),
            idGenerator = { "gen-${++counter}" },
        )
        assertEquals(1, result.addedCount)
        assertEquals(1, result.skippedDuplicates)
        assertEquals(2, merged.size)
        // Colliding ID must be replaced with a fresh unique ID
        assertEquals("gen-1", merged.first { it.name == "Alt Setup" }.id)

        // Invalid text safely returns empty
        assertTrue(AutoClickerPresetTransfer.parseImport("not valid json").isEmpty())
    }
}
