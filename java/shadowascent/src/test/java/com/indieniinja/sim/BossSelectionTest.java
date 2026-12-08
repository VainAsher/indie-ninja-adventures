package com.indieniinja.sim;

import com.indieniinja.world.WorldGraph;
import com.indieniinja.world.postprocess.EntityPlanner;
import com.indieniinja.world.puzzle.PuzzlePlan;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.indieniinja.sim.BossType.*;
import static org.assertj.core.api.Assertions.assertThat;

class BossSelectionTest {
    @Test
    void actPoolsAreDeterministicAndContainOnlyAssignedBosses() {
        List<Set<BossType>> pools = List.of(
            Set.of(FOREST_GUARDIAN),
            Set.of(FOREST_GUARDIAN, CRYSTAL_GOLEM),
            Set.of(ECHO_WARDEN, CRYSTAL_GOLEM),
            Set.of(TIME_LEECH_LORD, DARK_KNIGHT),
            Set.of(DARK_KNIGHT, PLAGUE_RAT),
            Set.of(MEMORY_EATER, DARK_KNIGHT),
            Set.of(MEMORY_EATER, DARK_KNIGHT));

        for (int act = 0; act < pools.size(); act++) {
            Set<BossType> observed = EnumSet.noneOf(BossType.class);
            for (long seed = 1; seed <= 500; seed++) {
                BossType boss = BossType.selectForAct(act, seed);
                assertThat(boss).isEqualTo(BossType.selectForAct(act, seed));
                observed.add(boss);
            }
            assertThat(observed).as("act wire %s", act).isEqualTo(pools.get(act));
        }
        assertThat(BossType.selectForAct(-1, 42L)).isEqualTo(FOREST_GUARDIAN);
        assertThat(BossType.selectForAct(7, 42L)).isEqualTo(FOREST_GUARDIAN);
        assertThat(BossType.selectForAct(3, Long.MIN_VALUE)).isIn(TIME_LEECH_LORD, DARK_KNIGHT);
    }

    @Test
    void legacySeedsKeepTheirOriginalBosses() {
        assertThat(BossType.fromSeed(0L)).isEqualTo(SIREN);
        assertThat(BossType.fromSeed(2L)).isEqualTo(TIME_LEECH_LORD);
        assertThat(BossType.fromSeed(-13L)).isEqualTo(DARK_KNIGHT);
        assertThat(BossType.fromSeed(14L)).isEqualTo(PLAGUE_RAT);
        assertThat(BossType.fromSeed(15L)).isEqualTo(SIREN);
        assertThat(BossType.fromSeed(42L)).isEqualTo(CRYSTAL_GOLEM);
    }

    @Test
    void missionEnemyIdsResolveKnownBosses() {
        assertThat(BossType.fromMissionEnemyId("samson_ghost")).contains(SAMSON_GHOST);
        assertThat(BossType.fromMissionEnemyId("shadow_lord")).contains(SHADOW_LORD);
        assertThat(BossType.fromMissionEnemyId("skeleton")).isEmpty();
        assertThat(BossType.fromMissionEnemyId(null)).isEmpty();
    }

    @Test
    void unifiedLayoutHonorsMissionBossOverride() {
        WorldGraph graph = WorldGraph.generate(42L, 8, WorldGraph.WorldShape.BLOB).withBossExit();
        LevelLayout layout = LevelLayout.buildUnifiedWorldLayout(graph, "lantern_heights",
            new LevelLayout.BossSelection(0, SAMSON_GHOST));

        assertThat(layout.bossSpawn.bossTypeWire()).isEqualTo(SAMSON_GHOST.wire);
    }

    @Test
    void actOneHomeHubUsesForestGuardian() {
        WorldGraph graph = WorldGraph.generate(42L, 8, WorldGraph.WorldShape.BLOB).withBossExit();
        LevelLayout layout = LevelLayout.buildUnifiedWorldLayout(graph, "lantern_heights",
            new LevelLayout.BossSelection(0, null));

        assertThat(layout.bossSpawn.bossTypeWire()).isEqualTo(FOREST_GUARDIAN.wire);
    }

    @Test
    void plannedLayoutAndEntityPlannerHonorSelection() {
        WorldGraph graph = WorldGraph.generate(42L, 12, WorldGraph.WorldShape.BLOB);
        WorldGraph.RoomNode room = graph.allRooms().stream()
            .filter(node -> node.type == WorldGraph.RoomType.BOSS)
            .findFirst().orElseThrow();
        byte[][] grid = new byte[128][128];
        LevelLayout.BossSelection actFour = new LevelLayout.BossSelection(3, null);
        assertThat(EntityPlanner.placeBoss(grid, room, room.seed, actFour).bossTypeWire())
            .isIn(TIME_LEECH_LORD.wire, DARK_KNIGHT.wire);

        LevelLayout layout = LevelLayout.buildUnifiedWorldLayoutFromPlan(graph, PuzzlePlan.empty(),
            "central_hub", new LevelLayout.BossSelection(3, SAMSON_GHOST));
        assertThat(layout.bossSpawn.bossTypeWire()).isEqualTo(SAMSON_GHOST.wire);
    }

    @Test
    void samsonGhostStepsWithoutDrainingLantern() {
        LevelLayout layout = LevelLayout.buildProceduralLayout(42L, Set.of(), "boss", "central_hub",
            new LevelLayout.BossSelection(0, SAMSON_GHOST));
        GameSimulator sim = new GameSimulator(42L, "central_hub", layout);
        SimPlayer player = new SimPlayer("player", 0, layout.spawnX + 1000f, layout.spawnY);
        sim.addPlayer(player);
        float lanternBefore = player.lantern.value;

        for (int tick = 0; tick < 180; tick++) {
            sim.step(Map.of());
        }

        assertThat(sim.getSnapshot(180L).bosses).singleElement().satisfies(boss -> {
            assertThat(boss.bossType).isEqualTo(SAMSON_GHOST.wire);
            assertThat(boss.aiState).isNotEqualTo(BossAIState.INTRO.wire);
        });
        assertThat(player.lantern.value).isEqualTo(lanternBefore);
    }
}
