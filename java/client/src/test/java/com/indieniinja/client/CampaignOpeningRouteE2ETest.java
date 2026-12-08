package com.indieniinja.client;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Files;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.files.FileHandle;
import com.indieniinja.client.game.DialogueManager;
import com.indieniinja.client.game.DialogueTree;
import com.indieniinja.client.game.MissionDefinition;
import com.indieniinja.client.game.MissionLocationTriggerRegistry;
import com.indieniinja.client.game.MissionManager;
import com.indieniinja.client.game.MissionState;
import com.indieniinja.client.game.SaveData;
import com.indieniinja.client.game.SaveManager;
import com.indieniinja.client.game.StoryManager;
import com.indieniinja.client.game.cutscene.CutsceneManager;
import com.indieniinja.client.rendering.ChunkRenderer;
import com.indieniinja.client.ui.CraftingOverlay;
import com.indieniinja.client.ui.InventoryOverlay;
import com.indieniinja.client.ui.MinimapRenderer;
import com.indieniinja.client.ui.MissionSelectOverlay;
import com.indieniinja.client.ui.ShopOverlay;
import com.indieniinja.network.InputCommand;
import com.indieniinja.network.PortalState;
import com.indieniinja.physics.PhysicsConstants;
import com.indieniinja.physics.SpatialHash;
import com.indieniinja.world.WorldGraph;
import com.indieniinja.network.WorldSnapshot;
import com.indieniinja.sim.GameSimulator;
import com.indieniinja.sim.SimBoss;
import com.indieniinja.sim.SimPlayer;
import com.indieniinja.sim.SimInventory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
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
    void s2_greetingSophiaAdvancesObjective() throws ReflectiveOperationException {
        assertGreetingProgress("sophia");
    }

    @Test
    void multiplayerSophiaGreetingCompletesTheConvertedObjectiveAndOpensBoard() throws ReflectiveOperationException {
        screen = newScreen(42L, "campaign");
        MissionSelectOverlay board = installMissionBoard();
        String missionId = "sophia_q2_slander";
        missions(screen).startMission(missionId);
        missions(screen).onReachLocation("rumour_npc");
        assertTrue(missions(screen).isExitLocked());

        interactWithVillager("sophia");

        assertTrue(board.isVisible(), "Multiplayer Sophia must open the board immediately");
        assertFalse(dialogue().isActive(), "Multiplayer mission board must keep its immediate interaction");
        assertFalse(missions(screen).isExitLocked(), "Greeting Sophia must satisfy the remaining talk objective");
    }

    @Test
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
        assertEquals(MissionState.COMPLETED, missions.getState(GROUNDING),
            "Touching the unlocked exit must complete social grounding before interact");
        screen.handleInteract(atExit);
        assertAll(
            () -> assertNotSame(missionWorld, sim(screen), "Grounding exit must leave the mission world"),
            () -> assertEquals(HOME, sim(screen).hubId, "Grounding exit must return to Lantern Heights")
        );
    }

    @Test
    void s3_usingGroundingExitCompletesAndReturnsToLaunchHub() throws ReflectiveOperationException {
        invoke(screen, "handleSoloPortalTravel", new Class<?>[]{String.class, String.class},
            "central_hub", "inter_hub");
        beginGrounding();
        VILLAGERS.forEach(missions(screen)::onNpcTalkedTo);
        moveToPortal(activePortal("Social grounding"));
        screen.handleInteract(snapshot());
        assertEquals(MissionState.COMPLETED, missions(screen).getState(GROUNDING));
        assertEquals("central_hub", sim(screen).hubId, "Interact must return to the hub that launched the mission");
        assertNull(field(screen, "missionOriginHubId"));
        assertNull(field(screen, "missionWorld"));
    }

    @Test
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
    void s5_dojoSpawnsSamsonSparringBoss() throws ReflectiveOperationException {
        startSparring();
        List<String> bossTypes = snapshot().bosses.stream().map(boss -> boss.bossType).toList();
        assertTrue(bossTypes.contains("samson_ghost"),
            () -> "Dojo must spawn the samson_ghost boss. Found " + bossTypes);
    }

    @Test
    void s6_bossYieldPlaysAuthoredSamsonDialogue() throws ReflectiveOperationException {
        startSparring();
        yieldBoss();
        assertEquals(YIELD, cutscenes().activeId(), "Boss at one-third HP must trigger Samson's yield cutscene");
        DialogueManager dialogue = dialogue();
        for (int i = 0; i < 100 && cutscenes().isActive() && !dialogue.isActive(); i++) {
            cutscenes().tick(1f);
        }
        assertNotNull(dialogue.currentNode(), "Samson's yield cutscene must show dialogue");
        var authored = DialogueTree.loadAllFromYarn(file("data/dialogues"))
            .get("samson_sparring").node("samson_sparring_yield_1");
        assertNotNull(authored, "The first yield node must be loaded by title");
        assertEquals(authored.speaker, dialogue.currentNode().speaker);
        assertEquals(authored.text, dialogue.currentNode().text, "Samson must speak the authored Yarn yield line");
    }

    @Test
    void s6_packagedDialogueResolvesYieldWithoutDirectoryListing() {
        Application originalApp = Gdx.app;
        Files originalFiles = Gdx.files;
        try {
            Gdx.app = (Application) Proxy.newProxyInstance(Application.class.getClassLoader(),
                new Class<?>[]{Application.class}, (proxy, method, args) -> null);
            Gdx.files = (Files) Proxy.newProxyInstance(Files.class.getClassLoader(),
                new Class<?>[]{Files.class}, (proxy, method, args) -> {
                    String path = (String) args[0];
                    return "data/dialogues".equals(path) ? new FileHandle() {
                        @Override
                        public boolean exists() {
                            return false;
                        }
                    } : file(path);
                });
            var authored = new DialogueManager().resolveNodeText("samson_sparring_yield_1");
            assertNotNull(authored, "Packaged Yarn dialogue must load by file path");
            assertEquals("Samson", authored.speaker());
        } finally {
            Gdx.files = originalFiles;
            Gdx.app = originalApp;
        }
    }

    @Test
    void s7_completingSamsonSparringSetsFlagAndGrantsRewards() throws ReflectiveOperationException {
        invoke(screen, "handleSoloPortalTravel", new Class<?>[]{String.class, String.class},
            "central_hub", "inter_hub");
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
        GameScreen reloaded = reloadScreen();
        assertEquals("central_hub", sim(reloaded).hubId, "Reload before using the exit must recover the launch hub");
        assertEquals(1, sim(reloaded).getPlayer(0).inventory.countItem("poise_token"),
            "The authored reward must survive saving and loading");

        moveToPortal(activePortal("Completed Samson dojo"));
        screen.handleInteract(snapshot());
        assertEquals("central_hub", sim(screen).hubId);
        long returnSeed = field(screen, "soloSeed");
        long reloadSeed = field(reloaded, "soloSeed");
        assertEquals(returnSeed, reloadSeed, "Reload and exit interact must generate the same launch hub");
    }

    @Test
    void s7_yieldDialogueNearDeadlineStillCompletesSparringExactlyOnce() throws ReflectiveOperationException {
        startSparring();
        float limit = missions(screen).getActiveDefinition().timeLimit;
        assertTrue(limit > 0f, "Samson's dojo is authored with a time limit");
        missions(screen).tick(limit - 1f);
        yieldBoss();
        assertEquals(YIELD, cutscenes().activeId(), "Boss yield must start the completion cutscene");

        // The player reads the yield dialogue well past the mission deadline.
        for (int i = 0; i < 10; i++) screen.tickMissionTimer(5f);
        assertEquals(MissionState.IN_PROGRESS, missions(screen).getState(SPARRING),
            "The mission timer must not expire while Samson's yield cutscene is playing");

        int currency = sim(screen).getPlayer(0).inventory.currency;
        drainCutscene();
        SimPlayer player = sim(screen).getPlayer(0);
        assertAll(
            () -> assertEquals(MissionState.COMPLETED, missions(screen).getState(SPARRING)),
            () -> assertEquals("true", story(screen).getFlag("samson_q1_complete", "")),
            () -> assertEquals(currency + 30, player.inventory.currency, "Reward granted exactly once"),
            () -> assertEquals(1, player.inventory.countItem("poise_token"), "Token granted exactly once")
        );
        screen.tickMissionTimer(5f);
        assertEquals(MissionState.COMPLETED, missions(screen).getState(SPARRING),
            "A completed mission must not be failed by later timer ticks");
    }

    @Test
    void s7_fullInventoryDefersPoiseTokenUntilSpaceOpensAfterDiskReload(@TempDir Path root) throws Exception {
        installDiskSaveManager(screen, root);
        startSparring();
        SimInventory inventory = sim(screen).getPlayer(0).inventory;
        assertTrue(inventory.addItem("weapon_dagger", SimInventory.MAX_SLOTS));
        yieldBoss();
        drainCutscene();
        assertEquals(MissionState.COMPLETED, missions(screen).getState(SPARRING));
        assertEquals(0, inventory.countItem("poise_token"));

        screen = reloadFromDisk(root);
        inventory = sim(screen).getPlayer(0).inventory;
        assertEquals(MissionState.COMPLETED, missions(screen).getState(SPARRING));
        assertEquals(SimInventory.MAX_SLOTS, inventory.countItem("weapon_dagger"));
        assertTrue(inventory.removeItem("weapon_dagger", 1));
        screen.tickCampaignLogic(1f / 60f, snapshot());
        assertEquals(1, inventory.countItem("poise_token"));

        screen.tickCampaignLogic(1f / 60f, snapshot());
        screen = reloadFromDisk(root);
        assertEquals(1, sim(screen).getPlayer(0).inventory.countItem("poise_token"),
            "Subsequent ticks and saves must not duplicate a delivered token");
    }

    @Test
    void s7_partialKnownItemRewardDeliversExactlyTheRemainingQuantity(@TempDir Path root) throws Exception {
        String missionId = "partially_fitting_reward";
        var fixtureFile = new FileHandle(root.resolve("reward-mission.json").toFile());
        fixtureFile.writeString("""
            {"missions":[{"mission_id":"partially_fitting_reward","mission_name":"Reward fixture",
            "rewards":{"items":[{"item_id":"health_potion","quantity":3}]}}]}
            """, false, "UTF-8");
        MissionManager fixture = new MissionManager(MissionDefinition.loadAll(fixtureFile));
        assertNotNull(fixture.getDefinition(missionId));
        setField(screen, "missionManager", fixture);
        installDiskSaveManager(screen, root);
        fixture.startMission(missionId);
        SimInventory inventory = sim(screen).getPlayer(0).inventory;
        assertTrue(inventory.addItem("weapon_dagger", SimInventory.MAX_SLOTS - 1));
        assertTrue(inventory.addItem("health_potion", 98));
        invoke(screen, "completeActiveMissionWithCutsceneTrigger");
        assertEquals(99, inventory.countItem("health_potion"));

        screen = reloadFromDisk(root);
        inventory = sim(screen).getPlayer(0).inventory;
        assertEquals(99, inventory.countItem("health_potion"));
        assertTrue(inventory.removeItem("weapon_dagger", 1));
        screen.tickCampaignLogic(1f / 60f, snapshot());
        screen.tickCampaignLogic(1f / 60f, snapshot());
        assertEquals(101, inventory.countItem("health_potion"),
            "Exactly the two undelivered potions must be granted");
    }

    @Test
    void s8_samsonExitExistsAndReturnsHome() throws ReflectiveOperationException {
        startSparring();
        GameSimulator missionWorld = sim(screen);
        assertFalse(snapshot().portals.isEmpty(), "Samson's dojo must contain an exit portal");
        assertDojoRenderGridMatchesCollision();
        // Simulate the kill-detection baseline seeing an ordinary enemy disappear this frame.
        java.util.Set<String> previousEnemies = field(screen, "prevEnemyIds");
        previousEnemies.add("defeated_ordinary_enemy");
        moveToPortal(activePortal("Locked Samson dojo"));
        WorldSnapshot atExit = snapshot();
        screen.tickCampaignLogic(1f / 60f, atExit);
        screen.handleInteract(atExit);
        assertSame(missionWorld, sim(screen), "Ordinary kills must leave the dojo exit locked");
        assertEquals(MissionState.IN_PROGRESS, missions(screen).getState(SPARRING));
        yieldBoss();
        assertEquals(YIELD, cutscenes().activeId(), "Boss yield must start the completion cutscene");
        drainCutscene();
        PortalState exit = activePortal("Completed Samson dojo");
        approachPortal(exit);
        assertEquals("boss", snapshot().roomType, "Arena snapshots must use the same room type as the renderer");
        screen.handleInteract(snapshot());
        assertAll(
            () -> assertNotSame(missionWorld, sim(screen), "Samson exit must leave the dojo world"),
            () -> assertEquals(HOME, sim(screen).hubId, "Samson exit must return to Lantern Heights"),
            () -> assertEquals(1, sim(screen).getPlayer(0).inventory.countItem("poise_token"),
                "Mission return must preserve the reward")
        );
    }

    @Test
    void s9_linziAppearsAfterVillagerFlagsAndHubTravel() throws ReflectiveOperationException {
        GameSimulator lockedWorld = sim(screen);
        invoke(screen, "handleSoloPortalTravel", new Class<?>[]{String.class, String.class}, HOME, "inter_hub");
        assertNotSame(lockedWorld, sim(screen), "Pre-unlock portal trip must rebuild the hub");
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
    void s10_linziWaypointHasAuthoredLocationTrigger() throws ReflectiveOperationException {
        MissionLocationTriggerRegistry triggers = field(screen, "missionLocationTriggers");
        assertNotNull(triggers.get("linzi_q1", "lantern_waypoint"),
            "linzi_q1 must have an authored location trigger for lantern_waypoint");
    }

    @Test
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

        GameScreen fresh = reloadScreen();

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

    @Test
    void s12_samsonDialogueUnlocksMissionBoardEntry() throws ReflectiveOperationException {
        MissionSelectOverlay board = installMissionBoard();
        interactWithVillager("sophia");
        assertTrue(dialogue().isActive());
        assertFalse(board.isVisible(), "Sophia's board must wait for her dialogue");
        dialogue().endDialogue();
        screen.tickCampaignLogic(1f / 60f, snapshot());
        assertTrue(board.isVisible(), "Dismissing Sophia's dialogue must open the board");
        assertFalse(boardMissions(board).stream().anyMatch(m -> SPARRING.equals(m.missionId)));
        board.hide();

        interactWithVillager("samson");
        assertTrue(dialogue().isActive(), "Approaching and interacting with Samson must open his dialogue");
        dialogue().selectChoice(0);
        assertEquals("sparring_pitch", dialogue().currentNode().nodeId);
        dialogue().selectChoice(0);
        assertEquals("true", story(screen).getFlag("samson_q1_accepted", ""));
        dialogue().selectChoice(0);

        interactWithVillager("sophia");
        assertFalse(board.isVisible(), "The second greeting must also defer the board");
        dialogue().endDialogue();
        screen.tickCampaignLogic(1f / 60f, snapshot());
        assertTrue(board.isVisible());
        selectFromBoard(board, SPARRING);
        assertEquals(SPARRING, missions(screen).getActiveMissionId());
    }

    private MissionSelectOverlay installMissionBoard() throws ReflectiveOperationException {
        invoke(screen, "initMissionSelectOverlay");
        setField(screen, "inventoryOverlay", new InventoryOverlay());
        setField(screen, "shopOverlay", new ShopOverlay());
        setField(screen, "craftingOverlay", new CraftingOverlay());
        return field(screen, "missionSelectOverlay");
    }

    private static List<MissionDefinition> boardMissions(MissionSelectOverlay board) throws ReflectiveOperationException {
        return field(board, "visibleMissions");
    }

    private void selectFromBoard(MissionSelectOverlay board, String missionId) throws ReflectiveOperationException {
        int index = boardMissions(board).stream().map(m -> m.missionId).toList().indexOf(missionId);
        assertTrue(index >= 0, "Accepted mission must be on the board");
        Application originalApp = Gdx.app;
        Input originalInput = Gdx.input;
        try {
            Gdx.app = (Application) Proxy.newProxyInstance(Application.class.getClassLoader(),
                new Class<?>[]{Application.class}, (proxy, method, args) -> null);
            int[] key = {Input.Keys.DOWN};
            Gdx.input = (Input) Proxy.newProxyInstance(Input.class.getClassLoader(), new Class<?>[]{Input.class},
                (proxy, method, args) -> method.getName().equals("isKeyJustPressed") && key[0] == (int) args[0]);
            int act = story(screen).currentAct().wire();
            for (int i = 0; i < index; i++) assertTrue(board.handleInput(act));
            key[0] = Input.Keys.ENTER;
            assertTrue(board.handleInput(act));
            assertFalse(board.isVisible());
        } finally {
            Gdx.input = originalInput;
            Gdx.app = originalApp;
        }
    }

    private GameScreen reloadFromDisk(Path root) throws Exception {
        assertTrue(saves(screen).save());
        GameScreen fresh = newScreen(43L);
        installDiskSaveManager(fresh, root);
        assertEquals(SaveManager.LoadResult.OK, saves(fresh).load());
        invoke(fresh, "restoreSoloRuntimeStateFromSave");
        return fresh;
    }

    private static void installDiskSaveManager(GameScreen game, Path root) throws ReflectiveOperationException {
        SaveManager manager = new SaveManager(1, story(game), missions(game), root);
        setField(game, "saveManager", manager);
        manager.setPreSaveSync(() -> {
            try {
                invoke(game, "syncSaveState");
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private GameScreen reloadScreen() throws ReflectiveOperationException {
        SaveData saved = (SaveData) invoke(saves(screen), "buildSaveSnapshotForWrite");
        GameScreen fresh = newScreen(43L);
        invoke(saves(fresh), "applyLoadedData", new Class<?>[]{SaveData.class}, saved);
        // SaveManager.load sets saveExists after applying the snapshot.
        Field saveExists = SaveManager.class.getDeclaredField("saveExists");
        saveExists.setAccessible(true);
        saveExists.setBoolean(saves(fresh), true);
        invoke(fresh, "restoreSoloRuntimeStateFromSave");
        return fresh;
    }

    private static GameScreen newScreen(long seed) throws ReflectiveOperationException {
        return newScreen(seed, "solo");
    }

    private static GameScreen newScreen(long seed, String mode) throws ReflectiveOperationException {
        GameScreen game = new GameScreen(null, "localhost", 7777, mode);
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
        interactWithVillager(villager);
        assertEquals(1, missions(screen).getObjectiveProgressView().getOrDefault("talk_to_npc_" + villager, 0),
            () -> "Interacting with " + villager + " must advance their talk_to_npc objective");
    }

    private void interactWithVillager(String villager) throws ReflectiveOperationException {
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
    }

    private void startSparring() throws ReflectiveOperationException {
        story(screen).setFlag("samson_q1_accepted", "true");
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

    private void assertDojoRenderGridMatchesCollision() throws ReflectiveOperationException {
        setField(screen, "chunkRenderer", new ChunkRenderer());
        setField(screen, "minimapRenderer", new MinimapRenderer());
        invoke(screen, "refreshSoloWorldRoomCache");

        WorldGraph graph = field(screen, "soloWorldGraph");
        var arena = graph.exitRoom();
        Map<String, byte[][]> grids = field(screen, "cachedTileGrids");
        byte[][] renderGrid = grids.get(arena.gridX + "," + arena.gridY);
        assertNotNull(renderGrid, "The renderer must have generated the arena grid");
        int minX = graph.allRooms().stream().mapToInt(r -> r.gridX).min().orElseThrow();
        int minY = graph.allRooms().stream().mapToInt(r -> r.gridY).min().orElseThrow();
        int tile = PhysicsConstants.TILE_SIZE;
        int x = (arena.gridX - minX) * PhysicsConstants.ROOM_WIDTH_TILES * tile;
        int y = (arena.gridY - minY) * PhysicsConstants.ROOM_HEIGHT_TILES * tile;
        SpatialHash collision = field(sim(screen), "spatialHash");
        byte[][] collisionGrid = new byte[renderGrid.length][renderGrid[0].length];
        for (var t : collision.candidates(x, y, renderGrid[0].length * tile, renderGrid.length * tile)) {
            int col = (int) (t.x() - x) / tile;
            int row = (int) (t.y() - y) / tile;
            if (row >= 0 && row < collisionGrid.length && col >= 0 && col < collisionGrid[row].length) {
                collisionGrid[row][col] = t.tileType();
            }
        }
        for (int row = 0; row < collisionGrid.length; row++) {
            assertArrayEquals(collisionGrid[row], renderGrid[row], "Arena tile row " + row);
        }
    }

    private void approachPortal(PortalState portal) throws ReflectiveOperationException {
        SimPlayer player = sim(screen).getPlayer(0);
        player.physics.x = portal.x - 90f;
        player.physics.y = portal.y + portal.height - player.physics.height;
        player.physics.vx = 0;
        player.physics.vy = 0;
        float startX = player.physics.x;
        var command = new InputCommand();
        command.right = true;
        for (int i = 0; i < 90 && player.physics.x < portal.x; i++) {
            command.frame = i;
            sim(screen).step(Map.of(0, command));
        }
        assertTrue(player.physics.x >= portal.x, "The player must walk from the arena floor to the exit");
        assertTrue(player.physics.x - startX >= 90f);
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

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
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
