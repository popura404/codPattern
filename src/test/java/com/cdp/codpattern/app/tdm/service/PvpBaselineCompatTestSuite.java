package com.cdp.codpattern.app.tdm.service;

import com.cdp.codpattern.adapter.forge.combat.DamageDirectionSourcesCompatTest;
import com.cdp.codpattern.client.DamageDirectionClientCompatTest;
import com.cdp.codpattern.client.EnemyMarkerFocusTest;
import com.cdp.codpattern.client.MarkerSmokeTest;
import com.cdp.codpattern.client.PlayerHealthBarTest;
import com.cdp.codpattern.client.gui.overlay.HealthVignetteTest;
import com.cdp.codpattern.client.gui.overlay.TdmHudOverlayStaticContractCompatTest;
import com.cdp.codpattern.client.gui.overlay.TdmSculkFieldCompatTest;
import com.cdp.codpattern.client.state.TdmSettlementStateCompatTest;

public final class PvpBaselineCompatTestSuite {
    private PvpBaselineCompatTestSuite() {
    }

    public static void main(String[] args) throws Exception {
        PvpPhaseScoreBaselineCompatTest.main(args);
        PvpVoteBaselineCompatTest.main(args);
        PvpTeamRosterBaselineCompatTest.main(args);
        RoomFoodLockCompatTest.main(args);
        com.cdp.codpattern.compat.fpsmatch.map.WaitingRoomSyncCompatTest.main(args);
        PvpModeBoundaryStaticContractCompatTest.main(args);
        TdmHudOverlayStaticContractCompatTest.main(args);
        TdmSculkFieldCompatTest.main(args);
        TdmSettlementStateCompatTest.main(args);
        DamageDirectionSourcesCompatTest.main(args);
        DamageDirectionClientCompatTest.main(args);
        EnemyMarkerFocusTest.main(args);
        MarkerSmokeTest.main(args);
        PlayerHealthBarTest.main(args);
        HealthVignetteTest.main(args);
        System.out.println("PASS PVP baseline compat suite (15/15)");
    }
}
