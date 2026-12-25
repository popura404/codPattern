package com.cdp.codpattern.client.gui.screen.match;

import com.cdp.codpattern.app.match.GameModeRegistry;
import com.cdp.codpattern.app.match.model.MetricDisplay;
import com.cdp.codpattern.app.match.model.ModeFamily;
import com.cdp.codpattern.app.match.model.RoomSummaryMetric;
import com.cdp.codpattern.app.match.model.TeamDescriptor;
import com.cdp.codpattern.app.match.model.TeamPolicy;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

public final class ModeRoomTextFormatter {
    private static final String TEAM_SCORE_PREFIX = "team_score.";

    private ModeRoomTextFormatter() {
    }

    public static String statusIcon(String state) {
        return switch (state) {
            case "WAITING" -> "§a●";
            case "COUNTDOWN", "WARMUP", "START_VOTE", "OPENING_COUNTDOWN", "INTERMISSION" -> "§e●";
            case "PLAYING", "WAVE_ACTIVE" -> "§c●";
            case "VICTORY" -> "§a●";
            case "ENDED", "FAILED", "ENDING" -> "§7●";
            default -> "§f●";
        };
    }

    public static String roomListStatusText(String state, int remainingTimeTicks, Map<String, Integer> teamScores) {
        String phaseText = translatedPhaseText(state);
        String scoreText = teamScoreText(teamScores);
        if (remainingTimeTicks > 0) {
            return String.format("§7[%s %s]  %s", phaseText, formatTime(remainingTimeTicks), scoreText);
        }
        return String.format("§7[%s]  %s", phaseText, scoreText);
    }

    public static String phaseStatusText(String state, int remainingTimeTicks) {
        String phaseText = translatedPhaseText(state);
        if (remainingTimeTicks > 0) {
            return phaseText + " " + formatTime(remainingTimeTicks);
        }
        return phaseText;
    }

    public static String teamScoreText(Map<String, Integer> teamScores) {
        return new TreeMap<>(teamScores).entrySet().stream()
                .map(entry -> entry.getKey() + ":" + entry.getValue()).collect(Collectors.joining(" | "));
    }

    public static Component teamName(TeamDescriptor team) {
        String key = team.displayNameKey();
        return key == null || key.isBlank() ? Component.literal(team.teamName())
                : Component.translatableWithFallback(key, team.teamName());
    }

    public static List<TeamDescriptor> roomTeams(String gameType) {
        return GameModeRegistry.findDefinition(gameType)
                .filter(mode -> mode.family() != ModeFamily.PVP_FREE_FOR_ALL && mode.teamPolicy() != TeamPolicy.NONE)
                .map(mode -> mode.teams()).orElse(List.of());
    }

    public static boolean isTeamScore(RoomSummaryMetric metric) {
        return metric != null && metric.display() == MetricDisplay.SCORE
                && metric.key().startsWith(TEAM_SCORE_PREFIX) && metric.key().length() > TEAM_SCORE_PREFIX.length();
    }

    public static Component roomScore(String gameType, ModeRoomData summary, Map<String, Integer> liveScores) {
        return formatRoomScore(roomTeams(gameType), summary, liveScores);
    }

    static Component formatRoomScore(List<TeamDescriptor> teams, ModeRoomData summary, Map<String, Integer> liveScores) {
        if (teams.isEmpty()) return Component.empty();
        Map<String, Integer> scores = new TreeMap<>();
        if (summary != null) {
            for (RoomSummaryMetric metric : summary.metrics) {
                if (isTeamScore(metric)) {
                    scores.put(metric.key().substring(TEAM_SCORE_PREFIX.length()), metric.value());
                }
            }
            // Team snapshots also carry zero defaults for teams without a published score.
            // Use the legacy map only when no explicit team metrics were sent.
            if (scores.isEmpty() && teams.size() > 1 && summary.teamScores != null) scores.putAll(summary.teamScores);
        }
        if (liveScores != null) scores.putAll(liveScores);
        if (scores.isEmpty()) return Component.empty();
        MutableComponent result = Component.empty();
        for (TeamDescriptor team : teams) {
            Integer score = scores.get(team.teamName());
            if (score == null) return Component.empty();
            if (!result.getSiblings().isEmpty()) result.append(Component.literal(" | ").withStyle(ChatFormatting.GRAY));
            MutableComponent label = Component.empty();
            if (teams.size() != 2) {
                String key = team.shortNameKey();
                label.append(key == null || key.isBlank() ? teamName(team)
                        : Component.translatableWithFallback(key, team.teamName())).append(" ");
            }
            result.append(label.append(Integer.toString(score))
                    .withStyle(style -> style.withColor(team.accentColor() & 0xFFFFFF)));
        }
        return result;
    }

    public static String teamSplitText(Map<String, Integer> teamPlayerCounts) {
        return new TreeMap<>(teamPlayerCounts).values().stream().map(String::valueOf).collect(Collectors.joining("v"));
    }

    public static Component metricText(RoomSummaryMetric metric) {
        if (metric == null) {
            return Component.empty();
        }
        return Component.translatable(metric.translationKey())
                .append(Component.literal(": " + formattedMetricValue(metric)));
    }

    public static String metricInlineText(List<RoomSummaryMetric> metrics, int maxCount) {
        return metricInlineText(metrics, maxCount, true);
    }

    static String metricInlineText(List<RoomSummaryMetric> metrics, int maxCount, boolean includeTeamScores) {
        if (metrics == null || metrics.isEmpty() || maxCount <= 0) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        int appended = 0;
        for (RoomSummaryMetric metric : metrics) {
            if (metric == null || (!includeTeamScores && isTeamScore(metric))) {
                continue;
            }
            if (appended > 0) {
                builder.append("  ");
            }
            builder.append(Component.translatable(metric.translationKey()).getString())
                    .append(" ")
                    .append(formattedMetricValue(metric));
            appended++;
            if (appended >= maxCount) {
                break;
            }
        }
        return builder.toString();
    }

    private static String formattedMetricValue(RoomSummaryMetric metric) {
        return switch (metric.display()) {
            case TIME_TICKS -> formatTime(metric.value());
            case PERCENT -> metric.value() + "%";
            case NUMBER, SCORE, PLAYER_COUNT -> Integer.toString(metric.value());
        };
    }

    public static int pingBucket(int pingMs) {
        if (pingMs < 0) {
            return 5;
        }
        if (pingMs < 150) {
            return 0;
        }
        if (pingMs < 300) {
            return 1;
        }
        if (pingMs < 600) {
            return 2;
        }
        if (pingMs < 1000) {
            return 3;
        }
        return 4;
    }

    public static String formatKd(int kills, int deaths) {
        if (kills <= 0 && deaths <= 0) {
            return "0.00";
        }
        if (deaths <= 0) {
            return kills + ".00";
        }
        return String.format(Locale.ROOT, "%.2f", (double) kills / (double) deaths);
    }

    public static String shortPlayerId(UUID uuid) {
        String raw = uuid.toString();
        return raw.substring(0, Math.min(raw.length(), 8)).toUpperCase(Locale.ROOT);
    }

    public static String formatTime(int ticks) {
        int seconds = Math.max(0, ticks / 20);
        int minutes = seconds / 60;
        seconds %= 60;
        return String.format("%02d:%02d", minutes, seconds);
    }

    private static String translatedPhaseText(String state) {
        String normalized = state == null ? "waiting" : state.toLowerCase(Locale.ROOT);
        return Component.translatable("screen.codpattern.room.phase." + normalized).getString();
    }
}
