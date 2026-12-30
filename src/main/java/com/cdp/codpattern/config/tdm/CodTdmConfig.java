package com.cdp.codpattern.config.tdm;

import com.cdp.codpattern.app.match.runtime.MatchOpeningTiming;
import com.cdp.codpattern.app.tdm.model.TdmScoreGoal;
import com.cdp.codpattern.config.path.ConfigPath;
import com.cdp.codpattern.config.storage.StorageFiles;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * COD Team Deathmatch 配置文件
 * 存储于 serverconfig/codpattern/maps/builtin/rules/config.json
 */
public class CodTdmConfig {
    public static final int DEFAULT_MARKER_FOCUS_REQUIRED_TICKS = 8;
    private static final Logger LOGGER = LoggerFactory.getLogger(CodTdmConfig.class);
    private static final Gson GSON = new GsonBuilder().serializeNulls().setPrettyPrinting().create();
    private static CodTdmConfig INSTANCE = new CodTdmConfig();
    private static Path loadedPath;
    private static boolean pendingWrite;

    // 游戏配置参数
    private int rulesVersion = 1;
    private int timeLimitSeconds = 420; // 7分钟
    private int scoreLimit = TdmScoreGoal.DEFAULT_LIMIT;
    private int invincibilityTicks = 30; // 1.5秒无敌
    private int respawnDelayTicks = 40; // 2秒复活延迟
    private int warmupTimeTicks = MatchOpeningTiming.afterTeleportTicks();
    private int preGameCountdownTicks = MatchOpeningTiming.beforeTeleportTicks();
    private int blackoutStartTicks = 60; // 最后3秒黑屏
    private int deathCamTicks = 30; // 1.5秒死亡视角
    private int minPlayersToStart = 1; // 最少1人开始(测试用途)
    private int votePercentageToStart = 60; // 60%投票开始
    private int votePercentageToEnd = 75; // 75%投票结束
    private int combatRegenDelayTicks = 120; // 受伤后多久开始回血
    private float combatRegenHalfHeartsPerSecond = 5.0f; // 每秒回复多少半颗心
    private int maxTeamDiff = 1; // 自动分队允许的最大人数差
    private float markerFocusHalfAngleDegrees = 30.0f; // 敌方血条快速判定区半角（度）
    private int markerFocusRequiredTicks = DEFAULT_MARKER_FOCUS_REQUIRED_TICKS; // 在 75 度大视锥内连续观察所需 tick
    private double markerBarMaxDistance = 96.0D; // 敌方血条判定最远距离（格）
    private int markerVisibleGraceTicks = 3; // 敌方血条防闪烁缓冲 tick

    // Getters
    public static CodTdmConfig getConfig() {
        return INSTANCE;
    }

    public int getTimeLimitSeconds() {
        return timeLimitSeconds;
    }

    public int getScoreLimit() {
        return scoreLimit;
    }

    public int getInvincibilityTicks() {
        return invincibilityTicks;
    }

    public int getRespawnDelayTicks() {
        return respawnDelayTicks;
    }

    public int getWarmupTimeTicks() {
        return warmupTimeTicks;
    }

    public int getPreGameCountdownTicks() {
        return preGameCountdownTicks;
    }

    public int getBlackoutStartTicks() {
        return blackoutStartTicks;
    }

    public int getDeathCamTicks() {
        return deathCamTicks;
    }

    public int getMinPlayersToStart() {
        return minPlayersToStart;
    }

    public int getVotePercentageToStart() {
        return votePercentageToStart;
    }

    public int getVotePercentageToEnd() {
        return votePercentageToEnd;
    }

    public int getCombatRegenDelayTicks() {
        return combatRegenDelayTicks;
    }

    public float getCombatRegenHalfHeartsPerSecond() {
        return combatRegenHalfHeartsPerSecond;
    }

    public int getMaxTeamDiff() {
        return maxTeamDiff;
    }

    public float getMarkerFocusHalfAngleDegrees() {
        return markerFocusHalfAngleDegrees;
    }

    public int getMarkerFocusRequiredTicks() {
        return markerFocusRequiredTicks;
    }

    public double getMarkerBarMaxDistance() {
        return markerBarMaxDistance;
    }

    public int getMarkerVisibleGraceTicks() {
        return markerVisibleGraceTicks;
    }

    // Setters
    public void setTimeLimitSeconds(int value) {
        this.timeLimitSeconds = value;
    }

    public void setScoreLimit(int value) {
        this.scoreLimit = value;
    }

    public void setInvincibilityTicks(int value) {
        this.invincibilityTicks = value;
    }

    public void setRespawnDelayTicks(int value) {
        this.respawnDelayTicks = value;
    }

    public void setWarmupTimeTicks(int value) {
        this.warmupTimeTicks = value;
    }

    public void setPreGameCountdownTicks(int value) {
        this.preGameCountdownTicks = value;
    }

    public void setBlackoutStartTicks(int value) {
        this.blackoutStartTicks = value;
    }

    public void setDeathCamTicks(int value) {
        this.deathCamTicks = value;
    }

    public void setMinPlayersToStart(int value) {
        this.minPlayersToStart = value;
    }

    public void setVotePercentageToStart(int value) {
        this.votePercentageToStart = value;
    }

    public void setVotePercentageToEnd(int value) {
        this.votePercentageToEnd = value;
    }

    public void setCombatRegenDelayTicks(int value) {
        this.combatRegenDelayTicks = value;
    }

    public void setCombatRegenHalfHeartsPerSecond(float value) {
        this.combatRegenHalfHeartsPerSecond = value;
    }

    public void setMaxTeamDiff(int value) {
        this.maxTeamDiff = value;
    }

    public void setMarkerFocusHalfAngleDegrees(float value) {
        this.markerFocusHalfAngleDegrees = value;
    }

    public void setMarkerFocusRequiredTicks(int value) {
        this.markerFocusRequiredTicks = value;
    }

    public void setMarkerBarMaxDistance(double value) {
        this.markerBarMaxDistance = value;
    }

    public void setMarkerVisibleGraceTicks(int value) {
        this.markerVisibleGraceTicks = value;
    }

    public static void clear() {
        INSTANCE = new CodTdmConfig();
        loadedPath = null;
        pendingWrite = false;
    }

    public static boolean pendingWrite() {
        return pendingWrite;
    }

    public static void load(MinecraftServer server) {
        var storage = com.cdp.codpattern.config.storage.ServerMapStorage.get(server);
        if (storage.migration().commonRulesPending()) {
            clear();
            LOGGER.warn("Legacy common rules detected; use /cdp map migrate check before starting matches");
            return;
        }
        storage.requireAvailable("frontline");
        Path file = ConfigPath.SERVER_TDM_CONFIG.getPath(server).resolve("config.json");
        try {
            loadFile(file);
            LOGGER.info("TDM配置已加载: {}", file);
        } catch (IOException e) {
            LOGGER.error("TDM配置{}失败: {}", pendingWrite ? "写入" : "加载", file, e);
        }
    }

    private static JsonObject read(Path file) throws IOException {
        StorageFiles.checkPath(file);
        JsonObject json = GSON.fromJson(Files.readString(file), JsonObject.class);
        if (json == null) throw new IOException("Empty TDM rules " + file);
        return json;
    }

    static void loadFile(Path file) throws IOException {
        clear();
        StorageFiles.checkPath(file);
        if (Files.notExists(file)) {
            loadedPath = file;
            pendingWrite = true;
            StorageFiles.create(file, GSON.toJson(INSTANCE));
            pendingWrite = false;
            return;
        }
        JsonObject json = read(file);
        INSTANCE = GSON.fromJson(json, CodTdmConfig.class);
        loadedPath = file;
        if (!json.has("rulesVersion")) {
            // Older saves always wrote the former default. Stamp once so owners can select 20 again.
            if (INSTANCE.markerFocusRequiredTicks == 20) {
                INSTANCE.markerFocusRequiredTicks = DEFAULT_MARKER_FOCUS_REQUIRED_TICKS;
                json.addProperty("markerFocusRequiredTicks", INSTANCE.markerFocusRequiredTicks);
            }
            json.addProperty("rulesVersion", INSTANCE.rulesVersion);
            pendingWrite = true;
            StorageFiles.write(file, GSON.toJson(json));
            pendingWrite = false;
        }
    }

    public static void save(MinecraftServer server) {
        com.cdp.codpattern.config.storage.ServerMapStorage.get(server).requireAvailable("frontline");
        Path file = ConfigPath.SERVER_TDM_CONFIG.getPath(server).resolve("config.json");
        try {
            saveFile(file);
            LOGGER.info("TDM配置已保存: {}", file);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("保存TDM配置失败: " + file, e);
        }
    }

    static void saveFile(Path file) throws IOException {
        if (!file.equals(loadedPath)) throw new IllegalStateException("TDM rules were not loaded from " + file);
        pendingWrite = true;
        if (Files.notExists(file)) {
            StorageFiles.create(file, GSON.toJson(INSTANCE));
        } else {
            JsonObject json = read(file);
            GSON.fromJson(json, CodTdmConfig.class);
            GSON.toJsonTree(INSTANCE).getAsJsonObject().entrySet().forEach(e -> json.add(e.getKey(), e.getValue()));
            StorageFiles.write(file, GSON.toJson(json));
        }
        pendingWrite = false;
    }
}
