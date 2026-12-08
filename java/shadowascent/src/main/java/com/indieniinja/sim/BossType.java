package com.indieniinja.sim;

import java.util.Optional;

/**
 * Boss type definitions.
 *
 * Shadow Ascent narrative bosses (M5): SIREN, ECHO_WARDEN, TIME_LEECH_LORD, MEMORY_EATER.
 * Each has a distinct psychological pattern (see BossPatternLibrary).
 *
 * Campaign rooms use {@link #selectForAct(int, long)} with the following pools:
 * <ul>
 *   <li>Act I (0), including Lantern Heights: Forest Guardian</li>
 *   <li>Act II (1): Forest Guardian, Crystal Golem</li>
 *   <li>Act III (2): Echo Warden, Crystal Golem</li>
 *   <li>Act IV (3): Time Leech Lord, Dark Knight</li>
 *   <li>Act V (4): Dark Knight, Plague Rat</li>
 *   <li>Acts VI and VII (5 and 6): Memory Eater, Dark Knight</li>
 * </ul>
 * Unknown acts use the Act I pool. Campaign appearances of Siren are scripted.
 * Legacy rooms use {@link #fromSeed(long)}.
 */
public enum BossType {
    // ── Shadow Ascent narrative bosses (M5) ──────────────────────────────────
    /** Act II — scripted loss; invincible; strips Yin/Yang to 0; triggers hub collapse */
    SIREN          ("siren",           8,  0, 48f,  "boss_siren"),
    /** Act III — mirrors player movement with 0.5 s delay; exploitable via hazards */
    ECHO_WARDEN    ("echo_warden",     20, 3, 72f,  "boss_echo_warden"),
    /** Act IV — drains Lantern each tick; spawns time_leech enemies; speed burst at 30% */
    TIME_LEECH_LORD("time_leech_lord", 25, 4, 84f,  "boss_time_leech_lord"),
    /** Act VI — resets platform positions each phase; can re-lock unlocked doors */
    MEMORY_EATER   ("memory_eater",    30, 3, 60f,  "boss_memory_eater"),

    // Campaign-authored boss IDs (mission objective compatibility)
    SHADOW_LORD    ("shadow_lord",     25, 1, 80f,  "boss_shadow_lord"),
    FIRE_DEMON     ("fire_demon",      30, 1, 100f, "boss_fire_demon"),
    ICE_QUEEN      ("ice_queen",       28, 1, 70f,  "boss_ice_queen"),
    NECROMANCER    ("necromancer",     20, 1, 60f,  "boss_necromancer"),
    DRAGON         ("dragon",          35, 1, 90f,  "boss_dragon"),
    VEIL_MAIDEN    ("veil_maiden",     40, 1, 90f,  "boss_veil_maiden"),

    // ── Legacy generic bosses (pre-Shadow Ascent; used in arcade/seed rooms) ─
    FOREST_GUARDIAN("forest_guardian", 15, 2, 72f,  "boss_forest_guardian"),
    CORRUPT_MAYOR  ("corrupt_mayor",   12, 1, 60f,  "boss_corrupt_mayor"),
    CRYSTAL_GOLEM  ("crystal_golem",   20, 3, 48f,  "boss_crystal_golem"),
    DARK_KNIGHT    ("dark_knight",     16, 2, 84f,  "boss_dark_knight"),
    PLAGUE_RAT     ("plague_rat",      14, 2, 96f,  "boss_plague_rat"),

    SAMSON_GHOST   ("samson_ghost",    12, 1, 60f,  FOREST_GUARDIAN.atlasKey);

    private static final int LEGACY_BOSS_COUNT = PLAGUE_RAT.ordinal() + 1;

    /** Wire string used in BossState.bossType. */
    public final String wire;
    /** Base max HP. */
    public final int    maxHp;
    /** Base damage per attack. */
    public final int    baseDamage;
    /** Movement speed in pixels/second. */
    public final float  moveSpeed;
    /** Animation atlas key prefix. */
    public final String atlasKey;

    BossType(String wire, int maxHp, int baseDamage, float moveSpeed, String atlasKey) {
        this.wire       = wire;
        this.maxHp      = maxHp;
        this.baseDamage = baseDamage;
        this.moveSpeed  = moveSpeed;
        this.atlasKey   = atlasKey;
    }

    /** Physics width in pixels. */
    public int width()  { return 64; }
    /** Physics height in pixels. */
    public int height() { return 96; }
    /** XP rewarded on kill. */
    public int xpReward() { return 80 + ordinal() * 20; }

    /** Deterministically pick a boss type from a room seed. */
    public static BossType fromSeed(long seed) {
        BossType[] vals = values();
        return vals[(int)(Math.abs(seed) % LEGACY_BOSS_COUNT)];
    }

    /** Select a campaign boss from the story act's pool using the room seed. */
    public static BossType selectForAct(int actWire, long seed) {
        boolean first = (seed & 1L) == 0;
        return switch (actWire) {
            case 1 -> first ? FOREST_GUARDIAN : CRYSTAL_GOLEM;
            case 2 -> first ? ECHO_WARDEN : CRYSTAL_GOLEM;
            case 3 -> first ? TIME_LEECH_LORD : DARK_KNIGHT;
            case 4 -> first ? DARK_KNIGHT : PLAGUE_RAT;
            case 5, 6 -> first ? MEMORY_EATER : DARK_KNIGHT;
            default -> FOREST_GUARDIAN;
        };
    }

    /** Resolve an authored mission enemy ID if it names a boss. */
    public static Optional<BossType> fromMissionEnemyId(String id) {
        for (BossType type : values()) {
            if (type.wire.equals(id)) return Optional.of(type);
        }
        return Optional.empty();
    }

    public static BossType fromWire(String wire) {
        return fromMissionEnemyId(wire).orElse(FOREST_GUARDIAN);
    }
}
