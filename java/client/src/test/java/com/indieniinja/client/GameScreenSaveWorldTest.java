package com.indieniinja.client;

import com.indieniinja.client.game.MissionDefinition;
import com.indieniinja.client.game.MissionManager;
import com.indieniinja.client.game.SaveManager;
import com.indieniinja.client.game.StoryManager;
import com.indieniinja.sim.GameSimulator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GameScreenSaveWorldTest {
    @Test
    void restoresCentralHubPositionAndStats(@TempDir Path root) throws Exception {
        MissionManager missions = new MissionManager(Map.of());
        SaveManager saves = new SaveManager(1, new StoryManager(), missions, root);
        var data = saves.getSaveData();
        data.currentHubId = "central_hub";
        data.soloCurrentHubId = "central_hub";
        data.currentHubX = 120f;
        data.currentHubY = 180f;
        data.worldSeed = 42L;
        data.playerHealth = 2;
        data.playerMaxHealth = 9;
        data.playerLevel = 3;
        data.playerXp = 41;
        assertTrue(saves.save());

        GameScreen screen = restore(root, missions, new StoryManager());

        GameSimulator sim = (GameSimulator) field("localSim").get(screen);
        var player = sim.getPlayer(0);
        assertEquals("central_hub", sim.hubId);
        assertEquals("central_hub", field("soloCurrentHubId").get(screen));
        assertEquals(120f, player.physics.x);
        assertEquals(180f, player.physics.y);
        assertEquals(2, player.health);
        assertEquals(9, player.maxHealth);
        assertEquals(3, player.level);
        assertEquals(41, player.experience);
    }

    @Test
    void restoresSavedMissionSeedOriginAndSamsonYieldHook(@TempDir Path root) throws Exception {
        String missionId = "samson_q1_dojo";
        MissionDefinition dojo = new MissionDefinition(missionId, "Dojo", "", "forest", 1, 5, "linear",
            List.of(), List.of(), List.of(), 0, List.of(), 0f, 0, null, List.of(), true);
        MissionManager writerMissions = new MissionManager(Map.of(missionId, dojo));
        writerMissions.restoreActiveMission(missionId, 12f, Map.of());
        SaveManager writer = new SaveManager(1, new StoryManager(), writerMissions, root);
        var data = writer.getSaveData();
        data.currentHubId = "lantern_heights";
        data.soloCurrentHubId = "central_hub";
        data.worldSeed = 42L;
        data.missionWorldSeed = 9876L;
        data.missionOriginHubId = "forest_hub";
        data.currentHubX = 95f;
        data.currentHubY = 125f;
        assertTrue(writer.save());

        MissionManager missions = new MissionManager(Map.of(missionId, dojo));
        StoryManager story = new StoryManager();
        GameScreen screen = restore(root, missions, story);
        GameSimulator sim = (GameSimulator) field("localSim").get(screen);
        assertEquals(9876L, field("soloSeed").get(screen));
        assertEquals("central_hub", field("soloCurrentHubId").get(screen));
        assertEquals(95f, sim.getPlayer(0).physics.x);
        assertEquals(125f, sim.getPlayer(0).physics.y);
        assertEquals(12f, missions.getMissionTimer());

        Field callback = GameSimulator.class.getDeclaredField("bossYieldCallback");
        callback.setAccessible(true);
        Runnable onYield = (Runnable) callback.get(sim);
        assertNotNull(onYield);
        onYield.run();
        assertEquals("true", story.toConditionContext().get("samson_ghost_low_hp"));

        var sync = GameScreen.class.getDeclaredMethod("syncSaveState");
        sync.setAccessible(true);
        sync.invoke(screen);
        SaveManager loaded = (SaveManager) field("saveManager").get(screen);
        assertEquals(9876L, loaded.getSaveData().missionWorldSeed);
        assertEquals("forest_hub", loaded.getSaveData().missionOriginHubId);
    }

    private static GameScreen restore(Path root, MissionManager missions, StoryManager story) throws Exception {
        SaveManager reader = new SaveManager(1, story, missions, root);
        assertEquals(SaveManager.LoadResult.OK, reader.load());
        GameScreen screen = new GameScreen(null, "localhost", 7777, "solo");
        field("missionManager").set(screen, missions);
        field("storyManager").set(screen, story);
        field("stateBuffer").set(screen, new GameStateBuffer());
        field("saveManager").set(screen, reader);
        field("soloCurrentHubId").set(screen, "lantern_heights");
        // The render-side megamap cache is absent in this headless fixture.
        field("megamapW").set(screen, 32);
        field("megamapH").set(screen, 32);
        var restore = GameScreen.class.getDeclaredMethod("restoreSoloRuntimeStateFromSave");
        restore.setAccessible(true);
        restore.invoke(screen);
        return screen;
    }

    private static Field field(String name) throws Exception {
        Field field = GameScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
