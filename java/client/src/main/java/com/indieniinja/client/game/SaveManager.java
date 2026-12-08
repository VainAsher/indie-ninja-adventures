package com.indieniinja.client.game;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.Json;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.badlogic.gdx.utils.JsonWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manages save/load lifecycle for the campaign, missions, and story systems.
 *
 * Java port of Python systems/save_system.py SaveManager.
 *
 * Slot layout (slots 1–3):
 *   Save file: user_data/saves/slot_N/savegame.json
 *   Checksum:  user_data/saves/slot_N/savegame.sha256
 *   Backups:   user_data/saves/slot_N/backups/savegame_<timestamp>.json  (last 3 kept)
 *
 * Legacy single-slot migration: if slot 1 is empty and the old
 *   user_data/saves/savegame.json exists, it is migrated automatically on first load.
 *
 * Format:    JSON via libGDX Json
 * Auto-save: every AUTO_SAVE_SECS seconds when dirty flag is set
 *
 * Usage:
 *   saveManager = new SaveManager(1, story, missions);
 *   saveManager.load();           // call once at startup
 *   saveManager.markDirty();      // whenever game state changes
 *   saveManager.tick(delta);      // each frame — drives auto-save
 *   saveManager.save();           // force save (on exit / level complete)
 */
public final class SaveManager {

    private static final Logger log = LoggerFactory.getLogger(SaveManager.class);

    public static final int MAX_SLOTS  = 3;

    public enum LoadResult { OK, NO_SAVE, RECOVERED_FROM_BACKUP, FAILED }

    private static final String SAVE_FILE = "savegame.json";
    private static final String CHECKSUM_FILE = "savegame.sha256";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final DateTimeFormatter BACKUP_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSSSSSSSS");

    private static final int    MAX_BACKUPS    = 3;
    private static final float  AUTO_SAVE_SECS = 60f;

    private final int            slotIndex;
    private final Path           injectedRoot;
    private final StoryManager   story;
    private final MissionManager missions;
    private final Json           json;

    private boolean  needsSave  = false;
    private float    saveTimer  = 0f;
    private boolean  saveExists = false;
    /** Live in-memory save data — updated each session; merged into capture() on write. */
    private SaveData liveData   = new SaveData();
    /** Optional callback invoked immediately before serializing save data. */
    private Runnable preSaveSync;
    /**
     * Live completed-cutscene set. Survives liveData replacement on reload.
     * CutsceneManager holds a reference to this object directly and mutates it.
     */
    private final java.util.Set<String> completedCutscenesSet = new java.util.HashSet<>();

    /**
     * Create a SaveManager for the given slot (1–MAX_SLOTS).
     * Backward-compatible constructor kept for existing call sites that use slot 1.
     */
    public SaveManager(StoryManager story, MissionManager missions) {
        this(1, story, missions);
    }

    public SaveManager(int slotIndex, StoryManager story, MissionManager missions) {
        this(slotIndex, story, missions, null);
    }

    public SaveManager(int slotIndex, StoryManager story, MissionManager missions, Path saveRoot) {
        if (slotIndex < 1 || slotIndex > MAX_SLOTS) {
            throw new IllegalArgumentException("slotIndex must be 1–" + MAX_SLOTS);
        }
        this.slotIndex    = slotIndex;
        this.injectedRoot = saveRoot;
        this.story        = story;
        this.missions     = missions;

        this.json = saveJson();
    }

    private static Json saveJson() {
        Json json = new Json();
        json.setOutputType(JsonWriter.OutputType.json);
        json.setIgnoreUnknownFields(true);
        return json;
    }

    private static FileHandle productionRoot() {
        return Gdx.files == null ? null : Gdx.files.local("user_data/saves");
    }

    private FileHandle saveRoot() {
        if (injectedRoot != null) return new FileHandle(injectedRoot.toFile());
        return productionRoot();
    }

    private static FileHandle slotDirectory(FileHandle root, int slotIndex) {
        return root.child("slot_" + slotIndex);
    }

    // ── Slot discovery ────────────────────────────────────────────────────────

    /** Lightweight summary of an existing slot — shown on the slot-select screen. */
    public record SlotInfo(int slot, String saveDate, float totalPlaytime, String currentLevel) {
        public boolean isEmpty() { return saveDate == null || saveDate.isBlank(); }
    }

    /**
     * Delete all files for the given slot (savegame.json, .sha256, backups/).
     * Safe to call before any manager is constructed. Returns true if the slot
     * directory existed and was fully removed.
     */
    public static boolean deleteSlot(int slotIndex) {
        if (slotIndex < 1 || slotIndex > MAX_SLOTS)
            throw new IllegalArgumentException("slotIndex must be 1–" + MAX_SLOTS);
        try {
            FileHandle root = productionRoot();
            if (root == null) return false;
            FileHandle dir = slotDirectory(root, slotIndex);
            if (!dir.exists() || !dir.deleteDirectory()) return false;
            log.info("[Save] Slot {} deleted", slotIndex);
            return true;
        } catch (Exception ex) {
            log.warn("[Save] Slot {} deletion failed: {}", slotIndex, ex.getMessage());
            return false;
        }
    }

    /**
     * Return info for all slots without constructing full managers.
     * Safe to call before any game systems are initialised.
     */
    public static SlotInfo[] listSlots() {
        SlotInfo[] result = new SlotInfo[MAX_SLOTS];
        Json json = saveJson();
        for (int i = 1; i <= MAX_SLOTS; i++) {
            result[i - 1] = new SlotInfo(i, null, 0f, null);
            try {
                FileHandle root = productionRoot();
                if (root == null) continue;
                FileHandle fh = slotDirectory(root, i).child(SAVE_FILE);
                if (!fh.exists()) continue;
                SaveData data = decodeSave(json, parseObject(fh.readString("UTF-8")));
                result[i - 1] = new SlotInfo(i, data.saveDate, data.totalPlaytime, data.currentLevel);
            } catch (Exception ex) {
                result[i - 1] = new SlotInfo(i, "[corrupt]", 0f, null);
            }
        }
        return result;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /** Load the selected slot, falling back to its newest usable backup. */
    public LoadResult load() {
        saveExists = false;
        try {
            FileHandle root = saveRoot();
            if (root == null) return LoadResult.NO_SAVE;

            FileHandle slot = slotDirectory(root, slotIndex);
            FileHandle primary = slot.child(SAVE_FILE);
            FileHandle checksum = slot.child(CHECKSUM_FILE);
            boolean hasPrimary = primary.exists();
            if (hasPrimary && tryLoad(primary, checksum)) return LoadResult.OK;

            FileHandle[] backups = slot.child("backups").list(".json");
            Arrays.sort(backups, Comparator.comparing(FileHandle::name).reversed());
            for (FileHandle backup : backups) {
                if (tryLoad(backup, backupChecksum(backup))) {
                    log.warn("[Save] Recovered slot {} from {}", slotIndex, backup);
                    return LoadResult.RECOVERED_FROM_BACKUP;
                }
            }

            if (hasPrimary) {
                quarantine(primary, checksum);
                return LoadResult.FAILED;
            }
            if (backups.length > 0) return LoadResult.FAILED;
            return slotIndex == 1 ? loadLegacy(root, primary, checksum) : LoadResult.NO_SAVE;
        } catch (Exception ex) {
            log.error("[Save] Slot {} load failed: {}", slotIndex, ex.getMessage());
            return LoadResult.FAILED;
        }
    }

    private boolean tryLoad(FileHandle file, FileHandle checksum) {
        try {
            applyLoadedData(decodeSave(json, parseObject(readVerified(file, checksum))));
            saveExists = true;
            log.info("[Save] Loaded v{} slot {} from {}", liveData.version, slotIndex, file);
            return true;
        } catch (Exception ex) {
            log.warn("[Save] Could not load {}: {}", file, ex.getMessage());
            return false;
        }
    }

    private LoadResult loadLegacy(FileHandle root, FileHandle primary, FileHandle checksum) throws IOException {
        FileHandle legacy = root.child(SAVE_FILE);
        if (!legacy.exists()) return LoadResult.NO_SAVE;

        String content = legacy.readString("UTF-8");
        JsonValue object = parseObject(content);
        if (isPythonSave(object)) {
            log.warn("[Save] Unsupported Python-format legacy save left untouched at {}", legacy);
            return LoadResult.NO_SAVE;
        }

        verifyChecksum(legacy, root.child(CHECKSUM_FILE), content);
        applyLoadedData(decodeSave(json, object));
        saveExists = true;
        try {
            writeSave(primary, checksum, content);
            log.info("[Save] Migrated legacy Java save to slot 1");
        } catch (IOException ex) {
            log.warn("[Save] Loaded legacy Java save, but could not copy it to slot 1: {}", ex.getMessage());
        }
        return LoadResult.OK;
    }

    private static JsonValue parseObject(String content) throws IOException {
        JsonValue object = new JsonReader().parse(content);
        if (object == null || !object.isObject()) throw new IOException("Expected a JSON save object");
        return object;
    }

    private static boolean isPythonSave(JsonValue object) {
        JsonValue version = object.get("version");
        return (object.has("signature") && object.has("data"))
            || (version != null && version.isString() && version.asString().startsWith("0.7"));
    }

    private static SaveData decodeSave(Json json, JsonValue object) throws IOException {
        if (isPythonSave(object)) throw new IOException("Unsupported Python-format save");
        SaveData data = json.readValue(SaveData.class, object);
        if (data == null) throw new IOException("Empty save data");
        return data;
    }

    private static String readVerified(FileHandle file, FileHandle checksum) throws IOException {
        String content = file.readString("UTF-8");
        verifyChecksum(file, checksum, content);
        return content;
    }

    private static void verifyChecksum(FileHandle file, FileHandle checksum, String content) throws IOException {
        if (checksum.exists() && !sha256Hex(content).equals(checksum.readString("UTF-8").trim())) {
            throw new IOException("Checksum mismatch for " + file);
        }
    }

    private static void quarantine(FileHandle primary, FileHandle checksum) throws IOException {
        Path directory = primary.parent().file().toPath();
        String baseName = "corrupt_" + LocalDateTime.now().format(TIMESTAMP);
        Path copy = directory.resolve(baseName + ".json");
        Path copyChecksum = directory.resolve(copy.getFileName() + ".sha256");
        for (int suffix = 1; Files.exists(copy) || Files.exists(copyChecksum); suffix++) {
            copy = directory.resolve(baseName + "_" + suffix + ".json");
            copyChecksum = directory.resolve(copy.getFileName() + ".sha256");
        }
        Path sourceChecksum = checksum.file().toPath();
        boolean hasChecksum = checksum.exists();
        if (hasChecksum) Files.copy(sourceChecksum, copyChecksum);
        try {
            Files.move(primary.file().toPath(), copy);
        } catch (IOException ex) {
            if (hasChecksum) Files.deleteIfExists(copyChecksum);
            throw ex;
        }
        if (hasChecksum) Files.delete(sourceChecksum);
        log.warn("[Save] Preserved unreadable slot at {}", copy);
    }

    /** Immediately serialize and write a save, rotating the previous valid save first. */
    public boolean save() {
        try {
            FileHandle root = saveRoot();
            if (root == null) return false;
            FileHandle slot = slotDirectory(root, slotIndex);
            FileHandle primary = slot.child(SAVE_FILE);
            FileHandle checksum = slot.child(CHECKSUM_FILE);
            SaveData data = buildSaveSnapshotForWrite();
            String content = json.prettyPrint(data);
            if (primary.exists()) backupOrQuarantine(primary, checksum, slot.child("backups"));
            writeSave(primary, checksum, content);
            liveData = deepCopy(data);
            saveExists = true;
            needsSave = false;
            saveTimer = 0f;
            log.debug("[Save] Saved slot {} to {} (checksum written)", slotIndex, primary);
            return true;
        } catch (Exception ex) {
            log.error("[Save] Save failed: {}", ex.getMessage());
            return false;
        }
    }

    private static void writeSave(FileHandle file, FileHandle checksum, String content) throws IOException {
        writeAtomic(checksum, sha256Hex(content));
        writeAtomic(file, content);
    }

    private static void writeAtomic(FileHandle file, String content) throws IOException {
        Path path = file.file().toPath();
        Path directory = Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(directory, file.name(), ".tmp");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** The slot index (1–MAX_SLOTS) this manager operates on. */
    public int getSlotIndex() { return slotIndex; }

    /**
     * Returns the live completed-cutscene set.
     * CutsceneManager holds a reference to this and mutates it directly;
     * save/load keep it in sync with SaveData.completedCutscenes.
     */
    public java.util.Set<String> completedCutscenes() { return completedCutscenesSet; }


    /** Mark the save data as dirty (triggers auto-save at next interval). */
    public void markDirty() { needsSave = true; }

    /** True if a save file was loaded or written this session. */
    public boolean hasSave() { return saveExists; }

    /**
     * Returns the live in-memory SaveData for runtime stat tracking
     * (totalEnemiesKilled, visitedRoomKeys, achievements, etc.).
     * Changes are merged into the captured data on the next save.
     */
    public SaveData getSaveData() { return liveData; }

    /** Set an optional callback used to refresh liveData immediately before save writes. */
    public void setPreSaveSync(Runnable preSaveSync) { this.preSaveSync = preSaveSync; }

    /**
     * Advance the auto-save timer.  Call each game frame with delta seconds.
     * Python parity: SaveManager.auto_save(current_time)
     */
    public void tick(float delta) {
        if (!needsSave) return;
        saveTimer += delta;
        if (saveTimer >= AUTO_SAVE_SECS) save();
    }

    // ── Backup rotation ───────────────────────────────────────────────────────

    private void backupOrQuarantine(FileHandle primary, FileHandle checksum, FileHandle directory) throws IOException {
        String content;
        try {
            content = readVerified(primary, checksum);
            decodeSave(json, parseObject(content));
        } catch (Exception ex) {
            log.warn("[Save] Preserving unreadable save before write: {}", ex.getMessage());
            quarantine(primary, checksum);
            return;
        }

        String timestamp = LocalDateTime.now().format(BACKUP_TIMESTAMP);
        FileHandle backup = directory.child("savegame_" + timestamp + ".json");
        for (int suffix = 1; backup.exists() || backupChecksum(backup).exists(); suffix++) {
            backup = directory.child("savegame_" + timestamp + "_" + suffix + ".json");
        }
        writeSave(backup, backupChecksum(backup), content);

        FileHandle[] backups = directory.list(".json");
        Arrays.sort(backups, Comparator.comparing(FileHandle::name));
        for (int i = 0; i < backups.length - MAX_BACKUPS; i++) {
            if (backups[i].delete()) backupChecksum(backups[i]).delete();
        }
    }

    private static FileHandle backupChecksum(FileHandle backup) {
        return backup.sibling(backup.name() + ".sha256");
    }

    // ── Migration ─────────────────────────────────────────────────────────────

    /**
     * Ensure all fields exist and sanitise suspicious values.
     * Python parity: SaveManager._migrate_save()
     */
    private SaveData migrate(SaveData d) {
        if (d.levelsCompleted   == null) d.levelsCompleted   = new java.util.ArrayList<>();
        if (d.tutorialsSeen     == null) d.tutorialsSeen     = new java.util.ArrayList<>();
        if (d.unlockedRegions   == null) d.unlockedRegions   = new java.util.ArrayList<>();
        if (d.completedMissions == null) d.completedMissions = new java.util.ArrayList<>();
        if (d.unlockedAbilities == null) d.unlockedAbilities = new java.util.ArrayList<>();
        if (d.defeatedBosses    == null) d.defeatedBosses    = new java.util.ArrayList<>();
        if (d.visitedRoomKeys   == null) d.visitedRoomKeys   = new java.util.ArrayList<>();
        if (d.achievements      == null) d.achievements      = new java.util.ArrayList<>();
        if (d.bestTimes         == null) d.bestTimes         = new java.util.HashMap<>();
        if (d.missionBestTimes  == null) d.missionBestTimes  = new java.util.HashMap<>();
        if (d.missionAttempts   == null) d.missionAttempts   = new java.util.HashMap<>();
        if (d.playerInventory   == null) d.playerInventory   = new java.util.HashMap<>();
        d.pendingMissionRewards = mutableMap(d.pendingMissionRewards);
        d.pendingMissionRewards.entrySet().removeIf(reward -> reward.getKey() == null
            || reward.getKey().isBlank() || reward.getValue() == null || reward.getValue() <= 0);
        if (d.missionStates     == null) d.missionStates     = new java.util.HashMap<>();
        if (d.activeMissionObjectiveProgress == null) d.activeMissionObjectiveProgress = new java.util.HashMap<>();
        if (d.storyFlags        == null) d.storyFlags        = new java.util.HashMap<>();
        if (d.hubState == null || d.hubState.isBlank()) d.hubState = "FULL";
        else {
            try {
                d.hubState = com.indieniinja.world.HubState
                    .valueOf(d.hubState.trim().toUpperCase(java.util.Locale.ROOT))
                    .name();
            } catch (IllegalArgumentException ex) {
                d.hubState = "FULL";
            }
        }

        if (d.soloCurrentHubId == null || d.soloCurrentHubId.isBlank()) {
            d.soloCurrentHubId = d.currentHubId;
        }
        if (d.missionWorldSeed != 0L && (d.missionOriginHubId == null || d.missionOriginHubId.isBlank())) {
            d.missionOriginHubId = d.soloCurrentHubId;
        }

        d.currency      = Math.min(d.currency,      999_999);
        d.totalPlaytime = Math.min(d.totalPlaytime,  360_000f);
        d.storyAct      = clampStoryActOrdinal(d.storyAct);
        return d;
    }

    static int clampStoryActOrdinal(int raw) {
        return Math.max(0, Math.min(raw, Act.values().length - 1));
    }

    /**
     * Apply loaded save data to runtime managers + liveData without filesystem access.
     * Package-private so roundtrip tests can validate load/write symmetry directly.
     */
    void applyLoadedData(SaveData loaded) {
        SaveData migrated = migrate(deepCopy(loaded));
        migrated.restore(story, missions);
        liveData = deepCopy(migrated);
        // Sync live cutscene set from loaded data (survives liveData replacement)
        completedCutscenesSet.clear();
        if (liveData.completedCutscenes != null)
            completedCutscenesSet.addAll(liveData.completedCutscenes);
    }

    /**
     * Build the next save snapshot by combining liveData with fresh manager state.
     * Package-private for direct roundtrip assertions in unit tests.
     */
    SaveData buildSaveSnapshotForWrite() {
        if (preSaveSync != null) {
            try { preSaveSync.run(); }
            catch (Exception e) { log.warn("[Save] pre-save sync hook failed: {}", e.getMessage()); }
        }
        SaveData data = deepCopy(liveData);
        SaveData captured = SaveData.capture(story, missions);
        overlayCapturedManagerState(data, captured);
        // Write live cutscene set back into the snapshot
        data.completedCutscenes = new java.util.ArrayList<>(completedCutscenesSet);
        return data;
    }

    /**
     * Lowercase hex SHA-256 of the complete JSON text encoded as UTF-8.
     * Includes all whitespace and line endings as written, with no normalization.
     * Readers trim only the checksum sidecar before comparing.
     */
    private static String sha256Hex(String content) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(content.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private SaveData deepCopy(SaveData src) {
        if (src == null) return new SaveData();
        // libGDX Json cannot round-trip immutable collection impls from Map.of/List.of
        // because it serializes their concrete runtime type names (no default ctor).
        // Normalize to mutable JDK collections before JSON cloning.
        normalizeCollectionsForSerialization(src);
        SaveData copy = json.fromJson(SaveData.class, json.toJson(src));
        return copy != null ? copy : new SaveData();
    }

    private static void normalizeCollectionsForSerialization(SaveData d) {
        d.levelsCompleted = mutableList(d.levelsCompleted);
        d.bestTimes = mutableMap(d.bestTimes);
        d.tutorialsSeen = mutableList(d.tutorialsSeen);
        d.unlockedRegions = mutableList(d.unlockedRegions);
        d.completedMissions = mutableList(d.completedMissions);
        d.unlockedAbilities = mutableList(d.unlockedAbilities);
        d.missionAttempts = mutableMap(d.missionAttempts);
        d.missionBestTimes = mutableMap(d.missionBestTimes);
        d.playerInventory = mutableMap(d.playerInventory);
        d.pendingMissionRewards = mutableMap(d.pendingMissionRewards);
        d.defeatedBosses = mutableList(d.defeatedBosses);
        d.visitedRoomKeys = mutableList(d.visitedRoomKeys);
        d.achievements = mutableList(d.achievements);
        d.storyFlags = mutableMap(d.storyFlags);
        d.missionStates = mutableMap(d.missionStates);
        d.activeMissionObjectiveProgress = mutableMap(d.activeMissionObjectiveProgress);
        d.completedCutscenes = mutableList(d.completedCutscenes);
    }

    private static <T> java.util.ArrayList<T> mutableList(java.util.List<T> in) {
        return in == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(in);
    }

    private static <K, V> java.util.HashMap<K, V> mutableMap(java.util.Map<K, V> in) {
        return in == null ? new java.util.HashMap<>() : new java.util.HashMap<>(in);
    }

    private static void overlayCapturedManagerState(SaveData base, SaveData captured) {
        base.version = captured.version;
        base.saveDate = captured.saveDate;

        base.storyAct = captured.storyAct;
        base.hubState = captured.hubState;
        base.hubDegradationLevel = captured.hubDegradationLevel;
        base.lanternsMetCount = captured.lanternsMetCount;
        base.veilMaidenEncountered = captured.veilMaidenEncountered;
        base.veilMaidenDefeatedAct1 = captured.veilMaidenDefeatedAct1;
        base.veilMaidenDefeatedFinal = captured.veilMaidenDefeatedFinal;
        base.yinYangPresent = captured.yinYangPresent;
        base.storyFlags = new java.util.HashMap<>(captured.storyFlags);

        base.completedMissions = new java.util.ArrayList<>(captured.completedMissions);
        base.missionStates = new java.util.HashMap<>(captured.missionStates);
        base.missionBestTimes = new java.util.HashMap<>(captured.missionBestTimes);
        base.missionAttempts = new java.util.HashMap<>(captured.missionAttempts);
        base.activeMissionId = captured.activeMissionId;
        base.missionTimer = captured.missionTimer;
        base.activeMissionObjectiveProgress =
            new java.util.HashMap<>(captured.activeMissionObjectiveProgress);
    }
}
