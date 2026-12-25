package com.cdp.codpattern.app.tdm.model;

import com.cdp.codpattern.app.match.model.MetricDisplay;
import com.cdp.codpattern.app.match.model.ModeRuntimeStateSnapshot;
import com.cdp.codpattern.app.match.model.RoomSummaryMetric;

public final class TdmScoreGoal {
    public static final int DEFAULT_LIMIT = 75;
    private static final String KEY = "codpattern:score_limit";

    private TdmScoreGoal() {
    }

    public static RoomSummaryMetric metric(int limit) {
        return new RoomSummaryMetric(KEY, "hud.codpattern.tdm.score.limit", limit, MetricDisplay.SCORE);
    }

    public static int limit(ModeRuntimeStateSnapshot view) {
        for (RoomSummaryMetric metric : view.metrics()) {
            if (KEY.equals(metric.key()) && metric.value() > 0) return metric.value();
        }
        return DEFAULT_LIMIT;
    }

    public static float progress(int score, int limit) {
        return Math.min(1.0f, Math.max(0, score) / (float) (limit > 0 ? limit : DEFAULT_LIMIT));
    }
}
