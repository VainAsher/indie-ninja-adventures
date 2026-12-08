package com.indieniinja.client.game;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MissionCampaignMetadataTest {
    private final Map<String, MissionDefinition> definitions = MissionDataIntegrityTest.missions();
    private final MissionManager manager = new MissionManager(definitions);

    @Test
    void loadsAuthoredCampaignMetadata() {
        MissionDefinition dojo = definitions.get("samson_q1_dojo");
        assertEquals(List.of("samson_q1_accepted"), dojo.unlockRequirements);
        assertEquals("samson_q1_complete", dojo.storyTrigger);
        assertEquals(Map.of("poise_token", 1), dojo.rewardItems);
        assertEquals(30, dojo.rewardCurrency);
        assertEquals(1, dojo.hubImpact.get("npc_trust").getInt("samson"));
        assertEquals(List.of("void", "echo_distortion"), definitions.get("samson_q2_echoes").hazards);
        assertEquals(Map.of("health_potion_small", 1), definitions.get("demo_coin_run").rewardItems);
    }

    @Test
    void defaultsOptionalCampaignMetadata() {
        MissionDefinition trial = definitions.get("act1_mission_1");
        assertTrue(trial.unlockRequirements.isEmpty());
        assertNull(trial.storyTrigger);
        assertTrue(trial.rewardItems.isEmpty());
        assertTrue(trial.hazards.isEmpty());
        assertNull(trial.hubImpact);
    }

    @Test
    void unlockChecksAllStoryFlagsAndRetainsMissionPrerequisites() {
        assertTrue(manager.isUnlocked("samson_q1_dojo"));
        Set<String> flags = new HashSet<>();
        manager.setStoryFlagLookup(flags::contains);
        assertFalse(manager.isUnlocked("samson_q1_dojo"));
        flags.add("samson_q1_accepted");
        assertTrue(manager.isUnlocked("samson_q1_dojo"));
        flags.add("samson_q1_complete");
        assertFalse(manager.isUnlocked("samson_q2_echoes"));
        flags.add("hollow_1_complete");
        assertTrue(manager.isUnlocked("samson_q2_echoes"));
        assertFalse(manager.isUnlocked("linzi_q1"));
        definitions.get("linzi_q1").requires.forEach(manager::markCompleted);
        assertTrue(manager.isUnlocked("linzi_q1"));
        assertFalse(manager.isUnlocked("unknown_mission"));
    }

    @Test
    void completionReturnsEffectsAndRetainsLifecycleCallback() {
        assertNull(manager.completeMission());
        manager.startMission("samson_q1_dojo");
        manager.tick(2f);
        manager.onEnemyKilled(1);
        List<MissionState> callbackStates = new java.util.ArrayList<>();
        manager.setOnMissionComplete(() -> {
            assertFalse(manager.isActive());
            callbackStates.add(manager.getState("samson_q1_dojo"));
        });

        MissionManager.MissionCompletion completion = manager.completeMission();
        assertEquals("samson_q1_dojo", completion.missionId());
        assertEquals("samson_q1_complete", completion.storyTrigger());
        assertEquals(30, completion.currencyReward());
        assertEquals(Map.of("poise_token", 1), completion.itemRewards());
        assertEquals(1, completion.hubImpact().get("npc_trust").getInt("samson"));
        assertEquals(2f, manager.getBestTimes().get("samson_q1_dojo"));
        assertFalse(manager.isExitLocked());
        assertTrue(manager.getObjectiveProgressView().isEmpty());
        assertNull(manager.completeMission());
        assertEquals(List.of(MissionState.COMPLETED), callbackStates);
    }
}
