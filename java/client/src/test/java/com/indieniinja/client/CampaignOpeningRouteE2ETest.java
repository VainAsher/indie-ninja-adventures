package com.indieniinja.client;

import com.badlogic.gdx.files.FileHandle;
import com.indieniinja.client.game.DialogueManager;
import com.indieniinja.client.game.DialogueTree;
import com.indieniinja.client.game.MissionLocationTriggerRegistry;
import com.indieniinja.client.game.MissionManager;
import com.indieniinja.client.game.MissionState;
import com.indieniinja.client.game.SaveData;
import com.indieniinja.client.game.SaveManager;
import com.indieniinja.client.game.StoryManager;
import com.indieniinja.client.game.cutscene.CutsceneManager;
import com.indieniinja.network.PortalState;
import com.indieniinja.network.WorldSnapshot;
import com.indieniinja.sim.GameSimulator;
import com.indieniinja.sim.SimBoss;
import com.indieniinja.sim.SimPlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CampaignOpeningRouteE2ETest {
    private static final String HOME = "lantern_heights";
    private static final String OPENING = "act1_aen_of_lantern_heights";
    private static final String GROUNDING = "act1_social_grounding";
    private static final String SPARRING = "samson_q1_dojo";
    private static final String YIELD = "samson_sparring_complete";
    private static final List<String> VILLAGERS =
        List.of("instructor_tai", "samson", "sophia", "marcel", "hazel");

    private GameScreen screen;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        screen = newScreen(42L);
    }

    @Test
    void s1_campaignStartsTaiCutsceneAndItsCompletionStartsGrounding() throws ReflectiveOperationException {
        startCampaign();
        assertEquals(OPENING, cutscenes().activeId(), "Campaign start must play Tai's opening cutscene");
        drainCutscene();
        assertTrue(saves(screen).completedCutscenes().contains(OPENING), "Tai's opening must be recorded as completed");
        assertEquals(GROUNDING, missions(screen).getActiveMissionId(), "Tai's opening must start social grounding");
    }

    @ParameterizedTest(name = "S2 greeting {0}")
    @ValueSource(strings = {"instructor_tai", "samson", "marcel", "hazel"})
    void s2_greetingVillagerAdvancesObjective(String villager) throws ReflectiveOperationException {
        assertGreetingProgress(villager);
    }

    @Test
    @Disabled("until WP-F: Sophia's mission-giver interaction skips the talk objective")
    void s2_greetingSophiaAdvancesObjective() throws ReflectiveOperationException {
        assertGreetingProgress("sophia");
    }

    @Test
    @Disabled("until WP-F: grounding contact completion loses the mission return route")
    void s3_touchingAndUsingUnlockedGroundingExitCompletesMissionAndReturnsHome()
            throws ReflectiveOperationException {
        beginGrounding();
        MissionManager missions = missions(screen);
        // Isolate exit routing from the separately tested NPC interaction paths.
        assertTrue(missions.isExitLocked(), "Grounding exit must start locked");
        VILLAGERS.forEach(missions::onNpcTalkedTo);
        assertFalse(missions.isExitLocked(), "Greeting all five villagers must unlock the grounding exit");

        GameSimulator missionWorld = sim(screen);
        moveToPortal(activePortal("Social grounding"));
        WorldSnapshot atExit = snapshot();
        screen.tickCampaignLogic(1f / 60f, atExit);
        screen.handleInteract(atExit);
        assertEquals(MissionState.COMPLETED, missions.getState(GROUNDING),
            "Touching and using the unlocked exit must complete social grounding");
        assertAll(
            () -> assertNotSame(missionWorld, sim(screen), "Grounding exit must leave the mission world"),
            () -> assertEquals(HOME, sim(screen).hubId, "Grounding exit must return to Lantern Heights")
        );
    }

    @Test
    @Disabled("until WP-F: mission world rebuild resets player stats and inventory")
    void s4_startingMissionPreservesPlayerHealthXpAndInventory() throws ReflectiveOperationException {
        SimPlayer player = sim(screen).getPlayer(0);
        player.health = 3;
        player.experience = 73;
        assertTrue(player.inventory.addItem("health_potion", 2), "Fixture must grant two potions");
        beginGrounding();

        SimPlayer after = sim(screen).getPlayer(0);
        assertAll(
            () -> assertEquals(3, after.health, "Mission start must preserve health"),
            () -> assertEquals(73, after.experience, "Mission start must preserve XP"),
            () -> assertEquals(2, after.inventory.countItem("health_potion"), "Mission start must preserve inventory")
        );
    }

    @Test
    @Disabled("until WP-F: dojo spawns a seeded boss instead of samson_ghost")
    void s5_dojoSpawnsSamsonSparringBoss() throws ReflectiveOperationException {
        startSparring();
        List<String> bossTypes = snapshot().bosses.stream().map(boss -> boss.bossType).toList();
        assertTrue(bossTypes.contains("samson_ghost"),
            () -> "Dojo must spawn the samson_ghost boss. Found " + bossTypes);
    }

    @Test
    @Disabled("until WP-F: cutscene dialogue displays the Yarn node ID")
    void s6_bossYieldPlaysAuthoredSamsonDialogue() throws ReflectiveOperationException {
        startSparring();
        yieldBoss();
        assertEquals(YIELD, cutscenes().activeId(), "Boss at one-third HP must trigger Samson's yield cutscene");
        DialogueManager dialogue = dialogue();
        for (int i = 0; i < 100 && cutscenes().isActive() && !dialogue.isActive(); i++) {
            cutscenes().tick(1f);
        }
        assertNotNull(dialogue.currentNode(), "Samson's yield cutscene must show dialogue");
        String authoredLine = file("data/dialogues/samson_sparring.yarn").readString("UTF-8").lines()
            .filter(line -> line.startsWith("Samson: ")).findFirst().orElseThrow().substring("Samson: ".length());
        assertEquals(authoredLine, dialogue.currentNode().text, "Samson must speak the authored Yarn yield line");
    }

    @Test
    @Disabled("until WP-F: mission completion omits the story flag and rewards")
    void s7_completingSamsonSparringSetsFlagAndGrantsRewards() throws ReflectiveOperationException {
        startSparring();
        int currency = sim(screen).getPlayer(0).inventory.currency;
        yieldBoss();
        assertEquals(YIELD, cutscenes().activeId(), "Boss yield must start the completion cutscene");
        drainCutscene();
        assertEquals(MissionState.COMPLETED, missions(screen).getState(SPARRING),
            "Samson's yield cutscene must complete the mission");
        SimPlayer player = sim(screen).getPlayer(0);
        assertAll(
            () -> assertEquals("true", story(screen).getFlag("samson_q1_complete", ""),
                "Finishing sparring must set samson_q1_complete"),
            () -> assertEquals(currency + 30, player.inventory.currency, "Sparring must award 30 currency"),
            () -> assertEquals(1, player.inventory.countItem("poise_token"), "Sparring must award one poise token")
        );
    }

    @Test
    @Disabled("until WP-F: boss-exit override removes the dojo portal")
    void s8_samsonExitExistsAndReturnsHome() throws ReflectiveOperationException {
        startSparring();
        GameSimulator missionWorld = sim(screen);
        assertFalse(snapshot().portals.isEmpty(), "Samson's dojo must contain an exit portal");
        yieldBoss();
        assertEquals(YIELD, cutscenes().activeId(), "Boss yield must start the completion cutscene");
        drainCutscene();
        moveToPortal(activePortal("Completed Samson dojo"));
        screen.handleInteract(snapshot());
        assertAll(
            () -> assertNotSame(missionWorld, sim(screen), "Samson exit must leave the dojo world"),
            () -> assertEquals(HOME, sim(screen).hubId, "Samson exit must return to Lantern Heights")
        );
    }

    @Test
    void s9_linziAppearsAfterVillagerFlagsAndHubTravel() throws ReflectiveOperationException {
        invoke(screen, "gateLinziSpawnBehindVillagerQuests");
        assertFalse(linziPresent(), "Linzi must be gated before the four villager quests");
        for (String villager : List.of("samson", "sophia", "marcel", "hazel")) {
            story(screen).setFlag(villager + "_q1_complete", "true");
        }
        GameSimulator oldWorld = sim(screen);
        invoke(screen, "handleSoloPortalTravel", new Class<?>[]{String.class, String.class}, HOME, "inter_hub");
        assertNotSame(oldWorld, sim(screen), "Portal trip must rebuild the hub world");
        assertEquals(HOME, sim(screen).hubId, "Portal trip must end in Lantern Heights");
        assertTrue(linziPresent(), "Linzi must be present in the rebuilt hub after all villager quests");
    }

    @Test
    @Disabled("until WP-F: linzi_q1 lacks an authored lantern_waypoint trigger")
    void s10_linziWaypointHasAuthoredLocationTrigger() throws ReflectiveOperationException {
        MissionLocationTriggerRegistry triggers = field(screen, "missionLocationTriggers");
        assertNotNull(triggers.get("linzi_q1", "lantern_waypoint"),
            "linzi_q1 must have an authored location trigger for lantern_waypoint");
    }

    @Test
    @Disabled("until WP-F: save restore loses hub, position, health, level and XP")
    void s11_saveRestoresCampaignRuntimeIntoFreshScreen() throws ReflectiveOperationException {
        beginGrounding();
        invoke(screen, "handleSoloPortalTravel", new Class<?>[]{String.class, String.class}, "central_hub", "inter_hub");
        GameSimulator source = sim(screen);
        assertEquals("central_hub", source.hubId, "Fixture must save from a hub other than Lantern Heights");
        SimPlayer player = source.getPlayer(0);
        player.physics.x += 32f;
        player.health = 3;
        player.level = 3;
        player.experience = 73;
        assertTrue(player.inventory.addItem("health_potion", 2), "Fixture must grant two potions");
        story(screen).setFlag("samson_q1_complete", "true");

        SaveData saved = (SaveData) invoke(saves(screen), "buildSaveSnapshotForWrite");
        GameScreen fresh = newScreen(43L);
        invoke(saves(fresh), "applyLoadedData", new Class<?>[]{SaveData.class}, saved);
        // SaveManager.load sets saveExists after applying the snapshot.
        Field saveExists = SaveManager.class.getDeclaredField("saveExists");
        saveExists.setAccessible(true);
        saveExists.setBoolean(saves(fresh), true);
        invoke(fresh, "restoreSoloRuntimeStateFromSave");

        SimPlayer loaded = sim(fresh).getPlayer(0);
        assertAll(
            () -> assertEquals(source.hubId, sim(fresh).hubId, "Load must restore the saved hub"),
            () -> assertEquals(player.physics.x, loaded.physics.x, 0.01f, "Load must restore X position"),
            () -> assertEquals(player.physics.y, loaded.physics.y, 0.01f, "Load must restore Y position"),
            () -> assertEquals(3, loaded.health, "Load must restore health"),
            () -> assertEquals(3, loaded.level, "Load must restore level"),
            () -> assertEquals(73, loaded.experience, "Load must restore XP"),
            () -> assertEquals(2, loaded.inventory.countItem("health_potion"), "Load must restore inventory"),
            () -> assertEquals("true", story(fresh).getFlag("samson_q1_complete", ""), "Load must restore story flags"),
            () -> assertTrue(saves(fresh).completedCutscenes().contains(OPENING), "Load must restore completed cutscenes"),
            () -> assertEquals(GROUNDING, missions(fresh).getActiveMissionId(), "Load must restore active mission")
        );
    }

    private static GameScreen newScreen(long seed) throws ReflectiveOperationException {
        GameScreen game = new GameScreen(null, "localhost", 7777, "solo");
        invoke(game, "initializeSoloSimulation", new Class<?>[]{long.class, boolean.class}, seed, false);
        game.initCampaignSystems(CampaignOpeningRouteE2ETest::file);
        // DialogueManager has only a Gdx-backed constructor. Supply the real Yarn
        // trees through the existing loader until it supports explicit file handles.
        Field trees = DialogueManager.class.getDeclaredField("trees");
        trees.setAccessible(true);
        trees.set(field(game, "dialogueManager"), DialogueTree.loadAllFromYarn(file("data/dialogues")));
        return game;
    }

    private void startCampaign() throws ReflectiveOperationException {
        invoke(screen, "startSoloCampaign");
    }

    private void beginGrounding() throws ReflectiveOperationException {
        startCampaign();
        drainCutscene();
        assertEquals(GROUNDING, missions(screen).getActiveMissionId(), "Fixture must reach social grounding");
    }

    private void assertGreetingProgress(String villager) throws ReflectiveOperationException {
        beginGrounding();
        var npc = snapshot().npcs.stream().filter(n -> villager.equals(n.characterId)).findFirst()
            .orElseThrow(() -> new AssertionError("Grounding world must contain " + villager));
        SimPlayer player = sim(screen).getPlayer(0);
        player.physics.x = npc.x;
        player.physics.y = npc.y;
        sim(screen).step(Map.of());
        WorldSnapshot nearby = snapshot();
        assertTrue(nearby.npcs.stream().anyMatch(n -> villager.equals(n.characterId) && n.isInteractable),
            () -> villager + " must be interactable when approached");
        screen.handleInteract(nearby);
        assertEquals(1, missions(screen).getObjectiveProgressView().getOrDefault("talk_to_npc_" + villager, 0),
            () -> "Interacting with " + villager + " must advance their talk_to_npc objective");
    }

    private void startSparring() throws ReflectiveOperationException {
        invoke(screen, "startMissionFlow", new Class<?>[]{String.class, String.class}, SPARRING, "g0_test");
        assertEquals(SPARRING, missions(screen).getActiveMissionId(), "Fixture must start Samson's dojo mission");
    }

    private void yieldBoss() throws ReflectiveOperationException {
        List<SimBoss> bosses = field(sim(screen), "bosses");
        assertEquals(1, bosses.size(), "Samson's dojo must contain one sparring opponent");
        SimBoss boss = bosses.getFirst();
        boss.hp = boss.maxHp / 3;
        sim(screen).step(Map.of());
    }

    private void drainCutscene() throws ReflectiveOperationException {
        CutsceneManager cutscenes = cutscenes();
        DialogueManager dialogue = dialogue();
        for (int i = 0; i < 100 && cutscenes.isActive(); i++) {
            if (dialogue.isActive()) dialogue.advance();
            cutscenes.tick(1f);
        }
        assertFalse(cutscenes.isActive(), "Cutscene must finish after advancing dialogue");
    }

    private PortalState activePortal(String context) throws ReflectiveOperationException {
        return snapshot().portals.stream().filter(portal -> portal.isActive).findFirst()
            .orElseThrow(() -> new AssertionError(context + " must have an active exit portal"));
    }

    private void moveToPortal(PortalState portal) throws ReflectiveOperationException {
        SimPlayer player = sim(screen).getPlayer(0);
        player.physics.x = portal.x + portal.width * 0.5f - 14f;
        player.physics.y = portal.y + portal.height * 0.5f - 28f;
    }

    private boolean linziPresent() throws ReflectiveOperationException {
        return snapshot().npcs.stream().anyMatch(n -> "linzi".equals(n.characterId));
    }

    private WorldSnapshot snapshot() throws ReflectiveOperationException {
        WorldSnapshot snap = sim(screen).getSnapshot(0);
        invoke(screen, "stampSoloFields", new Class<?>[]{WorldSnapshot.class}, snap);
        // Mirror the portal cache publication in render before pressing interact on the next frame.
        Field portals = GameScreen.class.getDeclaredField("cachedPortals");
        portals.setAccessible(true);
        portals.set(screen, snap.portals);
        return snap;
    }

    private static GameSimulator sim(GameScreen game) throws ReflectiveOperationException {
        return field(game, "localSim");
    }

    private static MissionManager missions(GameScreen game) throws ReflectiveOperationException {
        return field(game, "missionManager");
    }

    private static StoryManager story(GameScreen game) throws ReflectiveOperationException {
        return field(game, "storyManager");
    }

    private static SaveManager saves(GameScreen game) throws ReflectiveOperationException {
        return field(game, "saveManager");
    }

    private DialogueManager dialogue() throws ReflectiveOperationException {
        return field(screen, "dialogueManager");
    }

    private CutsceneManager cutscenes() throws ReflectiveOperationException {
        return field(screen, "cutsceneManager");
    }

    private static FileHandle file(String relativePath) {
        File dir = new File(System.getProperty("user.dir")).getAbsoluteFile();
        while (dir != null && !new File(dir, "data/missions.json").isFile()) dir = dir.getParentFile();
        if (dir == null) throw new AssertionError("Could not locate repository data from " + System.getProperty("user.dir"));
        return new FileHandle(new File(dir, relativePath));
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(target);
    }

    private static Object invoke(Object target, String name) throws ReflectiveOperationException {
        return invoke(target, name, new Class<?>[0]);
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object... args)
            throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(target, args);
    }
}
